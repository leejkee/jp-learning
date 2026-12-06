package dev.example.jpcontext.data

import androidx.room.withTransaction
import dev.example.jpcontext.domain.ExampleSampler
import dev.example.jpcontext.domain.KanaCatalog
import dev.example.jpcontext.domain.KanaDefinition
import dev.example.jpcontext.domain.KanaKind
import dev.example.jpcontext.domain.KanaOccurrence
import dev.example.jpcontext.domain.KanaReading
import dev.example.jpcontext.domain.KanaText
import dev.example.jpcontext.domain.ReviewProgress
import dev.example.jpcontext.domain.ReviewResult
import dev.example.jpcontext.domain.ReviewScheduler
import dev.example.jpcontext.domain.normalizeEntryText
import java.time.Clock
import java.util.UUID
import kotlin.random.Random

data class TokenDraft(
    val surface: String,
    val kind: TokenKind,
    val readingKana: String? = null,
    val romaji: String? = null,
    val meaningZh: String? = null,
    val pos: String? = null,
    val origin: String? = null,
)

data class ConfirmedPronunciation(val position: KanaOccurrence, val romaji: String)

data class AnalysisDraft(
    val translationZh: String,
    val translationEn: String,
    val readingKana: String? = null,
    val romaji: String? = null,
    val grammarZh: String? = null,
    val model: String? = null,
    val schemaVersion: Int? = null,
    val tokens: List<TokenDraft> = emptyList(),
    val pronunciations: List<ConfirmedPronunciation> = emptyList(),
)

data class ImportCandidate(
    val ordinal: Int,
    val text: String,
    val analysis: AnalysisDraft,
    val sourceLabel: String? = null,
    val newKana: List<KanaDefinition> = emptyList(),
    val analysisSource: Pair<Long, Long>? = null,
)

data class StudyExample(
    val entry: Entry,
    val version: AnalysisVersion,
    val matches: List<KanaOccurrence>,
)

@ConsistentCopyVisibility
data class ReviewQuestion internal constructor(
    val attemptId: String,
    val kanaKey: String,
    val entry: Entry,
    val variantId: Long,
    val position: KanaOccurrence,
    internal val expected: String,
)

