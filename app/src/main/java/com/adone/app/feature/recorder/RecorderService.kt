package com.adone.app.feature.recorder

// ─────────────────────────────────────────────────────────────────────────────────────────────
// PUBLIC STATE FOR OTHER SCREENS (recorder UI, dashboard):
//
//     RecorderService.state : StateFlow<RecorderState>
//
// It is process-wide (lives in the companion object), always has a value, and can be collected
// whether or not the service is running:
//
//     RecorderState(
//         status: RecorderStatus,   // IDLE, RECORDING or PAUSED
//         elapsedMs: Long,          // recorded time so far (pauses excluded)
//         peak: Float,              // current input level 0..1 (meter position, top 60 dB)
//         peakDb: Float,            // the same level in dBFS (-90..0)
//         format: String,           // "WAV" or "AAC" actually in use ("" when idle)
//         sampleRate: Int,          // actually in use, e.g. 48000 or 44100
//         channels: Int,            // actually in use: 2 or 1
//         notice: String?,          // message for the user: fallback used, interruption, error
//         lastSavedId: String?,     // id of the Recording row written by the most recent stop
//         title: String,            // title the recording in progress will be saved under ("" when idle)
//     )
//
// A recording session is running when `RecorderService.state.value.isActive` is true
// (status RECORDING or PAUSED).
// ─────────────────────────────────────────────────────────────────────────────────────────────

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.adone.app.AdOneApp
import com.adone.app.MainActivity
import com.adone.app.R
import com.adone.app.core.database.entity.Recording
import com.adone.app.core.files.FileStore
import com.adone.app.core.reminders.Notifier
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.feature.recorder.domain.RecConfig
import com.adone.app.feature.recorder.domain.RecFormat
import com.adone.app.feature.recorder.domain.RecMath
import com.adone.app.feature.recorder.domain.RecNames
import com.adone.app.feature.recorder.domain.RecPreset
import com.adone.app.feature.recorder.domain.RecSource
import com.adone.app.feature.recorder.domain.WavHeader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class RecorderStatus { IDLE, RECORDING, PAUSED }

/** Snapshot of the recorder, published through [RecorderService.state]. See the top of this file. */
data class RecorderState(
    val status: RecorderStatus = RecorderStatus.IDLE,
    val elapsedMs: Long = 0,
    val peak: Float = 0f,
    val peakDb: Float = RecMath.SILENCE_DB.toFloat(),
    val format: String = "",
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val notice: String? = null,
    val lastSavedId: String? = null,
    /** Title the recording in progress will be saved under ("Recording <date time>"); "" when idle. */
    val title: String = "",
) {
    /** True while a recording session exists (recording or paused). */
    val isActive: Boolean get() = status != RecorderStatus.IDLE
}

/**
 * Foreground service that owns the microphone while recording, so a recording continues with the screen off
 * or the app in the background. It is started only from a visible user action (the record button) after
 * RECORD_AUDIO has been granted, and stops itself as soon as the recording ends.
 */
class RecorderService : Service() {

    companion object {
        private val _state = MutableStateFlow(RecorderState())

        /** Process-wide recorder state. See the top of this file for the shape. */
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        const val CHANNEL_ID = "recorder"
        private const val NOTIFICATION_ID = 0x5EC0
        private const val ACTION_START = "com.adone.app.recorder.START"
        private const val ACTION_PAUSE = "com.adone.app.recorder.PAUSE"
        private const val ACTION_RESUME = "com.adone.app.recorder.RESUME"
        private const val ACTION_STOP = "com.adone.app.recorder.STOP"
        private const val ACTION_DISCARD = "com.adone.app.recorder.DISCARD"
        private const val EXTRA_PRESET = "preset"
        private const val EXTRA_SOURCE = "source"

        /** Stop automatically when less than this is free, so the file can still be finalised. */
        private const val LOW_SPACE_BYTES = 20L * 1024 * 1024

        private fun intent(context: Context, action: String) = Intent(context, RecorderService::class.java).setAction(action)

        fun hasMicPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Whether this device offers the unprocessed (raw) microphone path. */
        fun unprocessedSupported(context: Context): Boolean =
            context.getSystemService(AudioManager::class.java)
                ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"

        /**
         * Starts a recording. Call only from a visible user action with RECORD_AUDIO granted.
         * Returns false (and publishes a notice) when the system refuses to start the service.
         */
        fun start(context: Context, preset: RecPreset, source: RecSource): Boolean = try {
            ContextCompat.startForegroundService(
                context, intent(context, ACTION_START).putExtra(EXTRA_PRESET, preset.name).putExtra(EXTRA_SOURCE, source.name),
            )
            true
        } catch (e: RuntimeException) {
            _state.update { it.copy(notice = "Recording could not be started. Open AD ONE and try again.") }
            false
        }

        private fun send(context: Context, action: String) {
            if (!_state.value.isActive) return
            try {
                context.startService(intent(context, action))
            } catch (e: RuntimeException) {
                // The service is gone (process restarted); there is nothing left to control.
            }
        }

        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)
        fun stop(context: Context) = send(context, ACTION_STOP)
        fun discard(context: Context) = send(context, ACTION_DISCARD)

