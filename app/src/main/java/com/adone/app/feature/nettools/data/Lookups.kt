package com.adone.app.feature.nettools.data

import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.nettools.domain.Dns
import com.adone.app.feature.nettools.domain.DnsAnswer
import com.adone.app.feature.nettools.domain.DnsResolver
import com.adone.app.feature.nettools.domain.DnsType
import com.adone.app.feature.nettools.domain.HostRules
import com.adone.app.feature.nettools.domain.IpDetails
import com.adone.app.feature.nettools.domain.IpParse
import com.adone.app.feature.nettools.domain.NetJson
import com.adone.app.feature.nettools.domain.NetParsed
import com.adone.app.feature.nettools.domain.PortSpec
import com.adone.app.feature.nettools.domain.Rdap
import com.adone.app.feature.nettools.domain.RdapInfo
import com.adone.app.feature.nettools.domain.TraceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

data class DnsOutcome(val resolver: DnsResolver, val answer: DnsAnswer?, val error: String?, val ms: Long)

data class RdapOutcome(val info: RdapInfo? = null, val raw: String = "", val source: String = "", val asked: String = "", val error: String? = null)

data class PublicIp(val v4: String?, val v6: String?, val trace: TraceInfo?, val details: IpDetails?, val error: String?)

enum class PortState(val label: String, val hint: String) {
    OPEN("Open", "a service accepted the connection"),
    CLOSED("Closed", "the host refused: nothing is listening"),
    FILTERED("Filtered", "no answer in 2 s: a firewall is dropping it, or the host is down"),
    ERROR("No route", "the host could not be reached at all"),
}

data class PortResult(val port: Int, val state: PortState, val ms: Double?, val banner: String)

/** The lookups that go to a web service (DNS over HTTPS, RDAP, public IP) and the TCP port check. */
object Lookups {
    const val PORT_PARALLEL = 8
    const val PORT_TIMEOUT_MS = 2000
    private const val RAW_LIMIT = 40_000

    suspend fun dns(resolver: DnsResolver, name: String, type: DnsType): DnsOutcome =
        when (val r = NetHttp.get(Dns.url(resolver, name, type), accept = "application/dns-json", maxBytes = 256 * 1024)) {
            is HttpOutcome.Failed -> DnsOutcome(resolver, null, r.message, 0)
            is HttpOutcome.Ok ->
                if (r.reply.code !in 200..299) DnsOutcome(resolver, null, "The resolver answered with error ${r.reply.code}.", r.reply.ms)
                else when (val parsed = Dns.parse(r.reply.body)) {
                    is NetParsed.Ok -> DnsOutcome(resolver, parsed.value, null, r.reply.ms)
                    is NetParsed.Failed -> DnsOutcome(resolver, null, parsed.reason, r.reply.ms)
                }
        }

    /**
     * Registry data for a domain or an IP address. For a name the registry does not know ("www.example.com"),
     * the parent name is tried, twice at most, so a pasted host name still finds its domain.
     */
    suspend fun rdap(input: String, todayEpochDay: Long): RdapOutcome {
        val query = HostRules.normalise(input)
        val isIp = HostRules.isIpv4(query) || HostRules.isIpv6(query)
        var name = query
        var url = (if (isIp) Rdap.ipUrl(query) else Rdap.domainUrl(query))
            ?: return RdapOutcome(error = "Type a domain like example.com, or an IP address.")
        for (attempt in 0..2) {
            when (val r = NetHttp.get(url, accept = "application/rdap+json, application/json", maxBytes = 1024 * 1024, redirects = 4)) {
                is HttpOutcome.Failed -> return RdapOutcome(asked = name, error = r.message)
                is HttpOutcome.Ok -> {
                    val parent = if (!isIp && r.reply.code == 404 && attempt < 2) Rdap.parentDomain(name) else null
                    val parentUrl = parent?.let { Rdap.domainUrl(it) }
                    if (parent != null && parentUrl != null) {
                        name = parent
                        url = parentUrl
                        continue
                    }
                    val raw = safelyOrNull { NetJson.obj(r.reply.body)?.toString(2) }?.let { if (it.length > RAW_LIMIT) it.take(RAW_LIMIT) + "\n… (shortened)" else it } ?: ""
                    return when (val parsed = Rdap.parse(r.reply.body, todayEpochDay)) {
                        is NetParsed.Ok -> RdapOutcome(parsed.value, raw, r.reply.host, name)
                        is NetParsed.Failed -> RdapOutcome(null, raw, r.reply.host, name, if (r.reply.code == 404 || r.reply.code in 200..299) parsed.reason else "The registry answered with error ${r.reply.code}.")
                    }
                }
            }
        }
        return RdapOutcome(asked = name, error = "The registry has no record of this name.")
    }

