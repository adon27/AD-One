package com.adone.app.feature.aichat

import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.ChatMessage
import com.adone.app.feature.aichat.domain.Conversation
import com.adone.app.feature.aichat.domain.ConversationJson
import com.adone.app.feature.aichat.domain.ConversationRules
import com.adone.app.feature.aichat.domain.Engine
import com.adone.app.feature.aichat.domain.MarkdownLite
import com.adone.app.feature.aichat.domain.MdBlock
import com.adone.app.feature.aichat.domain.MdSpan
import com.adone.app.feature.aichat.domain.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationAndMarkdownTest {
    private val id = "0b6f4f0e-7c1a-4a49-9d55-2a3c7e8a0f11"

    private fun sample() = Conversation(
        id = id, title = "Malayalam test", createdAt = 1_000, updatedAt = 2_000, engine = Engine.ONLINE,
        systemPrompt = "Be kind.", temperature = 0.3, maxTokens = 300, thinking = true,
        messages = listOf(
            ChatMessage(Role.USER, "നമസ്കാരം 👋 \"hi\"\nline 2", 1_500),
            ChatMessage(Role.ASSISTANT, "Hello", 1_600, thoughts = "think", error = "Stopped."),
        ),
    )

    @Test fun roundTrip() {
        val back = ConversationJson.decode(ConversationJson.encode(listOf(sample())))
        assertEquals(listOf(sample()), back)
    }

    @Test fun corruptInputGivesNull() {
        assertNull(ConversationJson.decode(""))
        assertNull(ConversationJson.decode("{"))
        assertNull(ConversationJson.decode("[]"))
        assertNull(ConversationJson.decode("""{"version":99,"conversations":[]}"""))
        assertNull(ConversationJson.decode("""{"version":1}"""))
        assertNull(ConversationJson.decode("{\"a\":" + "[".repeat(5000)))
    }

    @Test fun badRowsAreSkippedAndValuesClamped() {
        val text = """{"version":1,"conversations":[
            {"id":"../../etc","title":"bad id"},
            {"id":"$id","title":"ok\u0007","temp":99,"max":-5,"engine":"weird",
             "messages":[{"r":"system","t":"x"},{"r":"user","t":"hi","at":-3},"nope"]},
            {"id":"$id","title":"duplicate"}
        ]}"""
        val list = ConversationJson.decode(text)!!
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals("ok", c.title)
        assertEquals(2.0, c.temperature, 1e-9)
        assertEquals(16, c.maxTokens)
        assertEquals(Engine.LOCAL, c.engine)
        assertEquals(ChatDefaults.SYSTEM_PROMPT, c.systemPrompt)
        assertEquals(listOf(ChatMessage(Role.USER, "hi", 0)), c.messages)
    }

    @Test fun titles() {
        assertEquals("New chat", ConversationRules.titleFrom("   \n "))
        assertEquals("What is Apertus?", ConversationRules.titleFrom("\n  What   is Apertus?\nmore"))
        val long = ConversationRules.titleFrom("x".repeat(200))
        assertEquals(ChatDefaults.MAX_TITLE, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test fun searchByTitleOnly() {
        val a = sample()
        val b = sample().copy(id = "1b6f4f0e-7c1a-4a49-9d55-2a3c7e8a0f11", title = "Recipes", updatedAt = 3_000)
        assertEquals(listOf(a), ConversationRules.search(listOf(a, b), "malay", 10))
        assertEquals(emptyList<Conversation>(), ConversationRules.search(listOf(a, b), "നമസ്കാരം", 10)) // message text is not searched
        assertEquals(listOf(b, a), ConversationRules.sorted(listOf(a, b)))
    }

    @Test fun markdownBlocks() {
        val text = """
            # Title
            First line
            second line

            - one
            - two **bold**
            1. a
            2) b

            ```kotlin
            val x = 1
            ```
            After
        """.trimIndent()
        val blocks = MarkdownLite.blocks(text)
        assertEquals(MdBlock.Heading("Title", 1), blocks[0])
        assertEquals(MdBlock.Paragraph("First line\nsecond line"), blocks[1])
        assertEquals(MdBlock.ListBlock(listOf("one", "two **bold**"), false, listOf("•", "•")), blocks[2])
        assertEquals(MdBlock.ListBlock(listOf("a", "b"), true, listOf("1.", "2.")), blocks[3])
        assertEquals(MdBlock.Code("val x = 1", "kotlin", true), blocks[4])
        assertEquals(MdBlock.Paragraph("After"), blocks[5])
        assertEquals(6, blocks.size)
    }

    @Test fun unclosedFenceWhileStreaming() {
        val blocks = MarkdownLite.blocks("Here:\n```\nline 1\nline 2")
        assertEquals(MdBlock.Paragraph("Here:"), blocks[0])
        val code = blocks[1] as MdBlock.Code
        assertEquals("line 1\nline 2", code.code)
        assertFalse(code.closed)
    }

    @Test fun codeKeepsMarkdownCharacters() {
        val blocks = MarkdownLite.blocks("~~~\n# not a heading\n- not a list\n~~~")
        assertEquals(listOf(MdBlock.Code("# not a heading\n- not a list", "", true)), blocks)
    }

    @Test fun inlineSpans() {
        assertEquals(
            listOf(MdSpan("a "), MdSpan("b", bold = true), MdSpan(" c "), MdSpan("d()", code = true)),
            MarkdownLite.spans("a **b** c `d()`"),
        )
        assertEquals(listOf(MdSpan("a ** b ` c")), MarkdownLite.spans("a ** b ` c"))
        assertEquals(emptyList<MdBlock>(), MarkdownLite.blocks(""))
    }
}
