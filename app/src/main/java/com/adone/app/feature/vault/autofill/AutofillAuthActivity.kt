package com.adone.app.feature.vault.autofill

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.Presentations
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adone.app.AdOneApp
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AdOneTheme
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.VaultFilter
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.domain.VaultValidation
import com.adone.app.feature.vault.ui.VaultEntry

/** Adds the app links to the shared vault model. Lives across rotation; the decrypted list is dropped on every lock. */
internal class AutofillPickerViewModel(repo: VaultRepository, private val links: AutofillLinkStore) : AutofillVaultViewModel(repo) {
    /** Ids of the logins the user linked to [app], oldest links to deleted items removed on the way. */
    fun linkedIds(app: AppIdentity, existing: List<VaultEntry>): List<String> = try {
        val ids = existing.mapTo(HashSet()) { it.id }
        // Only LOGIN items are loaded here, and only they can be linked, so an id that is missing was deleted.
        links.prune(app.packageName, app.certSha256, ids)
        links.linked(app.packageName, app.certSha256).filter { it in ids }
    } catch (t: Throwable) {
        emptyList()
    }

    fun rememberApp(app: AppIdentity, itemId: String) {
        try {
            links.link(app.packageName, app.certSha256, itemId)
        } catch (t: Throwable) {
            notice = "This app could not be remembered."
        }
    }
}

/**
 * Opened by the "Fill from AD ONE vault" entry inside another app. Unlocks the vault the way the vault screen
 * does (system prompt: fingerprint, face or screen lock), shows the logins that belong to the page or app, and
 * hands the chosen one back to Android, which types it in.
 *
 * Phishing resistance lives here:
 *  - a web page only gets logins saved for its own site (see [WebDomains]);
 *  - an app only gets logins the user linked to that exact package and signing certificate;
 *  - anything else can be searched for, but is filled only after a confirmation that names the destination.
 *
 * The window is FLAG_SECURE, not exported, kept out of recents, and returns RESULT_CANCELED unless a login was chosen.
 */
class AutofillAuthActivity : FragmentActivity() {
    private var usernameId: AutofillId? = null
    private var passwordId: AutofillId? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Before any content exists: no screenshots, no screen recording, blank in recents.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setRecentsScreenshotEnabled(false)
        setResult(Activity.RESULT_CANCELED)

