package com.adone.app.feature.vault.autofill

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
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
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.VaultFormErrors
import com.adone.app.feature.vault.domain.VaultHistory
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultPayload
import com.adone.app.feature.vault.domain.VaultValidation
import com.adone.app.feature.vault.ui.MASK
import com.adone.app.feature.vault.ui.VaultEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * The login being saved. Username and password exist only here, in memory: they are taken once from
 * [AutofillPendingSaves] when this model is created, never put into saved instance state, and dropped when the
 * item is written or the screen goes away. After process death there is nothing to restore and the screen closes.
 */
internal class AutofillSaveViewModel(
    repo: VaultRepository,
    private val links: AutofillLinkStore,
    pending: PendingSave?,
    val app: AppIdentity?,
) : AutofillVaultViewModel(repo) {
    val target: AutofillTarget? = pending?.target
    private var password: String = pending?.takePassword().orEmpty()

    /** False when the screen was reopened without its pending login (process restart, or opened twice). */
    val hasWork: Boolean get() = target != null && app != null && (password.isNotEmpty() || done != null)

    var title by mutableStateOf(defaultTitle())
        private set
    var username by mutableStateOf(pending?.username.orEmpty())
        private set
    var errors by mutableStateOf(VaultFormErrors())
        private set
    var saving by mutableStateOf(false)
        private set

    /** Set once the item is written: the message to show while closing. */
    var done by mutableStateOf<String?>(null)
        private set

    private fun defaultTitle(): String {
        val host = target?.webHost
        val name = if (host != null) WebDomains.registrableDomain(host) ?: host else app?.label.orEmpty().ifEmpty { target?.packageName.orEmpty() }
        return name.take(VaultValidation.MAX_TITLE)
    }

    /** The website stored with a new login: the page's own host. Null for an app (apps are linked, not given a made-up address). */
    val website: String?
        get() {
            val t = target ?: return null
            val host = t.webHost ?: return null
            return (if (t.insecure) "http" else "https") + "://" + host
        }

    fun editTitle(value: String) { repo.touch(); title = value }
    fun editUsername(value: String) { repo.touch(); username = value }

    /** The login already stored for the same site (or linked to the same app) with the same username, if any. */
    fun existing(logins: List<VaultEntry>): VaultEntry? {
        val t = target ?: return null
        val host = t.webHost
        val candidates = if (host != null) {
            logins.filter { LoginMatcher.sameSite(host, it.payload.urls) }
        } else {
            val ids = try { links.linked(t.packageName, app?.certSha256) } catch (e: Throwable) { emptyList() }
            logins.filter { it.id in ids }
        }
        val name = username.trim()
        return candidates.firstOrNull { it.payload.username.trim().equals(name, ignoreCase = true) }
    }

    /** True when [entry] already holds exactly this password, so there is nothing to do. */
    fun sameAs(entry: VaultEntry): Boolean = entry.payload.password == password

    /**
     * Writes through the same path as the vault form: normalise, validate, password history, then
     * `VaultRepository.save` (encrypt + upsert). An existing login gets its password replaced instead of a duplicate.
     */
    fun save(logins: List<VaultEntry>) {
        val t = target ?: return
        if (saving || done != null || password.isEmpty()) return
        repo.touch()
        val now = System.currentTimeMillis()
        val current = existing(logins)
        val id: String
        val payload: VaultPayload
        if (current != null) {
            // Only the password changes; everything else of the stored item is written back untouched.
            val problem = VaultValidation.validate(VaultKinds.LOGIN, VaultPayload(title = "-", password = password)).password
            errors = VaultFormErrors(password = problem)
            if (problem != null) return
            id = current.id
            payload = VaultHistory.onSave(current.payload, current.payload.copy(password = password), now)
        } else {
            val next = VaultValidation.normalize(VaultKinds.LOGIN, VaultPayload(title = title, username = username, password = password, urls = listOfNotNull(website)))
            errors = VaultValidation.validate(VaultKinds.LOGIN, next)
            if (!errors.ok) return
            // Same id format as the entity's own default, chosen here so the app link can point at the new item.
            id = UUID.randomUUID().toString()
            payload = VaultHistory.onSave(null, next, now)
        }
        saving = true
        viewModelScope.launch {
            try {
                repo.save(id, VaultKinds.LOGIN, payload)
                if (current == null && t.webHost == null) runCatching { links.link(t.packageName, app?.certSha256, id) }
                password = ""
                done = if (current != null) "Password updated in your AD ONE vault" else "Saved to your AD ONE vault"
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthRequiredException) {
                // What was typed is kept in this model; the screen asks to unlock and Save can be pressed again.
                authExpired("Unlock again to finish saving. Nothing was lost.")
            } catch (e: KeyInvalidatedException) {
                keyLost()
            } catch (e: Throwable) {
                notice = "Could not save the login"
            } finally {
                saving = false
            }
        }
    }

    override fun onCleared() {
        password = ""
        super.onCleared()
    }
}

