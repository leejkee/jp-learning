package dev.example.jpcontext.domain

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLearningTest {
    @Test
    fun catalogHasTwoIndependentBasicAlphabetsAndContextualReadings() {
        val basics = KanaCatalog.definitions.values.filter { it.kind == KanaKind.BASIC }
        assertEquals(mapOf(KanaScript.HIRAGANA to 46, KanaScript.KATAKANA to 46), basics.groupingBy { it.script }.eachCount())
        assertEquals(listOf("ha", "wa"), KanaCatalog.definitions.getValue("は").readings.map { it.romaji })
        assertEquals(listOf("he", "e"), KanaCatalog.definitions.getValue("へ").readings.map { it.romaji })
        assertNull(KanaCatalog.definitions.getValue("ー").readings.single().romaji)
    }

    @Test
    fun normalizationPreservesSourceOffsetsAndExtractsCombinations() {
        val text = "🎮ｶﾞか\u3099キャ き ゃ！"
        val found = KanaText.occurrences(text)
        assertEquals(
            listOf(
                KanaOccurrence("ガ", 2, 4), KanaOccurrence("が", 4, 6),
                KanaOccurrence("キ", 6, 7), KanaOccurrence("キャ", 6, 8), KanaOccurrence("ャ", 7, 8),
                KanaOccurrence("き", 9, 10), KanaOccurrence("ゃ", 11, 12),
            ),
            found,
        )
        assertEquals("ガ\nカ", normalizeEntryText(" カ\u3099\r\nカ "))
    }

    @Test
    fun katakanaCoverageCountsOnlyDistinctBasicSourceCharacters() {
        val keys = listOf("カノン", "カメラ", "日本", "がっこうー")
            .flatMap { KanaText.occurrences(it) }.map { it.key }.toSet()
        assertEquals(
            setOf("カ", "ノ", "ン", "メ", "ラ"),
            keys.filter { KanaCatalog.definitions[it]?.let { d -> d.kind == KanaKind.BASIC && d.script == KanaScript.KATAKANA } == true }.toSet(),
        )
        assertFalse("に" in keys)
    }

    @Test
    fun copiesContributeSeparateChancesAndRefreshExcludesOnlyCurrentId() {
        fun pick(seed: Int, current: Long? = null) = ExampleSampler<String>(current, Random(seed)).run {
            offer(1, "ねこ")
            offer(2, "ねこ")
            offer(3, "ここ")
            result()
        }
        assertTrue((0..2999).count { pick(it) == "ねこ" } in 1850..2150)
        assertTrue((0..2999).count { pick(it, 1) == "ねこ" } in 1350..1650)
        val single = ExampleSampler<String>(1, Random(1))
        assertNull(single.result())
        single.offer(1, "ねこ")
        assertEquals("ねこ", single.result())
    }

    @Test
    fun masteryNeedsThreeCorrectAndAtLeastADayThenRevealResetsStreak() {
        fun at(ms: Long) = ReviewScheduler(Clock.fixed(Instant.ofEpochMilli(ms), ZoneOffset.UTC))
        val first = at(0).apply(ReviewProgress(), ReviewResult.CORRECT)
        val second = at(600_000).apply(first, ReviewResult.CORRECT)
        val third = at(900_000).apply(second, ReviewResult.CORRECT)
        assertEquals(600_000L, first.dueAt)
        assertEquals(LearningState.LEARNING, third.state)
        val mastered = at(86_400_000).apply(third, ReviewResult.CORRECT)
        assertEquals(LearningState.MASTERED, mastered.state)
        assertEquals(8 * 86_400_000L, mastered.dueAt)
        val reset = at(86_400_001).apply(mastered, ReviewResult.REVEAL)
        assertEquals(LearningState.LEARNING, reset.state)
        assertEquals(0, reset.correctStreak)
        assertNull(reset.firstStreakCorrectAt)
    }

    @Test
    fun prioritiesAndPronunciationAliasesKeepDifferentSoundsSeparate() {
        val scheduler = ReviewScheduler(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        assertEquals(
            listOf("due", "wrong", "untested", "later"),
            scheduler.prioritize(mapOf(
                "later" to ReviewProgress(lastReviewAt = 0, dueAt = 1_000),
                "wrong" to ReviewProgress(lastReviewAt = 0, dueAt = 1_000, lastResult = ReviewResult.WRONG),
                "due" to ReviewProgress(lastReviewAt = 0, dueAt = 0),
                "untested" to ReviewProgress(),
            )),
        )
        assertEquals(emptyList<String>(), scheduler.prioritize(emptyMap()))
        assertEquals(ReviewResult.CORRECT, ReviewScheduler.grade("shi", " SI "))
        assertEquals(ReviewResult.WRONG, ReviewScheduler.grade("wa", "ha"))
        assertEquals(ReviewResult.WRONG, ReviewScheduler.grade("ti", "chi"))
    }
}