    /**
     * The address the internet sees. Asking Cloudflare's resolver addresses directly forces one request over
     * IPv4 and one over IPv6, so both public addresses are found when the connection has both.
     */
    suspend fun publicIp(): PublicIp = coroutineScope {
        suspend fun trace(url: String): TraceInfo? =
            (NetHttp.get(url, accept = "text/plain", maxBytes = 8 * 1024) as? HttpOutcome.Ok)?.reply?.takeIf { it.code in 200..299 }?.let { IpParse.trace(it.body) }
        val v4 = async { trace("https://1.1.1.1/cdn-cgi/trace") }
        val v6 = async { trace("https://[2606:4700:4700::1111]/cdn-cgi/trace") }
        val general = async { trace("https://www.cloudflare.com/cdn-cgi/trace") }
        val info = async { NetHttp.get("https://ipinfo.io/json", maxBytes = 16 * 1024) }
        val t4 = v4.await()
        val t6 = v6.await()
        val tg = general.await()
        val infoResult = info.await()
        val details = (infoResult as? HttpOutcome.Ok)?.reply?.takeIf { it.code in 200..299 }?.let { IpParse.ipinfo(it.body) }
        val all = listOfNotNull(t4, t6, tg)
        val ip4 = all.firstOrNull { HostRules.isIpv4(it.ip) }?.ip ?: details?.ip?.takeIf { HostRules.isIpv4(it) }
        val ip6 = all.firstOrNull { HostRules.isIpv6(it.ip) }?.ip ?: details?.ip?.takeIf { HostRules.isIpv6(it) }
        val error = if (ip4 == null && ip6 == null) ((infoResult as? HttpOutcome.Failed)?.message ?: NetHttp.OFFLINE) else null
        PublicIp(ip4, ip6, tg ?: t4 ?: t6, details, error)
    }

    /**
     * TCP connect test of [ports] on one address, at most [PORT_PARALLEL] at a time. Results arrive as they
     * complete. The caller has already applied the limits of [PortSpec]; they are applied again here.
     */
    fun ports(address: InetAddress, ports: List<Int>): Flow<PortResult> = channelFlow {
        val gate = Semaphore(PORT_PARALLEL)
        ports.filter { it in 1..65535 }.distinct().take(PortSpec.MAX_PORTS).forEach { port ->
            launch { gate.withPermit { send(check(address, port)) } }
        }
    }.flowOn(Dispatchers.IO)

    private fun check(address: InetAddress, port: Int): PortResult {
        val began = System.nanoTime()
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(address, port), PORT_TIMEOUT_MS)
            val ms = (System.nanoTime() - began) / 1e6
            // Some services greet first (SSH, SMTP, FTP). Only what the server volunteers is read, briefly, and nothing is sent.
            var banner = ""
            try {
                socket.soTimeout = 600
                val buffer = ByteArray(256)
                val n = socket.getInputStream().read(buffer)
                if (n > 0) banner = PortSpec.banner(buffer, n)
            } catch (e: IOException) {
                // Most services wait for the client to speak: no greeting is normal.
            }
            PortResult(port, PortState.OPEN, ms, banner)
        } catch (e: SocketTimeoutException) {
            PortResult(port, PortState.FILTERED, null, "")
        } catch (e: ConnectException) {
            val refused = (e.message ?: "").contains("refused", ignoreCase = true)
            PortResult(port, if (refused) PortState.CLOSED else PortState.ERROR, if (refused) (System.nanoTime() - began) / 1e6 else null, "")
        } catch (e: IOException) {
            PortResult(port, PortState.ERROR, null, "")
        } catch (e: RuntimeException) {
            PortResult(port, PortState.ERROR, null, "")
        } finally {
            runCatching { socket.close() }
        }
    }
}
