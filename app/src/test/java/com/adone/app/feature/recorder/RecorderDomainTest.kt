package com.adone.app.feature.recorder

import com.adone.app.feature.recorder.domain.RecConfig
import com.adone.app.feature.recorder.domain.RecFormat
import com.adone.app.feature.recorder.domain.RecMath
import com.adone.app.feature.recorder.domain.RecNames
import com.adone.app.feature.recorder.domain.RecPreset
import com.adone.app.feature.recorder.domain.RecSource
import com.adone.app.feature.recorder.domain.WavHeader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecorderDomainTest {

    // ── WAV header ──

    @Test fun wavHeaderBytesFor48kStereo16Bit() {
        val h = WavHeader.build(48_000, 2, 16, 1_000)
        assertEquals(44, h.size)
        val expected = byteArrayOf(
            'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
            0x0C, 0x04, 0, 0,                                     // 36 + 1000 = 1036 = 0x040C
            'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(),
            'f'.code.toByte(), 'm'.code.toByte(), 't'.code.toByte(), ' '.code.toByte(),
            16, 0, 0, 0,                                          // fmt chunk size
            1, 0,                                                 // PCM
            2, 0,                                                 // channels
            0x80.toByte(), 0xBB.toByte(), 0, 0,                   // 48000
            0x00, 0xEE.toByte(), 0x02, 0,                         // byte rate 192000
            4, 0,                                                 // block align
            16, 0,                                                // bits per sample
            'd'.code.toByte(), 'a'.code.toByte(), 't'.code.toByte(), 'a'.code.toByte(),
            0xE8.toByte(), 0x03, 0, 0,                            // 1000
        )
        assertArrayEquals(expected, h)
    }

    @Test fun wavHeaderForMono44k() {
        val info = WavHeader.parse(WavHeader.build(44_100, 1, 16, 88_200))!!
        assertEquals(WavHeader.Info(44_100, 1, 16, 88_200), info)
    }

    @Test fun wavHeaderSizesAreUnsignedAndCapped() {
        val big = 3_000_000_000L   // above Int.MAX_VALUE
        assertEquals(big, WavHeader.parse(WavHeader.build(48_000, 2, 16, big))!!.dataBytes)
        assertEquals(WavHeader.MAX_DATA_BYTES, WavHeader.parse(WavHeader.build(48_000, 2, 16, Long.MAX_VALUE))!!.dataBytes)
        assertEquals(0L, WavHeader.parse(WavHeader.build(48_000, 2, 16, -5))!!.dataBytes)
    }

    @Test fun wavHeaderRejectsBadInput() {
        assertNull(WavHeader.parse(ByteArray(10)))
        assertNull(WavHeader.parse(ByteArray(44)))
        val notPcm = WavHeader.build(48_000, 2, 16, 0).also { it[20] = 3 }
        assertNull(WavHeader.parse(notPcm))
        try { WavHeader.build(0, 2, 16, 0); throw AssertionError("expected failure") } catch (e: IllegalArgumentException) { /* expected */ }
    }

    // ── Sizes and durations ──

    @Test fun bytesPerSecond() {
        assertEquals(192_000L, RecMath.bytesPerSecond(RecPreset.LOSSLESS))
        assertEquals(32_640L, RecMath.bytesPerSecond(RecPreset.HIGH))    // 256 kbps + 2 % container
        assertEquals(12_240L, RecMath.bytesPerSecond(RecPreset.VOICE))
    }

    @Test fun estimatesScaleWithTime() {
        assertEquals(0L, RecMath.estimateBytes(RecPreset.LOSSLESS, 0))
        assertEquals(0L, RecMath.estimateBytes(RecPreset.LOSSLESS, -10))
        assertEquals(11_520_000L, RecMath.estimateBytes(RecPreset.LOSSLESS, 60_000))
        assertEquals(11.52, RecMath.mbPerMinute(RecPreset.LOSSLESS), 0.001)
        assertTrue(RecMath.mbPerMinute(RecPreset.HIGH) < 2.0)
    }

    @Test fun pcmDuration() {
        assertEquals(1000L, RecMath.pcmDurationMs(192_000, 48_000, 2))
        assertEquals(500L, RecMath.pcmDurationMs(44_100, 44_100, 1))
        assertEquals(0L, RecMath.pcmDurationMs(0, 48_000, 2))
        assertEquals(0L, RecMath.pcmDurationMs(1000, 0, 2))
    }

    @Test fun storageCheck() {
        val reserve = RecMath.RESERVE_BYTES
        assertEquals(0L, RecMath.minutesAvailable(RecPreset.LOSSLESS, 0))
        assertEquals(0L, RecMath.minutesAvailable(RecPreset.LOSSLESS, reserve))
        assertEquals(10L, RecMath.minutesAvailable(RecPreset.LOSSLESS, reserve + 11_520_000L * 10))
        assertFalse(RecMath.canStart(RecPreset.LOSSLESS, reserve + 11_520_000L))          // one minute only
        assertTrue(RecMath.canStart(RecPreset.LOSSLESS, reserve + 11_520_000L * 2))
    }

    @Test fun fallbackOrder() {
        assertEquals(
            listOf(RecConfig(48_000, 2), RecConfig(48_000, 1), RecConfig(44_100, 2), RecConfig(44_100, 1)),
            RecMath.fallbacks(RecPreset.HIGH),
        )
        assertEquals(listOf(RecConfig(48_000, 1), RecConfig(44_100, 1)), RecMath.fallbacks(RecPreset.VOICE))
    }

    @Test fun fallbackNoticeOnlyWhenDifferent() {
        assertNull(RecMath.fallbackNotice(RecPreset.HIGH, RecConfig(48_000, 2)))
        val notice = RecMath.fallbackNotice(RecPreset.HIGH, RecConfig(44_100, 1))
        assertNotNull(notice)
        assertTrue(notice!!.contains("44.1 kHz mono"))
    }

    // ── Levels ──

    @Test fun peakAndRms() {
        val samples = shortArrayOf(0, 100, -200, 50)
        assertEquals(200, RecMath.peak(samples))
        assertEquals(100, RecMath.peak(samples, 2))
        assertEquals(0, RecMath.peak(ShortArray(0)))
        assertEquals(32768, RecMath.peak(shortArrayOf(Short.MIN_VALUE)))
        assertEquals(0.0, RecMath.rms(ShortArray(0)), 0.0)
        assertEquals(100.0, RecMath.rms(shortArrayOf(100, -100, 100, -100)), 0.0001)
    }

    @Test fun decibels() {
        assertEquals(0.0, RecMath.toDb(32768.0), 0.0001)
        assertEquals(-6.02, RecMath.toDb(16384.0), 0.01)
        assertEquals(RecMath.SILENCE_DB, RecMath.toDb(0.0), 0.0)
        assertEquals(0.0, RecMath.toDb(100_000.0), 0.0)      // clipped input never reads above full scale
    }

    @Test fun meterPosition() {
        assertEquals(1f, RecMath.meter(0.0), 0.0001f)
        assertEquals(0.5f, RecMath.meter(-30.0), 0.0001f)
        assertEquals(0f, RecMath.meter(-60.0), 0.0001f)
        assertEquals(0f, RecMath.meter(-90.0), 0.0001f)
        assertEquals(0f, RecMath.meterOfAmplitude(0), 0.0001f)
        assertEquals(1f, RecMath.meterOfAmplitude(32768), 0.0001f)
    }

    // ── Formatting ──

    @Test fun elapsedFormatting() {
        assertEquals("0:00", RecMath.formatElapsed(0))
        assertEquals("0:00", RecMath.formatElapsed(-500))
        assertEquals("0:07", RecMath.formatElapsed(7_999))
        assertEquals("12:34", RecMath.formatElapsed(754_000))
        assertEquals("1:02:03", RecMath.formatElapsed(3_723_000))
    }

    @Test fun sizeFormatting() {
        assertEquals("0 B", RecMath.formatSize(-1))
        assertEquals("512 B", RecMath.formatSize(512))
        assertEquals("2 KB", RecMath.formatSize(2048))
        assertEquals("1.5 MB", RecMath.formatSize(1_572_864))
        assertEquals("2.00 GB", RecMath.formatSize(2L * 1024 * 1024 * 1024))
    }

    @Test fun descriptions() {
        assertEquals("48 kHz", RecMath.formatRate(48_000))
        assertEquals("44.1 kHz", RecMath.formatRate(44_100))
        assertEquals("WAV · 48 kHz · stereo", RecMath.describe(RecFormat.WAV, 48_000, 2))
        assertEquals("AAC · 44.1 kHz · mono", RecMath.describe(RecFormat.AAC, 44_100, 1))
    }

    @Test fun presetsAndSourcesByName() {
        assertEquals(RecPreset.LOSSLESS, RecPreset.byName("LOSSLESS"))
        assertEquals(RecPreset.HIGH, RecPreset.byName(null))
        assertEquals(RecPreset.HIGH, RecPreset.byName("nonsense"))
        assertEquals(RecSource.UNPROCESSED, RecSource.byName("UNPROCESSED"))
        assertEquals(RecSource.DEFAULT, RecSource.byName(""))
        assertEquals("wav", RecFormat.extension(RecFormat.WAV))
        assertEquals("m4a", RecFormat.extension(RecFormat.AAC))
        assertEquals("audio/mp4", RecFormat.mime(RecFormat.AAC))
    }

    // ── Names ──

    @Test fun titles() {
        assertEquals("Recording 21 Nov 2026, 10:00", RecNames.defaultTitle("21 Nov 2026, 10:00"))
        assertEquals("Team sync", RecNames.cleanTitle("  Team   sync ", "x"))
        assertEquals("fallback", RecNames.cleanTitle("   ", "fallback"))
        assertEquals(RecNames.MAX_TITLE, RecNames.cleanTitle("a".repeat(200), "x").length)
    }

    @Test fun exportNames() {
        assertEquals("Team sync.m4a", RecNames.exportName("Team sync", RecFormat.AAC))
        assertEquals("a_b_c_.wav", RecNames.exportName("a/b:c?", RecFormat.WAV))
        assertEquals("recording.wav", RecNames.exportName("  ", RecFormat.WAV))
        assertEquals("recording.wav", RecNames.exportName("...", RecFormat.WAV))
        assertTrue(RecNames.exportName("x".repeat(300), RecFormat.AAC).length <= 64)
    }

    @Test fun search() {
        assertTrue(RecNames.matches("", "Anything"))
        assertTrue(RecNames.matches("SYNC", "Team sync"))
        assertTrue(RecNames.matches("budget", "Call", "about the budget"))
        assertFalse(RecNames.matches("zzz", "Team sync", "note"))
    }
}
