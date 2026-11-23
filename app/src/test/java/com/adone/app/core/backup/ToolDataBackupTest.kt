package com.adone.app.core.backup

import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.WrongPassphraseException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

/** Tool data in the ADONE3 archive: the registry, the section in the archive, staging and the swap. Pure JVM. */
class ToolDataBackupTest {
    private val pass = "tool data passphrase".toCharArray()
    private val iterations = 100_000 // lowest accepted value, keeps the tests fast
    private lateinit var tmp: File
    private lateinit var source: File   // the "filesDir" that is backed up
    private lateinit var live: File     // the "filesDir" that is restored into

    private val dirs = listOf(
        ToolData.Dir("webadmin", skip = setOf("shots")),
        ToolData.Dir("ittools", keystoreFiles = setOf("vault.enc")),
        ToolData.Dir("nettools"),
    )
    private val prefs = listOf(ToolData.Prefs("news_prefs"), ToolData.Prefs("reading_prefs"))

    @Before fun setUp() {
        tmp = Files.createTempDirectory("adone-tooldata").toFile()
        source = File(tmp, "source").apply { mkdirs() }
        live = File(tmp, "live").apply { mkdirs() }
    }
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun put(root: File, path: String, text: String): File =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun gzip(text: String): ByteArray =
        ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(text.toByteArray()) } }.toByteArray()

    /** Writes an archive the way BackupManager does: snapshot, then the tool-data section. */
    private fun backup(prefValues: Map<String, Map<String, *>> = emptyMap(), toolData: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        BackupArchive.Writer(out, pass, iterations).use { w ->
            w.snapshot(gzip("{\"tables\":{}}"))
            if (toolData) {
                w.entry(BackupArchive.KIND_TOOL, ToolData.AREA_MANIFEST, "", ToolData.manifest(dirs.map { it.name }, prefValues.keys))
                for (item in ToolData.collect(source, dirs).items) w.entry(BackupArchive.KIND_TOOL, item.area, item.path, item.file.readBytes())
                for ((name, values) in prefValues) w.entry(BackupArchive.KIND_TOOL, ToolData.PREFS_PREFIX + name, "", ToolPrefsCodec.encode(values))
            }
        }
        return out.toByteArray()
    }

    /** Hand-made archive: snapshot plus the given raw tool entries (area, name, bytes). */
    private fun raw(vararg entries: Triple<String, String, ByteArray>, kind: Int = BackupArchive.KIND_TOOL): ByteArray {
        val out = ByteArrayOutputStream()
        BackupArchive.Writer(out, pass, iterations).use { w ->
            w.snapshot(gzip("{}"))
            entries.forEach { (area, name, bytes) -> w.entry(kind, area, name, bytes) }
        }
        return out.toByteArray()
    }

    private val appliedPrefs = LinkedHashMap<String, Map<String, Any>>()
    private val staging get() = File(tmp, "restore_staging")

    /** The restore path of BackupManager for tool data: stage while reading, commit only after the authenticated end. */
    private fun restore(
        archive: ByteArray, useDirs: List<ToolData.Dir> = dirs, maxTotal: Long = ToolData.MAX_TOTAL_BYTES,
        seal: ((ByteArray) -> ByteArray?)? = null,
    ): ToolData.Restored? {
        staging.deleteRecursively()
        try {
            val stager = ToolData.Stager(File(staging, "tooldata"), useDirs, prefs, maxTotal)
            BackupArchive.Reader(ByteArrayInputStream(archive), pass).use { r ->
                while (true) {
                    val e = r.next() ?: break
                    if (e.kind == BackupArchive.KIND_TOOL) stager.accept(e.area, e.name, e.size, e.stream)
                }
            }
            return if (stager.present) stager.commit(live, seal) { name, values -> appliedPrefs[name] = values; true } else null
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun tree(root: File): List<String> =
        root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path.replace('\\', '/') }.sorted().toList()

    // ───────────── round trip ─────────────

    @Test fun toolDataSurvivesABackupAndRestoreAndReplacesPerFolder() {
        put(source, "webadmin/sites.json", "[{\"id\":\"a\"}]")
        put(source, "webadmin/site_a.json", "{\"checks\":[]}")
        put(source, "webadmin/shots/a_360.png", "screenshot: never backed up")
        put(source, "webadmin/sites.json.tmp", "half written")
        put(source, "nettools/favourites.json", "[\"example.org\"]")
        put(source, "news_cache/feed.xml", "a cache, not in the registry")

        put(live, "webadmin/sites.json", "[\"local, will be replaced\"]")
        put(live, "webadmin/site_gone.json", "not in the backup: replaced away")
        put(live, "webadmin/shots/local.png", "local screenshot stays")
        put(live, "ittools/regex_snippets.json", "the backup's ittools folder was empty: replaced away")
        put(live, "documents/scan.pdf", "not tool data: untouched")

        val archive = backup(mapOf("news_prefs" to mapOf("region" to "IN", "count" to 3)))
        assertFalse("names and content are encrypted", String(archive, Charsets.ISO_8859_1).contains("favourites"))
        BackupArchive.verify(ByteArrayInputStream(archive), pass)

        val done = restore(archive)!!
        assertEquals(4, done.items) // 2 webadmin files + 1 nettools file + 1 preference file
        assertEquals(0, done.skipped)
        assertEquals(listOf("shots/local.png", "site_a.json", "sites.json"), tree(File(live, "webadmin")))
        assertEquals("[{\"id\":\"a\"}]", File(live, "webadmin/sites.json").readText())
        assertEquals("[\"example.org\"]", File(live, "nettools/favourites.json").readText())
        assertEquals(emptyList<String>(), tree(File(live, "ittools")))
        assertEquals("not tool data: untouched", File(live, "documents/scan.pdf").readText())
        assertFalse(File(live, "news_cache").exists())
        assertEquals(mapOf("region" to "IN", "count" to 3), appliedPrefs["news_prefs"])
        assertNull("a preference file the backup does not list is left alone", appliedPrefs["reading_prefs"])
        assertFalse("staging is cleaned up", staging.exists())
    }

    @Test fun nestedFoldersTravelUpToTheDepthLimit() {
        put(source, "nettools/a/b/deep.json", "3 names deep: allowed")
        put(source, "nettools/a/b/c/too_deep.json", "4 names deep: left out")
        val collected = ToolData.collect(source, dirs)
        assertEquals(listOf("a/b/deep.json"), collected.items.map { it.path })
        assertEquals(1, collected.skipped)
        restore(backup())
        assertEquals(listOf("a/b/deep.json"), tree(File(live, "nettools")))
    }

    @Test fun anArchiveWithoutTheSectionRestoresAndLeavesToolDataAlone() {
        put(live, "webadmin/sites.json", "local")
        val old = backup(toolData = false) // exactly what versions before tool data wrote
        assertEquals(1, BackupArchive.verify(ByteArrayInputStream(old), pass).entries)
        assertNull(restore(old))
        assertEquals("local", File(live, "webadmin/sites.json").readText())
        assertTrue(appliedPrefs.isEmpty())
    }

    @Test fun entriesFromANewerVersionAreSteppedOver() {
        put(source, "nettools/favourites.json", "[]")
        val out = ByteArrayOutputStream()
        BackupArchive.Writer(out, pass, iterations).use { w ->
            w.snapshot(gzip("{}"))
            w.entry(9, "something new", "x", ByteArray(100_000) { 1 }) // a kind this version has never heard of
            w.entry(BackupArchive.KIND_TOOL, ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("nettools", "future_tool"), listOf("future_prefs")))
            w.entry(BackupArchive.KIND_TOOL, ToolData.DIR_PREFIX + "future_tool", "data.json", "{}".toByteArray())
            w.entry(BackupArchive.KIND_TOOL, ToolData.PREFS_PREFIX + "future_prefs", "", "{}".toByteArray())
            w.entry(BackupArchive.KIND_TOOL, "future-area", "x", "?".toByteArray())
            w.entry(BackupArchive.KIND_TOOL, ToolData.DIR_PREFIX + "nettools", "favourites.json", "[]".toByteArray())
        }
        val kinds = ArrayList<Int>()
        BackupArchive.Reader(ByteArrayInputStream(out.toByteArray()), pass).use { r -> while (true) kinds += (r.next() ?: break).kind }
        assertEquals(listOf(1, 9, 3, 3, 3, 3, 3), kinds)

        val done = restore(out.toByteArray())!!
        assertEquals(1, done.items)
        assertEquals(3, done.skipped)
        assertFalse("an unknown folder is never created", File(live, "future_tool").exists())
        assertEquals("[]", File(live, "nettools/favourites.json").readText())
    }

    // ───────────── damaged and hostile archives ─────────────

    @Test fun aTruncatedOrTamperedArchiveChangesNothing() {
        put(source, "webadmin/sites.json", "x".repeat(200_000))
        put(live, "webadmin/sites.json", "local")
        val archive = backup(mapOf("news_prefs" to mapOf("a" to true)))
        val bad = ArrayList<ByteArray>()
        for (cut in listOf(archive.size - 1, archive.size - 20, archive.size / 2, BackupArchive.HEADER_LEN + 3)) bad += archive.copyOf(cut)
        for (at in listOf(8, BackupArchive.HEADER_LEN + 50, archive.size / 2, archive.size - 4)) bad += archive.copyOf().also { it[at] = (it[at].toInt() xor 0x10).toByte() }
        for (b in bad) {
            val ex = runCatching { restore(b) }.exceptionOrNull()
            assertTrue("must fail, got $ex", ex is IOException || ex is WrongPassphraseException || ex is NotAnAdOneFileException)
            val v = runCatching { BackupArchive.verify(ByteArrayInputStream(b), pass) }.exceptionOrNull()
            assertTrue("verify must fail, got $v", v is IOException || v is WrongPassphraseException || v is NotAnAdOneFileException)
            assertEquals("local", File(live, "webadmin/sites.json").readText())
            assertTrue(appliedPrefs.isEmpty())
            assertFalse(staging.exists())
        }
        assertThrows(WrongPassphraseException::class.java) { BackupArchive.verify(ByteArrayInputStream(archive), "some other passphrase".toCharArray()) }
    }

    @Test fun anAbandonedArchiveNeverVerifies() {
        val out = ByteArrayOutputStream()
        val w = BackupArchive.Writer(out, pass, iterations)
        w.snapshot(gzip("{}"))
        w.entry(BackupArchive.KIND_TOOL, ToolData.DIR_PREFIX + "nettools", "a.json", ByteArray(150_000))
        w.abort()
        w.close() // closing after an abort must not turn it into a complete archive
        val ex = runCatching { BackupArchive.verify(ByteArrayInputStream(out.toByteArray()), pass) }.exceptionOrNull()
        assertTrue("got $ex", ex is IOException)
    }

    @Test fun verifyWantsExactlyOneIntactSnapshot() {
        val out = ByteArrayOutputStream()
        BackupArchive.Writer(out, pass, iterations).use { w -> w.entry(BackupArchive.KIND_TOOL, ToolData.AREA_MANIFEST, "", ToolData.manifest(emptyList(), emptyList())) }
        assertThrows(IOException::class.java) { BackupArchive.verify(ByteArrayInputStream(out.toByteArray()), pass) }

        val notGzip = ByteArrayOutputStream()
        BackupArchive.Writer(notGzip, pass, iterations).use { w -> w.snapshot("plain text, not gzip".toByteArray()) }
        assertThrows(IOException::class.java) { BackupArchive.verify(ByteArrayInputStream(notGzip.toByteArray()), pass) }

        val good = raw(Triple(ToolData.DIR_PREFIX + "nettools", "a.json", ByteArray(70_000)))
        val v = BackupArchive.verify(ByteArrayInputStream(good), pass)
        assertEquals(2, v.entries)
    }

    @Test fun pathsThatLeaveTheFolderRejectTheWholeBackup() {
        put(live, "nettools/favourites.json", "local")
        val names = listOf(
            "../evil.json", "..", ".", "/etc/passwd", "a/../../evil.json", "a//b.json", "a/", "C:evil.json", "a\\..\\evil.json",
            "x\u0000y", "a/b/c/d.json", "", "n".repeat(301),
        )
        for (name in names) {
            val archive = raw(
                Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("nettools"), emptyList())),
                Triple(ToolData.DIR_PREFIX + "nettools", name, "owned".toByteArray()),
            )
            assertThrows("name '$name'", SnapshotFormatException::class.java) { restore(archive) }
            assertEquals("local", File(live, "nettools/favourites.json").readText())
            assertEquals("nothing written anywhere else", listOf("live/nettools/favourites.json"), tree(tmp))
        }
        assertTrue(ToolData.isSafePath("shots/a.png"))
        assertTrue(ToolData.isSafePath("sites.json"))
        // A preference entry carries no name at all.
        assertThrows(SnapshotFormatException::class.java) { restore(raw(Triple(ToolData.PREFS_PREFIX + "news_prefs", "../x", "{}".toByteArray()))) }
    }

    @Test fun oversizedEntriesAreSkippedAndNeverWritten() {
        val small = listOf(ToolData.Dir("nettools", maxFileBytes = 1000, maxBytes = 2500))
        val archive = raw(
            Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("nettools"), emptyList())),
            Triple(ToolData.DIR_PREFIX + "nettools", "ok1.json", ByteArray(1000)),
            Triple(ToolData.DIR_PREFIX + "nettools", "huge.json", ByteArray(1001)),          // over the per-file cap
            Triple(ToolData.DIR_PREFIX + "nettools", "ok2.json", ByteArray(1000)),
            Triple(ToolData.DIR_PREFIX + "nettools", "one_too_many.json", ByteArray(600)),   // over the folder cap
            Triple(ToolData.DIR_PREFIX + "nettools", "fits.json", ByteArray(500)),
        )
        val done = restore(archive, useDirs = small)!!
        assertEquals(3, done.items)
        assertEquals(2, done.skipped)
        assertEquals(listOf("fits.json", "ok1.json", "ok2.json"), tree(File(live, "nettools")))

        // The cap for the whole section.
        live.deleteRecursively(); live.mkdirs()
        val capped = restore(archive, useDirs = listOf(ToolData.Dir("nettools")), maxTotal = 1500)!!
        assertEquals(listOf("fits.json", "ok1.json"), tree(File(live, "nettools")))
        assertEquals(3, capped.skipped)

        // An oversized preference file or manifest.
        val bigPrefs = raw(Triple(ToolData.PREFS_PREFIX + "news_prefs", "", ByteArray(1024 * 1024 + 1)))
        assertEquals(1, restore(bigPrefs)!!.skipped)
        assertTrue(appliedPrefs.isEmpty())
        assertThrows(SnapshotFormatException::class.java) { restore(raw(Triple(ToolData.AREA_MANIFEST, "", ByteArray(70_000)))) }
    }

    @Test fun theBackupSideLeavesOutWhatIsOverTheCaps() {
        put(source, "nettools/a.json", "a".repeat(900))
        put(source, "nettools/b.json", "b".repeat(1100))
        put(source, "nettools/c.json", "c".repeat(900))
        put(source, "nettools/d.json", "d".repeat(900))
        val collected = ToolData.collect(source, listOf(ToolData.Dir("nettools", maxFileBytes = 1000, maxBytes = 2000)))
        assertEquals(listOf("a.json", "c.json"), collected.items.map { it.path })
        assertEquals(2, collected.skipped)
        assertEquals(1800L, collected.bytes)
        assertEquals(listOf("a.json"), ToolData.collect(source, listOf(ToolData.Dir("nettools")), maxTotal = 1000).items.map { it.path })
    }

    @Test fun duplicateNamesRejectTheWholeBackup() {
        put(live, "nettools/favourites.json", "local")
        val twice = raw(
            Triple(ToolData.DIR_PREFIX + "nettools", "favourites.json", "one".toByteArray()),
            Triple(ToolData.DIR_PREFIX + "nettools", "favourites.json", "two".toByteArray()),
        )
        assertThrows(SnapshotFormatException::class.java) { restore(twice) }
        // A name used both as a file and as a folder.
        val clash = raw(
            Triple(ToolData.DIR_PREFIX + "nettools", "a", "file".toByteArray()),
            Triple(ToolData.DIR_PREFIX + "nettools", "a/b.json", "inside".toByteArray()),
        )
        assertThrows(SnapshotFormatException::class.java) { restore(clash) }
        val twoManifests = raw(
            Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("nettools"), emptyList())),
            Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("webadmin"), emptyList())),
        )
        assertThrows(SnapshotFormatException::class.java) { restore(twoManifests) }
        val twoPrefs = raw(
            Triple(ToolData.PREFS_PREFIX + "news_prefs", "", ToolPrefsCodec.encode(mapOf("a" to 1))),
            Triple(ToolData.PREFS_PREFIX + "news_prefs", "", ToolPrefsCodec.encode(mapOf("a" to 2))),
        )
        assertThrows(SnapshotFormatException::class.java) { restore(twoPrefs) }
        assertEquals("local", File(live, "nettools/favourites.json").readText())
        assertTrue(appliedPrefs.isEmpty())
        // The same file name in two different folders is fine.
        val fine = raw(
            Triple(ToolData.DIR_PREFIX + "nettools", "settings.json", "n".toByteArray()),
            Triple(ToolData.DIR_PREFIX + "webadmin", "settings.json", "w".toByteArray()),
        )
        assertEquals(2, restore(fine)!!.items)
    }

    @Test fun malformedManifestOrPreferencesRejectTheBackupBeforeAnythingChanges() {
        put(live, "nettools/favourites.json", "local")
        val badPrefs = raw(
            Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("nettools"), listOf("news_prefs"))),
            Triple(ToolData.DIR_PREFIX + "nettools", "favourites.json", "new".toByteArray()),
            Triple(ToolData.PREFS_PREFIX + "news_prefs", "", "not json".toByteArray()),
        )
        assertThrows(SnapshotFormatException::class.java) { restore(badPrefs) }
        assertThrows(SnapshotFormatException::class.java) { restore(raw(Triple(ToolData.AREA_MANIFEST, "", "[1,2".toByteArray()))) }
        assertEquals("local", File(live, "nettools/favourites.json").readText())
    }

    @Test fun linksAreNeitherBackedUpNorWrittenThrough() {
        val outside = File(tmp, "outside").apply { mkdirs() }
        val secret = put(outside, "secret.txt", "outside the tool folder")
        put(source, "nettools/favourites.json", "[]")
        val linked = runCatching {
            Files.createSymbolicLink(File(source, "nettools/link.json").toPath(), secret.toPath())
            Files.createSymbolicLink(File(source, "webadmin").toPath(), outside.toPath())
            Files.createSymbolicLink(File(live, "nettools").toPath(), outside.toPath())
        }.isSuccess
        assumeTrue("this machine cannot create symbolic links", linked)

        val collected = ToolData.collect(source, dirs)
        assertEquals(listOf("favourites.json"), collected.items.map { it.path })
        assertEquals(1, collected.skipped)

        // Restoring over a folder that is a link replaces the link; what it pointed at is not touched.
        restore(backup())
        assertEquals("outside the tool folder", secret.readText())
        assertEquals(listOf("secret.txt"), tree(outside))
        assertFalse(Files.isSymbolicLink(File(live, "nettools").toPath()))
        assertEquals("[]", File(live, "nettools/favourites.json").readText())
    }

    @Test fun filesUnderThePhoneKeyAreSealedAgainOrDropped() {
        // In the archive such a file is plaintext (the archive itself is encrypted); on restore it is sealed with the local key.
        val archive = raw(
            Triple(ToolData.AREA_MANIFEST, "", ToolData.manifest(listOf("ittools"), emptyList())),
            Triple(ToolData.DIR_PREFIX + "ittools", "vault.enc", "{\"hosts\":[]}".toByteArray()),
            Triple(ToolData.DIR_PREFIX + "ittools", "regex_snippets.json", "[]".toByteArray()),
        )
        val sealed = restore(archive, seal = { plain -> "SEALED:".toByteArray() + plain })!!
        assertEquals(2, sealed.items)
        assertEquals("SEALED:{\"hosts\":[]}", File(live, "ittools/vault.enc").readText())
        assertEquals("[]", File(live, "ittools/regex_snippets.json").readText())

        // No key available: the plaintext must not be left on disk.
        val dropped = restore(archive, seal = { null })!!
        assertEquals(1, dropped.items)
        assertEquals(1, dropped.skipped)
        assertEquals(listOf("regex_snippets.json"), tree(File(live, "ittools")))
        assertEquals(listOf("regex_snippets.json"), restore(archive, seal = null).let { tree(File(live, "ittools")) })
    }

    // ───────────── preference files ─────────────

    @Test fun preferenceValuesKeepTheirTypes() {
        val values = mapOf(
            "s" to "text with \"quotes\" and ₹", "b" to true, "i" to -7, "l" to 1_700_000_000_000L, "f" to 0.1f,
            "ss" to setOf("b", "a"), "empty" to "", "unsupported" to listOf(1, 2), "nothing" to null,
        )
        val back = ToolPrefsCodec.decode(ToolPrefsCodec.encode(values))
        assertEquals("text with \"quotes\" and ₹", back["s"])
        assertEquals(true, back["b"])
        assertEquals(-7, back["i"]); assertTrue(back["i"] is Int)
        assertEquals(1_700_000_000_000L, back["l"]); assertTrue(back["l"] is Long)
        assertEquals(0.1f, back["f"]); assertTrue(back["f"] is Float)
        assertEquals(setOf("a", "b"), back["ss"])
        assertEquals("", back["empty"])
        assertFalse(back.containsKey("unsupported"))
        assertFalse(back.containsKey("nothing"))
        assertTrue(ToolPrefsCodec.decode(ToolPrefsCodec.encode(emptyMap<String, Any>())).isEmpty())
    }

    @Test fun hostilePreferenceContentIsAMessageNotACrash() {
        for (bad in listOf("", "[]", "{}", "{\"values\":7}", "{\"values\":{\"k\":{\"t\":\"i\",\"v\":\"abc\"}}}", "{\"values\":{\"k\":{\"t\":\"f\",\"v\":\"x\"}}}", "{\"values\":{\"k\":{\"t\":\"ss\",\"v\":3}}}")) {
            assertThrows(bad, SnapshotFormatException::class.java) { ToolPrefsCodec.decode(bad.toByteArray()) }
        }
        // Unknown types and odd shapes are ignored rather than fatal.
        val odd = ToolPrefsCodec.decode("{\"values\":{\"a\":{\"t\":\"future\",\"v\":1},\"b\":5,\"c\":{\"t\":\"s\",\"v\":\"kept\"}}}".toByteArray())
        assertEquals(mapOf("c" to "kept"), odd)
    }

    // ───────────── the registry itself ─────────────

    @Test fun theRegistryListsEveryToolStoreAndNoCache() {
        val names = ToolData.DIRS.map { it.name }
        assertEquals(listOf("webadmin", "ittools", "nettools", "bills", "lend", "expiry", "snippets", "worklog", "clients", "runbooks", "reading_packs", "faith"), names)
        assertEquals(listOf("vault_autofill_links", "news_prefs", "smscapture_prefs", "reading_prefs"), ToolData.PREFS.map { it.name })
        assertFalse("news_cache" in names); assertFalse("weather_cache" in names)
        assertEquals(names.size, names.toSet().size)
        for (n in names + ToolData.PREFS.map { it.name }) assertTrue(n, BackupArchive.isSafeName(n))
        // Names that would collide with the file areas or the staging folder are not allowed in the registry.
        for (reserved in listOf("documents", "receipts", "recordings", "wallet", "tmp", "restore_staging", "safety", "diagnostics")) assertFalse(reserved in names)
        assertNotNull(ToolData.manifest(names, emptyList()))
        assertArrayEquals(ToolData.manifest(listOf("a"), listOf("b")), ToolData.manifest(listOf("a"), listOf("b")))
    }
}
