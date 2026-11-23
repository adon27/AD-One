package com.adone.app.feature.vault.passkey

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.adone.app.AdOneApp
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AdOneTheme
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.feature.vault.autofill.AppIdentity
import com.adone.app.feature.vault.autofill.AutofillSheet
import com.adone.app.feature.vault.data.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Everything established about one request before the vault is touched. Holds no secret. */
internal class PasskeyJob(
    val create: PasskeyCreateRequest?,
    val get: PasskeyGetRequest?,
    /** The site the passkey belongs to, already checked against the caller where that is possible offline. */
    val rpId: String,
    /** What goes into clientDataJSON: the page's origin for a browser, the signing-certificate hash for an app. */
    val origin: String,
    val web: Boolean,
    val packageName: String,
    val appDisplay: String,
    /** App callers only: signing-certificate fingerprints, checked against the site's Digital Asset Links file. */
    val fingerprints: Set<String>,
    /** Browser callers only: the hash of the clientDataJSON the browser itself will send to the site. */
    val clientDataHash: ByteArray?,
)

internal sealed class PasskeyStart {
    class Ready(val job: PasskeyJob) : PasskeyStart()
    class Refused(val message: String) : PasskeyStart()
}

/** Turns the intent Android delivers into a [PasskeyJob], or into the reason it is refused. */
internal object PasskeyJobs {
    private const val ALLOWLIST_ASSET = "passkey/privileged_browsers.json"

    /** Null when the intent carries no passkey request at all (then there is nothing to show). */
    fun from(context: Context, intent: Intent, mode: String): PasskeyStart? {
        val info: CallingAppInfo
        val json: String
        val hash: ByteArray?
        if (mode == PasskeyActivity.MODE_CREATE) {
            val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return null
            val calling = request.callingRequest as? CreatePublicKeyCredentialRequest ?: return null
            info = request.callingAppInfo; json = calling.requestJson; hash = calling.clientDataHash
        } else {
            val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return null
            val option = request.credentialOptions.firstOrNull { it is GetPublicKeyCredentialOption } as? GetPublicKeyCredentialOption ?: return null
            info = request.callingAppInfo; json = option.requestJson; hash = option.clientDataHash
        }
        val create = if (mode == PasskeyActivity.MODE_CREATE) when (val p = PasskeyRequests.parseCreate(json)) {
            is PasskeyParse.Ok -> p.value
            is PasskeyParse.Bad -> return PasskeyStart.Refused(p.reason)
        } else null
        val get = if (mode == PasskeyActivity.MODE_GET) when (val p = PasskeyRequests.parseGet(json)) {
            is PasskeyParse.Ok -> p.value
            is PasskeyParse.Bad -> return PasskeyStart.Refused(p.reason)
        } else null
        val requestedRp = create?.rpId ?: get?.rpId
        val app = AppIdentity.of(context, info.packageName)

        if (info.isOriginPopulated()) {
            // A browser speaking for a web page. Only browsers on the bundled list are believed about which page it is.
            val origin = try {
                val allowlist = context.assets.open(ALLOWLIST_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
                info.getOrigin(allowlist)?.trimEnd('/')
            } catch (t: Throwable) {
                null
            } ?: return PasskeyStart.Refused(
                "${app.display} says it is a browser, but it is not on the list of browsers AD ONE trusts to say which website is asking. Nothing was shared."
            )
            val rpId = PasskeyOrigins.rpIdForWebOrigin(origin, requestedRp) ?: return PasskeyStart.Refused(
                "The page at $origin asked for a passkey that belongs to a different website. Nothing was shared."
            )
            return PasskeyStart.Ready(PasskeyJob(create, get, rpId, origin, true, info.packageName, app.display, emptySet(), hash))
        }

        // An app speaking for itself. Its identity is its signing certificate; whether it may use the site is checked online.
        val signing = info.signingInfo
        val signers = signing.apkContentsSigners
        if (signing.hasMultipleSigners() || signers == null || signers.size != 1) {
            return PasskeyStart.Refused("AD ONE could not establish who signed ${app.display}. Nothing was shared.")
        }
        val cert = signers[0].toByteArray()
        if (requestedRp == null || !PasskeyOrigins.validRpId(requestedRp)) {
            return PasskeyStart.Refused("${app.display} did not name a valid website for the passkey. Nothing was shared.")
        }
        return PasskeyStart.Ready(
            PasskeyJob(
                create, get, requestedRp, PasskeyOrigins.apkKeyHashOrigin(cert), false, info.packageName, app.display,
                setOf(PasskeyOrigins.colonFingerprint(cert)),
                // An app could hash a clientDataJSON that claims any origin, so its hash is never used: AD ONE writes
                // the client data itself, with the app's real certificate hash as the origin.
                null,
            )
        )
    }
}

internal sealed class PasskeyPhase {
    /** App callers: the site's list of allowed apps is being fetched. */
    data object Checking : PasskeyPhase()
    data object Locked : PasskeyPhase()
    data object Working : PasskeyPhase()
    class Choose(val options: List<StoredPasskey>) : PasskeyPhase()
    class Failed(val message: String) : PasskeyPhase()
}

internal sealed class PasskeyOutcome {
    class Created(val json: String) : PasskeyOutcome()
    data object AlreadyRegistered : PasskeyOutcome()
    class Signed(val json: String) : PasskeyOutcome()
    data object NoPasskey : PasskeyOutcome()
}

internal class PasskeyFlowViewModel(
    private val repo: VaultRepository,
    private val store: PasskeyStore,
    private val job: PasskeyJob?,
    refusal: String?,
    private val recordFailure: (Throwable, String) -> Unit,
) : ViewModel() {
    var phase by mutableStateOf<PasskeyPhase>(
        when {
            refusal != null -> PasskeyPhase.Failed(refusal)
            job == null -> PasskeyPhase.Failed("This request could not be read.")
            !repo.isDeviceSecure() -> PasskeyPhase.Failed("The vault needs a screen lock. Set a PIN, pattern or password in Android settings first.")
            job.web -> PasskeyPhase.Locked
            else -> PasskeyPhase.Checking
        }
    )
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var outcome by mutableStateOf<PasskeyOutcome?>(null)
        private set

    /** The unlock prompt opens by itself once, not again after a rotation or a cancelled prompt. */
    var autoPrompted = false

    init {
        if (phase is PasskeyPhase.Checking) checkApp()
    }

    fun showNotice(message: String) { notice = message }

    /** App callers: the site has to list this app (package and signing certificate) in its Digital Asset Links file. */
    fun checkApp() {
        val j = job ?: return
        phase = PasskeyPhase.Checking
        viewModelScope.launch {
            val json = fetchAssetLinks(j.rpId)
            phase = when {
                json == null -> PasskeyPhase.Failed(
                    "AD ONE could not reach ${j.rpId} to check that ${j.appDisplay} is allowed to sign in there. Check the connection and try again. Nothing was shared."
                )
                !AssetLinks.grants(json, j.packageName, j.fingerprints) -> PasskeyPhase.Failed(
                    "${j.rpId} does not list ${j.appDisplay} as one of its apps, so AD ONE will not use a passkey for that site here. Nothing was shared."
                )
                else -> PasskeyPhase.Locked
            }
        }
    }

    private suspend fun fetchAssetLinks(rpId: String): String? = withContext(Dispatchers.IO) {
        var connection: HttpsURLConnection? = null
        try {
            connection = (URL(AssetLinks.url(rpId)).openConnection() as HttpsURLConnection).apply {
                // The file must be served by the site itself: a redirect elsewhere is not followed.
                instanceFollowRedirects = false
                connectTimeout = 8000; readTimeout = 8000
                setRequestProperty("Accept", "application/json")
            }
            // The site answered but publishes no such file (or sends the request elsewhere): it lists no apps at all.
            if (connection.responseCode != 200) return@withContext "[]"
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > AssetLinks.MAX_BYTES) return@withContext null
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        } finally {
            try { connection?.disconnect() } catch (t: Throwable) { }
        }
    }

