package dev.example.jpcontext.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import dev.example.jpcontext.domain.KanaOccurrence
import dev.example.jpcontext.domain.ReviewResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LearningRepositoryTest {
    private lateinit var database: LearningDatabase
    private lateinit var repository: LearningRepository
    private val cat = ImportCandidate(0, "ねこ", AnalysisDraft("猫", "cat"))

    @Before
    fun setup() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, LearningDatabase::class.java,
        ).build()
        runBlocking { repository = LearningRepository.create(database) }
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun onlyNewPasteEventsAddMatchingRecords() = runBlocking {
        val ids = List(2) { async { repository.saveImport("paste-1", SourceKind.PASTE, listOf(cat)).single() } }.awaitAll()
        assertEquals(ids.first(), ids.last())
        val first = requireNotNull(ids.first())
        val second = repository.saveImport("paste-2", SourceKind.PASTE, listOf(cat)).single()
        assertNotEquals(first, second)
        assertEquals(second, repository.saveImport("manual", SourceKind.MANUAL, listOf(cat)).single())

        val old = requireNotNull(repository.detail(first)).variants.single().version
        repository.revise(first, old.id, cat.analysis.copy(translationEn = "a cat"))
        assertEquals(2, repository.matchingEntries("ねこ").size)
        assertEquals(2, repository.progress().single { it.kanaKey == "こ" }.exposureCount)
        assertEquals(second, repository.example("こ", currentId = first)?.entry?.id)
        assertEquals(first, repository.example("こ", currentId = second)?.entry?.id)
        assertEquals("a cat", repository.example("こ", currentId = second)?.version?.translationEn)
        assertNull(repository.example("コ"))
    }

    @Test
    fun failedBatchRollsBackEntriesAndExposures() = runBlocking {
        val wrong = cat.copy(ordinal = 1, text = "いぬ", analysis = cat.analysis.copy(
            tokens = listOf(TokenDraft("ねこ", TokenKind.WORD)),
        ))
        val failure = runCatching { repository.saveImport("paste", SourceKind.PASTE, listOf(cat, wrong)) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(repository.search().isEmpty())
        assertTrue(repository.progress().isEmpty())
        assertNotNull(repository.saveImport("paste", SourceKind.PASTE, listOf(cat)).single())
    }

    @Test
    fun standaloneKanaUsesItsStandardReading() = runBlocking {
        repository.saveImport("paste", SourceKind.PASTE, listOf(ImportCandidate(0, "は", AnalysisDraft("假名", "kana"))))
        val question = repository.reviewQuestions().single()
        assertEquals(ReviewResult.CORRECT, repository.submitReview(question, "ha").result)
    }

    @Test
    fun contextualReviewPinsThePositionAndKeepsHistoryAfterDeletion() = runBlocking {
        val analysis = AnalysisDraft(
            "花是红色的。", "The flower is red.",
            tokens = listOf(
                TokenDraft("はな", TokenKind.WORD, "はな", "hana", "花"),
                TokenDraft("は", TokenKind.WORD, "は", "wa"),
                TokenDraft("赤い", TokenKind.WORD, "あかい", "akai", "红色"),
                TokenDraft("。", TokenKind.SEPARATOR),
            ),
            pronunciations = listOf(ConfirmedPronunciation(KanaOccurrence("は", 0, 1), "ha")),
        )
        val text = "はなは赤い。"
        val entryId = requireNotNull(repository.saveImport("paste", SourceKind.PASTE, listOf(ImportCandidate(0, text, analysis))).single())
        val answerByPosition = mapOf(0 to "ha", 2 to "wa")
        val question = repository.reviewQuestions().single { it.kanaKey == "は" }
        val answer = answerByPosition.getValue(question.position.startUtf16)
        assertEquals(ReviewResult.CORRECT, repository.submitReview(question, answer).result)
        assertEquals(ReviewResult.CORRECT, repository.submitReview(question, "wrong retry").result)
        assertEquals(1, repository.progress().single { it.kanaKey == "は" }.correctStreak)
        assertEquals(2, repository.example("は", currentId = entryId)?.matches?.size)
        assertNull(repository.example("あ"))

        assertTrue(repository.delete(entryId))
        assertNull(repository.detail(entryId))
        assertNull(repository.submitReview(question, answer).variantId)
        assertNull(repository.saveImport("paste", SourceKind.PASTE, listOf(ImportCandidate(0, text, analysis))).single())
        assertTrue(repository.reviewQuestions().isEmpty())
    }
}