/**
 * Opened when the user accepts Android's "Save to AD ONE?" after signing in somewhere. Unlocks the vault, shows
 * what will be stored (password masked) and writes it on Save. Offers "Update password" when the login exists.
 *
 * FLAG_SECURE, not exported, excluded from recents, in its own task so it never joins the other app's screens.
 */
class AutofillSaveActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)

        var container: AppContainer? = null
        var token: String? = null
        try {
            if (!CrashGuard.isSafeMode(this)) container = (application as? AdOneApp)?.containerOrNull
            token = intent?.getStringExtra(AutofillExtras.SAVE_TOKEN)
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Save screen could not start: nothing was saved")
        }
        val c = container
        if (c == null || token == null) {
            // The typed login is dropped, not left waiting in memory.
            token?.let { AutofillPendingSaves.expire(it) }
            finish()
            return
        }
        val saveToken: String = token

        setContent {
            // The user's own theme and accent, as in the main app (dark with blue until the settings are read).
            val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AdOneTheme(c, settings?.currencySymbol ?: "₹", settings?.themeMode ?: "dark", settings?.accent ?: "blue") {
                // The factory runs once per screen (not again after rotation): the pending login is claimed exactly once.
                val vm = adViewModel {
                    val pending = AutofillPendingSaves.take(saveToken)
                    AutofillSaveViewModel(
                        VaultRepository(it), AutofillLinkStore(it.appContext), pending,
                        pending?.let { p -> AppIdentity.of(it.appContext, p.target.packageName) },
                    )
                }
                val state by vm.state.collectState()
                val target = vm.target
                val app = vm.app
                if (!vm.hasWork || target == null || app == null) {
                    LaunchedEffect(Unit) {
                        Toast.makeText(applicationContext, "Nothing to save. Sign in again and choose Save.", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    return@AdOneTheme
                }
                val unlock = {
                    BiometricAuth.prompt(this@AutofillSaveActivity, "Unlock vault", "Confirm it is you to save this login in your vault") { ok, error ->
                        if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
                    }
                }
                LaunchedEffect(Unit) {
                    if (!vm.autoPrompted) {
                        vm.autoPrompted = true
                        if (state.deviceSecure && !c.vaultSession.unlocked.value) unlock()
                    }
                }
                val done = vm.done
                LaunchedEffect(done) {
                    if (done != null) {
                        Toast.makeText(applicationContext, done, Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }
                val destination = target.webHost ?: app.display
                AutofillSheet(title = "Save to AD ONE", onBackdropTap = null) {
                    AutofillVaultGate(
                        state = state, notice = vm.notice,
                        lockedText = "Unlock your vault with your fingerprint, face or screen lock to save this login for $destination.",
                        onUnlock = unlock, onCancel = { finish() },
                    ) {
                        SaveForm(vm, state.logins, target, app)
                    }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.SaveForm(vm: AutofillSaveViewModel, logins: List<VaultEntry>, target: AutofillTarget, app: AppIdentity) {
        val webHost = target.webHost
        val username = vm.username
        val existing = remember(logins, username) { vm.existing(logins) }
        val unchanged = existing != null && vm.sameAs(existing)

        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (webHost != null) "Website: $webHost" else "App: ${app.display}",
                style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft,
            )
            if (webHost != null && target.insecure) {
                Text("This page is not encrypted (http). The password you typed there may already have been seen on the network.", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
            }
            target.claimedHost?.let {
                Text("The app says it was showing $it. AD ONE cannot verify that, so the login is linked to the app instead.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            when {
                unchanged -> Text("This login is already in your vault with the same password. There is nothing to save.")
                existing != null -> Text(
                    "\"${existing.payload.title}\" is already saved for this ${if (webHost != null) "website" else "app"} with this username. " +
                        "Its password will be replaced; the old one stays in the item's password history.",
                )
                else -> TextInput(vm.title, vm::editTitle, "Title", error = vm.errors.title, maxLength = VaultValidation.MAX_TITLE)
            }
            TextInput(username, vm::editUsername, "Username", error = vm.errors.username, maxLength = VaultValidation.MAX_FIELD)
            Row {
                Text("Password", color = AdColors.TextDim, modifier = Modifier.width(96.dp))
                // Never shown: the screen only confirms that a password was captured.
                Text(MASK)
            }
            vm.errors.password?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Bad) }
            if (existing == null) {
                vm.website?.let { site ->
                    Row {
                        Text("Website", color = AdColors.TextDim, modifier = Modifier.width(96.dp))
                        Text(site)
                    }
                    vm.errors.url?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Bad) }
                }
                if (webHost == null) {
                    Text(
                        if (app.certSha256 != null) "AD ONE will remember that this login belongs to this app."
                        else "Android does not let AD ONE identify this app, so the login is saved without a link to it.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { finish() }, modifier = Modifier.testTag("autofill_cancel")) { Text(if (unchanged) "Close" else "Cancel") }
            if (!unchanged) {
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.save(logins) }, enabled = !vm.saving, modifier = Modifier.testTag("autofill_save")) {
                    Text(if (existing != null) "Update password" else "Save")
                }
            }
        }
    }
}
