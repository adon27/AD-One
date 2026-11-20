package com.adone.app.feature.knowledge

import com.adone.app.core.database.entity.LearningStatus
import com.adone.app.feature.knowledge.domain.KnowledgeText
import com.adone.app.feature.knowledge.domain.LearningRules
import com.adone.app.feature.knowledge.domain.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeRulesTest {

    // ── Tags ──

    @Test fun tagsAreSplitAndNormalised() {
        assertEquals(listOf("kotlin", "android dev", "ideas"), Tags.parse(" Kotlin, #Android   Dev ,ideas"))
    }

    @Test fun emptyAndDuplicateTagsAreDropped() {
        assertEquals(emptyList<String>(), Tags.parse(""))
        assertEquals(emptyList<String>(), Tags.parse(" , ,#"))
        assertEquals(listOf("a", "b"), Tags.parse("a,A,#a, b ,,b"))
    }

    @Test fun tagsAreCapped() {
        assertEquals(Tags.MAX_TAG_LENGTH, Tags.parse("y".repeat(100)).single().length)
        assertEquals(Tags.MAX_TAGS, Tags.parse((1..40).joinToString(",") { "t$it" }).size)
    }

    @Test fun normaliseIsIdempotent() {
        val once = Tags.normalise("B, a ,#B")
        assertEquals("b, a", once)
        assertEquals(once, Tags.normalise(once))
    }

    @Test fun allTagsAreDistinctAndSorted() {
        assertEquals(listOf("android", "ideas", "kotlin"), Tags.all(listOf("kotlin, android", "", "Ideas, kotlin")))
        assertEquals(emptyList<String>(), Tags.all(emptyList()))
    }

    @Test fun hasMatchesWholeTagsOnly() {
        assertTrue(Tags.has("kotlin, android", "android"))
        assertFalse(Tags.has("kotlin, android", "andro"))
        assertFalse(Tags.has("", "x"))
    }

    // ── Learning progress ──

    @Test fun unitsValidation() {
        assertNull(LearningRules.validateUnits("", "").total)
        assertNull(LearningRules.validateUnits("", "").done)
        assertNull(LearningRules.validateUnits("300", "300").done)
        assertNull(LearningRules.validateUnits("300", "0").done)
        assertNotNull(LearningRules.validateUnits("300", "301").done)
        assertNotNull(LearningRules.validateUnits("", "5").done)          // done > total (0)
        assertNotNull(LearningRules.validateUnits("abc", "1").total)
        assertNotNull(LearningRules.validateUnits("100001", "1").total)
        assertNotNull(LearningRules.validateUnits("10", "x").done)
        assertNull(LearningRules.validateUnits("100000", "100000").total)
    }

    @Test fun statusBecomesDoneWhenEverythingIsDone() {
        assertEquals(LearningStatus.DONE, LearningRules.resolveStatus(LearningStatus.PLANNED, 10, 10))
        assertEquals(LearningStatus.DONE, LearningRules.resolveStatus(LearningStatus.IN_PROGRESS, 10, 10))
        assertEquals(LearningStatus.DONE, LearningRules.resolveStatus(LearningStatus.IN_PROGRESS, 12, 10))
    }

    @Test fun zeroTotalNeverAutoCompletes() {
        assertEquals(LearningStatus.PLANNED, LearningRules.resolveStatus(LearningStatus.PLANNED, 0, 0))
        assertEquals(LearningStatus.IN_PROGRESS, LearningRules.resolveStatus(LearningStatus.IN_PROGRESS, 0, 0))
        assertEquals(LearningStatus.DONE, LearningRules.resolveStatus(LearningStatus.DONE, 0, 0))
    }

    @Test fun progressStartsAPlannedItem() {
        assertEquals(LearningStatus.IN_PROGRESS, LearningRules.resolveStatus(LearningStatus.PLANNED, 1, 10))
        assertEquals(LearningStatus.PLANNED, LearningRules.resolveStatus(LearningStatus.PLANNED, 0, 10))
        assertEquals(LearningStatus.IN_PROGRESS, LearningRules.resolveStatus(LearningStatus.IN_PROGRESS, 0, 10))
    }

    @Test fun unknownStatusFallsBackToPlanned() {
        assertEquals(LearningStatus.PLANNED, LearningRules.resolveStatus("???", 0, 10))
    }

    @Test fun incrementStopsAtTotal() {
        assertTrue(LearningRules.canIncrement(0, 3))
        assertEquals(1, LearningRules.increment(0, 3))
        assertEquals(3, LearningRules.increment(2, 3))
        assertFalse(LearningRules.canIncrement(3, 3))
        assertEquals(3, LearningRules.increment(3, 3))
        assertFalse(LearningRules.canIncrement(0, 0))
        assertEquals(0, LearningRules.increment(0, 0))
    }

    @Test fun plusOneWalksAnItemFromPlannedToDone() {
        var done = 0
        var status = LearningStatus.PLANNED
        val total = 3
        val seen = mutableListOf<String>()
        while (LearningRules.canIncrement(done, total)) {
            done = LearningRules.increment(done, total)
            status = LearningRules.resolveStatus(status, done, total)
            seen += status
        }
        assertEquals(listOf(LearningStatus.IN_PROGRESS, LearningStatus.IN_PROGRESS, LearningStatus.DONE), seen)
    }

    @Test fun progressFractionAndPercent() {
        assertEquals(0f, LearningRules.progress(0, 0), 0.0001f)
        assertEquals(0.25f, LearningRules.progress(25, 100), 0.0001f)
        assertEquals(1f, LearningRules.progress(150, 100), 0.0001f)
        assertEquals(33, LearningRules.percent(1, 3))
        assertEquals(100, LearningRules.percent(3, 3))
        assertEquals(0, LearningRules.percent(5, 0))
    }

    @Test fun statusLabelsAndOrder() {
        assertEquals("In progress", LearningRules.statusLabel(LearningStatus.IN_PROGRESS))
        assertEquals("Done", LearningRules.statusLabel(LearningStatus.DONE))
        assertEquals("Planned", LearningRules.statusLabel(LearningStatus.PLANNED))
        assertEquals(LearningStatus.all.toSet(), LearningRules.statusOrder.toSet())
    }

    // ── Text ──

    @Test fun deckNamesAreTrimmedAndCollapsed() {
        assertEquals("Spanish A1", KnowledgeText.deckName("  Spanish   A1 "))
        assertEquals("", KnowledgeText.deckName("   "))
    }

    @Test fun searchIsCaseInsensitiveAcrossFields() {
        assertTrue(KnowledgeText.matches("", "a"))
        assertTrue(KnowledgeText.matches("KOT", "Notes", "about kotlin"))
        assertFalse(KnowledgeText.matches("rust", "Notes", "about kotlin"))
        assertFalse(KnowledgeText.matches("x"))
    }
}
