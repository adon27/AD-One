package com.adone.app.feature.aichat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.aichat.domain.DeviceGate
import com.adone.app.feature.aichat.domain.DownloadMachine
import com.adone.app.feature.aichat.domain.DownloadState
import com.adone.app.feature.aichat.domain.ModelCatalog
import com.adone.app.feature.aichat.domain.ModelEntry
import com.adone.app.feature.aichat.domain.ModelTier
import com.adone.app.feature.aichat.engine.LocalLlm

@Composable
fun ModelsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm = adViewModel { ModelsViewModel(it) }
    val states by vm.states.collectState()
    val loaded by (vm.loadedId ?: remember { MutableStateFlow<String?>(null) }).collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(vm.notice) {
        val text = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.notice = null
    }

    ScreenScaffold(title = "Models", onBack = onBack, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 48.dp),
        ) {
            item(key = "intro") {
                Text(
                    "Models run entirely on this phone: once downloaded, chats work offline and nothing is sent anywhere. " +
                        "Main (8B) gives the best answers and needs an 8 GB phone. Mini is small and quick. " +
                        "Files come from Hugging Face and are checked against their published SHA-256 before use.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                Text(
                    "This phone: ${formatGb(vm.totalRam)} RAM · ${formatGb(vm.freeBytes)} free storage",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
                )
                if (!LocalLlm.available) {
                    Text(
                        "This build of AD ONE does not include the on-device engine yet. Models can be downloaded now and used once it is added.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                SwitchRow(
                    "Download on Wi-Fi only", vm.wifiOnly, vm::changeWifiOnly,
                    description = "Models are 1 to 5 GB. Applies to downloads started from now on.",
                    modifier = Modifier.testTag("aichat_wifi_only"),
                )
                if (loaded != null) {
                    TextButton(onClick = vm::unloadNow) { Text("Free memory now (unload the model)") }
                }
            }
            for (tier in ModelTier.entries) {
                item(key = "h_${tier.key}") {
                    SectionHeader(if (tier == ModelTier.MAIN) "Main: offline chat and heavier tasks" else "Mini: quick features")
                }
                items(ModelCatalog.ALL.filter { it.tier == tier }, key = { it.id }) { e ->
                    ModelCard(
                        e = e,
                        state = states[e.id] ?: DownloadState.NotDownloaded,
                        totalRam = vm.totalRam,
                        freeBytes = vm.freeBytes,
                        preferred = vm.preferred == e.id,
                        loaded = loaded == e.id,
                        onDownload = { vm.download(e) },
                        onPause = { vm.pause(e) },
                        onCancel = { vm.cancel(e) },
                        onDelete = { deletingId = e.id },
                        onPrefer = { vm.changePreferred(if (vm.preferred == e.id) null else e.id) },
                        onSource = { if (!ChatActions.open(context, e.pageUrl)) vm.notice = "No browser could open the page." },
                    )
                }
            }
            item(key = "routing") {
                Text(
                    "Chat uses the model you pick, else Main when it is downloaded, else Mini. Quick features use Mini first.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }

    ModelCatalog.byId(deletingId)?.let { e ->
        ConfirmDialog(
            "Delete ${e.name}?", "The ${formatGb(e.bytes)} file is removed from this phone. You can download it again later.",
            onConfirm = { vm.delete(e); deletingId = null }, onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun ModelCard(
    e: ModelEntry,
    state: DownloadState,
    totalRam: Long,
    freeBytes: Long,
    preferred: Boolean,
    loaded: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onPrefer: () -> Unit,
    onSource: () -> Unit,
) {
    val partial = when (state) {
        is DownloadState.Paused -> state.done
        is DownloadState.Failed -> state.done
        else -> 0L
    }
    val gate = DeviceGate.check(e, totalRam, freeBytes, partial)
    AdCard(Modifier.padding(vertical = 4.dp).testTag("aichat_model_${e.id}")) {
        Text(e.name, style = MaterialTheme.typography.titleSmall)
        Text(
            "${formatGb(e.bytes)} download · needs ${formatGb(e.minRamBytes)}+ RAM · ${e.license}" + if (loaded) " · in memory" else "",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        if (e.note.isNotEmpty()) Text(e.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        TextButton(onClick = onSource, contentPadding = PaddingValues(0.dp)) { Text(e.repo, style = MaterialTheme.typography.labelSmall) }
        if (!gate.offered) {
            Text(gate.reason.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
            return@AdCard
        }
        gate.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn) }

        DownloadMachine.fraction(state)?.let { f ->
            LinearProgressIndicator(progress = { f }, modifier = Modifier.padding(vertical = 6.dp))
        }
        val line = when (state) {
            DownloadState.NotDownloaded -> null
            is DownloadState.Queued -> if (state.waitingForWifi) "Waiting for Wi-Fi…" else "Starting…"
            is DownloadState.Running -> "Downloading ${formatGb(state.done)} of ${formatGb(state.total)}"
            is DownloadState.Paused -> "Paused at ${formatGb(state.done)} of ${formatGb(state.total)}"
            is DownloadState.Verifying -> "Checking the file…"
            DownloadState.Ready -> "Downloaded"
            is DownloadState.Failed -> state.message
        }
        if (line != null) Text(line, style = MaterialTheme.typography.bodySmall, color = if (state is DownloadState.Failed) AdColors.Warn else AdColors.Text)
        if (!gate.canDownload && state !is DownloadState.Ready) Text(gate.reason.orEmpty(), style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            when (state) {
                DownloadState.NotDownloaded -> Button(onClick = onDownload, enabled = gate.canDownload, modifier = Modifier.testTag("aichat_download_${e.id}")) { Text("Download") }
                is DownloadState.Queued, is DownloadState.Running -> {
                    OutlinedButton(onClick = onPause) { Text("Pause") }
                    TextButton(onClick = onCancel) { Text("Cancel", color = AdColors.Bad) }
                }
                is DownloadState.Paused, is DownloadState.Failed -> {
                    Button(onClick = onDownload, enabled = gate.canDownload) { Text(if (state is DownloadState.Paused) "Resume" else "Try again") }
                    TextButton(onClick = onCancel) { Text("Cancel", color = AdColors.Bad) }
                }
                is DownloadState.Verifying -> Unit
                DownloadState.Ready -> {
                    RadioButton(selected = preferred, onClick = onPrefer)
                    Text("Use for chat", modifier = Modifier.weight(1f))
                    TextButton(onClick = onDelete) { Text("Delete", color = AdColors.Bad) }
                }
            }
        }
    }
}
