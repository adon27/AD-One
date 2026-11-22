package com.adone.app.feature.ittools.data

import com.adone.app.feature.ittools.domain.WakeOnLan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection

sealed class NetReply {
    /** The server answered. [code] is the HTTP status; [body] is at most 256 KB of text. */
    class Http(val code: Int, val body: String, val millis: Long) : NetReply()
    class Failed(val message: String, val millis: Long) : NetReply()
}

class PortCheck(val open: Boolean, val message: String, val millis: Long)

/**
 * The only network code of the IT Toolbox. Every function here runs because the user pressed a button for it;
 * nothing is fetched in the background or when a screen opens.
 */
object ItNet {
    /** HTTPS requests go to these hosts and no others, whatever URL is passed in. */
    val HOSTS = setOf("ipinfo.io", "api.macvendors.com", "cloudflare-dns.com", "dns.google")

    private const val MAX_BYTES = 256 * 1024
    private const val AGENT = "AD-ONE-IT-Toolbox/1 (Android)"

    private fun ms(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000

    suspend fun get(url: String, accept: String? = null): NetReply = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        val parsed = try { URL(url) } catch (e: Exception) { return@withContext NetReply.Failed("Not a valid address", 0) }
        if (parsed.protocol != "https" || parsed.host !in HOSTS) return@withContext NetReply.Failed("Not an allowed address", 0)
        var connection: HttpsURLConnection? = null
        try {
            connection = (parsed.openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                // A redirect could point anywhere; the answer must come from the host that was asked.
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 10_000
                useCaches = false
                setRequestProperty("User-Agent", AGENT)
                if (accept != null) setRequestProperty("Accept", accept)
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (out.size() < MAX_BYTES) {
                    val n = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - out.size()))
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            } ?: ""
            NetReply.Http(code, body, ms(start))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            NetReply.Failed("No answer in time", ms(start))
        } catch (e: UnknownHostException) {
            NetReply.Failed("No connection, or the service's name could not be found", ms(start))
        } catch (e: javax.net.ssl.SSLException) {
            NetReply.Failed("The secure connection failed (a network filter may be intercepting it)", ms(start))
        } catch (e: IOException) {
            NetReply.Failed("No internet connection", ms(start))
        } catch (e: SecurityException) {
            NetReply.Failed("Network access is not allowed", ms(start))
        } catch (e: Throwable) {
            // A malformed header or no memory for the body: a failed request, never a failed app.
            NetReply.Failed("The request failed", ms(start))
        } finally {
            try { connection?.disconnect() } catch (e: Throwable) { /* nothing left to release */ }
        }
    }

    /** What the phone's own resolver (Wi-Fi / mobile network / private DNS setting) returns: addresses only. */
    suspend fun resolveSystem(host: String): Pair<List<String>?, Long> = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        try {
            val list = InetAddress.getAllByName(host).mapNotNull { it.hostAddress?.substringBefore('%') }
            list to ms(start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            emptyList<String>() to ms(start)
        } catch (e: Throwable) {
            null to ms(start)
        }
    }

    /** The phone resolver's name for an address (PTR); null when it has none. */
    suspend fun reverseSystem(ip: String): Pair<List<String>?, Long> = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        try {
            val address = InetAddress.getByName(ip)
            val name = address.canonicalHostName
            (if (name == address.hostAddress) emptyList() else listOf(name)) to ms(start)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null to ms(start)
        }
    }

    /** One TCP connection attempt; nothing is sent once it is established. */
    suspend fun tcpCheck(host: String, port: Int, timeoutMs: Int = 4_000): PortCheck = withContext(Dispatchers.IO) {
        val start = System.nanoTime()
        try {
            val address = InetSocketAddress(host.trim().removePrefix("[").removeSuffix("]"), port)
            if (address.isUnresolved) return@withContext PortCheck(false, "The name \"$host\" could not be found", ms(start))
            Socket().use { it.connect(address, timeoutMs) }
            PortCheck(true, "Open: port $port accepted the connection", ms(start))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            PortCheck(false, "No answer within ${timeoutMs / 1000} s: the host is down or a firewall drops the port", ms(start))
        } catch (e: ConnectException) {
            PortCheck(false, "Closed: the host answered and refused port $port", ms(start))
        } catch (e: NoRouteToHostException) {
            PortCheck(false, "No route to the host from this network", ms(start))
        } catch (e: Throwable) {
            PortCheck(false, "Could not connect from this network", ms(start))
        }
    }

    /** Sends the magic packet three times (UDP is not delivered reliably). Returns null on success, else what went wrong. */
    suspend fun wake(mac: ByteArray, broadcast: String, port: Int): String? = withContext(Dispatchers.IO) {
        try {
            val packet = WakeOnLan.magicPacket(mac)
            val target = InetAddress.getByName(broadcast)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                repeat(3) { socket.send(DatagramPacket(packet, packet.size, target, port)) }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            "The packet could not be sent. Wake-on-LAN needs Wi-Fi on the same network as the computer."
        }
    }
}