        /** The UI calls this after it has shown [RecorderState.notice] / handled [RecorderState.lastSavedId]. */
        fun clearNotice() = _state.update { it.copy(notice = null) }
        fun clearLastSaved() = _state.update { it.copy(lastSavedId = null) }
    }

    // ── Capture engines ──

    private interface Engine {
        val config: RecConfig
        fun pause()
        fun resume()
        /** Peak amplitude 0..32768 since the previous call. */
        fun amplitude(): Int
        fun elapsedMs(): Long
        /** True when another app or a call has taken the microphone away from us. */
        fun silenced(): Boolean
        /** True when the capture stopped on its own (device error, size limit). */
        fun ended(): Boolean
        /** Finalises the file. Returns false when nothing usable was written. */
        fun stop(): Boolean
    }

    /** Uncompressed PCM written by hand into a RIFF/WAVE file; the header sizes are patched on stop. */
    private class WavEngine(private val file: File, private val record: AudioRecord, override val config: RecConfig) : Engine {
        @Volatile private var running = true
        @Volatile private var paused = false
        @Volatile private var peak = 0
        @Volatile private var dataBytes = 0L
        @Volatile private var finished = false

        private val thread = Thread({
            try {
                RandomAccessFile(file, "rw").use { raf ->
                    raf.setLength(0)
                    raf.write(WavHeader.build(config.sampleRate, config.channels, RecMath.BITS, 0))
                    val samples = ShortArray(config.sampleRate * config.channels / 20)   // 50 ms
                    val bytes = ByteArray(samples.size * 2)
                    val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    while (running) {
                        if (paused) { Thread.sleep(40); continue }
                        val n = record.read(samples, 0, samples.size)
                        when {
                            n > 0 -> {
                                val p = RecMath.peak(samples, n)
                                if (p > peak) peak = p
                                view.clear()
                                view.put(samples, 0, n)
                                raf.write(bytes, 0, n * 2)
                                dataBytes += n * 2
                                if (dataBytes >= WavHeader.MAX_DATA_BYTES - bytes.size) break   // 4 GB RIFF limit
                            }
                            n < 0 -> break          // device error
                            else -> Thread.sleep(10)
                        }
                    }
                    raf.seek(0)
                    raf.write(WavHeader.build(config.sampleRate, config.channels, RecMath.BITS, dataBytes))
                }
            } catch (e: Throwable) {
                // Disk full or I/O error: whatever was written stays on disk; stop() reports the outcome.
                // Throwable on purpose: anything uncaught on this thread (even OutOfMemoryError) would end the whole app.
            } finally {
                finished = true
            }
        }, "adone-wav-writer").apply { start() }

        override fun pause() { paused = true; runCatching { record.stop() } }
        override fun resume() { runCatching { record.startRecording() }; paused = false }
        override fun amplitude(): Int { val p = peak; peak = 0; return p }
        override fun elapsedMs(): Long = RecMath.pcmDurationMs(dataBytes, config.sampleRate, config.channels)
        override fun silenced(): Boolean = runCatching { record.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
        override fun ended(): Boolean = finished
        override fun stop(): Boolean {
            running = false
            runCatching { record.stop() }
            runCatching { thread.join(3_000) }
            runCatching { record.release() }
            return dataBytes > 0
        }
    }

    /** AAC-LC in an MPEG-4 container through the platform encoder. */
    private class AacEngine(private val recorder: MediaRecorder, override val config: RecConfig) : Engine {
        private var accumulated = 0L
        private var segmentStart = SystemClock.elapsedRealtime()
        private var paused = false
        @Volatile private var failed = false

        init { recorder.setOnErrorListener { _, _, _ -> failed = true } }

        override fun pause() {
            if (paused) return
            runCatching { recorder.pause() }
            accumulated += SystemClock.elapsedRealtime() - segmentStart
            paused = true
        }

        override fun resume() {
            if (!paused) return
            runCatching { recorder.resume() }
            segmentStart = SystemClock.elapsedRealtime()
            paused = false
        }

        override fun amplitude(): Int = if (paused) 0 else runCatching { recorder.maxAmplitude }.getOrDefault(0)
        override fun elapsedMs(): Long = if (paused) accumulated else accumulated + SystemClock.elapsedRealtime() - segmentStart
        override fun silenced(): Boolean = runCatching { recorder.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
        override fun ended(): Boolean = failed
        override fun stop(): Boolean {
            if (!paused) accumulated += SystemClock.elapsedRealtime() - segmentStart
            paused = true
            // stop() throws when no valid audio was produced (for example stopped immediately).
            val ok = runCatching { recorder.stop() }.isSuccess
            runCatching { recorder.release() }
            return ok
        }
    }

    // ── Service state ──

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var engine: Engine? = null
    private var ticker: Job? = null
    private var file: File? = null
    private var preset: RecPreset = RecPreset.HIGH
    private var startedAtWall = 0L
    private var stopping = false

    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private val modeListener = AudioManager.OnModeChangedListener { mode ->
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_CALL_SCREENING
        ) interrupt("Paused because a call started. Tap Resume when it has ended.")
    }

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>?) {
            if (engine?.silenced() == true) interrupt("Paused because another app took the microphone. Tap Resume to continue.")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            when (intent?.action) {
                ACTION_START -> startRecording(RecPreset.byName(intent.getStringExtra(EXTRA_PRESET)), RecSource.byName(intent.getStringExtra(EXTRA_SOURCE)))
                ACTION_PAUSE -> pauseRecording(null)
                ACTION_RESUME -> resumeRecording()
                ACTION_STOP -> stopRecording(discard = false)
                ACTION_DISCARD -> stopRecording(discard = true)
                // Restarted by the system without an intent: there is no recording to continue.
                else -> if (engine == null) stopSelf()
            }
        } catch (e: Throwable) {
            // The audio stack and the notification service can refuse in ways no single catch below names.
            // A command that fails must not take the app down: with no recording open the service ends with a
            // message; with one open it keeps running so the user can still stop and save it.
            if (engine == null && !stopping) fail("Recording could not be started. Please try again.")
        }
        return START_NOT_STICKY
    }

    private fun fail(message: String) {
        _state.value = RecorderState(notice = message)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    @SuppressLint("MissingPermission")
    private fun startRecording(wanted: RecPreset, source: RecSource) {
        if (engine != null || stopping) return
        preset = wanted
        ensureChannel()
        try {
            // Must happen promptly after startForegroundService().
            startForeground(NOTIFICATION_ID, buildNotification(RecorderStatus.RECORDING, 0, ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: RuntimeException) {
            // SecurityException (permission missing) or ForegroundServiceStartNotAllowedException (app not visible).
            fail("Recording can only be started while AD ONE is open and the microphone is allowed.")
            return
        }
        if (!hasMicPermission(this)) { fail("Microphone permission is needed to record."); return }

        val store = (application as AdOneApp).container.fileStore
        if (!RecMath.canStart(wanted, store.dir(FileStore.Area.RECORDINGS).usableSpace)) {
            fail("Not enough free storage to record. Free some space and try again.")
            return
        }
        val target = store.newFile(FileStore.Area.RECORDINGS, RecFormat.extension(wanted.format))
        val sources = buildList {
            if (source == RecSource.UNPROCESSED && unprocessedSupported(this@RecorderService)) add(MediaRecorder.AudioSource.UNPROCESSED)
            add(MediaRecorder.AudioSource.MIC)
        }
        var opened: Engine? = null
        var usedSource = sources.first()
        outer@ for (src in sources) {
            for (cfg in RecMath.fallbacks(wanted)) {
                opened = if (wanted.format == RecFormat.WAV) openWav(target, src, cfg) else openAac(target, src, cfg, wanted)
                if (opened != null) { usedSource = src; break@outer }
            }
        }
        if (opened == null) {
            target.delete()
            fail("The microphone could not be opened. Another app may be using it.")
            return
        }
        engine = opened
        file = target
        startedAtWall = System.currentTimeMillis()

        val notices = listOfNotNull(
            RecMath.fallbackNotice(wanted, opened.config),
            if (source == RecSource.UNPROCESSED && usedSource != MediaRecorder.AudioSource.UNPROCESSED)
                "The unprocessed input is not available on this device; using the default microphone." else null,
        )
        _state.value = RecorderState(
            status = RecorderStatus.RECORDING, format = wanted.format,
            sampleRate = opened.config.sampleRate, channels = opened.config.channels,
            notice = notices.joinToString(" ").ifBlank { null },
            title = RecNames.defaultTitle(Dates.formatDateTime(startedAtWall)),
        )
        runCatching { audioManager.addOnModeChangedListener(mainExecutor, modeListener) }
        runCatching { audioManager.registerAudioRecordingCallback(recordingCallback, mainHandler) }
        startTicker()
    }

    @SuppressLint("MissingPermission")
    private fun openWav(target: File, source: Int, cfg: RecConfig): Engine? {
        val mask = if (cfg.channels >= 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val min = AudioRecord.getMinBufferSize(cfg.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        val record = try {
            AudioRecord(source, cfg.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, cfg.sampleRate * cfg.channels * 2 / 5))
        } catch (e: RuntimeException) {
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return null }
        try {
            record.startRecording()
        } catch (e: RuntimeException) {
            record.release()
            return null
        }
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) { record.release(); return null }
        return WavEngine(target, record, cfg)
    }

    private fun openAac(target: File, source: Int, cfg: RecConfig, wanted: RecPreset): Engine? {
        val recorder = try { MediaRecorder(this) } catch (e: Throwable) { return null }
        return try {
            recorder.setAudioSource(source)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioSamplingRate(cfg.sampleRate)
            recorder.setAudioChannels(cfg.channels)
            // A mono fallback of a stereo preset needs roughly half the bits for the same quality.
            recorder.setAudioEncodingBitRate(if (cfg.channels < wanted.channels) maxOf(wanted.bitrate / 2, 96_000) else wanted.bitrate)
            recorder.setOutputFile(target.absolutePath)
            recorder.prepare()
            recorder.start()
            AacEngine(recorder, cfg)
        } catch (e: Throwable) {
            runCatching { recorder.reset() }
            runCatching { recorder.release() }
            target.delete()
            null
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            var tick = 0
            while (isActive) {
                delay(100)
                val e = engine ?: break
                tick++
                // One failed tick (a meter read, a notification update) is skipped; it must not end the recording or the app.
                val done = try {
                    val amplitude = e.amplitude()
                    val db = RecMath.toDb(amplitude.toDouble())
                    val elapsed = e.elapsedMs()
                    _state.update { it.copy(elapsedMs = elapsed, peak = RecMath.meter(db), peakDb = db.toFloat()) }
                    if (e.ended()) {
                        stopRecording(discard = false, reason = "Recording ended early because the microphone stopped delivering audio.")
                        true
                    } else {
                        if (tick % 10 == 0) notify(_state.value.status, elapsed)
                        if (tick % 50 == 0 && (file?.parentFile?.usableSpace ?: Long.MAX_VALUE) < LOW_SPACE_BYTES) {
                            stopRecording(discard = false, reason = "Recording stopped and was saved because storage is almost full.")
                            true
                        } else false
                    }
                } catch (ex: kotlinx.coroutines.CancellationException) {
                    throw ex
                } catch (ex: Throwable) {
                    false
                }
                if (done) break
            }
        }
    }

    private fun interrupt(message: String) {
        if (_state.value.status == RecorderStatus.RECORDING) pauseRecording(message)
    }

    private fun pauseRecording(message: String?) {
        val e = engine ?: run { if (!stopping) stopSelf(); return }
        if (_state.value.status != RecorderStatus.RECORDING) return
        e.pause()
        _state.update { it.copy(status = RecorderStatus.PAUSED, peak = 0f, peakDb = RecMath.SILENCE_DB.toFloat(), notice = message ?: it.notice) }
        notify(RecorderStatus.PAUSED, e.elapsedMs())
    }

    private fun resumeRecording() {
        val e = engine ?: run { if (!stopping) stopSelf(); return }
        if (_state.value.status != RecorderStatus.PAUSED) return
        e.resume()
        _state.update { it.copy(status = RecorderStatus.RECORDING, notice = null) }
        notify(RecorderStatus.RECORDING, e.elapsedMs())
    }

    private fun releaseListeners() {
        runCatching { audioManager.removeOnModeChangedListener(modeListener) }
        runCatching { audioManager.unregisterAudioRecordingCallback(recordingCallback) }
    }

    private fun stopRecording(discard: Boolean, reason: String? = null) {
        val e = engine ?: run { if (!stopping) stopSelf(); return }
        engine = null
        stopping = true
        ticker?.cancel()
        releaseListeners()
        val target = file
        val meta = _state.value
        val usedPreset = preset
        val started = startedAtWall
        val container = (application as AdOneApp).container
        scope.launch {
            var savedId: String? = null
            var notice = reason
            try {
                withContext(Dispatchers.IO) {
                    val clockMs = e.elapsedMs()
                    val ok = e.stop()
                    if (target == null) return@withContext
                    if (discard || !ok || target.length() <= WavHeader.SIZE) {
                        target.delete()
                        if (!discard && notice == null) notice = "Nothing was recorded."
                    } else {
                        val duration = if (usedPreset.format == RecFormat.WAV) {
                            RecMath.pcmDurationMs(target.length() - WavHeader.SIZE, meta.sampleRate, meta.channels)
                        } else {
                            mediaDurationMs(target) ?: clockMs
                        }
                        val row = Recording(
                            title = meta.title.ifBlank { RecNames.defaultTitle(Dates.formatDateTime(started)) }, fileName = target.name,
                            durationMs = duration, format = usedPreset.format, sampleRate = meta.sampleRate,
                            channels = meta.channels, sizeBytes = target.length(),
                        )
                        container.db.recordingDao().save(row)
                        savedId = row.id
                    }
                }
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Throwable) {
                // Finalising or listing the recording failed. The audio file is left where it is: the library
                // adopts files without a row the next time it opens, so nothing recorded is thrown away.
                if (!discard) notice = "The recording could not be added to the list just now. Reopen the recorder to recover it."
            } finally {
                // Always leave the "stopping" state, or the service would hold the microphone notification for ever
                // and refuse every later recording.
                _state.value = RecorderState(notice = notice, lastSavedId = savedId)
                stopping = false
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
        }
    }

    private fun mediaDurationMs(f: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(f.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    override fun onDestroy() {
        // Normally the recording has already been finalised. If the service is torn down while one is
        // still open, close the file so what was captured stays playable; the library adopts it on next open.
        engine?.let { e ->
            engine = null
            ticker?.cancel()
            releaseListeners()
            runCatching { e.stop() }
            _state.value = RecorderState(notice = "Recording was stopped by the system.")
        }
        scope.cancel()
        super.onDestroy()
    }

    // ── Notification ──

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Voice recorder", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while a recording is in progress"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
    }

    private fun servicePending(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(this, requestCode, intent(this, action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun buildNotification(status: RecorderStatus, elapsedMs: Long, detail: String): Notification {
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Notifier.EXTRA_ROUTE, Routes.RECORDER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val paused = status == RecorderStatus.PAUSED
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_adone)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(if (paused) "Recording paused" else "Recording")
            .setContentText(listOf(RecMath.formatElapsed(elapsedMs), detail).filter { it.isNotBlank() }.joinToString(" · "))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, if (paused) "Resume" else "Pause", servicePending(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
            .addAction(0, "Stop", servicePending(ACTION_STOP, 2))
            .build()
    }

    private fun notify(status: RecorderStatus, elapsedMs: Long) {
        val s = _state.value
        val detail = if (s.format.isBlank()) "" else RecMath.describe(s.format, s.sampleRate, s.channels)
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(status, elapsedMs, detail))
        } catch (e: SecurityException) {
            // Notifications are blocked; the recording itself is unaffected.
        }
    }
}
