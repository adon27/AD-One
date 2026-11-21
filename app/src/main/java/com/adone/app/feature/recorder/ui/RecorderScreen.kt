package com.adone.app.feature.recorder.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.adone.app.core.database.entity.Recording
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.recorder.RecorderService
import com.adone.app.feature.recorder.RecorderState
import com.adone.app.feature.recorder.RecorderStatus
import com.adone.app.feature.recorder.data.RecorderRepository
import com.adone.app.feature.recorder.domain.RecFormat
import com.adone.app.feature.recorder.domain.RecMath
import com.adone.app.feature.recorder.domain.RecNames
import com.adone.app.feature.recorder.domain.RecPreset
import com.adone.app.feature.recorder.domain.RecSource
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@Composable
fun RecorderScreen(onBack: () -> Unit) {
    val vm = adViewModel { RecorderViewModel(RecorderRepository(it)) }
    val state by vm.state.collectState()
    val service by RecorderService.state.collectState()
    val message by vm.message.collectState()
    val busy by vm.busy.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var presetName by rememberSaveable { mutableStateOf(RecPreset.HIGH.name) }
    var sourceName by rememberSaveable { mutableStateOf(RecSource.DEFAULT.name) }
    var micDenied by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var playingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var namingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var exportingId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }

    val preset = RecPreset.byName(presetName)
    val source = RecSource.byName(sourceName)
    val unprocessedSupported = remember { RecorderService.unprocessedSupported(context) }

    fun begin() {
        // The button is disabled when storage is too low, and the service checks again before it opens the microphone.
        micDenied = false
        RecorderService.clearNotice()
        RecorderService.start(context, preset, source)
    }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Only the microphone is required; the notification permission just makes the controls visible.
        if (result[Manifest.permission.RECORD_AUDIO] == true || RecorderService.hasMicPermission(context)) {
            micDenied = false
            begin()
        } else {
            micDenied = true
        }
    }
    val exportWav = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(RecFormat.mime(RecFormat.WAV))) { uri ->
        val rec = state.recordings.firstOrNull { it.id == exportingId }
        if (uri != null && rec != null) vm.export(rec, uri)
        exportingId = null
    }
    val exportAac = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(RecFormat.mime(RecFormat.AAC))) { uri ->
        val rec = state.recordings.firstOrNull { it.id == exportingId }
        if (uri != null && rec != null) vm.export(rec, uri)
        exportingId = null
    }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }
    // A finished recording is already saved under a default name; offer to name it.
    LaunchedEffect(service.lastSavedId) {
        service.lastSavedId?.let { namingId = it; RecorderService.clearLastSaved() }
    }

    ScreenScaffold(title = "Voice Recorder", onBack = onBack, snackbar = snackbar) { padding ->
        if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
        val visible = remember(state.recordings, query) { state.recordings.filter { RecNames.matches(query, it.title, it.note) } }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = 32.dp),
        ) {
            item(key = "recorder") {
                RecorderCard(
                    service = service, preset = preset, source = source, freeBytes = state.freeBytes,
                    unprocessedSupported = unprocessedSupported, micDenied = micDenied,
                    onPreset = { presetName = it.name }, onSource = { sourceName = it.name },
                    onRecord = {
                        if (RecorderService.hasMicPermission(context)) begin()
                        else permissions.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS))
                    },
                    onPause = { RecorderService.pause(context) }, onResume = { RecorderService.resume(context) },
                    onStop = { RecorderService.stop(context) }, onDiscard = { confirmDiscard = true },
                    onDismissNotice = { RecorderService.clearNotice() },
                )
            }
            item(key = "library_header") { SectionHeader("Library (${state.recordings.size})") }
            if (busy) item(key = "busy") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp), color = AdColors.Blue, trackColor = AdColors.Surface2) }
            if (state.recordings.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.Filled.Mic, "No recordings yet", "Recordings you make are kept privately inside AD ONE until you share or export them.") }
            } else {
                item(key = "search") { TextInput(query, { query = it }, "Search recordings", maxLength = 80) }
                if (visible.isEmpty()) {
                    item(key = "no_match") { Text("No recordings match your search.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 24.dp)) }
                }
                items(visible, key = { it.id }) { rec ->
                    ListRow(
                        title = rec.title,
                        subtitle = listOf(
                            RecMath.formatElapsed(rec.durationMs), RecMath.describe(rec.format, rec.sampleRate, rec.channels),
                            RecMath.formatSize(rec.sizeBytes), Dates.formatDateTime(rec.createdAt),
                        ).joinToString(" · ") + if (rec.note.isBlank()) "" else "\n${rec.note}",
                        leading = { Icon(Icons.Filled.PlayArrow, contentDescription = "Play", tint = AdColors.Blue) },
                        onClick = { playingId = rec.id }, onEdit = { editingId = rec.id }, onDelete = { deletingId = rec.id },
                        extraMenu = listOf(
                            "Share" to {
                                vm.share(rec) { intent ->
                                    try { context.startActivity(intent) } catch (e: ActivityNotFoundException) { /* the chooser always exists */ }
                                }
                            },
                            "Export to a file" to {
                                exportingId = rec.id
                                val name = RecNames.exportName(rec.title, rec.format)
                                try {
                                    if (rec.format == RecFormat.WAV) exportWav.launch(name) else exportAac.launch(name)
                                } catch (e: ActivityNotFoundException) {
                                    exportingId = null
                                }
                            },
                        ),
                    )
                }
            }
        }
    }

    state.recordings.firstOrNull { it.id == playingId }?.let { rec -> PlayerDialog(rec, vm.fileOf(rec), onClose = { playingId = null }) }
    state.recordings.firstOrNull { it.id == editingId }?.let { rec -> DetailsForm(rec, "Edit recording", vm, onClose = { editingId = null }) }
    state.recordings.firstOrNull { it.id == namingId }?.let { rec -> DetailsForm(rec, "Name this recording", vm, onClose = { namingId = null }) }
    state.recordings.firstOrNull { it.id == deletingId }?.let { rec ->
        ConfirmDialog(
            title = "Delete recording?",
            text = "\"${rec.title}\" and its audio file will be deleted. This cannot be undone.",
            onConfirm = { vm.delete(rec); deletingId = null }, onDismiss = { deletingId = null },
        )
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = "Discard this recording?", text = "The audio recorded so far will be thrown away.", confirmLabel = "Discard",
            onConfirm = { RecorderService.discard(context); confirmDiscard = false }, onDismiss = { confirmDiscard = false },
        )
    }
}