    /** Call from the success callback of the authentication prompt only: this is the "user verified" of the passkey. */
    fun onAuthenticated() {
        val j = job ?: return
        if (phase !is PasskeyPhase.Locked) return
        notice = null
        repo.onAuthenticated()
        val create = j.create
        val get = j.get
        work {
            if (create != null) create(j, create)
            if (get != null) find(j, get)
        }
    }

    fun choose(id: String) {
        val j = job ?: return
        val picked = (phase as? PasskeyPhase.Choose)?.options?.firstOrNull { it.id == id } ?: return
        val request = j.get ?: return
        work { sign(j, request, picked.record) }
    }

    private fun work(block: suspend () -> Unit) {
        phase = PasskeyPhase.Working
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                repo.lock()
                notice = "The vault locked itself for your security. Unlock to continue."
                phase = PasskeyPhase.Locked
            } catch (e: KeyInvalidatedException) {
                phase = PasskeyPhase.Failed("The screen lock of this phone was changed and the vault key is no longer valid. Open the vault in AD ONE to see what can be done.")
            } catch (t: Throwable) {
                recordFailure(t, "Passkey request failed: nothing returned")
                phase = PasskeyPhase.Failed("That did not work. Nothing was shared.")
            }
        }
    }

    private suspend fun create(j: PasskeyJob, request: PasskeyCreateRequest) {
        val held = store.all()
        val here = held.passkeys.filter { it.record.rpId == j.rpId }
        if (here.any { p -> request.exclude.any { it.contentEquals(p.record.credentialId) } }) {
            outcome = PasskeyOutcome.AlreadyRegistered
            return
        }
        val json = withContext(Dispatchers.Default) {
            val key = PasskeyCrypto.generate()
            val credentialId = PasskeyCrypto.newCredentialId()
            val authData = AuthenticatorData.forRegistration(j.rpId, credentialId, PasskeyCrypto.coseKey(key.x, key.y))
            val clientData = WebAuthnJson.clientData(WebAuthnJson.TYPE_CREATE, request.challenge, j.origin, if (j.web) null else j.packageName)
            val record = PasskeyRecord(
                rpId = j.rpId, rpName = request.rpName, userHandle = request.userId, userName = request.userName,
                displayName = request.displayName, credentialId = credentialId, privateKey = key.pkcs8, createdAt = System.currentTimeMillis(),
            )
            record to WebAuthnJson.registration(
                credentialId, clientData.toByteArray(Charsets.UTF_8), authData, AuthenticatorData.attestationObjectNone(authData), key.spki,
            )
        }
        store.add(json.first)
        // One passkey per account and site: a new one replaces the one it supersedes, as the site will forget the old key.
        for (old in here) if (old.record.userHandle.contentEquals(request.userId)) store.delete(old.id)
        store.all() // refreshes the locked-state index
        outcome = PasskeyOutcome.Created(json.second)
    }

    private suspend fun find(j: PasskeyJob, request: PasskeyGetRequest) {
        val matches = store.all().passkeys.filter { p ->
            p.record.rpId == j.rpId && (request.allow.isEmpty() || request.allow.any { it.contentEquals(p.record.credentialId) })
        }
        when (matches.size) {
            0 -> outcome = PasskeyOutcome.NoPasskey
            1 -> sign(j, request, matches[0].record)
            else -> phase = PasskeyPhase.Choose(matches.sortedBy { it.record.userName.lowercase() })
        }
    }

    private suspend fun sign(j: PasskeyJob, request: PasskeyGetRequest, record: PasskeyRecord) {
        outcome = PasskeyOutcome.Signed(
            withContext(Dispatchers.Default) {
                val authData = AuthenticatorData.forAssertion(j.rpId)
                val clientData = WebAuthnJson.clientData(WebAuthnJson.TYPE_GET, request.challenge, j.origin, if (j.web) null else j.packageName).toByteArray(Charsets.UTF_8)
                val hash = j.clientDataHash ?: PasskeyCrypto.sha256(clientData)
                WebAuthnJson.assertion(record.credentialId, clientData, authData, PasskeyCrypto.sign(record.privateKey, authData + hash), record.userHandle)
            }
        )
    }
}

