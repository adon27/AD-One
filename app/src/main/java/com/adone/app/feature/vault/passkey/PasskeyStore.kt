package com.adone.app.feature.vault.passkey

import android.content.Context
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.VaultKinds

/**
 * The locked-state index (see [PasskeyIndexMath]): a small private preferences file of hashes, rewritten from the
 * decrypted passkeys every time they are read, so it repairs itself after a restore or a sync.
 */
class PasskeyIndex(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun mayHave(rpId: String, allow: List<ByteArray>): Boolean = try {
        PasskeyIndexMath.mayHave(PasskeyIndexMath.decode(prefs.getString(PasskeyIndexMath.rpKey(rpId), null)), allow)
    } catch (t: Throwable) {
        false
    }

    fun rebuild(records: List<PasskeyRecord>) {
        try {
            val editor = prefs.edit().clear()
            for ((site, keys) in PasskeyIndexMath.build(records)) editor.putString(site, PasskeyIndexMath.encode(keys))
            editor.apply()
        } catch (t: Throwable) {
            // A stale index only hides the AD ONE entry until the vault is opened again; it never exposes anything.
        }
    }

    companion object {
        const val PREFS_NAME = "vault_passkey_index"

        /** For "Erase all data" and a vault reset. */
        fun clear(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}

/** A passkey together with the id of the vault row that holds it. */
class StoredPasskey(val id: String, val record: PasskeyRecord)

/** What was read from the vault: the passkeys, and how many passkey rows could not be decrypted or understood. */
class PasskeyList(val passkeys: List<StoredPasskey>, val unreadable: Int)

/**
 * Passkeys in the vault. They are rows of the existing vault table (category PASSKEY), encrypted with the vault key,
 * so the lock, the backups and "reset vault" cover them without anything new. Reading and writing throw
 * `AuthRequiredException` / `KeyInvalidatedException` like every other vault access.
 */
class PasskeyStore(private val repo: VaultRepository, private val index: PasskeyIndex) {
    suspend fun decryptAll(rows: List<VaultItem>): PasskeyList {
        val out = ArrayList<StoredPasskey>()
        var unreadable = 0
        for (row in rows) {
            if (row.category != VaultKinds.PASSKEY) continue
            val record = try {
                PasskeyCodec.decodeOrNull(repo.decryptRaw(row))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.adone.app.core.security.AuthRequiredException) {
                throw e
            } catch (e: com.adone.app.core.security.KeyInvalidatedException) {
                throw e
            } catch (t: Throwable) {
                null
            }
            if (record == null) unreadable++ else out += StoredPasskey(row.id, record)
        }
        // Only a complete reading may replace the index: unreadable rows could be passkeys it should still announce.
        if (unreadable == 0) index.rebuild(out.map { it.record })
        return PasskeyList(out, unreadable)
    }

    suspend fun all(): PasskeyList = decryptAll(repo.itemsOf(VaultKinds.PASSKEY))

    suspend fun add(record: PasskeyRecord): String = repo.addRaw(VaultKinds.PASSKEY, PasskeyCodec.encode(record))

    suspend fun delete(id: String) = repo.delete(id)
}
