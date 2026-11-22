package com.adone.app.core.resilience

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.tagsAsIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val DIAGNOSTICS_ROUTE = "diagnostics"

private fun appVersion(context: Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
}.getOrDefault("?")

private fun shareDiagnostics(context: Context) {
    runCatching {
        val text = buildString {
            append(CrashGuard.log(context).asText(appVersion(context)))
            SelfHeal.lastReport(context)?.let { r ->
                append("\nLast self-check: ").append(SelfHeal.stamp(r.at)).append('\n')
                r.steps.forEach { append(if (it.ok) "  ok    " else "  FAIL  ").append(it.name).append(": ").append(it.detail).append('\n') }
            }
        }
        context.startActivity(
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share diagnostics")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/** Shown once after AD ONE recovered from something. Sits above whatever screen is open. */
@Composable
fun RecoveryBanner(onDetails: () -> Unit) {
    val notice by CrashGuard.notice.collectAsStateWithLifecycle()
    val n = notice ?: return
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
        AdCard(Modifier.testTag("recovery_notice").semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(n.text, color = AdColors.Text, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { CrashGuard.consumeNotice(); onDetails() }, modifier = Modifier.testTag("recovery_details")) { Text("Details") }
                TextButton(onClick = { CrashGuard.consumeNotice() }, modifier = Modifier.testTag("recovery_dismiss")) { Text("OK") }
            }
        }
    }
}

/**
 * The screen AD ONE opens on when it could not recover by itself. It uses no database, no settings and no
 * feature code, so it works even when those are what is broken.
 */
@Composable
fun SafeModeScreen(storageAvailable: Boolean) {
    val context = LocalContext.current
    val reason = remember { CrashGuard.safeModeReason(context) }
    var copies by remember { mutableStateOf(DatabaseGuard.copies(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf<SafetyCopy?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    fun retry() { CrashGuard.leaveSafeMode(context); FaultInjector.clear(context); CrashGuard.restartProcess() }

    Column(
        Modifier.fillMaxSize().background(AdColors.Black).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("AD ONE is in safe mode", style = MaterialTheme.typography.headlineSmall, color = AdColors.Text, modifier = Modifier.testTag("safe_mode_title").semantics { heading() })
        Text(
            (reason.ifBlank { "AD ONE could not start normally." }) +
                " Nothing has been deleted. Reminders keep working. Choose how to continue.",
            color = AdColors.TextDim,
        )
        if (!storageAvailable) Text("The app's storage could not be opened on this start.", color = AdColors.Bad)
        message?.let { Text(it, color = AdColors.Bad, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }

        Button(onClick = { retry() }, modifier = Modifier.fillMaxWidth().testTag("safe_retry")) { Text("Try again") }
        Text("Starts AD ONE normally. Use this first: most problems do not come back.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)

        Spacer(Modifier.height(8.dp))
        Text("Go back to a safety copy", style = MaterialTheme.typography.titleSmall, color = AdColors.BlueSoft, modifier = Modifier.semantics { heading() })
        if (copies.isEmpty()) Text("No safety copy exists yet.", color = AdColors.TextDim)
        copies.forEachIndexed { i, c ->
            OutlinedButton(onClick = { confirmRestore = c }, modifier = Modifier.fillMaxWidth().testTag("safe_restore_$i")) {
                Text("Records as of ${SelfHeal.stamp(c.at)}")
            }
        }
        Text("AD ONE keeps the last three daily copies of your records on this phone. Documents, photos and recordings are not affected.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)

        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { shareDiagnostics(context) }, modifier = Modifier.fillMaxWidth().testTag("safe_share")) { Text("Share diagnostics") }
        Text("Error types and code locations only, never your records.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)

        OutlinedButton(onClick = { confirmEmpty = true }, modifier = Modifier.fillMaxWidth().testTag("safe_empty")) { Text("Start with empty records", color = AdColors.Bad) }
        Text("Last resort. The current records file is kept aside on this phone, not deleted; you can then restore a backup file in Settings.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }

    confirmRestore?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Go back to ${SelfHeal.stamp(c.at)}?") },
            text = { Text("Records added or changed after that time will not be in it. The current records file is kept aside, not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    if (DatabaseGuard.restore(context, c)) retry() else { message = "That copy could not be used. Try another one."; copies = DatabaseGuard.copies(context) }
                }, modifier = Modifier.testTag("dialog_confirm")) { Text("Go back") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("Cancel") } },
        )
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Start with empty records?") },
            text = { Text("AD ONE will open with no records. The current file is kept aside on this phone and your backup files are untouched.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    runCatching { DatabaseGuard.setAside(context) }.onFailure { message = "The records file could not be moved." }.onSuccess { retry() }
                }, modifier = Modifier.testTag("dialog_confirm")) { Text("Start empty", color = AdColors.Bad) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
}

/** Settings > Health and diagnostics: what the self-check found, the safety copies, and the local problem journal. */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val live by SelfHeal.last.collectAsStateWithLifecycle()
    val report = live ?: remember { SelfHeal.lastReport(context) }
    var refresh by remember { mutableIntStateOf(0) }
    val copies = remember(refresh, live) { DatabaseGuard.copies(context) }
    val entries = remember(refresh, live) { CrashGuard.log(context).read() }
    var busy by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf<SafetyCopy?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); message = null } }

    fun work(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            message = try { withContext(Dispatchers.IO) { block() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (t: Throwable) { "That did not work. Nothing was changed." } finally { busy = false }
            refresh++
        }
    }

    ScreenScaffold(title = "Health and diagnostics", onBack = onBack, snackbar = snackbar) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { SectionHeader("Self-check") }
            item {
                AdCard(Modifier.testTag("diag_selfcheck")) {
                    if (report == null) Text("Not run yet.", color = AdColors.TextDim) else {
                        Text(
                            if (report.allOk) "Everything is in order" else "Needs attention",
                            color = if (report.allOk) AdColors.Good else AdColors.Bad, style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("diag_status"),
                        )
                        Text("Checked ${SelfHeal.stamp(report.at)}", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(8.dp))
                        report.steps.forEach { s ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(if (!s.ok) "Problem" else if (s.repaired) "Repaired" else "OK", color = if (!s.ok) AdColors.Bad else if (s.repaired) AdColors.Blue else AdColors.Good, modifier = Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelLarge)
                                Column { Text(s.name, color = AdColors.Text); Text(s.detail, color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            work {
                                SelfHeal.run(context, container.db, null, listOf("Reminders" to { container.reminderCenter.rescheduleAll(); "Alarms rebuilt from your records" }, "Scheduled jobs" to { container.workScheduler.ensureScheduled(); "In place" }))
                                "Self-check finished"
                            }
                        },
                        enabled = !busy, modifier = Modifier.testTag("diag_run"),
                    ) { Text("Check now") }
                }
            }

            item { SectionHeader("Safety copies") }
            item {
                AdCard {
                    Text("AD ONE checks the records file every time it starts and keeps the last three daily copies on this phone. If the file is ever damaged, the newest good copy is put back automatically.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    if (copies.isEmpty()) Text("No copy yet.", color = AdColors.TextDim)
                    copies.forEachIndexed { i, c ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(SelfHeal.stamp(c.at), color = AdColors.Text, modifier = Modifier.testTag("diag_copy_$i"))
                                Text("${c.bytes / 1024} KB", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                val go = { confirmRestore = c }
                                if (!BiometricAuth.canAuthenticate(context)) go() else BiometricAuth.prompt(context, "Go back to a safety copy", "Confirm it is you") { ok, err -> if (ok) go() else if (err != null) message = err }
                            }, enabled = !busy, modifier = Modifier.testTag("diag_restore_$i")) { Text("Go back to this") }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { work { if (DatabaseGuard.snapshot(context, container.db) != null) "Safety copy made" else "The safety copy could not be made" } },
                        enabled = !busy, modifier = Modifier.testTag("diag_snapshot"),
                    ) { Text("Make a copy now") }
                    Text("These copies protect against a damaged file, not a lost phone. Keep using Back up now for that.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }

            item { SectionHeader("Problems AD ONE handled") }
            if (entries.isEmpty()) item { Text("None recorded.", color = AdColors.TextDim, modifier = Modifier.testTag("diag_no_problems")) }
            items(entries.take(20)) { e ->
                AdCard(Modifier.testTag("diag_entry")) {
                    Text("${SelfHeal.stamp(e.at)} · ${e.where.ifBlank { "app" }}", color = AdColors.Text)
                    Text(e.outcome, color = AdColors.Blue, style = MaterialTheme.typography.bodySmall)
                    Text(e.error.substringAfterLast('.') + if (e.message.isNotBlank()) ": ${e.message}" else "", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { shareDiagnostics(context) }, modifier = Modifier.testTag("diag_share")) { Text("Share diagnostics") }
                    if (entries.isNotEmpty()) TextButton(onClick = { CrashGuard.log(context).clear(); refresh++ }, modifier = Modifier.testTag("diag_clear")) { Text("Clear list") }
                }
            }
            item { Text("This list stays on your phone. It holds error types and code locations, never your records, and is sent nowhere unless you share it.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    confirmRestore?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Go back to ${SelfHeal.stamp(c.at)}?") },
            text = { Text("Records added or changed after that time will not be in it. The current records file is kept aside, not deleted. AD ONE will restart.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    // The database must be closed before its file is replaced; the process restarts right after.
                    val ok = runCatching { container.db.close(); DatabaseGuard.restore(context, c) }.getOrDefault(false)
                    if (ok) CrashGuard.restartProcess() else { message = "That copy could not be used."; CrashGuard.restartProcess() }
                }, modifier = Modifier.testTag("dialog_confirm")) { Text("Go back") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("Cancel") } },
        )
    }
}

/**
 * Deliberate failures for testing the guard. Works only in a debuggable build:
 * `adb shell am start -n com.adone.app/.MainActivity --es adone.fault <kind>`.
 */
object FaultInjector {
    private const val KEY_LOOP = "debug_fault_loop"
    val composeFault = mutableStateOf(false)

    private fun deep(n: Int): Int = deep(n + 1) + 1

    private fun debuggable(context: Context) = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun clear(context: Context) { runCatching { context.getSharedPreferences("resilience", Context.MODE_PRIVATE).edit().remove(KEY_LOOP).commit() } }

    /** Called while the main screen is being built: throws when a composition fault was requested. */
    fun checkComposition(context: Context) {
        if (!debuggable(context)) return
        if (composeFault.value) { composeFault.value = false; error("Injected composition fault") }
        if (context.getSharedPreferences("resilience", Context.MODE_PRIVATE).getBoolean(KEY_LOOP, false)) error("Injected start-up fault")
    }

    fun fire(context: Context, kind: String?) {
        if (kind == null || !debuggable(context)) return
        when (kind) {
            "main" -> android.os.Handler(android.os.Looper.getMainLooper()).post { error("Injected main-thread fault") }
            "compose" -> composeFault.value = true
            "loop" -> { context.getSharedPreferences("resilience", Context.MODE_PRIVATE).edit().putBoolean(KEY_LOOP, true).commit(); composeFault.value = true }
            "thread" -> Thread { error("Injected background-thread fault") }.start()
            "coroutine" -> kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { error("Injected coroutine fault") }
            "oom" -> Thread { throw OutOfMemoryError("Injected out-of-memory") }.start()
            "stack" -> android.os.Handler(android.os.Looper.getMainLooper()).post { deep(0) }
        }
    }
}
