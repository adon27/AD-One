package com.adone.app.feature.recorder.domain

import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** Container / codec of a recording. Values are stored in `Recording.format`. */
object RecFormat {
    const val WAV = "WAV"
    const val AAC = "AAC"
    fun extension(format: String): String = if (format == WAV) "wav" else "m4a"
    fun mime(format: String): String = if (format == WAV) "audio/wav" else "audio/mp4"
}

/**
 * Quality presets. Dolby encoders are licensed and not available to this app, so the top two presets are the
 * best honest equivalents: uncompressed 16-bit PCM, and AAC-LC at a high bitrate.
 */
enum class RecPreset(
    val label: String,
    val description: String,
    val format: String,
    val sampleRate: Int,
    val channels: Int,
    /** Encoder bitrate in bits per second; 0 for uncompressed PCM. */
    val bitrate: Int,
) {
    LOSSLESS("Lossless WAV", "48 kHz · 16-bit · stereo · uncompressed. Largest files, nothing lost.", RecFormat.WAV, 48_000, 2, 0),
    HIGH("High-quality AAC", "48 kHz · stereo · 256 kbps (.m4a). Near-transparent, about 6x smaller than WAV.", RecFormat.AAC, 48_000, 2, 256_000),
    VOICE("Voice", "48 kHz · mono · 96 kbps AAC (.m4a). Small files for speech and memos.", RecFormat.AAC, 48_000, 1, 96_000);

    companion object {
        fun byName(name: String?): RecPreset = entries.firstOrNull { it.name == name } ?: HIGH
    }
}

/** Microphone input choice. */
enum class RecSource(val label: String) {
    DEFAULT("Default microphone"),
    UNPROCESSED("Unprocessed (no noise reduction or gain control)");

