package com.adone.app.core.backup

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * "Tool data": what individual tools keep OUTSIDE the database (small JSON stores in their own folder under
 * the app's files directory, and a few SharedPreferences files). This is the single list of what travels
 * with a backup.
 *
 * ADDING A TOOL STORE: add its folder to [DIRS] (or its preference file to [PREFS]). Nothing else is needed:
 * backup, automatic backup, verification and restore all read this list. Caches must NOT be listed
 * (`news_cache`, `weather_cache` are deliberately absent).
 *
 * Restore rule (stated in the Settings text): REPLACE PER FOLDER. Every folder and preference file that the
 * backup lists in its manifest is replaced as a whole by the backup's copy; folders the backup does not list
 * (it was made by an older version, or without tool data) are left exactly as they are. Entries for folders
 * this version does not know are skipped.
 *
 * Tools may hold their lists in memory. Core cannot reach into features, so after a restore [revision] is
 * bumped (a feature may observe it and reload) and the user is told to restart the app.
 *
 * Pure JVM (java.io + org.json), unit tested.
 */
object ToolData {
    /**
     * One private folder under `filesDir`.
     * @param maxFileBytes files larger than this are left out of the backup, and refused on restore
     * @param maxBytes cap for the whole folder
     * @param skip top-level names that never travel (regenerable content such as screenshots); a restore keeps the local ones
     * @param keystoreFiles relative paths whose content is encrypted with this phone's Keystore key for settings.
     *   Another phone cannot read that, so they are decrypted on the way into the (passphrase-encrypted) backup
     *   and encrypted again with the local key on restore.
     */
    class Dir(
        val name: String,
        val maxFileBytes: Long = 8L * 1024 * 1024,
        val maxBytes: Long = 32L * 1024 * 1024,
        val skip: Set<String> = emptySet(),
        val keystoreFiles: Set<String> = emptySet(),
    )

    /** One SharedPreferences file (name without ".xml"). */
    class Prefs(val name: String, val maxBytes: Long = 1024L * 1024)

    val DIRS: List<Dir> = listOf(
        Dir("webadmin", skip = setOf("shots")),
        Dir("ittools", keystoreFiles = setOf("vault.enc")),
        Dir("nettools"),
        Dir("bills"),
        Dir("lend"),
        Dir("expiry"),
        Dir("snippets"),
        Dir("worklog"),
        Dir("clients"),
        Dir("runbooks"),
        Dir("reading_packs"),
        Dir("faith"),
    )

    val PREFS: List<Prefs> = listOf(
        Prefs("vault_autofill_links"),
        Prefs("news_prefs"),
        Prefs("smscapture_prefs"),
        Prefs("reading_prefs"),
    )

    /** Cap for all tool data in one backup. */
    const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
    const val MAX_FILES_PER_DIR = 2000
    /** Deepest path inside a tool folder, counted in names ("shots/a.png" is 2). */
    const val MAX_DEPTH = 3
    private const val MAX_PATH_CHARS = 300
    private const val MAX_MANIFEST_BYTES = 64 * 1024

    const val AREA_MANIFEST = "manifest"
    const val DIR_PREFIX = "dir:"
    const val PREFS_PREFIX = "prefs:"

    /** Bumped after a restore replaced tool data. Features that cache a store in memory may observe this and reload. */
    val revision = MutableStateFlow(0)

    /** Paths inside an archive are untrusted: relative, "/"-separated, every part a plain name, limited depth. */
    fun isSafePath(path: String): Boolean {
        if (path.isEmpty() || path.length > MAX_PATH_CHARS) return false
        val parts = path.split('/')
        return parts.size <= MAX_DEPTH && parts.all { BackupArchive.isSafeName(it) }
    }

    private fun isLink(f: File): Boolean = try { Files.isSymbolicLink(f.toPath()) } catch (e: Exception) { true }

    // ───────────── backup side ─────────────

    class Item(val dir: Dir, val path: String, val file: File, val size: Long) {
        val area: String get() = DIR_PREFIX + dir.name
        val keystore: Boolean get() = path in dir.keystoreFiles
    }

    /** [skipped] counts files left out because of a cap, an unusable name or because they are links. */
    class Collected(val items: List<Item>, val skipped: Int, val bytes: Long)

    /** Lists what a backup would take from the tool folders, in a stable order, never following links. */
    fun collect(filesDir: File, dirs: List<Dir> = DIRS, maxTotal: Long = MAX_TOTAL_BYTES): Collected {
        val items = ArrayList<Item>()
        var skipped = 0
        var total = 0L
        for (dir in dirs) {
            val root = File(filesDir, dir.name)
            if (isLink(root) || !root.isDirectory) continue
            var dirBytes = 0L
            var dirFiles = 0
            fun walk(folder: File, prefix: String, depth: Int) {
                val children = folder.listFiles()?.sortedBy { it.name } ?: return
                for (f in children) {
                    val name = f.name
                    if (depth == 1 && name in dir.skip) continue
                    // Half-written temporary files of the stores' write-then-rename saves.
                    if (name.endsWith(".tmp")) continue
                    if (isLink(f) || !BackupArchive.isSafeName(name)) { skipped++; continue }
                    val path = prefix + name
                    if (f.isDirectory) {
                        if (depth < MAX_DEPTH) walk(f, "$path/", depth + 1) else skipped++
                    } else if (f.isFile) {
                        val size = f.length()
                        if (size > dir.maxFileBytes || dirBytes + size > dir.maxBytes || total + size > maxTotal || dirFiles >= MAX_FILES_PER_DIR) {
                            skipped++
                        } else {
                            items += Item(dir, path, f, size); dirBytes += size; total += size; dirFiles++
                        }
                    }
                }
            }
            walk(root, "", 1)
        }
        return Collected(items, skipped, total)
    }

    /** The section's first entry: which folders and preference files this backup covers (including empty ones). */
    fun manifest(dirs: Collection<String>, prefs: Collection<String>): ByteArray =
        JSONObject().put("v", 1).put("dirs", JSONArray(dirs.toList())).put("prefs", JSONArray(prefs.toList()))
            .toString().toByteArray(Charsets.UTF_8)

    // ───────────── restore side ─────────────

    class Restored(val items: Int, val skipped: Int)

    /**
     * Receives the tool-data entries of an archive while it is being read. Everything goes into [root]
     * (a private staging folder) or stays in memory; nothing live is touched until [commit], which the caller
     * runs only after the whole archive authenticated.
     */
    class Stager(
        private val root: File,
        dirs: List<Dir> = DIRS,
        prefs: List<Prefs> = PREFS,
        private val maxTotal: Long = MAX_TOTAL_BYTES,
    ) {
        private val knownDirs = dirs.associateBy { it.name }
        private val knownPrefs = prefs.associateBy { it.name }
        private var manifestDirs: Set<String>? = null
        private var manifestPrefs: Set<String>? = null
        private val seen = HashSet<String>()
        private val stagedDirs = LinkedHashSet<String>()
        private val stagedPrefs = LinkedHashMap<String, Map<String, Any>>()
        private val dirBytes = HashMap<String, Long>()
        private val dirFiles = HashMap<String, Int>()
        private var total = 0L

        /** Entries written to staging. */
        var staged = 0
            private set

        /** Entries not taken: unknown folder, too large, or a kind of entry this version does not know. */
        var skipped = 0
            private set

        /** True once the archive showed any tool data at all. */
        val present: Boolean get() = manifestDirs != null || staged > 0 || skipped > 0

        private fun damaged(what: String): Nothing = throw SnapshotFormatException("Backup file is damaged ($what)")

        private fun readExact(stream: InputStream, size: Long): ByteArray {
            val out = ByteArray(size.toInt())
            var off = 0
            while (off < out.size) {
                val n = stream.read(out, off, out.size - off)
                if (n < 0) throw IOException("Backup file is incomplete")
                off += n
            }
            return out
        }

        /**
         * Takes one tool-data entry. Does not have to consume [stream] (the archive reader steps over the rest).
         * @throws SnapshotFormatException the entry can only come from a damaged or hostile file: reject the whole backup
         * @throws IOException the archive ended early
         */
        fun accept(area: String, name: String, size: Long, stream: InputStream) {
            when {
                area == AREA_MANIFEST -> {
                    if (manifestDirs != null) damaged("two tool data lists")
                    if (name.isNotEmpty() || size > MAX_MANIFEST_BYTES) damaged("bad tool data list")
                    try {
                        val o = JSONObject(String(readExact(stream, size), Charsets.UTF_8))
                        fun names(key: String): Set<String> {
                            val a = o.optJSONArray(key) ?: return emptySet()
                            return (0 until a.length()).mapNotNull { a.opt(it) as? String }.toSet()
                        }
                        manifestDirs = names("dirs"); manifestPrefs = names("prefs")
                    } catch (e: JSONException) {
                        damaged("bad tool data list")
                    }
                }
                area.startsWith(DIR_PREFIX) -> {
                    val dir = knownDirs[area.removePrefix(DIR_PREFIX)]
                    if (dir == null) { skipped++; return }
                    // A known folder with a path that tries to leave it is never an honest backup.
                    if (!isSafePath(name)) damaged("bad tool data name")
                    if (!seen.add(area + "\u0000" + name)) damaged("duplicate tool data")
                    if (name.substringBefore('/') in dir.skip) { skipped++; return }
                    val usedBytes = dirBytes[dir.name] ?: 0L
                    val usedFiles = dirFiles[dir.name] ?: 0
                    if (size > dir.maxFileBytes || usedBytes + size > dir.maxBytes || total + size > maxTotal || usedFiles >= MAX_FILES_PER_DIR) {
                        skipped++; return
                    }
                    val base = File(File(root, "dirs"), dir.name)
                    var target = base
                    for (part in name.split('/')) target = File(target, part)
                    val parent = target.parentFile ?: damaged("bad tool data name")
                    parent.mkdirs()
                    val basePath = base.canonicalPath
                    if (!target.canonicalPath.startsWith(basePath + File.separator)) damaged("bad tool data name")
                    // A file where a folder is needed (or the reverse) means two entries contradict each other.
                    if (!parent.isDirectory || target.exists()) damaged("duplicate tool data")
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); copied += n
                        }
                        if (copied != size) throw IOException("Backup file is incomplete")
                    }
                    dirBytes[dir.name] = usedBytes + size; dirFiles[dir.name] = usedFiles + 1; total += size
                    stagedDirs += dir.name
                    staged++
                }
                area.startsWith(PREFS_PREFIX) -> {
                    val prefs = knownPrefs[area.removePrefix(PREFS_PREFIX)]
                    if (prefs == null) { skipped++; return }
                    if (name.isNotEmpty()) damaged("bad tool data name")
                    if (!seen.add(area)) damaged("duplicate tool data")
                    if (size > prefs.maxBytes) { skipped++; return }
                    // Decoded now, so malformed content rejects the backup before anything is changed.
                    stagedPrefs[prefs.name] = ToolPrefsCodec.decode(readExact(stream, size))
                    staged++
                }
                else -> skipped++
            }
        }

        private fun swap(staged: File, live: File, old: File, keep: Set<String>): Boolean {
            old.deleteRecursively()
            old.parentFile?.mkdirs()
            staged.mkdirs()
            // A link in place of the folder is removed (the link only), never written through.
            if (isLink(live)) live.delete()
            val hadLive = live.exists()
            if (hadLive && !live.renameTo(old)) return false
            if (!staged.renameTo(live)) {
                if (hadLive) old.renameTo(live)
                return false
            }
            // Regenerable local content that never travels (screenshots) stays with the folder.
            if (hadLive) for (name in keep) {
                val kept = File(old, name)
                if (kept.exists() && !isLink(kept)) kept.renameTo(File(live, name))
            }
            old.deleteRecursively()
            return true
        }

        /**
         * Puts the staged tool data in place. Call only after the archive was read to its authenticated end.
         * Never throws for an ordinary failure: a folder that cannot be swapped is left as it was and counted.
         *
         * @param seal encrypts the plaintext of a [Dir.keystoreFiles] file with this phone's key; null result
         *   (or no function) drops that file
         * @param applyPrefs replaces one preference file with the decoded values; false when that failed
         */
        fun commit(filesDir: File, seal: ((ByteArray) -> ByteArray?)?, applyPrefs: (String, Map<String, Any>) -> Boolean): Restored {
            var done = 0
            var lost = 0
            // Without a manifest (should not happen) only folders that actually have staged content are replaced.
            val dirsToReplace = manifestDirs ?: stagedDirs
            for (dir in knownDirs.values) {
                if (dir.name !in dirsToReplace) continue
                val stagedDir = File(File(root, "dirs"), dir.name)
                var count = dirFiles[dir.name] ?: 0
                try {
                    stagedDir.mkdirs()
                    for (path in dir.keystoreFiles) {
                        val f = File(stagedDir, path)
                        if (!f.isFile) continue
                        val sealed = seal?.invoke(f.readBytes())
                        if (sealed == null) { f.delete(); count--; lost++ } else f.writeBytes(sealed)
                    }
                    if (swap(stagedDir, File(filesDir, dir.name), File(File(root, "old"), dir.name), dir.skip)) done += count else lost += count
                } catch (e: IOException) {
                    lost += count
                } catch (e: SecurityException) {
                    lost += count
                }
            }
            val prefsToReplace = manifestPrefs ?: stagedPrefs.keys
            for ((name, values) in stagedPrefs) {
                if (name !in prefsToReplace) continue
                val ok = try { applyPrefs(name, values) } catch (e: Exception) { false }
                if (ok) done++ else lost++
            }
            return Restored(done, skipped + lost)
        }
    }
}