class LearningRepository private constructor(
    private val database: LearningDatabase,
    private val clock: Clock,
) {
    private val dao = database.learningDao()
    private val scheduler = ReviewScheduler(clock)

    /** A null ID means the submitted row was already processed and has since been deleted. */
    suspend fun saveImport(
        eventId: String,
        kind: SourceKind,
        candidates: List<ImportCandidate>,
    ): List<Long?> = database.withTransaction {
        require(eventId.isNotBlank() && candidates.size in 1..20)
        require(candidates.all { it.ordinal >= 0 } && candidates.distinctBy { it.ordinal }.size == candidates.size)
        val now = clock.millis()
        val definitions = loadCatalog().toMutableMap()

        candidates.map { candidate ->
            dao.receipt(eventId, candidate.ordinal)?.let { receipt ->
                return@map receipt.entryId?.let { dao.entry(it)?.id }
            }

            candidate.analysisSource?.let { (entryId, versionId) ->
                require(dao.latestVersion(entryId)?.id == versionId)
                require(dao.entry(entryId)?.text == candidate.text)
            }
            val normalized = normalizeEntryText(candidate.text)
            require(normalized.isNotEmpty())
            val reused = if (kind == SourceKind.PASTE) null else candidate.analysisSource?.first?.let(dao::entry) ?: dao.latestMatch(normalized)
            val id = reused?.id ?: dao.insertEntry(
                Entry(text = candidate.text, normalizedText = normalized, createdAt = now, updatedAt = now),
            )
            if (reused == null) {
                val literalKeys = KanaText.characters(candidate.text).map { it.key }.toSet()
                for (definition in candidate.newKana) {
                    require(definition.key in literalKeys && definition.kind != KanaKind.BASIC)
                    if (definition.key !in definitions) {
                        insertDefinitions(listOf(definition), builtIn = false, model = candidate.analysis.model)
                        definitions[definition.key] = definition
                    }
                }

                val version = insertAnalysis(id, candidate.text, candidate.analysis, now, definitions)
                dao.insertSource(EntrySource(variantId = version, kind = kind, label = candidate.sourceLabel, createdAt = now))
                val keys = KanaText.occurrences(candidate.text, definitions).map { it.key }.toSet()
                for (key in keys) {
                    require(key in definitions) { "Missing confirmed kana definition" }
                    val previous = dao.progress(key) ?: KanaProgress(key, exposureCount = 0)
                    dao.putProgress(previous.copy(exposureCount = previous.exposureCount + 1))
                }
            } else {
                val current = requireNotNull(dao.latestVersion(id))
                if (candidate.analysisSource != null && current.romaji == null && candidate.analysis.romaji != null) {
                    revise(id, current.id, candidate.analysis.copy(translationZh = current.translationZh, translationEn = current.translationEn))
                }
                val version = requireNotNull(dao.latestVersion(id))
                if (dao.sources(version.id).none { it.kind == kind && it.label == candidate.sourceLabel }) {
                    dao.insertSource(EntrySource(variantId = version.id, kind = kind, label = candidate.sourceLabel, createdAt = now))
                }
            }
            dao.insertReceipt(ImportReceipt(eventId, candidate.ordinal, id))
            id
        }
    }

    suspend fun revise(entryId: Long, baseVersionId: Long, analysis: AnalysisDraft): Long = database.withTransaction {
        val entry = requireNotNull(dao.entry(entryId))
        require(dao.latestVersion(entryId)?.id == baseVersionId) { "Analysis version changed" }
        val now = clock.millis()
        val version = insertAnalysis(entryId, entry.text, analysis, now, loadCatalog())
        for (source in dao.sources(baseVersionId)) {
            dao.insertSource(source.copy(id = 0, variantId = version))
        }
        dao.touchEntry(entryId, now)
        version
    }

    suspend fun matchingEntries(text: String): List<Entry> = database.withTransaction {
        dao.exactMatches(normalizeEntryText(text))
    }

    suspend fun search(query: String = "", limit: Int = 50, offset: Int = 0): List<Entry> = database.withTransaction {
        require(limit > 0 && offset >= 0)
        dao.search(normalizeEntryText(query), limit, offset)
    }

    suspend fun detail(id: Long): EntryDetail? = database.withTransaction {
        val entry = dao.entry(id) ?: return@withTransaction null
        EntryDetail(entry, dao.versions(id).map { VariantDetail(it, dao.tokens(it.id), dao.sources(it.id), dao.pronunciationSpans(it.id)) })
    }

    suspend fun delete(entryId: Long): Boolean = database.withTransaction {
        val deleted = dao.deleteEntry(entryId) > 0
        if (deleted) dao.deleteUnusedWords()
        deleted
    }

    suspend fun catalog(): Map<String, KanaDefinition> = database.withTransaction { loadCatalog() }

    suspend fun progress(): List<KanaProgress> = database.withTransaction { dao.allProgress() }

    suspend fun example(kanaKey: String, currentId: Long? = null, random: Random = Random.Default): StudyExample? =
        database.withTransaction {
            val definitions = loadCatalog()
            val sampler = ExampleSampler<Pair<Entry, List<KanaOccurrence>>>(currentId, random)
            scan { entry ->
                val positions = KanaText.occurrences(entry.text, definitions).filter { it.key == kanaKey }
                if (positions.isNotEmpty()) sampler.offer(entry.id, entry to positions)
            }
            val (entry, positions) = sampler.result() ?: return@withTransaction null
            StudyExample(entry, requireNotNull(dao.latestVersion(entry.id)), positions)
        }

    suspend fun reviewQuestions(limit: Int = 10, random: Random = Random.Default): List<ReviewQuestion> =
        database.withTransaction {
            require(limit in 0..10)
            val definitions = loadCatalog()
            val progress = dao.allProgress().associate { it.kanaKey to it.toReviewProgress() }
            val examples = mutableMapOf<String, ExampleSampler<ReviewQuestion>>()
            scan { entry ->
                val occurrences = KanaText.occurrences(entry.text, definitions)
                val version = requireNotNull(dao.latestVersion(entry.id))
                val tokens = dao.tokens(version.id)
                val spans = dao.pronunciationSpans(version.id)
                for ((key, positions) in occurrences.groupBy { it.key }) {
                    if (key !in progress) continue
                    val choices = positions.mapNotNull { position ->
                        contextualRomaji(position, occurrences, tokens, spans, definitions, entry.normalizedText == key)?.let { position to it }
                    }
                    val (position, expected) = choices.randomOrNull(random) ?: continue
                    val sampler = examples.getOrPut(key) { ExampleSampler(currentId = null, random = random) }
                    sampler.offer(entry.id, ReviewQuestion("", key, entry, version.id, position, expected))
                }
            }
            scheduler.prioritize(progress.filterKeys { it in examples }, limit, random).map { key ->
                requireNotNull(examples.getValue(key).result()).copy(attemptId = UUID.randomUUID().toString())
            }
        }

    suspend fun submitReview(question: ReviewQuestion, answer: String?): ReviewRow = database.withTransaction {
        dao.review(question.attemptId)?.let { return@withTransaction it }
        val version = requireNotNull(dao.version(question.variantId)) { "Example was deleted" }
        require(version.entryId == question.entry.id && question.position.key == question.kanaKey)
        val progress = requireNotNull(dao.progress(question.kanaKey))
        val result = if (answer == null) ReviewResult.REVEAL else {
            require(answer.isNotBlank())
            val independentWo = question.kanaKey in setOf("を", "ヲ") && question.expected == "o" &&
                question.entry.normalizedText == question.kanaKey
            if (independentWo && answer.trim().equals("wo", ignoreCase = true)) {
                ReviewResult.CORRECT
            } else {
                ReviewScheduler.grade(question.expected, answer)
            }
        }
        val next = scheduler.apply(progress.toReviewProgress(), result)
        dao.putProgress(progress.copy(
            state = next.state, correctStreak = next.correctStreak, lastReviewAt = next.lastReviewAt,
            firstStreakCorrectAt = next.firstStreakCorrectAt, dueAt = next.dueAt, lastResult = result,
        ))
        ReviewRow(
            question.attemptId, question.kanaKey, version.id, question.position.startUtf16,
            question.position.endUtf16, question.expected, answer, result, requireNotNull(next.lastReviewAt),
        ).also(dao::insertReview)
    }

    private inline fun scan(visit: (Entry) -> Unit) {
        var after = 0L
        do {
            val page = dao.scan(after, 100)
            for (entry in page) visit(entry)
            after = page.lastOrNull()?.id ?: return
        } while (page.size == 100)
    }

    private fun loadCatalog() = dao.catalog().associate { (row, readings) ->
        row.key to KanaDefinition(
            row.key, row.script, row.kind, readings.sortedBy { it.id }.map { KanaReading(it.romaji, it.usageZh) }, row.baseKey,
        )
    }

    private fun insertDefinitions(definitions: List<KanaDefinition>, builtIn: Boolean, model: String? = null) {
        require(definitions.all { it.readings.isNotEmpty() && it.readings.all { r -> r.usageZh.isNotBlank() && r.romaji?.isNotBlank() != false } })
        dao.insertKana(definitions.map { KanaRow(it.key, it.script, it.kind, it.baseKey, builtIn, model) })
        dao.insertReadings(definitions.flatMap { definition ->
            definition.readings.map { ReadingRow(kanaKey = definition.key, romaji = it.romaji, usageZh = it.usageZh) }
        })
    }

    private fun insertAnalysis(
        entryId: Long,
        text: String,
        draft: AnalysisDraft,
        now: Long,
        definitions: Map<String, KanaDefinition>,
    ): Long {
        require(draft.translationZh.isNotBlank() && draft.translationEn.isNotBlank())
        require(draft.readingKana?.isNotBlank() != false && draft.romaji?.isNotBlank() != false)
        require(draft.tokens.isEmpty() || draft.tokens.joinToString("") { it.surface } == text)
        val variantId = dao.insertVersion(
            AnalysisVersion(
                entryId = entryId, confirmedAt = now, readingKana = draft.readingKana, romaji = draft.romaji,
                translationZh = draft.translationZh, translationEn = draft.translationEn, grammarZh = draft.grammarZh,
                analysisModel = draft.model, schemaVersion = draft.schemaVersion,
            ),
        )
        var start = 0
        val tokens = draft.tokens.mapIndexed { ordinal, token ->
            require(token.surface.isNotEmpty())
            if (token.kind == TokenKind.SEPARATOR) {
                require(token.readingKana == null && token.romaji == null && token.meaningZh == null)
            }
            val wordId = if (token.kind == TokenKind.WORD && !token.readingKana.isNullOrBlank() && !token.meaningZh.isNullOrBlank()) {
                val word = Word(
                    surface = token.surface, readingKana = token.readingKana, meaningZh = token.meaningZh,
                    romaji = token.romaji, pos = token.pos, origin = token.origin,
                )
                dao.insertWord(word).takeIf { it != -1L } ?: dao.wordId(word.surface, word.readingKana, word.meaningZh)
            } else null
            val end = start + token.surface.length
            EntryToken(variantId, ordinal, wordId, token.surface, token.readingKana, token.romaji, token.meaningZh, token.kind, start, end)
                .also { start = end }
        }
        dao.insertTokens(tokens)
        if (draft.pronunciations.isNotEmpty()) {
            val occurrences = KanaText.occurrences(text, definitions).toSet()
            val spans = draft.pronunciations.map { (position, romaji) ->
                require(position in occurrences && definitions[position.key]?.readings?.any { it.romaji == romaji } == true) {
                    "Pronunciation does not match the confirmed kana and source position"
                }
                PronunciationSpan(variantId, position.startUtf16, position.endUtf16, romaji)
            }
            dao.insertPronunciationSpans(spans)
        }
        return variantId
    }

    companion object {
        suspend fun create(database: LearningDatabase, clock: Clock = Clock.systemUTC()): LearningRepository {
            val repository = LearningRepository(database, clock)
            database.withTransaction {
                if (!database.learningDao().isSeeded()) {
                    repository.insertDefinitions(KanaCatalog.definitions.values.toList(), builtIn = true)
                }
            }
            return repository
        }
    }
}