// ───────────────────────── Recorder card ─────────────────────────

@Composable
private fun RecorderCard(
    service: RecorderState, preset: RecPreset, source: RecSource, freeBytes: Long,
    unprocessedSupported: Boolean, micDenied: Boolean,
    onPreset: (RecPreset) -> Unit, onSource: (RecSource) -> Unit,
    onRecord: () -> Unit, onPause: () -> Unit, onResume: () -> Unit, onStop: () -> Unit, onDiscard: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    AdCard {
        if (!service.isActive) {
            Text("Quality", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
            ChipRow(RecPreset.entries, preset, onPreset, label = { it.label })
            Text(preset.description, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            val minutes = RecMath.minutesAvailable(preset, freeBytes)
            Text(
                String.format(Locale.US, "About %.1f MB per minute", RecMath.mbPerMinute(preset)) +
                    " · room for about ${if (minutes >= 120) "${minutes / 60} hours" else "$minutes minutes"}",
                style = MaterialTheme.typography.bodySmall,
                color = if (RecMath.canStart(preset, freeBytes)) AdColors.TextDim else AdColors.Bad,
            )
            if (!RecMath.canStart(preset, freeBytes)) {
                Text("Not enough free storage to record with this preset.", style = MaterialTheme.typography.bodySmall, color = AdColors.Bad)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Dolby Digital is a licensed format and is not part of AD ONE. Lossless WAV keeps every sample; " +
                    "High-quality AAC is the closest compressed equivalent this phone can encode.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            Spacer(Modifier.height(12.dp))
            if (unprocessedSupported) {
                DropdownInput("Input", RecSource.entries, source, onSource, optionLabel = { it.label })
            } else {
                Text("Input: default microphone (this device has no unprocessed input).", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                FilledIconButton(
                    onClick = onRecord,
                    enabled = RecMath.canStart(preset, freeBytes),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = AdColors.Bad, contentColor = AdColors.Black),
                    modifier = Modifier.size(88.dp).testTag("record_start"),
                ) { Icon(Icons.Filled.Mic, contentDescription = "Start recording", modifier = Modifier.size(40.dp)) }
                Spacer(Modifier.height(8.dp))
                Text("Tap to record. Recording continues with the screen off.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            if (micDenied) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Microphone access was not allowed, so nothing can be recorded. You can still play, share and manage " +
                        "existing recordings. To record, tap the button again or allow the microphone for AD ONE in system settings.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
                )
            }
        } else {
            val paused = service.status == RecorderStatus.PAUSED
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (paused) "Paused" else "Recording", style = MaterialTheme.typography.labelLarge,
                    color = if (paused) AdColors.Warn else AdColors.Bad,
                )
                Text(
                    RecMath.formatElapsed(service.elapsedMs),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("record_timer"),
                )
                Text(RecMath.describe(service.format, service.sampleRate, service.channels), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Spacer(Modifier.height(12.dp))
                LevelHistory(service)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (paused) "Level: paused" else String.format(Locale.US, "Level: %.0f dB", service.peakDb),
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledIconButton(
                        onClick = if (paused) onResume else onPause,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = AdColors.Surface2, contentColor = AdColors.Text),
                        modifier = Modifier.size(64.dp).testTag("record_pause"),
                    ) {
                        Icon(
                            if (paused) Icons.Filled.Mic else Icons.Filled.Pause,
                            contentDescription = if (paused) "Resume recording" else "Pause recording", modifier = Modifier.size(30.dp),
                        )
                    }
                    FilledIconButton(
                        onClick = onStop,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = AdColors.Bad, contentColor = AdColors.Black),
                        modifier = Modifier.size(88.dp).testTag("record_stop"),
                    ) { Icon(Icons.Filled.Stop, contentDescription = "Stop and save recording", modifier = Modifier.size(40.dp)) }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onDiscard) { Text("Discard", color = AdColors.Bad) }
            }
        }
        service.notice?.let { notice ->
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(notice, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismissNotice) { Text("OK") }
            }
        }
    }
}

