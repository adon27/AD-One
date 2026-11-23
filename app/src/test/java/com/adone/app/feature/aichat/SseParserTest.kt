package com.adone.app.feature.aichat

import com.adone.app.feature.aichat.domain.SseEvent
import com.adone.app.feature.aichat.domain.SseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseParserTest {
    private fun all(vararg chunks: String): List<SseEvent> {
        val p = SseParser()
        return chunks.flatMap { p.feed(it) } + p.finish()
    }

    @Test fun oneEvent() {
        assertEquals(listOf(SseEvent("{\"a\":1}")), all("data: {\"a\":1}\n\n"))
    }

    @Test fun eventSplitAcrossChunksAnywhere() {
        val text = "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: [DONE]\n\n"
        for (cut in 1 until text.length) {
            val events = all(text.substring(0, cut), text.substring(cut))
            assertEquals("cut at $cut", 2, events.size)
            assertEquals("{\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}", events[0].data)
            assertTrue(events[1].isDone)
        }
    }

    @Test fun manyEventsInOneChunk() {
        val events = all("data: a\n\ndata: b\n\ndata: c\n\n")
        assertEquals(listOf("a", "b", "c"), events.map { it.data })
    }

    @Test fun commentsAndUnknownFieldsIgnored() {
        val events = all(": keep-alive\n\n", "id: 7\nretry: 100\nevent: message\ndata: x\n\n", ":ping\n")
        assertEquals(1, events.size)
        assertEquals("x", events[0].data)
        assertEquals("message", events[0].event)
    }

    @Test fun crlfAndCrLineEnds() {
        assertEquals(listOf("a", "b"), all("data: a\r\n\r\ndata: b\r\r").map { it.data })
        // CRLF split between chunks must not produce an extra blank line.
        assertEquals(listOf("a"), all("data: a\r", "\n\r\n").map { it.data })
    }

    @Test fun multiLineData() {
        assertEquals("one\ntwo", all("data: one\ndata: two\n\n").single().data)
    }

    @Test fun noSpaceAfterColon() {
        assertEquals("[DONE]", all("data:[DONE]\n\n").single().data)
        assertTrue(all("data:[DONE]\n\n").single().isDone)
    }

    @Test fun malformedLinesDoNotBreakTheStream() {
        val events = all("garbage line\n", "data\n", "\u0000\u0001\n\n", "data: ok\n\n")
        // "data" without colon is an empty data field: an event with "" is dispatched, then "ok".
        assertEquals(listOf("", "ok"), events.map { it.data })
    }

    @Test fun lastEventWithoutBlankLineIsDelivered() {
        assertEquals(listOf("tail"), all("data: tail").map { it.data })
    }

    @Test fun oversizedEventIsDropped() {
        val p = SseParser(maxEventChars = 16)
        val out = p.feed("data: " + "x".repeat(100) + "\n\ndata: small\n\n")
        assertEquals(listOf("small"), out.map { it.data })
        assertEquals(1, p.dropped)
    }
}