private fun KanaProgress.toReviewProgress() =
    ReviewProgress(state, correctStreak, firstStreakCorrectAt, lastReviewAt, dueAt, lastResult)

private fun contextualRomaji(
    position: KanaOccurrence,
    occurrences: List<KanaOccurrence>,
    tokens: List<EntryToken>,
    spans: List<PronunciationSpan>,
    definitions: Map<String, KanaDefinition>,
    standalone: Boolean,
): String? {
    val definition = definitions[position.key] ?: return null
    if (definition.kind == KanaKind.CONTEXTUAL) return null
    val insideCombination = occurrences.any {
        it != position && it.startUtf16 <= position.startUtf16 && it.endUtf16 >= position.endUtf16 &&
            definitions[it.key]?.kind == KanaKind.COMBINATION
    }
    if (insideCombination) return null
    val readings = definition.readings.mapNotNull { it.romaji }.distinct()
    if (standalone) return readings.firstOrNull()
    val span = spans.firstOrNull { it.startUtf16 == position.startUtf16 && it.endUtf16 == position.endUtf16 }
    if (span != null) return span.romaji.takeIf { it in readings }
    val token = tokens.firstOrNull { it.startUtf16 == position.startUtf16 && it.endUtf16 == position.endUtf16 }
    if (token?.romaji != null) return token.romaji.takeIf { it in readings }
    return readings.singleOrNull()
}
