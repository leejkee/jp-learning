package dev.example.jpcontext.ui

import androidx.room.withTransaction

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.example.jpcontext.data.AnalysisDraft
import dev.example.jpcontext.data.Entry
import dev.example.jpcontext.data.EntryDetail
import dev.example.jpcontext.data.ImportCandidate
import dev.example.jpcontext.data.KanaProgress
import dev.example.jpcontext.data.LearningDatabase
import dev.example.jpcontext.data.LearningRepository
import dev.example.jpcontext.data.ReviewQuestion
import dev.example.jpcontext.data.ReviewRow
import dev.example.jpcontext.data.SourceKind
import dev.example.jpcontext.data.StudyExample
import dev.example.jpcontext.data.VariantDetail
import dev.example.jpcontext.domain.KanaCatalog
import dev.example.jpcontext.domain.KanaDefinition
import dev.example.jpcontext.domain.KanaText
import dev.example.jpcontext.domain.MAX_IMPORT_LENGTH
import dev.example.jpcontext.domain.MAX_IMPORT_SENTENCES
import dev.example.jpcontext.domain.MockTextAnalyzer
import dev.example.jpcontext.domain.ReviewResult
import dev.example.jpcontext.domain.splitJapaneseSentences
import dev.example.jpcontext.domain.toDraft
import dev.example.jpcontext.data.remote.*
import dev.example.jpcontext.data.settings.QwenSettings
import kotlinx.coroutines.Job
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class Screen { IMPORT, LIBRARY, KANA, REVIEW, STUDY, DETAIL }
internal enum class Translation(val label: String) { HIDDEN("隐藏"), CHINESE("中文"), ENGLISH("英文") }

internal data class PreviewChoice(val label: String, val draft: AnalysisDraft, val cached: Boolean = false, val origin: Pair<Long, Long>? = null)
internal data class PreviewItem(
    val ordinal: Int,
    val text: String,
    val choices: List<PreviewChoice>,
    val choiceIndex: Int = 0,
    val chosen: Boolean = choices.isNotEmpty(),
    val analysis: AnalysisDraft? = choices.firstOrNull()?.draft,
    val newKana: List<KanaDefinition> = emptyList(),
    val analysisSource: Pair<Long, Long>? = null,
)

internal data class StudyCard(
    val example: StudyExample?,
    val showReading: Boolean = false,
    val translation: Translation = Translation.HIDDEN,
    val deleted: Boolean = false,
)

internal data class ReviewSession(
    val questions: List<ReviewQuestion>,
    val index: Int = 0,
    val answer: String = "",
    val result: ReviewRow? = null,
    val results: List<ReviewResult> = emptyList(),
) {
    val question get() = questions.getOrNull(index)
}