/**
 * A SharedPreferences file as JSON, with the type of every value kept (a restored Int must come back as an
 * Int, or the owner's getInt would throw). Unknown types are dropped. Pure JVM, unit tested.
 */
object ToolPrefsCodec {
    private const val MAX_KEYS = 20_000

    fun encode(all: Map<String, *>): ByteArray {
        val values = JSONObject()
        for ((key, v) in all) {
            val o = JSONObject()
            when (v) {
                is String -> o.put("t", "s").put("v", v)
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                // As text: a float written as a JSON number does not always read back as the same float.
                is Float -> o.put("t", "f").put("v", v.toString())
                is Set<*> -> o.put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> continue
            }
            values.put(key, o)
        }
        return JSONObject().put("v", 1).put("values", values).toString().toByteArray(Charsets.UTF_8)
    }

    /** @throws SnapshotFormatException when the content is not what [encode] writes */
    fun decode(bytes: ByteArray): Map<String, Any> {
        try {
            val values = JSONObject(String(bytes, Charsets.UTF_8)).optJSONObject("values")
                ?: throw SnapshotFormatException("Backup file is damaged (bad tool preferences)")
            val out = LinkedHashMap<String, Any>()
            val keys = values.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (out.size >= MAX_KEYS) break
                val o = values.optJSONObject(key) ?: continue
                when (o.optString("t")) {
                    "s" -> out[key] = o.getString("v")
                    "b" -> out[key] = o.getBoolean("v")
                    "i" -> out[key] = o.getInt("v")
                    "l" -> out[key] = o.getLong("v")
                    "f" -> out[key] = o.getString("v").toFloat()
                    "ss" -> {
                        val a = o.getJSONArray("v")
                        out[key] = (0 until a.length()).mapNotNull { a.opt(it) as? String }.toSet()
                    }
                }
            }
            return out
        } catch (e: JSONException) {
            throw SnapshotFormatException("Backup file is damaged (bad tool preferences)")
        } catch (e: NumberFormatException) {
            throw SnapshotFormatException("Backup file is damaged (bad tool preferences)")
        }
    }
}
