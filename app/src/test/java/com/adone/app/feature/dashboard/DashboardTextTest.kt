package com.adone.app.feature.dashboard

import com.adone.app.core.files.EncryptedFiles
import com.adone.app.core.live.LiveActivities
import com.adone.app.core.live.LiveActivity
import com.adone.app.core.ocr.OcrLine
import com.adone.app.core.ocr.TextReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class DashboardTextTest {
    @Test fun greetingFollowsTheClock() {
        assertEquals("Good night", DashboardText.greeting(0))
        assertEquals("Good morning", DashboardText.greeting(5 * 60))
        assertEquals("Good afternoon", DashboardText.greeting(12 * 60))
        assertEquals("Good evening", DashboardText.greeting(17 * 60))
        assertEquals("Good night", DashboardText.greeting(22 * 60))
    }

    @Test fun headlinePutsThePressingThingsFirst() {
        assertEquals("Nothing is waiting on you right now", DashboardText.headline(0, 0, 0, 0, 0))
        assertEquals("1 thing running · 2 overdue · 1 task due · 3 events · 1 habit to go", DashboardText.headline(3, 2, 3, 1, 1))
        assertEquals("2 tasks due", DashboardText.headline(2, 0, 0, 0, 0))
        // More overdue than "due" can never produce a negative count.
        assertEquals("5 overdue", DashboardText.headline(3, 5, 0, 0, 0))
    }

    @Test fun clockFormatsMinutesAndHours() {
        assertEquals("0:00", DashboardText.clock(-5))
        assertEquals("0:59", DashboardText.clock(59_999))
        assertEquals("25:00", DashboardText.clock(25 * 60_000))
        assertEquals("1:02:03", DashboardText.clock(3_723_000))
    }

    @Test fun runningTimeCountsDownOrUp() {
        val focus = LiveActivity("wellbeing", "Focus", startedAt = 1_000, endsAt = 61_000)
        assertEquals("0:30", DashboardText.runningTime(focus, 31_000))
        assertEquals("0:00", DashboardText.runningTime(focus, 99_000))
        assertEquals(0.5f, DashboardText.runningProgress(focus, 31_000)!!, 0.001f)
        assertEquals(1f, DashboardText.runningProgress(focus, 99_000)!!, 0.001f)

        val recording = LiveActivity("recorder", "Recording", startedAt = 10_000)
        assertEquals("1:05", DashboardText.runningTime(recording, 75_000))
        assertNull(DashboardText.runningProgress(recording, 75_000))

        val paused = LiveActivity("recorder", "Recording", paused = true, elapsedMs = 42_000)
        assertEquals("0:42 paused", DashboardText.runningTime(paused, 999_999))
    }

    @Test fun liveActivitiesPublishAndRemove() {
        LiveActivities.publish("test", LiveActivity("recorder", "Recording"))
        assertTrue(LiveActivities.items.value.containsKey("test"))
        LiveActivities.publish("test", null)
        assertTrue(!LiveActivities.items.value.containsKey("test"))
    }
}

class EncryptedFilesTest {
    @Test fun roundTripAndWrongKey() {
        val file = File.createTempFile("adone", ".bin")
        try {
            val plain = ByteArray(5000) { (it % 251).toByte() }
            val key = EncryptedFiles.write(file, plain)
            assertArrayEquals(plain, EncryptedFiles.read(file, key))
            assertTrue("ciphertext must differ from plaintext", !file.readBytes().copyOfRange(12, 112).contentEquals(plain.copyOfRange(0, 100)))
            val otherKey = EncryptedFiles.write(File.createTempFile("adone", ".bin").also { it.deleteOnExit() }, plain)
            assertThrows(IOException::class.java) { EncryptedFiles.read(file, otherKey) }
            // Tampering is detected.
            val bytes = file.readBytes(); bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte(); file.writeBytes(bytes)
            assertThrows(IOException::class.java) { EncryptedFiles.read(file, key) }
            assertThrows(IOException::class.java) { EncryptedFiles.read(file, "not base64 !!") }
        } finally {
            file.delete()
        }
    }
}

class OcrRowGroupingTest {
    @Test fun wordsOnTheSamePrintedLineAreJoinedLeftToRight() {
        val lines = listOf(
            OcrLine("90.00", 400, 102, 470, 122),
            OcrLine("Milk 2 x 45.00", 10, 100, 250, 120),
            OcrLine("TOTAL", 10, 160, 90, 180),
            OcrLine("90.00", 400, 161, 470, 181),
            OcrLine("Thank you", 10, 240, 150, 260),
        )
        val rows = TextReader.groupRows(lines).map { r -> r.map { it.text } }
        assertEquals(listOf(listOf("Milk 2 x 45.00", "90.00"), listOf("TOTAL", "90.00"), listOf("Thank you")), rows)
    }

    @Test fun emptyInputGivesNoRows() {
        assertTrue(TextReader.groupRows(emptyList()).isEmpty())
    }
}
