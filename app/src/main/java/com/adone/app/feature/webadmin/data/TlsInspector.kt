package com.adone.app.feature.webadmin.data

import android.annotation.SuppressLint
import android.net.http.X509TrustManagerExtensions
import com.adone.app.feature.webadmin.domain.CertInfo
import com.adone.app.feature.webadmin.domain.Probe
import com.adone.app.feature.webadmin.domain.TlsFacts
import com.adone.app.feature.webadmin.domain.WebUrls
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.DSAPublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class TlsInspection(val facts: TlsFacts?, val error: String)

/**
 * Looks at a server's certificate and TLS versions. It must work on exactly the servers whose certificates
 * are broken (expired, self-signed, wrong name), so the handshake here uses a trust manager that only
 * RECORDS the chain. That is safe for one reason only: nothing is ever sent or read over these sockets.
 * They are opened, the handshake result is noted, and they are closed. The socket factory built here is
 * private to this object and is never handed to [WebHttp] or anything else that carries data. Whether the
 * chain is actually trusted is then decided separately by the system trust store and reported as a finding.
 */
object TlsInspector {
    val PROBED = listOf("TLSv1.3", "TLSv1.2", "TLSv1.1", "TLSv1")
    private const val TIMEOUT_MS = 10_000

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private class Recorder : X509TrustManager {
        @Volatile var chain: List<X509Certificate> = emptyList()
        @Volatile var authType: String = ""

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificates are not used")
        }

        // Records and lets the handshake finish. See the note on the object: inspection only, no data is exchanged.
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            this.chain = chain?.toList() ?: emptyList()
            this.authType = authType.orEmpty()
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class Handshake(val chain: List<X509Certificate>, val authType: String, val protocol: String, val cipher: String)

    /** Opens a connection, completes (or fails) the handshake offering [only] that protocol when given, and closes it. */
    private fun handshake(conn: WebHttp.Conn, host: String, port: Int, only: String?): Handshake {
        val recorder = Recorder()
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(recorder), null)
        val plain = Socket()
        conn.open(plain)
        try {
            plain.connect(InetSocketAddress(host, port), TIMEOUT_MS)
            plain.soTimeout = TIMEOUT_MS
            val ssl = context.socketFactory.createSocket(plain, host, port, true) as SSLSocket
            conn.socket = ssl
            if (only != null) {
                if (only !in ssl.supportedProtocols) throw NotOffered()
                try { ssl.enabledProtocols = arrayOf(only) } catch (e: IllegalArgumentException) { throw NotOffered() }
                // Some platform versions drop a deprecated protocol silently instead of refusing it.
                val enabled = ssl.enabledProtocols
                if (enabled.size != 1 || enabled[0] != only) throw NotOffered()
            }
            if (!WebUrls.isIp(host)) {
                val params = ssl.sslParameters
                try {
                    params.serverNames = listOf<javax.net.ssl.SNIServerName>(SNIHostName(host))
                    ssl.sslParameters = params
                } catch (e: IllegalArgumentException) { /* a name SNI cannot carry */ }
            }
            ssl.startHandshake()
            val session = ssl.session
            val peer = try { session.peerCertificates.filterIsInstance<X509Certificate>() } catch (e: Exception) { recorder.chain }
            return Handshake(peer.ifEmpty { recorder.chain }, recorder.authType, session.protocol.orEmpty(), session.cipherSuite.orEmpty())
        } finally {
            conn.abort()
        }
    }

    private class NotOffered : Exception()

    fun info(c: X509Certificate): CertInfo {
        val sans = try {
            c.subjectAlternativeNames?.mapNotNull { entry ->
                val type = entry.getOrNull(0) as? Int
                val value = entry.getOrNull(1)
                if ((type == 2 || type == 7) && value is String) value else null // 2 = DNS name, 7 = IP address
            } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val key = c.publicKey
        val bits = try {
            when (key) {
                is RSAPublicKey -> key.modulus.bitLength()
                is ECPublicKey -> key.params.order.bitLength()
                is DSAPublicKey -> key.params?.p?.bitLength() ?: 0
                else -> 0
            }
        } catch (e: Exception) { 0 }
        val sha = MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { String.format("%02X", it.toInt() and 0xff) }
        return CertInfo(
            c.subjectX500Principal.name, c.issuerX500Principal.name, sans.take(200), c.notBefore.time, c.notAfter.time,
            c.sigAlgName.orEmpty(), key.algorithm.orEmpty(), bits, sha, c.serialNumber.toString(16),
        )
    }

    /** Null = this phone could not run the validation at all. */
    private fun systemTrust(chain: List<X509Certificate>, authType: String, host: String): Pair<Boolean?, String> = try {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        val manager = factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
        if (manager == null) null to "" else try {
            X509TrustManagerExtensions(manager).checkServerTrusted(chain.toTypedArray(), authType.ifEmpty { "GENERIC" }, host)
            true to ""
        } catch (e: CertificateException) {
            val text = generateSequence(e as Throwable) { it.cause }.take(6).mapNotNull { it.message }.joinToString(" ")
            false to when {
                text.contains("Trust anchor", true) -> "No trusted root certificate was found for this chain."
                text.contains("expired", true) || text.contains("NotAfter", true) -> "A certificate in the chain has expired."
                text.contains("not yet valid", true) || text.contains("NotBefore", true) -> "A certificate in the chain is not valid yet."
                text.contains("revoked", true) -> "A certificate in the chain is revoked."
                else -> "The chain failed validation against this phone's trust store."
            }
        }
    } catch (e: Exception) {
        null to ""
    }

    /**
     * @param probes when false only the certificate is read (one connection); the background check uses this.
     * @param hstsMaxAge passed through to the grade when the caller has seen the site's HSTS header.
     */
    suspend fun inspect(host: String, port: Int = 443, probes: Boolean = true, hstsMaxAge: Long? = null): TlsInspection = WebHttp.blocking { conn ->
        try {
            val first = handshake(conn, host, port, null)
            if (first.chain.isEmpty()) TlsInspection(null, "The server did not present a certificate.") else {
                val (trusted, problem) = systemTrust(first.chain, first.authType, host)
                val results = LinkedHashMap<String, Probe>()
                if (probes) for (name in PROBED) {
                    // The first handshake already proved the version it negotiated.
                    if (name == first.protocol) { results[name] = Probe.ACCEPTED; continue }
                    if (conn.cancelled) break
                    Thread.sleep(120)
                    results[name] = try {
                        val h = handshake(conn, host, port, name)
                        if (h.protocol == name) Probe.ACCEPTED else Probe.UNTESTED
                    } catch (e: NotOffered) {
                        Probe.UNTESTED
                    } catch (e: SSLException) {
                        // Only this version was offered and the server ended the handshake: it does not accept it.
                        Probe.REJECTED
                    } catch (e: IOException) {
                        // Some servers answer an unwanted version by closing the connection, others time out; that is not proof.
                        if (e is java.net.SocketTimeoutException || e is java.net.ConnectException || e is java.net.UnknownHostException || conn.cancelled) Probe.UNTESTED else Probe.REJECTED
                    }
                }
                TlsInspection(TlsFacts(host, first.chain.take(10).map { info(it) }, trusted, problem, first.protocol, first.cipher, results, hstsMaxAge, System.currentTimeMillis()), "")
            }
        } catch (e: InterruptedException) {
            TlsInspection(null, "Cancelled.")
        } catch (t: Throwable) {
            TlsInspection(null, if (t is SSLException) "The TLS handshake failed: the server and this phone share no protocol version or cipher." else WebHttp.describe(t).second)
        }
    }
}
