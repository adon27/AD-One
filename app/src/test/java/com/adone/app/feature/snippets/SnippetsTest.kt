package com.adone.app.feature.snippets

import com.adone.app.feature.snippets.domain.Snippet
import com.adone.app.feature.snippets.domain.SnippetJson
import com.adone.app.feature.snippets.domain.SnippetRules
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnippetsTest {
    private val address = Snippet("a-1", "Home address", "12 Lake Road\nKochi 682001", tag = "personal", createdAt = 100, updatedAt = 300)
    private val reply = Snippet("b-2", "Out of office", "I am away until Monday.", tag = "work", pinned = true, createdAt = 50, updatedAt = 60)
    private val bank = Snippet("c-3", "Bank details", "IBAN XX00 1234 5678 secretword", tag = "money", sensitive = true, createdAt = 10, updatedAt = 500)
    private val all = listOf(address, reply, bank)

    // ── Store format ──

    @Test fun encodeThenDecodeGivesTheSameSnippets() {
        val text = SnippetJson.encode(all)
        assertEquals(SnippetJson.VERSION, JSONObject(text).getInt("version"))
        assertEquals(all, SnippetJson.decode(text))
    }

    @Test fun textWithQuotesBracketsAndEmojiSurvives() {
        val odd = Snippet("d-4", "Odd", "{\"a\": [[[[[[[[[[[[1]]]]]]]]]]]]} \\ \u0000 'x' 😀\n\ttab", createdAt = 1, updatedAt = 1)
        assertEquals(listOf(odd), SnippetJson.decode(SnippetJson.encode(listOf(odd))))
    }

    @Test fun anEmptyFileIsAnEmptyList() {
        assertEquals(emptyList<Snippet>(), SnippetJson.decode(""))
        assertEquals(emptyList<Snippet>(), SnippetJson.decode("  \n"))
        assertEquals(emptyList<Snippet>(), SnippetJson.decode("{\"version\":1,\"snippets\":[]}"))
    }

    @Test fun whatIsNotASnippetsFileIsRefusedNotEmptied() {
        assertNull(SnippetJson.decode("not json"))
        assertNull(SnippetJson.decode("[]"))
        assertNull(SnippetJson.decode("{}"))
        assertNull(SnippetJson.decode("{\"snippets\":5}"))
        assertNull(SnippetJson.decode("{\"version\":1,\"snippets\":[{\"id\":\"a\""))
        assertNull(SnippetJson.decode("?"))
    }

    @Test fun deeplyNestedInputIsRefusedWithoutOverflowing() {
        assertNull(SnippetJson.decode("[".repeat(200_000)))
        assertNull(SnippetJson.decode("{\"snippets\":" + "[".repeat(50) + "]".repeat(50) + "}"))
        assertNull(SnippetJson.decode("{\"snippets\":[{\"id\":" + "{\"a\":".repeat(5_000) + "1" + "}".repeat(5_000) + "}]}"))
    }

    @Test fun entriesThatMakeNoSenseAreLeftOut() {
        val a = JSONArray()
            .put(JSONObject().put("title", "no id").put("text", "x"))
            .put(JSONObject().put("id", "../../etc").put("text", "x"))
            .put(JSONObject().put("id", "x".repeat(65)).put("text", "x"))
            .put(JSONObject().put("id", "blank").put("text", "   "))
            .put(JSONObject().put("id", "nulltext").put("text", JSONObject.NULL))
            .put(JSONObject().put("id", "numtext").put("text", 12345))
            .put("just a string")
            .put(42)
            .put(JSONObject.NULL)
            .put(JSONObject().put("id", "good").put("text", "kept"))
            .put(JSONObject().put("id", "good").put("text", "same id again"))
        val out = SnippetJson.decode(JSONObject().put("version", 1).put("snippets", a).toString())
        assertNotNull(out)
        assertEquals(listOf("good"), out!!.map { it.id })
        assertEquals("kept", out[0].text)
    }

    @Test fun valuesAreBroughtBackIntoRange() {
        val o = JSONObject().put("id", "r-1").put("title", JSONObject.NULL).put("text", "First line\n" + "y".repeat(50_000))
            .put("tag", "  #Work   Stuff " + "z".repeat(100)).put("pinned", "yes").put("sensitive", 1)
            .put("createdAt", 900).put("updatedAt", -5).put("unknown", JSONArray().put(1))
        val s = SnippetJson.decode(JSONObject().put("version", 99).put("snippets", JSONArray().put(o)).toString())!!.single()
        assertEquals("First line", s.title)
        assertEquals(SnippetRules.MAX_TEXT, s.text.length)
        assertTrue(s.tag.length <= SnippetRules.MAX_TAG)
        assertTrue(s.tag.startsWith("work stuff"))
        assertFalse(s.pinned)
        assertFalse(s.sensitive)
        assertEquals(900L, s.createdAt)
        assertEquals(900L, s.updatedAt)
    }

    @Test fun aSensitiveSnippetWithoutATitleNeverGetsOneFromItsText() {
        val o = JSONObject().put("id", "s-1").put("text", "hunter2 is the word").put("sensitive", true)
        val s = SnippetJson.decode(JSONObject().put("snippets", JSONArray().put(o)).toString())!!.single()
        assertEquals(SnippetRules.UNTITLED, s.title)
        assertEquals(SnippetRules.UNTITLED, SnippetRules.build(null, "n-1", "  ", "hunter2 is the word", "", pinned = false, sensitive = true, now = 5).title)
    }

    @Test fun noMoreThanTheCapIsReadOrWritten() {
        val many = List(SnippetRules.MAX_SNIPPETS + 150) { Snippet("id-$it", "T$it", "text $it", createdAt = 1, updatedAt = 1) }
        assertEquals(SnippetRules.MAX_SNIPPETS, SnippetJson.decode(SnippetJson.encode(many))!!.size)
        val a = JSONArray()
        many.forEach { a.put(JSONObject().put("id", it.id).put("text", it.text)) }
        assertEquals(SnippetRules.MAX_SNIPPETS, SnippetJson.decode(JSONObject().put("snippets", a).toString())!!.size)
    }

    // ── Form rules ──

    @Test fun validation() {
        assertTrue(SnippetRules.validate("", "some text", sensitive = false).ok)
        assertEquals("Text is required", SnippetRules.validate("Title", "  \n", sensitive = false).text)
        assertNotNull(SnippetRules.validate("Title", "x".repeat(SnippetRules.MAX_TEXT + 1), sensitive = false).text)
        assertNotNull(SnippetRules.validate("x".repeat(SnippetRules.MAX_TITLE + 1), "text", sensitive = false).title)
        assertNotNull(SnippetRules.validate(" ", "secret", sensitive = true).title)
        assertTrue(SnippetRules.validate("Card PIN", "secret", sensitive = true).ok)
    }

    @Test fun buildingASnippet() {
        val s = SnippetRules.build(null, "new-id", "", "\n  Hello   world \nmore", "  #Work  Stuff ", pinned = true, sensitive = false, now = 42)
        assertEquals("new-id", s.id)
        assertEquals("Hello world", s.title)
        assertEquals("work stuff", s.tag)
        assertEquals(42L, s.createdAt)
        assertEquals(42L, s.updatedAt)
        val edited = SnippetRules.build(address, "ignored", "New   title", "new text", "", pinned = false, sensitive = false, now = 999)
        assertEquals(address.id, edited.id)
        assertEquals("New title", edited.title)
        assertEquals(address.createdAt, edited.createdAt)
        assertEquals(999L, edited.updatedAt)
    }

    @Test fun ids() {
        assertTrue(SnippetRules.validId("3f2a-b1"))
        assertFalse(SnippetRules.validId(""))
        assertFalse(SnippetRules.validId("a/b"))
        assertFalse(SnippetRules.validId("a.b"))
    }

    // ── List, search and masking ──

    @Test fun pinnedFirstThenNewest() {
        assertEquals(listOf("b-2", "c-3", "a-1"), SnippetRules.sorted(all).map { it.id })
    }

    @Test fun tagFilterAndTags() {
        assertEquals(listOf("money", "personal", "work"), SnippetRules.tags(all))
        assertEquals(listOf("b-2"), SnippetRules.visible(all, "", "work").map { it.id })
        assertEquals(3, SnippetRules.visible(all, "  ", null).size)
        assertTrue(SnippetRules.visible(all, "", "nothing").isEmpty())
    }

    @Test fun searchLooksAtTitleTagAndText() {
        assertEquals(listOf("a-1"), SnippetRules.visible(all, "KOCHI", null).map { it.id })
        assertEquals(listOf("b-2"), SnippetRules.visible(all, "office", null).map { it.id })
        assertEquals(listOf("a-1"), SnippetRules.visible(all, "personal", null).map { it.id })
    }

    @Test fun theTextOfASensitiveSnippetIsNeverSearched() {
        assertTrue(SnippetRules.visible(all, "secretword", null).isEmpty())
        assertTrue(SnippetRules.search(all, "IBAN", 10).isEmpty())
        // Found by its title and by its tag.
        assertEquals(listOf("c-3"), SnippetRules.search(all, "bank", 10).map { it.id })
        assertEquals(listOf("c-3"), SnippetRules.search(all, "money", 10).map { it.id })
    }

    @Test fun theTextOfASensitiveSnippetIsNeverShown() {
        assertEquals(SnippetRules.MASK, SnippetRules.preview(bank))
        assertEquals("Sensitive snippet", SnippetRules.hitDetail(bank))
        assertEquals("12 Lake Road Kochi 682001", SnippetRules.preview(address))
        assertEquals("Snippet · personal", SnippetRules.hitDetail(address))
        assertEquals("Snippet", SnippetRules.hitDetail(address.copy(tag = "")))
        val long = address.copy(text = "word ".repeat(100))
        assertTrue(SnippetRules.preview(long).length <= 121)
        assertTrue(SnippetRules.preview(long).endsWith("…"))
    }

    @Test fun searchResultsNeverCarryAnyText() {
        // What the hub is given for each hit: the title and a fixed description.
        for (hit in SnippetRules.search(all, "a", 10)) {
            val shown = hit.title + " " + SnippetRules.hitDetail(hit)
            assertFalse(shown.contains("secretword"))
            assertFalse(shown.contains("IBAN"))
            assertFalse(shown.contains("Lake Road"))
        }
    }

    @Test fun searchLimits() {
        assertTrue(SnippetRules.search(all, "", 10).isEmpty())
        assertTrue(SnippetRules.search(all, "   ", 10).isEmpty())
        assertTrue(SnippetRules.search(all, "a", 0).isEmpty())
        assertEquals(1, SnippetRules.search(all, "o", 1).size)
    }
}