/**
 * Opened by Android when the user picks AD ONE in the system's passkey sheet. Checks who is asking, unlocks the
 * vault with the system prompt (fingerprint, face or screen lock: every use of a passkey is verified afresh), then
 * creates the passkey or signs the site's challenge and hands the answer back to Android.
 *
 * The window is FLAG_SECURE, not exported, kept out of recents, and returns RESULT_CANCELED unless it finished.
 */
class PasskeyActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        setResult(Activity.RESULT_CANCELED)

        var container: AppContainer? = null
        var start: PasskeyStart? = null
        val mode = intent?.getStringExtra(EXTRA_MODE).orEmpty()
        try {
            if (!CrashGuard.isSafeMode(this)) container = (application as? AdOneApp)?.containerOrNull
            if (mode == MODE_CREATE || mode == MODE_GET) start = PasskeyJobs.from(this, intent, mode)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "passkey", "Passkey screen could not start: cancelled")
        }
        val c = container
        val s = start
        if (c == null || s == null) {
            finish()
            return
        }
        val job = (s as? PasskeyStart.Ready)?.job
        val creating = mode == MODE_CREATE

        setContent {
            val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AdOneTheme(c, settings?.currencySymbol ?: "₹", settings?.themeMode ?: "dark", settings?.accent ?: "blue") {
                val vm = adViewModel {
                    val repo = VaultRepository(it)
                    PasskeyFlowViewModel(repo, PasskeyStore(repo, PasskeyIndex(it.appContext)), job, (s as? PasskeyStart.Refused)?.message) { error, outcome ->
                        CrashGuard.record(it.appContext, error, "passkey", outcome)
                    }
                }
                val phase = vm.phase
                val unlock = {
                    BiometricAuth.prompt(
                        this@PasskeyActivity, if (creating) "Create passkey" else "Use passkey",
                        "Confirm it is you" + (job?.let { " for ${it.rpId}" } ?: ""),
                    ) { ok, error ->
                        if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
                    }
                }
                LaunchedEffect(phase is PasskeyPhase.Locked) {
                    if (phase is PasskeyPhase.Locked && !vm.autoPrompted) {
                        vm.autoPrompted = true
                        unlock()
                    }
                }
                LaunchedEffect(vm.outcome) { vm.outcome?.let { deliver(it) } }

                AutofillSheet(title = if (creating) "Create a passkey" else "Sign in with a passkey", onBackdropTap = null) {
                    Column(Modifier.verticalScroll(rememberScrollState(), enabled = phase !is PasskeyPhase.Choose)) {
                        if (job != null) Details(job)
                        vm.notice?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                            Spacer(Modifier.height(8.dp))
                        }
                        when (phase) {
                            is PasskeyPhase.Checking -> Busy("Checking that this app belongs to ${job?.rpId}…")
                            is PasskeyPhase.Working -> Busy(if (creating) "Creating the passkey…" else "Signing in…")
                            is PasskeyPhase.Locked -> {
                                Text(
                                    if (creating) "The passkey will be kept in your AD ONE vault on this phone. Unlock with your fingerprint, face or screen lock to create it."
                                    else "Unlock your vault with your fingerprint, face or screen lock to sign in.",
                                    style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                                )
                                Buttons(confirm = if (creating) "Create passkey" else "Use passkey", onConfirm = unlock)
                            }
                            is PasskeyPhase.Choose -> {
                                Text("Choose the account to sign in with.", style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
                                Spacer(Modifier.height(8.dp))
                                for (option in phase.options) {
                                    val r = option.record
                                    ListRow(
                                        title = r.userName.ifEmpty { r.displayName.ifEmpty { "Passkey" } },
                                        subtitle = listOf(r.displayName.takeIf { it != r.userName }.orEmpty(), r.rpId).filter { it.isNotEmpty() }.joinToString(" · "),
                                        leading = { Icon(Icons.Filled.Key, contentDescription = null, tint = AdColors.Blue) },
                                        onClick = { vm.choose(option.id) },
                                        modifier = Modifier.testTag("passkey_choice"),
                                    )
                                }
                                Buttons(confirm = null, onConfirm = {})
                            }
                            is PasskeyPhase.Failed -> {
                                Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim, modifier = Modifier.testTag("passkey_problem"))
                                Buttons(confirm = if (job != null && !job.web && phase.message.startsWith("AD ONE could not reach")) "Try again" else null, onConfirm = { vm.checkApp() }, cancel = "Close")
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Details(job: PasskeyJob) {
        Text("Website: ${job.rpId}", style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft, modifier = Modifier.testTag("passkey_site"))
        if (!job.web) Text("Asked by the app ${job.appDisplay}", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        job.create?.let { c ->
            val who = listOf(c.userName, c.displayName.takeIf { it != c.userName }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
            if (who.isNotEmpty()) Text("Account: $who", style = MaterialTheme.typography.bodyMedium, color = AdColors.Text)
        }
        Spacer(Modifier.height(8.dp))
    }

    @Composable
    private fun Busy(text: String) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), color = AdColors.Blue, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(text, color = AdColors.TextDim)
        }
        Buttons(confirm = null, onConfirm = {})
    }

    @Composable
    private fun Buttons(confirm: String?, onConfirm: () -> Unit, cancel: String = "Cancel") {
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { finish() }, modifier = Modifier.testTag("passkey_cancel")) { Text(cancel) }
            if (confirm != null) {
                Spacer(Modifier.width(8.dp))
                Button(onClick = onConfirm, modifier = Modifier.testTag("passkey_confirm")) { Text(confirm) }
            }
        }
    }

    /** Hands the answer (or the standard "no such passkey" / "already registered" error) back to Android, and closes. */
    private fun deliver(outcome: PasskeyOutcome) {
        try {
            val result = Intent()
            when (outcome) {
                is PasskeyOutcome.Created -> PendingIntentHandler.setCreateCredentialResponse(result, CreatePublicKeyCredentialResponse(outcome.json))
                is PasskeyOutcome.AlreadyRegistered -> PendingIntentHandler.setCreateCredentialException(
                    result, CreatePublicKeyCredentialDomException(InvalidStateError(), "A passkey for this account is already in AD ONE."),
                )
                is PasskeyOutcome.Signed -> PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(outcome.json)))
                is PasskeyOutcome.NoPasskey -> PendingIntentHandler.setGetCredentialException(result, NoCredentialException("AD ONE has no passkey for this site."))
            }
            setResult(Activity.RESULT_OK, result)
        } catch (t: Throwable) {
            // Recorded by type and place only; these builders do not put the answer into their messages.
            CrashGuard.record(this, t, "passkey", "The answer could not be handed to Android: cancelled")
        }
        finish()
    }

    companion object {
        const val ACTION = "com.adone.app.action.PASSKEY"
        const val EXTRA_MODE = "adone.passkey.mode"
        const val MODE_CREATE = "create"
        const val MODE_GET = "get"
    }
}
