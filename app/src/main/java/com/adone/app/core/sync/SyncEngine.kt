package com.adone.app.core.sync

import android.content.Context
import android.net.Uri
import com.adone.app.BuildConfig
import com.adone.app.core.backup.SnapshotCodec
import com.adone.app.core.backup.SnapshotFormatException
import com.adone.app.core.backup.VaultBridge
import com.adone.app.core.datastore.Settings
import com.adone.app.core.datastore.SettingsStore
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.security.CryptoManager
import com.adone.app.core.security.NotAnAdOneFileException
import com.adone.app.core.security.PassphraseCrypto
import com.adone.app.core.security.WrongPassphraseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

sealed class SyncOutcome {
    data class Success(val rowsPulled: Int, val vaultRowsSkipped: Int) : SyncOutcome()
    data class Failure(val message: String, val retryable: Boolean) : SyncOutcome()
    data object NotConfigured : SyncOutcome()
}

/**
 * Optional offline-first sync. The local database stays the source of truth; a run is:
 *   pull → decrypt → merge (per-row last-writer-wins) → export → encrypt → conditional push.
 * If another device pushed between our pull and push the transport reports a conflict and we start over.
 */
class SyncEngine(
    private val context: Context,
    private val codec: SnapshotCodec,
    private val settings: SettingsStore,
    private val prefsCrypto: CryptoManager,
    private val reminderCenter: ReminderCenter,
) {
    private val mutex = Mutex()

    fun transportFor(s: Settings): SyncTransport? = when (s.syncType) {
        "folder" -> s.syncFolderUri.takeIf { it.isNotEmpty() }?.let { FolderTransport(context, Uri.parse(it)) }
        else -> s.syncUrl.takeIf { it.isNotEmpty() }?.let {
            WebDavTransport(
                WebDavTransport.resolveFileUrl(it), s.syncUser,
                prefsCrypto.decryptStringOrEmpty(s.syncPasswordEnc),
                allowCleartext = BuildConfig.DEBUG,
            )
        }
    }

    /** Runs one sync using the stored configuration. [vault] is non-null only when the vault is unlocked. */
    suspend fun sync(vault: VaultBridge? = null): SyncOutcome {
        val s = settings.current()
        if (!s.syncEnabled) return SyncOutcome.NotConfigured
        val transport = transportFor(s) ?: return SyncOutcome.NotConfigured
        val passphrase = prefsCrypto.decryptStringOrEmpty(s.syncPassphraseEnc)
        if (passphrase.length < PassphraseCrypto.MIN_PASSPHRASE_LENGTH) {
            return finish(SyncOutcome.Failure("Sync passphrase is missing. Enter it again in Settings.", retryable = false))
        }
        return finish(run(transport, passphrase.toCharArray(), vault))
    }

    private suspend fun finish(outcome: SyncOutcome): SyncOutcome {
        when (outcome) {
            is SyncOutcome.Success -> settings.setSyncResult(System.currentTimeMillis(), "OK")
            is SyncOutcome.Failure -> settings.setSyncResult(System.currentTimeMillis(), outcome.message)
            SyncOutcome.NotConfigured -> Unit
        }
        return outcome
    }

    /** Exposed for tests: runs the algorithm against any transport. */
    suspend fun run(transport: SyncTransport, passphrase: CharArray, vault: VaultBridge?): SyncOutcome =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    var pulled = 0
                    var vaultSkipped = 0
                    repeat(3) {
                        val remote = transport.pull()
                        val carried = HashMap<String, Any>()
                        if (remote != null) {
                            val snapshot = JSONObject(String(PassphraseCrypto.decrypt(remote.bytes, passphrase), Charsets.UTF_8))
                            val result = codec.import(snapshot, SnapshotCodec.Mode.MERGE, vault)
                            pulled += result.rowsApplied
                            vaultSkipped = result.vaultRowsSkipped
                            // Vault locked: we can neither merge nor re-export vault rows, so carry the
                            // remote ones through untouched instead of dropping them from the snapshot.
                            if (vault == null) for (t in SnapshotCodec.ENCRYPTED_TABLES) snapshot.getJSONObject("tables").opt(t)?.let { carried[t] = it }
                        }
                        val out = codec.export(settings.deviceId(), vault)
                        if (carried.isNotEmpty()) {
                            for ((t, rows) in carried) out.getJSONObject("tables").put(t, rows)
                            out.put("vaultIncluded", true)
                        }
                        val bytes = PassphraseCrypto.encrypt(out.toString().toByteArray(Charsets.UTF_8), passphrase)
                        if (transport.push(bytes, remote?.tag)) {
                            reminderCenter.rescheduleAll(deliverOverdue = false)
                            return@withContext SyncOutcome.Success(pulled, vaultSkipped)
                        }
                    }
                    SyncOutcome.Failure("Another device was syncing at the same time. Try again.", retryable = true)
                } catch (e: WrongPassphraseException) {
                    SyncOutcome.Failure("The sync passphrase does not match the data on the server.", retryable = false)
                } catch (e: NotAnAdOneFileException) {
                    SyncOutcome.Failure("The remote file is not an AD ONE sync file.", retryable = false)
                } catch (e: SnapshotFormatException) {
                    SyncOutcome.Failure(e.message ?: "Remote data cannot be read.", retryable = false)
                } catch (e: JSONException) {
                    SyncOutcome.Failure("Remote data is damaged.", retryable = false)
                } catch (e: SyncAuthException) {
                    SyncOutcome.Failure(e.message ?: "Authentication failed.", retryable = false)
                } catch (e: IOException) {
                    SyncOutcome.Failure("Could not reach the sync location: ${e.message ?: "network error"}", retryable = true)
                } catch (e: SecurityException) {
                    SyncOutcome.Failure("Access to the sync folder was revoked. Choose it again in Settings.", retryable = false)
                }
            }
        }
}
