package com.adone.app.core.sync

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Remote snapshot plus an opaque version tag used for optimistic concurrency. */
class RemoteSnapshot(val bytes: ByteArray, val tag: String?)

class SyncAuthException : IOException("The server rejected the user name or password")

interface SyncTransport {
    /** Returns null when no snapshot exists remotely yet. */
    fun pull(): RemoteSnapshot?

    /**
     * Uploads [bytes]. [expectedTag] is the tag returned by the preceding [pull] (null = nothing existed).
     * Returns false when the remote changed in between (another device pushed): the caller must re-pull.
     */
    fun push(bytes: ByteArray, expectedTag: String?): Boolean
}

/** WebDAV / plain HTTPS PUT+GET with Basic auth. Uses ETag preconditions so concurrent devices never overwrite each other. */
class WebDavTransport(
    private val fileUrl: String,
    private val user: String,
    private val password: String,
    private val allowCleartext: Boolean,
) : SyncTransport {
    companion object {
        const val FILE_NAME = "adone-sync.v1.bin"
        private const val MAX_BYTES = 200 * 1024 * 1024

        /** Accepts either a folder URL or a full file URL and returns the snapshot file URL. */
        fun resolveFileUrl(url: String): String {
            val u = url.trim()
            return when {
                u.endsWith(".bin") -> u
                u.endsWith("/") -> u + FILE_NAME
                else -> "$u/$FILE_NAME"
            }
        }
    }

    private fun open(method: String): HttpURLConnection {
        val url = URL(fileUrl)
        if (url.protocol != "https" && !(allowCleartext && url.protocol == "http")) {
            throw IOException("Sync requires an https:// address")
        }
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        if (user.isNotEmpty()) {
            val token = Base64.encodeToString("$user:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            conn.setRequestProperty("Authorization", "Basic $token")
        }
        return conn
    }

    override fun pull(): RemoteSnapshot? {
        val conn = open("GET")
        try {
            return when (val code = conn.responseCode) {
                200 -> {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    if (bytes.size > MAX_BYTES) throw IOException("Remote snapshot is too large")
                    RemoteSnapshot(bytes, conn.getHeaderField("ETag"))
                }
                404 -> null
                401, 403 -> throw SyncAuthException()
                else -> throw IOException("Server returned HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }

    override fun push(bytes: ByteArray, expectedTag: String?): Boolean {
        val conn = open("PUT")
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            if (expectedTag != null) conn.setRequestProperty("If-Match", expectedTag)
            else conn.setRequestProperty("If-None-Match", "*")
            conn.outputStream.use { it.write(bytes) }
            return when (val code = conn.responseCode) {
                200, 201, 204 -> true
                412 -> false
                401, 403 -> throw SyncAuthException()
                else -> throw IOException("Server returned HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * A folder picked with the Storage Access Framework (for example a folder that a cloud-drive app syncs).
 * The tag is lastModified+size, which is a best-effort concurrency check only.
 */
class FolderTransport(private val context: Context, private val treeUri: Uri) : SyncTransport {
    private fun dir(): DocumentFile =
        DocumentFile.fromTreeUri(context, treeUri)?.takeIf { it.canRead() && it.canWrite() }
            ?: throw IOException("The sync folder is no longer accessible. Choose it again in Settings.")

    private fun tagOf(f: DocumentFile) = "${f.lastModified()}-${f.length()}"

    override fun pull(): RemoteSnapshot? {
        val f = dir().findFile(WebDavTransport.FILE_NAME) ?: return null
        val bytes = (context.contentResolver.openInputStream(f.uri) ?: throw IOException("Cannot read the sync file"))
            .use { it.readBytes() }
        return RemoteSnapshot(bytes, tagOf(f))
    }

    override fun push(bytes: ByteArray, expectedTag: String?): Boolean {
        val d = dir()
        val existing = d.findFile(WebDavTransport.FILE_NAME)
        if (existing != null && tagOf(existing) != expectedTag) return false
        if (existing == null && expectedTag != null) return false
        val target = existing ?: d.createFile("application/octet-stream", WebDavTransport.FILE_NAME)
            ?: throw IOException("Cannot create the sync file")
        (context.contentResolver.openOutputStream(target.uri, "wt") ?: throw IOException("Cannot write the sync file"))
            .use { it.write(bytes) }
        return true
    }
}