    companion object {
        fun byName(name: String?): RecSource = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** One capture configuration to try on the device. */
data class RecConfig(val sampleRate: Int, val channels: Int)

/** Canonical 44-byte RIFF/WAVE header for linear PCM (unit tested). */
object WavHeader {
    const val SIZE = 44

    /** Largest data chunk a RIFF header can describe (sizes are unsigned 32-bit, minus the 36 header bytes). */
    const val MAX_DATA_BYTES = 0xFFFFFFFFL - 36

    private fun le32(out: ByteArray, at: Int, value: Long) {
        out[at] = (value and 0xFF).toByte()
        out[at + 1] = ((value shr 8) and 0xFF).toByte()
        out[at + 2] = ((value shr 16) and 0xFF).toByte()
        out[at + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun le16(out: ByteArray, at: Int, value: Int) {
        out[at] = (value and 0xFF).toByte()
        out[at + 1] = ((value shr 8) and 0xFF).toByte()
    }

    private fun ascii(out: ByteArray, at: Int, text: String) {
        text.forEachIndexed { i, c -> out[at + i] = c.code.toByte() }
    }

    fun build(sampleRate: Int, channels: Int, bitsPerSample: Int, dataBytes: Long): ByteArray {
        require(sampleRate > 0 && channels in 1..8 && bitsPerSample in setOf(8, 16, 24, 32)) { "Unsupported PCM format" }
        val data = dataBytes.coerceIn(0, MAX_DATA_BYTES)
        val blockAlign = channels * bitsPerSample / 8
        val out = ByteArray(SIZE)
        ascii(out, 0, "RIFF")
        le32(out, 4, 36 + data)
        ascii(out, 8, "WAVE")
        ascii(out, 12, "fmt ")
        le32(out, 16, 16)                         // fmt chunk size
        le16(out, 20, 1)                          // PCM
        le16(out, 22, channels)
        le32(out, 24, sampleRate.toLong())
        le32(out, 28, sampleRate.toLong() * blockAlign)
        le16(out, 32, blockAlign)
        le16(out, 34, bitsPerSample)
        ascii(out, 36, "data")
        le32(out, 40, data)
        return out
    }

    data class Info(val sampleRate: Int, val channels: Int, val bitsPerSample: Int, val dataBytes: Long)

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun rd16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun rd32(b: ByteArray, i: Int) =
        u8(b, i).toLong() or (u8(b, i + 1).toLong() shl 8) or (u8(b, i + 2).toLong() shl 16) or (u8(b, i + 3).toLong() shl 24)

    /** Reads a header written by [build]. Returns null when the bytes are not such a header. */
    fun parse(header: ByteArray): Info? {
        if (header.size < SIZE) return null
        fun tag(at: Int) = String(header, at, 4, Charsets.US_ASCII)
        if (tag(0) != "RIFF" || tag(8) != "WAVE" || tag(12) != "fmt " || tag(36) != "data") return null
        if (rd16(header, 20) != 1) return null
        val channels = rd16(header, 22)
        val rate = rd32(header, 24).toInt()
        val bits = rd16(header, 34)
        if (channels !in 1..8 || rate <= 0 || bits !in setOf(8, 16, 24, 32)) return null
        return Info(rate, channels, bits, rd32(header, 40))
    }
}

/** Sizes, durations, levels and labels for the recorder (unit tested). */
object RecMath {
    const val BITS = 16

    /** Bytes written per second of audio. AAC adds a small allowance for the MP4 container. */
    fun bytesPerSecond(format: String, sampleRate: Int, channels: Int, bitrate: Int): Long =
        if (format == RecFormat.WAV) sampleRate.toLong() * channels * (BITS / 8)
        else (bitrate.toLong() / 8) * 102 / 100

    fun bytesPerSecond(p: RecPreset): Long = bytesPerSecond(p.format, p.sampleRate, p.channels, p.bitrate)

    fun estimateBytes(p: RecPreset, durationMs: Long): Long = bytesPerSecond(p) * durationMs.coerceAtLeast(0) / 1000

    fun mbPerMinute(p: RecPreset): Double = bytesPerSecond(p) * 60 / 1_000_000.0

    /** How many whole minutes fit into [freeBytes] after keeping [reserveBytes] free. */
    fun minutesAvailable(p: RecPreset, freeBytes: Long, reserveBytes: Long = RESERVE_BYTES): Long =
        ((freeBytes - reserveBytes).coerceAtLeast(0) / bytesPerSecond(p)) / 60

    /** Space kept free so recording never fills the device. */
    const val RESERVE_BYTES = 50L * 1024 * 1024

    /** A recording may start only when at least this many minutes fit. */
    const val MIN_MINUTES = 2L

    fun canStart(p: RecPreset, freeBytes: Long): Boolean = minutesAvailable(p, freeBytes) >= MIN_MINUTES

    fun pcmDurationMs(dataBytes: Long, sampleRate: Int, channels: Int, bitsPerSample: Int = BITS): Long {
        val perSecond = sampleRate.toLong() * channels * (bitsPerSample / 8)
        return if (perSecond <= 0) 0 else dataBytes.coerceAtLeast(0) * 1000 / perSecond
    }

    /** Configurations to try, best first: the preset as asked, then mono, then 44.1 kHz. */
    fun fallbacks(p: RecPreset): List<RecConfig> = buildList {
        for (rate in listOf(p.sampleRate, 44_100).distinct()) {
            add(RecConfig(rate, p.channels))
            if (p.channels > 1) add(RecConfig(rate, 1))
        }
    }

    /** Largest absolute sample of the first [count] samples, 0..32768. */
    fun peak(samples: ShortArray, count: Int = samples.size): Int {
        var max = 0
        for (i in 0 until count.coerceIn(0, samples.size)) {
            val v = abs(samples[i].toInt())
            if (v > max) max = v
        }
        return max
    }

    fun rms(samples: ShortArray, count: Int = samples.size): Double {
        val n = count.coerceIn(0, samples.size)
        if (n == 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) { val v = samples[i].toDouble(); sum += v * v }
        return sqrt(sum / n)
    }

    const val SILENCE_DB = -90.0

    /** Amplitude (0..32768) to decibels relative to full scale: 32768 → 0 dB, silence → [SILENCE_DB]. */
    fun toDb(amplitude: Double): Double =
        if (amplitude <= 0.0) SILENCE_DB else (20 * log10(amplitude / 32768.0)).coerceIn(SILENCE_DB, 0.0)

    /** Meter position 0..1 for a dBFS value, showing the top [rangeDb] decibels. */
    fun meter(db: Double, rangeDb: Double = 60.0): Float = ((db + rangeDb) / rangeDb).coerceIn(0.0, 1.0).toFloat()

    fun meterOfAmplitude(amplitude: Int): Float = meter(toDb(amplitude.toDouble()))

    /** "0:07", "12:34", "1:02:03". Negative values show as zero. */
    fun formatElapsed(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** "512 B", "340 KB", "12.4 MB", "1.20 GB". */
    fun formatSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0)
        return when {
            b < 1024 -> "$b B"
            b < 1024 * 1024 -> "${b / 1024} KB"
            b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024))
            else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024 * 1024))
        }
    }

    /** "48 kHz" / "44.1 kHz". */
    fun formatRate(sampleRate: Int): String =
        if (sampleRate % 1000 == 0) "${sampleRate / 1000} kHz" else String.format(Locale.US, "%.1f kHz", sampleRate / 1000.0)

    fun channelLabel(channels: Int): String = if (channels >= 2) "stereo" else "mono"

    /** "WAV · 48 kHz · stereo". */
    fun describe(format: String, sampleRate: Int, channels: Int): String =
        "${if (format == RecFormat.WAV) "WAV" else "AAC"} · ${formatRate(sampleRate)} · ${channelLabel(channels)}"

    /** Tells the user when the device did not accept the preset as asked; null when it did. */
    fun fallbackNotice(p: RecPreset, actual: RecConfig): String? =
        if (actual.sampleRate == p.sampleRate && actual.channels == p.channels) null
        else "This device did not accept ${formatRate(p.sampleRate)} ${channelLabel(p.channels)}; " +
            "recording in ${formatRate(actual.sampleRate)} ${channelLabel(actual.channels)} instead."
}

/** Titles and file names (unit tested). */
object RecNames {
    const val MAX_TITLE = 80

    fun defaultTitle(dateTimeText: String): String = "Recording $dateTimeText".take(MAX_TITLE)

    /** A blank title falls back to [fallback]; whitespace is collapsed and the length capped. */
    fun cleanTitle(raw: String, fallback: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_TITLE).ifBlank { fallback }

    /** File name offered when exporting or sharing: safe characters only, always with the right extension. */
    fun exportName(title: String, format: String): String {
        val base = title.trim().replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").replace(Regex("\\s+"), " ").trim('.', ' ').take(60)
        return base.ifBlank { "recording" } + "." + RecFormat.extension(format)
    }

    fun matches(query: String, title: String, note: String = ""): Boolean {
        val q = query.trim()
        return q.isEmpty() || title.contains(q, ignoreCase = true) || note.contains(q, ignoreCase = true)
    }
}