internal class LearningViewModel(application: Application, private val qwen: QwenClient) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, QwenClient())

    private val database = LearningDatabase.open(application)
    val audio = dev.example.jpcontext.data.AudioRepository(application, database)
    private val settings = QwenSettings(application)
    private lateinit var repository: LearningRepository
    private var importId = newImportId()
    private var source = SourceKind.MANUAL
    private var detailReturn = Screen.LIBRARY
    private var studies by mutableStateOf(emptyMap<String, StudyCard>())
    private var activeQuery = ""
    private var moreEntries by mutableStateOf(false)

    var screen by mutableStateOf(Screen.IMPORT)
        private set
    var busy by mutableStateOf(false)
        private set
    var initialized by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var text by mutableStateOf("")
        private set
    var preview by mutableStateOf(emptyList<PreviewItem>())
        private set
    var query by mutableStateOf("")
        private set
    var entries by mutableStateOf(emptyList<Entry>())
        private set
    var detail by mutableStateOf<EntryDetail?>(null)
        private set
    var variant by mutableStateOf<VariantDetail?>(null)
        private set
    var catalog by mutableStateOf<Map<String, KanaDefinition>>(KanaCatalog.definitions)
        private set
    var progress by mutableStateOf(emptyMap<String, KanaProgress>())
        private set
    var kanaKey by mutableStateOf<String?>(null)
        private set
    var review by mutableStateOf<ReviewSession?>(null)
        private set

    var reviewTranslations by mutableStateOf<Pair<String, String>?>(null)
        private set

    val canLoadMore get() = moreEntries && query == activeQuery
    val study get() = studies[kanaKey]
    val activeTab get() = when (screen) {
        Screen.STUDY -> Screen.KANA
        Screen.DETAIL -> if (detailReturn == Screen.STUDY) Screen.KANA else Screen.LIBRARY
        else -> screen
    }

    init {
        initialize()
    }

    fun initialize() = work("无法打开本地知识库。") {
        repository = LearningRepository.create(database)
        catalog = repository.catalog()
        loadProgress()
        initialized = true
        try {
            audio.resume()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = "音频任务未能恢复，请重开应用或重新准备音频。"
        }
    }

    fun navigate(destination: Screen) {
        if (busy || screen == destination) return
        notice = null
        screen = destination
        if (destination == Screen.LIBRARY && initialized) search()
    }

    fun back() {
        if (busy) return
        navigate(when (screen) {
            Screen.DETAIL -> detailReturn
            Screen.STUDY -> Screen.KANA
            else -> Screen.IMPORT
        })
    }

    fun editText(value: String) {
        text = value
        preview = emptyList()
        notice = null
    }

    fun useSample(value: String) {
        startImport(value, SourceKind.MANUAL)
    }

    fun paste(value: String?) {
        if (value.isNullOrBlank()) {
            notice = "剪贴板中没有可粘贴的文本。"
            return
        }
        startImport(value, SourceKind.PASTE)
    }

    private fun startImport(value: String, kind: SourceKind) {
        importId = newImportId()
        source = kind
        editText(value)
    }

    fun analyze() {
        val sentences = splitJapaneseSentences(text)
        val issue = when {
            text.length > MAX_IMPORT_LENGTH -> "输入超过 1500 字，请分段导入。"
            sentences.isEmpty() -> "请输入或粘贴一段日文。"
            sentences.size > MAX_IMPORT_SENTENCES -> "一次最多导入 20 句，请分段导入。"
            else -> null
        }
        if (issue != null) {
            notice = issue
            return
        }
        work("无法生成预览，请重试。") {
            preview = sentences.mapIndexed { index, sentence ->
                val choices = localChoices(sentence).ifEmpty {
                    MockTextAnalyzer.analyze(sentence)?.let { listOf(PreviewChoice("固定样例", it)) }.orEmpty()
                }
                PreviewItem(index, sentence, choices)
            }
        }
    }

    private suspend fun localChoices(text: String): List<PreviewChoice> =
        repository.matchingEntries(text).flatMap { entry ->
            repository.detail(entry.id)?.variants.orEmpty().mapIndexed { index, variant ->
                val analysis = variant.toDraft(KanaText.occurrences(entry.text, catalog))
                val draft = if (entry.text == text) analysis else analysis.copy(tokens = emptyList(), pronunciations = emptyList())
                PreviewChoice("本地记录 ${entry.id} · 版本 ${index + 1}", draft, cached = true, origin = if (entry.text == text) entry.id to variant.version.id else null)
            }
        }

    private var request: Job? = null
    var requesting by mutableStateOf(false)
        private set

    fun cancelRequest() { request?.cancel() }

    fun requestSentence(item: PreviewItem, reading: Boolean) {
        if (busy || item !in preview) return
        val known = catalog.keys + item.newKana.map { it.key }
        val missing = KanaText.characters(item.text).map { it.key }.toSet() - known
        val base = item.analysis?.takeUnless { it.model == "mock" && !item.choices[item.choiceIndex].cached }
        val task = SentenceTask(item.text, base, missing, reading)
        if (task.languages.isEmpty() && missing.isEmpty() && !reading) return
        requesting = true
        busy = true
        notice = null
        request = viewModelScope.launch {
            try {
                val access = try {
                    settings.access()
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { throw QwenFailure("请打开左上角设置，配置有效的 Qwen 密钥与模型后重试。") }
                val result = qwen.analyze(access, task)
                val origin = item.analysisSource ?: item.choices.getOrNull(item.choiceIndex)?.origin
                val choice = PreviewChoice("Qwen · " + access.model, result.analysis)
                preview = preview.map {
                    if (it != item) it else it.copy(choices = listOf(choice), choiceIndex = 0, analysis = result.analysis,
                        chosen = true, newKana = item.newKana + result.kana, analysisSource = origin)
                }
            } catch (e: CancellationException) {
                notice = "请求已取消。"
                throw e
            } catch (e: QwenFailure) {
                notice = e.message
            } catch (_: Exception) {
                notice = "请求失败，请检查配置后重试。"
            } finally {
                requesting = false
                busy = false
            }
        }
    }

    fun chooseAnalysis(ordinal: Int, index: Int) = updateItem(ordinal) { item ->
        item.copy(choiceIndex = index, analysis = item.choices[index].draft, chosen = true)
    }

    fun setChosen(ordinal: Int, chosen: Boolean) = updateItem(ordinal) { it.copy(chosen = chosen) }

    fun canEditPreview(item: PreviewItem): Boolean =
        source == SourceKind.PASTE || (item.analysisSource == null && !item.choices[item.choiceIndex].cached)

    fun editPreviewTranslation(ordinal: Int, zh: String, en: String) = updateItem(ordinal) { item ->
        item.copy(analysis = item.analysis?.copy(translationZh = zh, translationEn = en))
    }

    private fun updateItem(ordinal: Int, change: (PreviewItem) -> PreviewItem) {
        if (!busy) preview = preview.map { if (it.ordinal == ordinal) change(it) else it }
    }

    fun save() {
        val selected = preview.filter(PreviewItem::chosen)
        if (selected.isEmpty() || selected.any { it.analysis?.let { a -> a.translationZh.isBlank() || a.translationEn.isBlank() } != false }) {
            notice = "请选择要保存的句子，并填写中英译文。"
            return
        }
        work("未能保存，所选句子仍在预览中。") {
            val candidates = selected.map { ImportCandidate(it.ordinal, it.text, requireNotNull(it.analysis), newKana = it.newKana, analysisSource = it.analysisSource) }
            val profile = try {
                settings.profile()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            database.withTransaction {
                val saved = repository.saveImport(importId, source, candidates).filterNotNull()
                if (profile != null && profile.configured && profile.speech.enabled) audio.register(saved, profile)
            }
            val audioNotice = try {
                if (profile == null) "未能读取音频配置，可在详情中准备音频。"
                else if (profile.configured && profile.speech.enabled) {
                    audio.resume()
                    "可在知识库详情查看音频准备状态。"
                } else ""
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "音频任务未能排队，可在详情中重新准备。"
            }
            catalog = repository.catalog()
            loadProgress()
            query = ""
            loadEntries(reset = true)
            startImport("", SourceKind.MANUAL)
            screen = Screen.LIBRARY
            notice = "所选句子已存入知识库。" + audioNotice
        }
    }

    fun prepareAudio() = work("无法准备音频，请重试。") {
        val profile = settings.profile()
        if (!profile.configured || !profile.speech.enabled) {
            notice = "请在 Qwen 设置中启用云端音频并保存配置。"
            return@work
        }
        val current = requireNotNull(variant).version
        audio.register(listOf(current.entryId), profile, current.id)
        audio.resume()
        notice = "可在下方查看各项音频的准备状态。"
    }

    fun retryAudio(id: String) = work("无法重试这个音频。") { audio.retry(id) }

    fun editQuery(value: String) {
        query = value
    }

    fun search() = work("无法读取知识库。") { loadEntries(reset = true) }
    fun loadMore() = work("无法读取更多记录。") { loadEntries(reset = false) }

    private suspend fun loadEntries(reset: Boolean) {
        val offset = if (reset) 0 else entries.size
        if (reset) activeQuery = query
        val page = repository.search(activeQuery, limit = PAGE_SIZE + 1, offset = offset)
        entries = entries.take(offset) + page.take(PAGE_SIZE)
        moreEntries = page.size > PAGE_SIZE
    }

    fun openDetail(id: Long) = work("无法打开这条记录。") {
        val result = repository.detail(id)
        if (result == null) {
            notice = "这条记录已删除。"
            return@work
        }
        detailReturn = screen
        detail = result
        val preferred = if (detailReturn == Screen.STUDY) study?.example?.version?.id else null
        variant = result.variants.firstOrNull { it.version.id == preferred } ?: result.variants.first()
        screen = Screen.DETAIL
    }

    fun selectVersion(selected: VariantDetail) {
        variant = selected
        if (detailReturn == Screen.STUDY) updateStudy { card ->
            card.copy(example = card.example?.copy(version = selected.version))
        }
    }

    fun reviseTranslation(zh: String, en: String) = work("无法保存译文修改。") {
        val existing = requireNotNull(detail)
        val current = requireNotNull(variant)
        val previous = current.toDraft(KanaText.occurrences(existing.entry.text, catalog))
        val id = database.withTransaction {
            val newVersion = repository.revise(existing.entry.id, current.version.id, previous.copy(translationZh = zh, translationEn = en))
            database.audioDao().copyLinks(current.version.id, newVersion)
            newVersion
        }
        val revised = requireNotNull(repository.detail(existing.entry.id))
        detail = revised
        selectVersion(revised.variants.first { it.version.id == id })
        notice = "译文修改已保存。"
    }

    fun deleteEntry() = work("无法删除这条记录。") {
        val id = requireNotNull(detail).entry.id
        repository.delete(id)
        studies = studies.mapValues { (_, card) ->
            if (card.example?.entry?.id == id) card.copy(deleted = true) else card
        }
        detail = null
        variant = null
        screen = detailReturn
        if (screen == Screen.LIBRARY) loadEntries(reset = true)
        notice = "记录已删除。"
    }

    fun openKana(key: String) = work("无法加载例句。") {
        if (key !in studies) studies = studies + (key to StudyCard(repository.example(key)))
        kanaKey = key
        screen = Screen.STUDY
    }

    fun refreshExample() = work("无法刷新例句。") {
        val key = requireNotNull(kanaKey)
        val previous = requireNotNull(study)
        val current = previous.example?.entry?.id
        val next = repository.example(key, currentId = current)
        if (next != null && next.entry.id == current && !previous.deleted) {
            notice = "只有这一条例句。"
        } else {
            studies = studies + (key to StudyCard(next))
        }
    }

    fun toggleReading() = updateStudy { it.copy(showReading = !it.showReading) }
    fun selectTranslation(value: Translation) = updateStudy { it.copy(translation = value) }

    private fun updateStudy(change: (StudyCard) -> StudyCard) {
        val key = kanaKey ?: return
        val card = studies[key] ?: return
        studies = studies + (key to change(card))
    }

    fun startReview() = work("无法生成复习题。") {
        val questions = repository.reviewQuestions()
        reviewTranslations = null
        review = questions.takeIf { it.isNotEmpty() }?.let { ReviewSession(it) }
        screen = Screen.REVIEW
        if (review == null) notice = "暂无可复习的例句。请先导入带假名的样例。"
    }

    fun editAnswer(value: String) {
        review = review?.copy(answer = value)
    }

    fun submitAnswer(reveal: Boolean) = work("无法记录本次复习。") {
        val session = requireNotNull(review)
        if (session.result != null) return@work
        val question = requireNotNull(session.question)
        val result = repository.submitReview(question, if (reveal) null else session.answer)
        val version = repository.detail(question.entry.id)?.variants?.firstOrNull { it.version.id == question.variantId }?.version
        reviewTranslations = version?.let { it.translationZh to it.translationEn }
        review = session.copy(result = result, results = session.results + result.result)
        loadProgress()
    }

    fun nextQuestion() {
        reviewTranslations = null
        review = review?.let { it.copy(index = it.index + 1, answer = "", result = null) }
    }

    fun finishReview() {
        review = review?.let { it.copy(index = it.questions.size, answer = "", result = null) }
    }

    private suspend fun loadProgress() {
        progress = repository.progress().associateBy(KanaProgress::kanaKey)
    }

    private fun work(error: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        notice = null
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = error
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
    }

    private companion object {
        const val PAGE_SIZE = 30
        fun newImportId(): String = UUID.randomUUID().toString()
    }
}
