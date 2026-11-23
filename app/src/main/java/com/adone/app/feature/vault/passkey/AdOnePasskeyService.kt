package com.adone.app.feature.vault.passkey

import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.adone.app.core.resilience.CrashGuard
import java.util.concurrent.atomic.AtomicInteger

/**
 * AD ONE as an Android passkey provider (Settings > Passwords, passkeys and accounts).
 *
 * This service only answers "would AD ONE have something to offer?". It never opens the vault: it returns entries
 * that lead to [PasskeyActivity], where the user unlocks and the passkey is made or used. While the vault is locked
 * AD ONE knows its passkeys only as hashes ([PasskeyIndex]), so the entry it offers names the site, not the account.
 */
class AdOnePasskeyService : CredentialProviderService() {

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        try {
            val response = BeginCreateCredentialResponse.Builder()
            if (request is BeginCreatePublicKeyCredentialRequest && !CrashGuard.isSafeMode(this)) {
                response.addCreateEntry(
                    CreateEntry.Builder("AD ONE vault", pending(PasskeyActivity.MODE_CREATE))
                        .setDescription("Kept in your AD ONE vault on this phone, behind your screen lock.")
                        .build()
                )
            }
            callback.onResult(response.build())
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "passkey", "Create offer could not be built: nothing offered")
            callback.onError(CreateCredentialUnknownException())
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        try {
            val response = BeginGetCredentialResponse.Builder()
            if (!CrashGuard.isSafeMode(this)) {
                val index = PasskeyIndex(this)
                for (option in request.beginGetCredentialOptions) {
                    if (option !is BeginGetPublicKeyCredentialOption) continue
                    val parsed = PasskeyRequests.parseGet(option.requestJson) as? PasskeyParse.Ok ?: continue
                    // Without a site id the page's own host applies, which only the unlock screen learns: nothing to match here.
                    val rpId = parsed.value.rpId ?: continue
                    if (!PasskeyOrigins.validRpId(rpId) || !index.mayHave(rpId, parsed.value.allow)) continue
                    response.addCredentialEntry(
                        PublicKeyCredentialEntry.Builder(this, "Passkey in AD ONE vault", pending(PasskeyActivity.MODE_GET), option)
                            .setDisplayName("Unlock to sign in to $rpId")
                            .build()
                    )
                }
            }
            callback.onResult(response.build())
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "passkey", "Sign-in offer could not be built: nothing offered")
            callback.onError(GetCredentialUnknownException())
        }
    }

    /** AD ONE keeps no signed-in state per app, so there is nothing to clear. */
    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        callback.onResult(null)
    }

    /** Android adds the request to this intent when the user picks the entry, so it has to be mutable; it names AD ONE's own activity only. */
    private fun pending(mode: String): PendingIntent = PendingIntent.getActivity(
        this, REQUEST_CODES.incrementAndGet(),
        Intent(this, PasskeyActivity::class.java).setAction(PasskeyActivity.ACTION).putExtra(PasskeyActivity.EXTRA_MODE, mode),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        val REQUEST_CODES = AtomicInteger((System.currentTimeMillis() and 0xfffff).toInt())
    }
}
