package com.adone.app.feature.reading.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** One line of the update list: a pack that can be downloaded. */
data class IndexEntry(
    val name: String,
    val version: Int,
    val title: String,
    /** File name next to the index, for example "faith.json". Never a path and never an address. */
    val file: String,
    /** SHA-256 of the file, 64 lower-case hex digits. */
    val sha256: String,
    val bytes: Int,
    val books: Int,
)

/** The list could not be used. [newerFormat] is true when it was written for a later version of the app. */
class IndexException(val newerFormat: Boolean) : Exception(if (newerFormat) "newer index format" else "unreadable index")

/**
 * The update list (`index.json`) and the decisions made from it. Pure, so every rule is unit tested.
 *
 *     {"version": 1, "packs": [{"name": "faith", "version": 2, "title": "Faith and spirit",
 *                               "file": "faith.json", "sha256": "<64 hex digits>", "bytes": 123456, "books": 40}]}
 *
 * Everything in the list is treated as hostile: an entry that is not exactly right is left out, and the only
 * thing an entry can make the app do is download one file, of a stated size and hash, from the fixed address.
 */
object PackIndex {
    /** The one place updates come from. Nothing in a download can change it. */
    const val BASE_URL = "https://raw.githubusercontent.com/adon27/AD-One-Library/main/"
    const val HOST = "raw.githubusercontent.com"
    const val INDEX_FILE = "index.json"
    const val FORMAT = 1

    const val MAX_INDEX_BYTES = 200 * 1024
    const val MAX_PACK_BYTES = PackRules.MAX_BYTES
    const val MAX_ENTRIES = 200

    /** Packs fetched in one check; the rest wait for the next one. */
    const val MAX_PER_RUN = 12

    private val FILE = Regex("[a-z0-9_]{1,40}\\.json")
    private val SHA = Regex("[0-9a-f]{64}")
    private const val HEX = "0123456789abcdef"

    /** @throws IndexException when the text is not an update list this version understands. */
    fun parse(text: String): List<IndexEntry> {
        if (text.length > MAX_INDEX_BYTES || JsonGuard.tooDeep(text, 6)) throw IndexException(false)
        val root = try { JSONObject(text) } catch (t: Throwable) { throw IndexException(false) }
        val format = root.opt("version") as? Int ?: throw IndexException(false)
        if (format > FORMAT) throw IndexException(true)
        if (format < 1) throw IndexException(false)
        val list = root.opt("packs") as? JSONArray ?: throw IndexException(false)
        val out = LinkedHashMap<String, IndexEntry>()
        for (i in 0 until minOf(list.length(), MAX_ENTRIES)) {
            val o = list.opt(i) as? JSONObject ?: continue
            val entry = entry(o) ?: continue
            // The same pack listed twice: the higher version is the one meant.
            val other = out[entry.name]
            if (other == null || entry.version > other.version) out[entry.name] = entry
        }
        return out.values.toList()
    }

    private fun entry(o: JSONObject): IndexEntry? {
        val name = o.opt("name") as? String ?: return null
        val version = o.opt("version") as? Int ?: return null
        val file = o.opt("file") as? String ?: return null
        val sha = (o.opt("sha256") as? String)?.lowercase() ?: return null
        val bytes = o.opt("bytes") as? Int ?: return null
        if (!PackRules.validName(name) || version < 1 || !FILE.matches(file) || !SHA.matches(sha)) return null
        if (bytes !in 1..MAX_PACK_BYTES) return null
        val title = PackRules.clean((o.opt("title") as? String).orEmpty()).take(PackRules.MAX_PACK_TITLE)
        val books = (o.opt("books") as? Int ?: 0).coerceIn(0, PackRules.MAX_BOOKS)
        return IndexEntry(name, version, title.ifEmpty { name }, file, sha, bytes, books)
    }

    /** True when the listed version should replace what is in use ([current] is 0 for a pack not on the phone). */
    fun isNewer(listed: Int, current: Int): Boolean = listed > current

    /** The entries worth downloading: packs the phone does not have, and packs it has an older version of. */
    fun wanted(entries: List<IndexEntry>, current: Map<String, Int>): List<IndexEntry> =
        entries.filter { isNewer(it.version, current[it.name] ?: 0) }.sortedBy { it.name }

    /** The address of [file] under [BASE_URL]. Null unless it is a plain file name. */
    fun url(file: String): String? = if (FILE.matches(file)) BASE_URL + file else null

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = StringBuilder(64)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    /** The download is what the list promised: the right length and the right SHA-256. */
    fun matches(bytes: ByteArray, entry: IndexEntry): Boolean =
        bytes.size == entry.bytes && sha256Hex(bytes) == entry.sha256

    /** The pack inside the download is the one the list named, not another pack under its name. */
    fun sameAsListed(pack: ReadingPack, entry: IndexEntry): Boolean = pack.name == entry.name && pack.version == entry.version
}

/** What the last check for updates came to. [code] is stored; [text] is what the screen says. */
enum class UpdateResult(val code: String, val text: String) {
    NEVER("", "Not checked yet"),
    NONE_YET("none", "No updates yet"),
    UP_TO_DATE("ok", "Your library is up to date"),
    ADDED("added", "New books were added"),
    PARTLY("partly", "Some packs could not be added. They will be tried again."),
    OFFLINE("offline", "No connection. Nothing was changed."),
    TIMEOUT("timeout", "The connection was too slow. Nothing was changed."),
    SERVICE("service", "The library service did not answer properly. Nothing was changed."),
    UNREADABLE("unreadable", "The update list could not be read. Nothing was changed."),
    NEEDS_APP_UPDATE("newer", "The update list is for a newer AD ONE. Update the app to get new books."),
    FULL("full", "There is no room for more packs. Remove one first.");

    companion object {
        fun of(code: String?): UpdateResult = entries.firstOrNull { it.code == code } ?: NEVER
    }
}

/** Whether the reader wants automatic updates. Not asked yet is its own state: the home screen then asks, once. */
enum class UpdateChoice(val code: String) {
    UNDECIDED(""), ON("on"), OFF("off");

    companion object {
        fun of(code: String?): UpdateChoice = entries.firstOrNull { it.code == code } ?: UNDECIDED
    }
}