/** Scrolling bar graph of the last few seconds of input level. */
@Composable
private fun LevelHistory(service: RecorderState) {
    val levels = remember { mutableStateListOf<Float>() }
    val recording = service.status == RecorderStatus.RECORDING
    LaunchedEffect(recording) {
        while (recording) {
            delay(100)
            levels.add(RecorderService.state.value.peak)
            if (levels.size > 64) levels.removeAt(0)
        }
    }
    val percent = (service.peak * 100).toInt()
    Canvas(
        Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = if (recording) "Input level $percent percent" else "Input level meter, paused" },
    ) {
        val slots = 64
        val slot = size.width / slots
        val offset = slots - levels.size
        levels.forEachIndexed { i, v ->
            val h = (v.coerceIn(0f, 1f) * size.height).coerceAtLeast(2f)
            drawRoundRect(
                color = if (v > 0.95f) AdColors.Bad else AdColors.Blue,
                topLeft = Offset((offset + i) * slot + slot * 0.2f, (size.height - h) / 2f),
                size = Size(slot * 0.6f, h),
                cornerRadius = CornerRadius(3f, 3f),
            )
        }
    }
}

// ───────────────────────── Details form ─────────────────────────

@Composable
private fun DetailsForm(rec: Recording, heading: String, vm: RecorderViewModel, onClose: () -> Unit) {
    var title by rememberSaveable(rec.id) { mutableStateOf(rec.title) }
    var note by rememberSaveable(rec.id) { mutableStateOf(rec.note) }
    var errors by remember { mutableStateOf(RecordingFormErrors()) }
    FormDialog(
        title = heading, onDismiss = onClose,
        onSave = {
            errors = vm.saveDetails(rec, title, note)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(title, { title = it }, "Name", error = errors.title, maxLength = RecNames.MAX_TITLE)
        TextInput(note, { note = it }, "Note", error = errors.note, singleLine = false, minLines = 2, maxLength = 1000)
        Text(
            "${RecMath.formatElapsed(rec.durationMs)} · ${RecMath.describe(rec.format, rec.sampleRate, rec.channels)} · ${RecMath.formatSize(rec.sizeBytes)}",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}

// ───────────────────────── Player ─────────────────────────

/** Thin wrapper around MediaPlayer whose observable fields drive the player UI. */
private class PlayerHolder(file: File) {
    var ready by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var positionMs by mutableIntStateOf(0)
    var durationMs by mutableIntStateOf(0)
    var speed by mutableFloatStateOf(1f)
    private val player = MediaPlayer()

    init {
        try {
            player.setOnPreparedListener { durationMs = it.duration.coerceAtLeast(0); ready = true }
            player.setOnCompletionListener { playing = false; positionMs = durationMs }
            player.setOnErrorListener { _, _, _ -> failed = true; playing = false; true }
            player.setDataSource(file.absolutePath)
            player.prepareAsync()
        } catch (e: Exception) {
            failed = true
        }
    }

    fun play() {
        if (!ready || failed) return
        try {
            if (positionMs >= durationMs - 50) { player.seekTo(0); positionMs = 0 }
            player.start()
            // Speed is applied after start(): setting it on a paused player would start playback by itself.
            player.playbackParams = player.playbackParams.setSpeed(speed)
            playing = true
        } catch (e: Exception) {
            failed = true
        }
    }

    fun pause() {
        runCatching { if (player.isPlaying) player.pause() }
        playing = false
    }

    fun seekTo(ms: Int) {
        if (!ready) return
        val target = ms.coerceIn(0, durationMs)
        runCatching { player.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST) }
        positionMs = target
    }

    fun changeSpeed(value: Float) {
        speed = value
        if (playing) runCatching { player.playbackParams = player.playbackParams.setSpeed(value) }
    }

    fun tick() {
        if (playing) positionMs = runCatching { player.currentPosition }.getOrDefault(positionMs)
    }

    fun release() { runCatching { player.release() } }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
private fun PlayerDialog(rec: Recording, file: File?, onClose: () -> Unit) {
    FormDialog(title = rec.title, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        if (file == null) {
            Text("The audio file for this recording is missing from storage.", color = AdColors.Bad)
            return@FormDialog
        }
        val holder = remember(rec.id) { PlayerHolder(file) }
        DisposableEffect(holder) { onDispose { holder.release() } }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { holder.pause() }
        LaunchedEffect(holder.playing) {
            while (holder.playing) { holder.tick(); delay(200) }
        }
        var dragging by remember { mutableStateOf<Float?>(null) }

        Text(
            "${RecMath.describe(rec.format, rec.sampleRate, rec.channels)} · ${RecMath.formatSize(rec.sizeBytes)} · ${Dates.formatDateTime(rec.createdAt)}",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        if (rec.note.isNotBlank()) Text(rec.note, style = MaterialTheme.typography.bodyMedium)
        when {
            holder.failed -> Text("This recording cannot be played. The file may be damaged.", color = AdColors.Bad)
            !holder.ready -> Text("Preparing…", color = AdColors.TextDim)
            else -> {
                val shown = dragging ?: holder.positionMs.toFloat()
                Slider(
                    value = shown.coerceIn(0f, holder.durationMs.toFloat().coerceAtLeast(1f)),
                    onValueChange = { dragging = it },
                    onValueChangeFinished = { dragging?.let { holder.seekTo(it.toInt()) }; dragging = null },
                    valueRange = 0f..holder.durationMs.toFloat().coerceAtLeast(1f),
                    modifier = Modifier.fillMaxWidth().testTag("player_seek").semantics { contentDescription = "Playback position" },
                )
                Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
                    Text(RecMath.formatElapsed(shown.toLong()), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.weight(1f))
                    Text(RecMath.formatElapsed(holder.durationMs.toLong()), style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { holder.seekTo(holder.positionMs - 10_000) }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Filled.Replay10, contentDescription = "Back 10 seconds", modifier = Modifier.size(32.dp))
                    }
                    Spacer(Modifier.width(16.dp))
                    FilledIconButton(
                        onClick = { if (holder.playing) holder.pause() else holder.play() },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = AdColors.Blue, contentColor = AdColors.Black),
                        modifier = Modifier.size(72.dp).testTag("player_toggle"),
                    ) {
                        Icon(
                            if (holder.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (holder.playing) "Pause" else "Play", modifier = Modifier.size(36.dp),
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    IconButton(onClick = { holder.seekTo(holder.positionMs + 10_000) }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Filled.Forward10, contentDescription = "Forward 10 seconds", modifier = Modifier.size(32.dp))
                    }
                }
                Text("Speed", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                ChipRow(SPEEDS, holder.speed, { holder.changeSpeed(it) }, label = { if (it == 1f) "1x" else "${it.toString().trimEnd('0').trimEnd('.')}x" })
            }
        }
    }
}
