package com.adone.app.feature.aichat

import com.adone.app.feature.aichat.domain.BaseUrlCheck
import com.adone.app.feature.aichat.domain.BaseUrls
import com.adone.app.feature.aichat.domain.ChatDefaults
import com.adone.app.feature.aichat.domain.ChatError
import com.adone.app.feature.aichat.domain.OpenAiJson
import com.adone.app.feature.aichat.domain.Providers
import com.adone.app.feature.aichat.domain.WireMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineApiTest {
    @Test fun requestJson() {
        val text = OpenAiJson.request(
            "swiss-ai/apertus-v1.5-8b",
            listOf(WireMessage("system", "Be brief."), WireMessage("user", "Grüß dich \"quoted\" \n നമസ്കാരം")),
            0.7, 512, stream = true,
        )
        val o = JSONObject(text)
        assertEquals("swiss-ai/apertus-v1.5-8b", o.getString("model"))
        assertTrue(o.getBoolean("stream"))
        assertEquals(512, o.getInt("max_tokens"))
        assertEquals(0.7, o.getDouble("temperature"), 1e-9)
        val msgs = o.getJSONArray("messages")
        assertEquals(2, msgs.length())
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        assertEquals("Grüß dich \"quoted\" \n നമസ്കാരം", msgs.getJSONObject(1).getString("content"))
    }

    @Test fun requestClampsValues() {
        val o = JSONObject(OpenAiJson.request("m", listOf(WireMessage("user", "x")), 9.0, 1_000_000, stream = false))
        assertEquals(2.0, o.getDouble("temperature"), 1e-9)
        assertEquals(ChatDefaults.MAX_TOKENS_LIMIT, o.getInt("max_tokens"))
        assertFalse(o.getBoolean("stream"))
    }

    @Test fun deltaParsing() {
        val d = OpenAiJson.delta("""{"choices":[{"index":0,"delta":{"content":"Hel"},"finish_reason":null}]}""")!!
        assertEquals("Hel", d.content)
        assertNull(d.finishReason)
        val end = OpenAiJson.delta("""{"choices":[{"delta":{},"finish_reason":"length"}]}""")!!
        assertEquals("", end.content)
        assertEquals("length", end.finishReason)
        val r = OpenAiJson.delta("""{"choices":[{"delta":{"reasoning_content":"hmm","content":null}}]}""")!!
        assertEquals("hmm", r.reasoning)
        assertEquals("", r.content)
        assertEquals("", OpenAiJson.delta("""{"choices":[],"usage":{"total_tokens":3}}""")!!.content)
        assertEquals("rate_limit", OpenAiJson.delta("""{"error":{"type":"rate_limit","message":"secret"}}""")!!.error)
    }

    @Test fun malformedDeltasAreNull() {
        assertNull(OpenAiJson.delta(""))
        assertNull(OpenAiJson.delta("not json"))
        assertNull(OpenAiJson.delta("[1,2]"))
        assertNull(OpenAiJson.delta("""{"choices":"x"}"""))
        assertNull(OpenAiJson.delta("[".repeat(10_000)))
        // A non-string content is ignored rather than turned into "123".
        assertEquals("", OpenAiJson.delta("""{"choices":[{"delta":{"content":123}}]}""")!!.content)
    }

    @Test fun modelsList() {
        val ids = OpenAiJson.models("""{"object":"list","data":[{"id":"swiss-ai/apertus-v1.5-8b"},{"id":"a-model"},{"id":""},{"x":1},{"id":"a-model"}]}""")
        assertEquals(listOf("a-model", "swiss-ai/apertus-v1.5-8b"), ids)
        assertNull(OpenAiJson.models("<html>"))
        assertNull(OpenAiJson.models("""{"models":[]}"""))
    }

    @Test fun completionText() {
        assertEquals("Hi", OpenAiJson.completionText("""{"choices":[{"message":{"role":"assistant","content":"Hi"}}]}"""))
        assertNull(OpenAiJson.completionText("{}"))
    }

    @Test fun errorMapping() {
        assertNull(ChatError.forStatus(200))
        assertEquals(ChatError.BAD_KEY, ChatError.forStatus(401))
        assertEquals(ChatError.FORBIDDEN, ChatError.forStatus(403))
        assertEquals(ChatError.FORBIDDEN, ChatError.forStatus(402))
        assertEquals(ChatError.NOT_FOUND, ChatError.forStatus(404))
        assertEquals(ChatError.RATE_LIMITED, ChatError.forStatus(429))
        assertEquals(ChatError.BAD_REQUEST, ChatError.forStatus(400))
        assertEquals(ChatError.BAD_REQUEST, ChatError.forStatus(422))
        assertEquals(ChatError.SERVER, ChatError.forStatus(500))
        assertEquals(ChatError.SERVER, ChatError.forStatus(503))
        assertEquals(ChatError.SERVER, ChatError.forStatus(302))
        // No message may mention a key value or echo a server body: they are fixed texts.
        for (e in ChatError.entries) assertTrue(e.message.isNotBlank())
    }

    private fun ok(url: String, local: Boolean = false) = (BaseUrls.check(url, local) as? BaseUrlCheck.Ok)?.url
    private fun bad(url: String, local: Boolean = false) = BaseUrls.check(url, local) is BaseUrlCheck.Bad

    @Test fun baseUrlValidation() {
        assertEquals("https://api.publicai.co/v1", ok("  https://api.publicai.co/v1/ "))
        assertEquals("https://API.example.com:8443/v1", ok("https://API.example.com:8443/v1"))
        assertTrue(bad(""))
        assertTrue(bad("http://api.example.com/v1"))
        assertTrue(bad("http://api.example.com/v1", local = true))
        assertTrue(bad("ftp://example.com"))
        assertTrue(bad("api.example.com/v1"))
        assertTrue(bad("https://user:pw@example.com/v1"))
        assertTrue(bad("https://example.com/v1?key=1"))
        assertTrue(bad("https://example.com/v1#x"))
        assertTrue(bad("https://exa mple.com"))
        assertTrue(bad("https://api.infomaniak.com/1/ai/{product_id}/openai"))
        assertTrue(bad("https://" + "a".repeat(400) + ".com"))
        // Plain http only for this phone, only in debug builds.
        assertTrue(bad("http://localhost:8080/v1"))
        assertEquals("http://localhost:8080/v1", ok("http://localhost:8080/v1", local = true))
        assertEquals("http://127.0.0.1:8080/v1", ok("http://127.0.0.1:8080/v1", local = true))
        assertTrue(bad("http://10.0.0.5:8080/v1", local = true))
        assertTrue(bad("http://localhost.evil.com/v1", local = true))
    }

    @Test fun presetsAreHttpsOrPlaceholders() {
        for (p in Providers.ALL) {
            if (p.baseUrl.isEmpty()) continue
            assertTrue(p.baseUrl, p.baseUrl.startsWith("https://"))
            if (!p.baseUrl.contains('{')) assertTrue(p.baseUrl, BaseUrls.check(p.baseUrl, false) is BaseUrlCheck.Ok)
        }
        assertEquals("custom", Providers.byId("custom").id)
        assertEquals(Providers.ALL.first(), Providers.byId("nope"))
    }
}