        var container: AppContainer? = null
        var target: AutofillTarget? = null
        var app: AppIdentity? = null
        try {
            if (!CrashGuard.isSafeMode(this)) container = (application as? AdOneApp)?.containerOrNull
            val pkg = intent?.getStringExtra(AutofillExtras.PACKAGE).orEmpty()
            usernameId = intent?.getParcelableExtra(AutofillExtras.USERNAME_ID, AutofillId::class.java)
            passwordId = intent?.getParcelableExtra(AutofillExtras.PASSWORD_ID, AutofillId::class.java)
            if (pkg.isNotEmpty() && pkg != packageName && (usernameId != null || passwordId != null)) {
                target = AutofillTarget(pkg, intent?.getStringExtra(AutofillExtras.WEB_DOMAIN).orEmpty(), intent?.getStringExtra(AutofillExtras.WEB_SCHEME).orEmpty())
                app = AppIdentity.of(this, pkg)
            }
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "autofill", "Fill screen could not start: cancelled")
        }
        val c = container
        val to = target
        val identity = app
        if (c == null || to == null || identity == null) {
            finish()
            return
        }

        setContent {
            // The user's own theme and accent, as in the main app (dark with blue until the settings are read).
            val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            AdOneTheme(c, settings?.currencySymbol ?: "₹", settings?.themeMode ?: "dark", settings?.accent ?: "blue") {
                val vm = adViewModel { AutofillPickerViewModel(VaultRepository(it), AutofillLinkStore(it.appContext)) }
                val state by vm.state.collectState()
                val unlock = {
                    BiometricAuth.prompt(this@AutofillAuthActivity, "Unlock vault", "Confirm it is you to fill a login from your vault") { ok, error ->
                        if (ok) vm.onAuthenticated() else if (error != null) vm.showNotice(error)
                    }
                }
                LaunchedEffect(Unit) {
                    if (!vm.autoPrompted) {
                        vm.autoPrompted = true
                        // Asked of the session itself: the collected state is still its "locked" starting value at this point.
                        if (state.deviceSecure && !c.vaultSession.unlocked.value) unlock()
                    }
                }
                AutofillSheet(title = "Fill from AD ONE", onBackdropTap = { finish() }) {
                    AutofillVaultGate(
                        state = state, notice = vm.notice,
                        lockedText = "Unlock your vault with your fingerprint, face or screen lock to choose a login for " + destination(to, identity) + ".",
                        onUnlock = unlock, onCancel = { finish() },
                    ) {
                        Picker(vm, state, to, identity)
                    }
                }
            }
        }
    }

    private fun destination(target: AutofillTarget, app: AppIdentity): String = target.webHost ?: app.display

    @Composable
    private fun ColumnScope.Picker(vm: AutofillPickerViewModel, state: AutofillVaultState, target: AutofillTarget, app: AppIdentity) {
        val logins = state.logins
        val webHost = target.webHost
        // Ids only in saved state; the query is not saved (it could be part of a username).
        var confirmId by rememberSaveable { mutableStateOf<String?>(null) }
        var rememberChoice by rememberSaveable { mutableStateOf(true) }
        var query by remember { mutableStateOf("") }

        val hits = remember(logins, webHost) {
            if (webHost == null) emptyList() else LoginMatcher.forWeb(webHost, target.webScheme, logins.map { LoginRef(it.id, it.payload.urls) })
        }
        val linked = remember(logins) { if (webHost == null) vm.linkedIds(app, logins) else emptyList() }
        val matchingIds = if (webHost != null) hits.map { it.id } else linked
        val matching = remember(logins, matchingIds) { matchingIds.mapNotNull { id -> logins.firstOrNull { it.id == id } } }
        val others = remember(logins, matchingIds, query) {
            val filter = VaultFilter(query = query)
            logins.filter { it.id !in matchingIds && VaultValidation.matches(VaultKinds.LOGIN, it.payload, filter) }
        }
        // With matches on screen the rest of the vault stays out of the way until the user searches for it.
        val showOthers = matching.isEmpty() || query.isNotBlank()

        LaunchedEffect(state.unlocked) {
            if (!state.unlocked) { confirmId = null; query = "" }
        }

        Text(
            if (webHost != null) "Website: $webHost" else "App: ${app.display}",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.BlueSoft,
        )
        if (webHost != null && target.insecure) {
            Text(
                "This page is not encrypted (http). Anything filled here can be read on the network.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
            )
        }
        target.claimedHost?.let {
            Text(
                "The app says it is showing $it. AD ONE cannot verify that, so logins are matched to the app, not to that address.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        }
        Spacer(Modifier.height(8.dp))

        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            if (logins.isEmpty()) {
                item(key = "empty") {
                    Text("Your vault has no logins yet. Add them in AD ONE, or sign in here and choose Save when Android offers it.", color = AdColors.TextDim)
                }
            } else {
                if (matching.isNotEmpty()) {
                    item(key = "matching_header") { SectionHeader(if (webHost != null) "Saved for this website" else "Linked to this app") }
                    items(matching, key = { "m_" + it.id }) { entry ->
                        val hit = hits.firstOrNull { it.id == entry.id }
                        val downgraded = hit?.downgraded == true
                        LoginRow(entry, tag = "autofill_match") {
                            vm.touch()
                            // A login saved for https going into a plain http page is still asked about.
                            if (downgraded) confirmId = entry.id else deliver(vm, entry)
                        }
                        if (downgraded) {
                            Text(
                                "Saved for the encrypted (https) site, but this page is plain http.",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                            )
                        }
                    }
                } else {
                    item(key = "none_header") {
                        Text(
                            if (webHost != null) "No login is saved for this website. Pick one below only if you are sure it belongs here."
                            else "No login is linked to this app yet. Pick the right one below; AD ONE can remember it for next time.",
                            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                        )
                    }
                }
                item(key = "search") {
                    Spacer(Modifier.height(8.dp))
                    TextInput(query, { query = it; vm.touch() }, "Search all logins", maxLength = VaultValidation.MAX_TITLE)
                }
                if (showOthers) {
                    item(key = "others_header") { SectionHeader("Other logins (asked before filling)") }
                    if (others.isEmpty()) {
                        item(key = "others_none") { Text("No logins match.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 8.dp)) }
                    }
                    items(others, key = { "o_" + it.id }) { entry ->
                        LoginRow(entry, tag = "autofill_other") { vm.touch(); confirmId = entry.id }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            TextButton(onClick = { finish() }, modifier = Modifier.testTag("autofill_cancel")) { Text("Cancel") }
        }

        logins.firstOrNull { it.id == confirmId }?.let { entry ->
            val isMatch = entry.id in matchingIds
            val canRemember = webHost == null && !isMatch && app.certSha256 != null
            val title = entry.payload.title
            AlertDialog(
                onDismissRequest = { confirmId = null },
                modifier = Modifier.tagsAsIds(),
                containerColor = AdColors.Surface2,
                title = { Text("Fill this login?") },
                text = {
                    Column {
                        Text(
                            if (webHost != null) "Fill \"$title\" into $webHost?"
                            else "Fill \"$title\" into ${app.display}?"
                        )
                        if (!isMatch) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (webHost != null) "This login is NOT saved for $webHost. Check the address: a look-alike site is the usual way passwords are stolen."
                                else "This login has not been used with this app before. Make sure it is the real app.",
                                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
                            )
                        }
                        if (webHost != null && target.insecure) {
                            Spacer(Modifier.height(8.dp))
                            Text("This page is not encrypted (http): the password can be read on the network.", style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                        }
                        if (canRemember) {
                            Spacer(Modifier.height(8.dp))
                            SwitchRow("Remember this app for this login", rememberChoice, { rememberChoice = it }, modifier = Modifier.testTag("autofill_remember"))
                        } else if (webHost == null && !isMatch) {
                            Spacer(Modifier.height(8.dp))
                            Text("Android does not let AD ONE identify this app, so it cannot be remembered and you will be asked each time.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmId = null
                            if (canRemember && rememberChoice) vm.rememberApp(app, entry.id)
                            deliver(vm, entry)
                        },
                        modifier = Modifier.testTag("dialog_confirm"),
                    ) { Text("Fill", color = AdColors.Blue) }
                },
                dismissButton = { TextButton(onClick = { confirmId = null }, modifier = Modifier.testTag("dialog_cancel")) { Text("Cancel") } },
            )
        }
    }

    /** One login. Shows title, username and first website; never the password. The test tag is generic on purpose. */
    @Composable
    private fun LoginRow(entry: VaultEntry, tag: String, onClick: () -> Unit) {
        val p = entry.payload
        ListRow(
            title = p.title,
            subtitle = listOf(p.username, p.urls.firstOrNull()?.let { WebDomains.hostOf(it) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
            leading = { Icon(Icons.Filled.Key, contentDescription = null, tint = AdColors.Blue) },
            onClick = onClick,
            modifier = Modifier.testTag(tag),
        )
    }

    /** Returns the chosen login to Android as the result of the locked entry, and closes. */
    private fun deliver(vm: AutofillPickerViewModel, entry: VaultEntry) {
        try {
            val p = entry.payload
            // This row is never shown: the result is marked ephemeral below. It only satisfies the builder, and names nothing.
            val builder = Dataset.Builder(Presentations.Builder().setMenuPresentation(AutofillRows.row(packageName, "AD ONE", "Login")).build())
            var filled = false
            val uid = usernameId
            val pid = passwordId
            // An empty stored value is skipped rather than filled: it must not erase what the user already typed.
            if (uid != null && p.username.isNotEmpty()) {
                builder.setField(uid, Field.Builder().setValue(AutofillValue.forText(p.username)).build())
                filled = true
            }
            if (pid != null && p.password.isNotEmpty()) {
                builder.setField(pid, Field.Builder().setValue(AutofillValue.forText(p.password)).build())
                filled = true
            }
            if (!filled) {
                vm.showNotice("This login has nothing to fill in here.")
                return
            }
            val result = Intent()
                .putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
                // Ephemeral: Android fills it once and does not keep the unlocked values for this screen.
                .putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, true)
            setResult(Activity.RESULT_OK, result)
            finish()
        } catch (t: Throwable) {
            // Recorded by type and place only; the exception of a builder never carries the values.
            CrashGuard.record(this, t, "autofill", "The chosen login could not be handed to Android")
            vm.showNotice("That did not work. Please try again.")
        }
    }
}
