package com.adone.app.feature.webadmin.domain

import java.io.IOException
import java.io.InputStream

/** Response headers in the order received. Names are compared without regard to case; repeats are kept. */
class HeaderSet(val all: List<Pair<String, String>>) {
    fun values(name: String): List<String> = all.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
    fun first(name: String): String? = all.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    /** Repeated headers joined the way HTTP defines it. Not for Set-Cookie. */
    fun joined(name: String): String? = values(name).takeIf { it.isNotEmpty() }?.joinToString(", ")
    fun has(name: String): Boolean = all.any { it.first.equals(name, ignoreCase = true) }
    val names: Set<String> get() = all.map { it.first.lowercase() }.toSet()

    companion object { val EMPTY = HeaderSet(emptyList()) }
}

class HttpHead(val version: String, val status: Int, val reason: String, val headers: HeaderSet)

/** Parsing of the raw HTTP/1.1 answer. The client reads from a socket itself so that every phase can be timed. */
object HttpParse {
    const val MAX_HEAD_BYTES = 64 * 1024
    const val MAX_HEADERS = 200

    /** Index just past the blank line that ends the head, or -1 when it is not in the first [length] bytes yet. */
    fun headEnd(buffer: ByteArray, length: Int): Int {
        var i = 0
        while (i < length) {
            if (buffer[i] == '\n'.code.toByte()) {
                if (i + 1 < length && buffer[i + 1] == '\n'.code.toByte()) return i + 2
                if (i + 2 < length && buffer[i + 1] == '\r'.code.toByte() && buffer[i + 2] == '\n'.code.toByte()) return i + 3
            }
            i++
        }
        return -1
    }

    /** Parses the status line and headers. Null when the text is not an HTTP answer. Tolerates bare LF and odd spacing. */
    fun parseHead(text: String): HttpHead? {
        val lines = text.split('\n').map { it.trimEnd('\r') }
        val statusLine = lines.firstOrNull()?.trim() ?: return null
        if (!statusLine.startsWith("HTTP/", ignoreCase = true)) return null
        val parts = statusLine.split(' ', limit = 3)
        if (parts.size < 2) return null
        val code = parts[1].trim().take(3).toIntOrNull() ?: return null
        if (code !in 100..599) return null
        val headers = ArrayList<Pair<String, String>>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isEmpty()) break
            if (headers.size >= MAX_HEADERS) break
            if ((line[0] == ' ' || line[0] == '\t') && headers.isNotEmpty()) {
                // Obsolete folded header: the continuation belongs to the previous value.
                val last = headers.removeAt(headers.size - 1)
                headers.add(last.first to (last.second + " " + line.trim()))
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers.add(line.substring(0, colon).trim() to line.substring(colon + 1).trim())
        }
        return HttpHead(parts[0], code, parts.getOrElse(2) { "" }.trim(), HeaderSet(headers))
    }

    fun isRedirect(status: Int): Boolean = status == 301 || status == 302 || status == 303 || status == 307 || status == 308

    fun hasNoBody(method: String, status: Int): Boolean = method == "HEAD" || status in 100..199 || status == 204 || status == 304

    /** Charset named in a Content-Type header, when Java knows it; otherwise UTF-8. */
    fun charsetOf(contentType: String?): java.nio.charset.Charset {
        val name = contentType?.lowercase()?.substringAfter("charset=", "")?.trim()?.trim('"', '\'', ';', ' ')?.substringBefore(';')?.trim()
        if (name.isNullOrEmpty()) return Charsets.UTF_8
        return try { java.nio.charset.Charset.forName(name) } catch (e: Exception) { Charsets.UTF_8 }
    }

    fun isHtml(contentType: String?): Boolean {
        val c = contentType?.lowercase() ?: return false
        return c.contains("text/html") || c.contains("application/xhtml")
    }
}

/**
 * Decodes "Transfer-Encoding: chunked". A hostile server can send malformed sizes or never-ending chunks:
 * sizes are bounded, and the caller caps how much it reads.
 */
class ChunkedInputStream(private val source: InputStream) : InputStream() {
    private var remaining = 0L
    private var done = false
    private var first = true

    private fun readLine(): String {
        val sb = StringBuilder()
        while (true) {
            val b = source.read()
            if (b < 0) { if (sb.isEmpty()) throw IOException("Chunked body ended early"); break }
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 1024) throw IOException("Chunk header too long")
        }
        return sb.toString()
    }

    private fun nextChunk(): Boolean {
        if (done) return false
        if (!first) readLine() // the line break that ends the previous chunk's data
        first = false
        var line = readLine().trim()
        if (line.isEmpty()) line = readLine().trim()
        val hex = line.substringBefore(';').trim()
        val size = hex.toLongOrNull(16) ?: throw IOException("Bad chunk size")
        if (size < 0 || size > Int.MAX_VALUE) throw IOException("Bad chunk size")
        if (size == 0L) {
            done = true
            // Trailer lines, if any, up to the blank line. Bounded so a server cannot keep us here.
            var guard = 0
            try { while (guard++ < 50 && readLine().isNotEmpty()) Unit } catch (e: IOException) { /* a missing final line break is harmless */ }
            return false
        }
        remaining = size
        return true
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining == 0L && !nextChunk()) return -1
        val n = source.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) throw IOException("Chunked body ended early")
        remaining -= n
        return n
    }
}
