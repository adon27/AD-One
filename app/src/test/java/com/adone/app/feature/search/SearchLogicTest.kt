package com.adone.app.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLogicTest {
    private val top = listOf(
        AppEntry("finance", "Finance", "Accounts, spending, budgets"),
        AppEntry("nettools", "Network Diagnostics", "Speed test, ping, DNS, Wi-Fi and more"),
        AppEntry("receipts", "Receipts", "Scan a bill, keep a digital copy"),
        AppEntry("vault", "Vault", "Encrypted secrets"),
    )
    private val catalogue = AppSearch.catalogue(top)

    // ── screens and tools by name ──

    @Test fun typingPingOffersThePingTool() {
        val found = AppSearch.match("ping", catalogue)
        assertEquals("nettools/ping", found.first().route)
        assertTrue(found.any { it.route == "nettools" })
    }

    @Test fun aToolIsFoundByItsNameWhenItExists() {
        assertTrue(AppSearch.match("bills", catalogue).none { it.route == "bills" })
        val withBills = AppSearch.catalogue(top + AppEntry("bills", "Bills", "What is due and when"))
        assertEquals("bills", AppSearch.match("bills", withBills).first().route)
        assertEquals("bills", AppSearch.match("electricity", withBills).first().route)
    }

    @Test fun screensInsideAToolNeedTheTool() {
        assertTrue(catalogue.none { it.route.startsWith("ittools/") })
        assertTrue(catalogue.any { it.route == "nettools/ping" })
        assertTrue(AppSearch.catalogue(top + AppEntry("ittools", "IT Toolbox")).any { it.route == "ittools/hash" })
    }

    @Test fun todayIsAlwaysOfferedAndNeverTwice() {
        assertEquals("briefing", AppSearch.match("today", AppSearch.catalogue(emptyList())).first().route)
        val listed = AppSearch.catalogue(top + AppEntry("briefing", "Today", "Your day at a glance"))
        assertEquals(1, listed.count { it.route == "briefing" })
        assertEquals(listed.size, listed.map { it.route }.distinct().size)
    }

    @Test fun extraWordsAndCaseAreUnderstood() {
        assertEquals("vault", AppSearch.match("PASSWORDS", catalogue).first().route)
        assertEquals("finance", AppSearch.match("budget", catalogue).first().route)
        assertEquals("nettools/speed", AppSearch.match("speed test", catalogue).first().route)
    }

    @Test fun everyWordTypedMustFit() {
        assertTrue(AppSearch.match("ping zebra", catalogue).isEmpty())
        assertTrue(AppSearch.match("zzzz", catalogue).isEmpty())
    }

    @Test fun shortEmptyAndHostileQueriesFindNothingAndNeverThrow() {
        assertTrue(AppSearch.match("", catalogue).isEmpty())
        assertTrue(AppSearch.match(" p ", catalogue).isEmpty())
        assertTrue(AppSearch.match("    ", catalogue).isEmpty())
        assertTrue(AppSearch.match("ping", catalogue, limit = 0).isEmpty())
        for (q in listOf("(((([[[[", ".*+?^\${}|\\", "%_%_", "\u0000\u0001\n\t", "x".repeat(100_000), "a b c d e f g h i j k l m n o p")) {
            assertTrue(AppSearch.match(q, catalogue).size <= AppSearch.MAX_RESULTS)
        }
        assertTrue(AppSearch.match("network", catalogue, limit = 2).size <= 2)
    }

    // ── vault titles ──

    @Test fun onlyTheTitleIsTakenFromAVaultItem() {
        val json = "{\"v\":2,\"title\":\"My bank\",\"username\":\"me@example.com\",\"password\":\"hunter2\",\"notes\":\"pin 4321\"}"
        assertEquals("My bank", VaultTitles.titleOf(json))
        assertTrue(VaultTitles.matches("My bank", "BANK"))
        // Searching for the password or the user name finds nothing: they are never read.
        assertFalse(VaultTitles.matches(VaultTitles.titleOf(json)!!, "hunter2"))
        assertFalse(VaultTitles.matches(VaultTitles.titleOf(json)!!, "example"))
        assertFalse(VaultTitles.matches("My bank", "b"))
    }

    @Test fun vaultTitlesAreTidiedAndBounded() {
        assertEquals("Line one Line two", VaultTitles.titleOf("{\"title\":\"Line one\\nLine two\"}"))
        val long = VaultTitles.titleOf("{\"title\":\"" + "t".repeat(5_000) + "\"}")
        assertEquals(VaultTitles.MAX_TITLE, long!!.length)
    }

    @Test fun corruptVaultTextHasNoTitle() {
        assertNull(VaultTitles.titleOf(null))
        assertNull(VaultTitles.titleOf(""))
        assertNull(VaultTitles.titleOf("not json"))
        assertNull(VaultTitles.titleOf("[1,2,3]"))
        assertNull(VaultTitles.titleOf("{\"title\":"))
        assertNull(VaultTitles.titleOf("{\"title\":null}"))
        assertNull(VaultTitles.titleOf("{\"title\":42}"))
        assertNull(VaultTitles.titleOf("{\"title\":{\"a\":1}}"))
        assertNull(VaultTitles.titleOf("{\"title\":\"   \"}"))
        assertNull(VaultTitles.titleOf("{\"name\":\"no title here\"}"))
        assertNull(VaultTitles.titleOf("{\"a\":".repeat(100_000)))
        assertNull(VaultTitles.titleOf("{\"title\":\"x\",\"fields\":" + "[".repeat(100_000)))
        assertNull(VaultTitles.titleOf("x".repeat(1_000_000)))
    }

    @Test fun vaultKindsHavePlainNames() {
        assertEquals("Login", VaultTitles.label("LOGIN"))
        assertEquals("Secure note", VaultTitles.label("NOTE"))
        assertEquals("Vault item", VaultTitles.label("SOMETHING_NEW"))
        assertEquals("Vault item", VaultTitles.label(null))
    }

    // ── grouping ──

    private fun hit(kind: String, title: String, at: Long) = SearchResult(kind, title, "", "calendar", at)

    @Test fun resultsAreGroupedByKindWithCounts() {
        val apps = listOf(SearchResult(AppSearch.KIND, "Ping", "Network Diagnostics", "nettools/ping"))
        val rest = listOf(hit("Task", "Old task", 10), hit("Note", "A note", 50), hit("Task", "New task", 30), hit("task", "Other case", 20))
        val groups = SearchGrouping.group(apps, rest)
        assertEquals(listOf(AppSearch.KIND, "Note", "Task"), groups.map { it.kind })
        assertEquals(listOf(1, 1, 3), groups.map { it.total })
        assertEquals(listOf("New task", "Other case", "Old task"), groups[2].results.map { it.title })
        assertEquals(5, SearchGrouping.total(groups))
    }

    @Test fun aLargeGroupKeepsItsCountButNotEveryRow() {
        val many = (1..100).map { hit("Note", "Note $it", it.toLong()) }
        val group = SearchGrouping.group(emptyList(), many, perGroup = 25).single()
        assertEquals(100, group.total)
        assertEquals(25, group.results.size)
        assertEquals("Note 100", group.results.first().title)
        assertEquals(1, SearchGrouping.group(emptyList(), many, perGroup = 0).single().results.size)
    }

    @Test fun oddKindsAreTidiedAndTheNumberOfGroupsIsBounded() {
        assertEquals(SearchGrouping.OTHER, SearchGrouping.group(emptyList(), listOf(hit("  \n ", "x", 1))).single().kind)
        assertTrue(SearchGrouping.group(emptyList(), listOf(hit("k".repeat(10_000), "x", 1))).single().kind.length <= 40)
        val manyKinds = (1..500).map { hit("Kind $it", "x", it.toLong()) }
        assertEquals(SearchGrouping.MAX_GROUPS, SearchGrouping.group(emptyList(), manyKinds).size)
        assertTrue(SearchGrouping.group(emptyList(), emptyList()).isEmpty())
    }

    @Test fun countLabelIsPluralCorrect() {
        assertEquals("1 result", SearchGrouping.countLabel(1))
        assertEquals("0 results", SearchGrouping.countLabel(0))
        assertEquals("12 results", SearchGrouping.countLabel(12))
    }

    @Test fun tidyMakesOneBoundedLine() {
        assertEquals("a b c", tidy(" a\n\nb\tc "))
        assertEquals("", tidy(null))
        assertEquals(10, tidy("y".repeat(1_000), 10).length)
    }
}
