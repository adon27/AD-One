package com.adone.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.adone.app.core.backup.SnapshotCodec
import com.adone.app.core.backup.SnapshotFormatException
import com.adone.app.core.backup.VaultBridge
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.HealthMetric
import com.adone.app.core.database.entity.MetricType
import com.adone.app.core.database.entity.Note
import com.adone.app.core.database.entity.TaskItem
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.PassphraseCrypto
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var codec: SnapshotCodec

    /** Reversible stand-in for the Keystore so vault re-wrapping can be asserted. */
    private val fakeVault = VaultBridge(decrypt = { it.removePrefix("ENC:") }, encrypt = { "ENC:$it" })

    @Before fun setUp() { db = AppDatabase.inMemory(context); codec = SnapshotCodec(db) }
    @After fun tearDown() { db.close() }

    @Test fun everyTableHasTheSharedColumns() {
        val sdb = db.openHelper.readableDatabase
        for (table in AppDatabase.TABLES) {
            val cols = HashSet<String>()
            sdb.query("PRAGMA table_info(`$table`)").use { c -> while (c.moveToNext()) cols += c.getString(c.getColumnIndexOrThrow("name")) }
            assertTrue("$table lacks shared columns: $cols", cols.containsAll(listOf("id", "createdAt", "updatedAt", "deleted")))
        }
    }

    @Test fun tablesListMatchesTheRealSchema() {
        val actual = HashSet<String>()
        db.openHelper.readableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'"
        ).use { c -> while (c.moveToNext()) actual += c.getString(0) }
        assertEquals("AppDatabase.TABLES must list every table or backups would silently omit data", actual, AppDatabase.TABLES.toSet())
    }

    @Test fun saveBumpsUpdatedAtAndSoftDeleteHides() = runBlocking {
        val dao = db.noteDao()
        val note = Note(title = "A", updatedAt = 1000)
        dao.save(note)
        assertTrue(dao.get(note.id)!!.updatedAt > 1000)
        dao.softDelete(note.id)
        assertNull(dao.get(note.id))
        assertTrue(dao.observeAll().first().isEmpty())
        // The tombstone is still physically present so that the delete can sync.
        db.openHelper.readableDatabase.query("SELECT deleted FROM notes WHERE id = ?", arrayOf(note.id)).use { c ->
            assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0))
        }
    }

    @Test fun financeSumsIgnoreDeletedRows() = runBlocking {
        val acc = Account(name = "Bank")
        db.accountDao().save(acc)
        val t1 = Transaction(accountId = acc.id, amountMinor = 1500, date = 100, type = TxType.EXPENSE)
        val t2 = Transaction(accountId = acc.id, amountMinor = 2500, date = 101, type = TxType.EXPENSE)
        db.transactionDao().save(t1); db.transactionDao().save(t2)
        assertEquals(4000L, db.transactionDao().observeSum(TxType.EXPENSE, 0, 1000).first())
        db.transactionDao().softDelete(t2.id)
        assertEquals(1500L, db.transactionDao().observeSum(TxType.EXPENSE, 0, 1000).first())
        assertEquals(0L, db.transactionDao().observeSum(TxType.INCOME, 0, 1000).first())
    }

    @Test fun backupRestoreRoundTripPreservesEverything() = runBlocking {
        val note = Note(title = "Quote \" comma , newline \n ünïcode ✓", content = "body", tags = "a,b", pinned = true)
        val task = TaskItem(title = "Task", dueDate = null, priority = 2)
        val metric = HealthMetric(type = MetricType.WEIGHT, value = 72.5, value2 = null, date = 20000)
        val vault = VaultItem(cipher = "ENC:{\"title\":\"bank\"}")
        db.noteDao().upsert(note); db.taskDao().upsert(task); db.healthMetricDao().upsert(metric); db.vaultItemDao().upsert(vault)
        db.noteDao().softDelete(Note(title = "gone").also { db.noteDao().upsert(it) }.id)

        // Full pipeline including passphrase encryption.
        val pass = "a strong passphrase".toCharArray()
        val encrypted = PassphraseCrypto.encrypt(codec.export("device-A", fakeVault).toString().toByteArray(), pass)
        assertFalse("backup must not leak plaintext", String(encrypted, Charsets.ISO_8859_1).contains("ünïcode"))

        codec.wipeAll()
        assertTrue(db.noteDao().getAll().isEmpty())

        val snapshot = JSONObject(String(PassphraseCrypto.decrypt(encrypted, pass)))
        val result = codec.import(snapshot, SnapshotCodec.Mode.REPLACE, fakeVault)
        assertEquals(5, result.rowsApplied)

        assertEquals(note, db.noteDao().get(note.id))
        assertEquals(task, db.taskDao().get(task.id))
        assertEquals(metric, db.healthMetricDao().get(metric.id))
        assertEquals(vault, db.vaultItemDao().get(vault.id))
        assertEquals("tombstones survive a restore", 1, db.noteDao().getAll().size)
    }

    @Test fun vaultIsOmittedWhenLockedAndNotDestroyedByRestore() = runBlocking {
        db.vaultItemDao().upsert(VaultItem(cipher = "ENC:secret"))
        db.noteDao().upsert(Note(title = "n"))
        val snapshot = codec.export("d", vault = null)
        assertFalse(snapshot.getJSONObject("tables").has("vault_items"))
        assertFalse(snapshot.toString().contains("secret"))
        // Restoring a vault-less backup must leave the local vault alone.
        codec.import(snapshot, SnapshotCodec.Mode.REPLACE, vault = null)
        assertEquals(1, db.vaultItemDao().getAll().size)
    }

    @Test fun vaultRowsAreSkippedNotCorruptedWhenImportingWhileLocked() = runBlocking {
        val item = VaultItem(cipher = "ENC:secret")
        db.vaultItemDao().upsert(item)
        val snapshot = codec.export("d", fakeVault)
        assertEquals("secret", snapshot.getJSONObject("tables").getJSONArray("vault_items").getJSONObject(0).getString("cipher"))
        val result = codec.import(snapshot, SnapshotCodec.Mode.REPLACE, vault = null)
        assertEquals(1, result.vaultRowsSkipped)
        assertEquals("ENC:secret", db.vaultItemDao().get(item.id)!!.cipher)
    }

    @Test fun mergeIsLastWriterWinsIncludingDeletes() = runBlocking {
        val keepLocal = Note(title = "local newer", updatedAt = 2000)
        val takeRemote = Note(title = "local older", updatedAt = 1000)
        val deletedRemotely = Note(title = "to be deleted", updatedAt = 1000)
        db.noteDao().upsertAll(listOf(keepLocal, takeRemote, deletedRemotely))

        // Build the "other device" in a second database.
        val other = AppDatabase.inMemory(context)
        try {
            other.noteDao().upsertAll(
                listOf(
                    keepLocal.copy(title = "remote older", updatedAt = 1500),
                    takeRemote.copy(title = "remote newer", updatedAt = 3000),
                    deletedRemotely.copy(deleted = true, updatedAt = 3000),
                    Note(id = "new-remote", title = "only remote", updatedAt = 10),
                )
            )
            val remoteSnapshot = SnapshotCodec(other).export("device-B", null)
            val result = codec.import(remoteSnapshot, SnapshotCodec.Mode.MERGE, null)
            assertEquals(3, result.rowsApplied)
            assertEquals(1, result.rowsSkipped)
        } finally {
            other.close()
        }
        assertEquals("local newer", db.noteDao().get(keepLocal.id)!!.title)
        assertEquals("remote newer", db.noteDao().get(takeRemote.id)!!.title)
        assertNull("remote delete wins when newer", db.noteDao().get(deletedRemotely.id))
        assertNotNull(db.noteDao().get("new-remote"))
    }

    @Test fun userRestoreOutranksNewerSyncedState() = runBlocking {
        val kept = Note(title = "in backup", updatedAt = 1000)
        db.noteDao().upsert(kept)
        val backup = codec.export("d", null)
        // After the backup: an edit and a new note, both of which also reached the sync server.
        val addedLater = Note(title = "added after backup", updatedAt = 5000)
        db.noteDao().upsert(kept.copy(title = "edited after backup", updatedAt = 6000))
        db.noteDao().upsert(addedLater)
        val remote = codec.export("d", null)

        codec.import(backup, SnapshotCodec.Mode.REPLACE, null, restoreStamp = 9000)
        assertEquals("in backup", db.noteDao().get(kept.id)!!.title)
        assertNull("rows missing from the backup become tombstones", db.noteDao().get(addedLater.id))

        // The next sync must not silently undo the restore.
        codec.import(remote, SnapshotCodec.Mode.MERGE, null)
        assertEquals("in backup", db.noteDao().get(kept.id)!!.title)
        assertNull(db.noteDao().get(addedLater.id))
    }

    @Test fun deletedVaultItemsCarryNoSecretAndAreNeverDecrypted() = runBlocking {
        val item = VaultItem(cipher = "ENC:top-secret")
        db.vaultItemDao().upsert(item)
        db.vaultItemDao().softDelete(item.id)
        db.openHelper.readableDatabase.query("SELECT cipher FROM vault_items WHERE id = ?", arrayOf(item.id)).use { c ->
            assertTrue(c.moveToFirst()); assertEquals("delete blanks the ciphertext", "", c.getString(0))
        }
        val strict = VaultBridge(decrypt = { error("a tombstone must never be decrypted") }, encrypt = { error("nor encrypted") })
        val snapshot = codec.export("d", strict)
        assertFalse(snapshot.toString().contains("top-secret"))
        codec.import(snapshot, SnapshotCodec.Mode.MERGE, strict)
        codec.import(snapshot, SnapshotCodec.Mode.REPLACE, strict)
        Unit
    }

    @Test fun unreadableVaultRowsAreLeftOutInsteadOfCrashingTheBackup() = runBlocking {
        db.vaultItemDao().upsert(VaultItem(cipher = "ENC:good"))
        db.vaultItemDao().upsert(VaultItem(cipher = "BROKEN"))
        val bridge = VaultBridge(
            decrypt = { if (it.startsWith("ENC:")) it.removePrefix("ENC:") else throw javax.crypto.AEADBadTagException() },
            encrypt = { "ENC:$it" },
        )
        val rows = codec.export("d", bridge).getJSONObject("tables").getJSONArray("vault_items")
        assertEquals(1, rows.length())
        assertEquals("good", rows.getJSONObject(0).getString("cipher"))
    }

    @Test fun mergingTheSameSnapshotTwiceChangesNothing() = runBlocking {
        db.noteDao().upsert(Note(title = "x"))
        val snapshot = codec.export("d", null)
        val result = codec.import(snapshot, SnapshotCodec.Mode.MERGE, null)
        assertEquals(0, result.rowsApplied)
        assertEquals(1, db.noteDao().getAll().size)
    }

    @Test fun badSnapshotsAreRejectedBeforeAnyDataIsTouched() = runBlocking {
        db.noteDao().upsert(Note(title = "precious"))
        val newer = codec.export("d", null).put("schema", AppDatabase.VERSION + 1)
        for (bad in listOf(newer, JSONObject("{}"), JSONObject("{\"format\":99,\"schema\":1,\"tables\":{}}"))) {
            try { codec.import(bad, SnapshotCodec.Mode.REPLACE, null); fail("should have been rejected") } catch (e: SnapshotFormatException) { }
        }
        assertEquals("precious", db.noteDao().getAll().single().title)
    }

    @Test fun malformedRowRollsBackTheWholeRestore() = runBlocking {
        db.noteDao().upsert(Note(title = "precious"))
        val snapshot = codec.export("d", null)
        // A row whose NOT NULL column is null makes the INSERT fail part-way through.
        snapshot.getJSONObject("tables").getJSONArray("notes")
            .put(JSONObject().put("id", "bad").put("updatedAt", 5).put("title", JSONObject.NULL))
        try { codec.import(snapshot, SnapshotCodec.Mode.REPLACE, null); fail("should have thrown") } catch (e: Exception) { }
        assertEquals("the transaction must roll back", "precious", db.noteDao().getAll().single().title)
    }

    @Test fun unknownColumnsFromANewerExportAreIgnored() = runBlocking {
        val n = Note(title = "x")
        db.noteDao().upsert(n)
        val snapshot = codec.export("d", null)
        snapshot.getJSONObject("tables").getJSONArray("notes").getJSONObject(0).put("futureColumn", "whatever")
        codec.import(snapshot, SnapshotCodec.Mode.REPLACE, null)
        assertEquals(n, db.noteDao().get(n.id))
    }

    @Test fun tombstonePurgeOnlyRemovesOldDeletedRows() = runBlocking {
        db.noteDao().upsertAll(
            listOf(
                Note(id = "old-deleted", title = "a", deleted = true, updatedAt = 100),
                Note(id = "new-deleted", title = "b", deleted = true, updatedAt = 10_000),
                Note(id = "old-alive", title = "c", updatedAt = 100),
            )
        )
        assertEquals(1, codec.purgeTombstones(5_000))
        val left = HashSet<String>()
        db.openHelper.readableDatabase.query("SELECT id FROM notes").use { c -> while (c.moveToNext()) left += c.getString(0) }
        assertEquals(setOf("new-deleted", "old-alive"), left)
    }

    @Test fun searchFindsAcrossModulesAndTreatsWildcardsLiterally() = runBlocking {
        db.noteDao().upsert(Note(title = "Groceries 50% off"))
        db.taskDao().upsert(TaskItem(title = "Buy groceries"))
        db.noteDao().upsert(Note(title = "deleted groceries", deleted = true))
        db.vaultItemDao().upsert(VaultItem(cipher = "groceries"))
        val hits = db.summaryDao().search("%groceries%")
        assertEquals(setOf("knowledge", "calendar"), hits.map { it.module }.toSet())
        assertEquals(2, hits.size)
        assertEquals(1, db.summaryDao().search("%50\\%%").size)
        assertEquals("an escaped underscore must not act as a wildcard", 0, db.summaryDao().search("%Groceries\\_50%").size)
    }

    @Test fun csvExportEscapesQuotesAndNeutralisesFormulas() = runBlocking {
        db.noteDao().upsert(Note(title = "=HYPERLINK(\"http://evil\")", content = "say \"hi\", ok"))
        db.noteDao().upsert(Note(title = "gone", deleted = true))
        val sb = StringBuilder()
        codec.tableToCsv("notes", sb)
        val csv = sb.toString()
        assertTrue(csv.contains("\"'=HYPERLINK(\"\"http://evil\"\")\""))
        assertTrue(csv.contains("\"say \"\"hi\"\", ok\""))
        assertFalse(csv.contains("gone"))
        assertEquals(2, csv.trim().lines().size)
    }

    @Test fun keystoreEncryptionRoundTripsAndIsRandomised() {
        val crypto = CryptoManager(context, "adone_test_key", authBound = false)
        try {
            val a = crypto.encryptString("pässword ✓")
            val b = crypto.encryptString("pässword ✓")
            assertNotEquals(a, b)
            assertFalse(a.contains("pässword"))
            assertEquals("pässword ✓", crypto.decryptStringOrEmpty(a))
            assertEquals("", crypto.decryptStringOrEmpty("not-valid-base64-ciphertext-at-all-really"))
            assertEquals("", crypto.encryptString(""))
        } finally {
            crypto.deleteKey()
        }
    }
}
