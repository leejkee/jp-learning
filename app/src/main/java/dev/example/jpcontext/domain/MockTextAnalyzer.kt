package dev.example.jpcontext.domain

import dev.example.jpcontext.data.AnalysisDraft
import dev.example.jpcontext.data.ConfirmedPronunciation
import dev.example.jpcontext.data.TokenDraft
import dev.example.jpcontext.data.TokenKind
import dev.example.jpcontext.data.VariantDetail

internal const val MAX_IMPORT_LENGTH = 1500
internal const val MAX_IMPORT_SENTENCES = 20

private val terminalPunctuation = "。！？!?"
private val trailingPunctuation = terminalPunctuation + "」』）)]】〉》〗”’"

internal fun splitJapaneseSentences(text: String): List<String> = buildList {
    var start = 0
    var end = 0
    while (end < text.length) {
        val ch = text[end++]
        if (ch in terminalPunctuation) {
            while (end < text.length && text[end] in trailingPunctuation) end++
        } else if (ch != '\n' && ch != '\r') {
            continue
        }
        text.substring(start, end).trim().takeIf { it.isNotEmpty() }?.let(::add)
        start = end
    }
    text.substring(start).trim().takeIf { it.isNotEmpty() }?.let(::add)
}

internal object MockTextAnalyzer {
    val sampleInputs = listOf("カノン\nカメラ", "ねこです。かわいいです。", "はなは赤い。")

    fun analyze(text: String): AnalysisDraft? {
        val normalized = normalizeEntryText(text)
        val fixture = fixtures[normalized] ?: return null
        return if (normalized == text) fixture else fixture.copy(tokens = emptyList(), pronunciations = emptyList())
    }

    private fun word(surface: String, kana: String, romaji: String, meaning: String) =
        TokenDraft(surface, TokenKind.WORD, kana, romaji, meaning)

    private val period = TokenDraft("。", TokenKind.SEPARATOR)

    private fun example(
        zh: String,
        en: String,
        kana: String,
        roman: String,
        vararg tokens: TokenDraft,
        pronunciations: List<ConfirmedPronunciation> = emptyList(),
    ) = AnalysisDraft(zh, en, kana, roman, model = "mock", tokens = tokens.toList(), pronunciations = pronunciations)

    private val fixtures = mapOf(
        "カノン" to example("卡农", "Canon", "カノン", "kanon", word("カノン", "カノン", "kanon", "卡农")),
        "カメラ" to example("相机", "Camera", "カメラ", "kamera", word("カメラ", "カメラ", "kamera", "相机")),
        "ねこ" to example("猫", "Cat", "ねこ", "neko", word("ねこ", "ねこ", "neko", "猫")),
        "ここ" to example("这里", "Here", "ここ", "koko", word("ここ", "ここ", "koko", "这里")),
        "ねこです。" to example("是猫。", "It is a cat.", "ねこです。", "neko desu.", word("ねこ", "ねこ", "neko", "猫"), word("です", "です", "desu", "是"), period),
        "かわいいです。" to example("很可爱。", "It is cute.", "かわいいです。", "kawaii desu.", word("かわいい", "かわいい", "kawaii", "可爱"), word("です", "です", "desu", "是"), period),
        "はなは赤い。" to example(
            "花是红色的。", "The flower is red.", "はなはあかい。", "hana wa akai.",
            word("はな", "はな", "hana", "花"), word("は", "は", "wa", "主题助词"), word("赤い", "あかい", "akai", "红色的"), period,
            pronunciations = listOf(ConfirmedPronunciation(KanaOccurrence("は", 0, 1), "ha")),
        ),
        "これは本です。" to example(
            "这是书。", "This is a book.", "これはほんです。", "kore wa hon desu.",
            word("これ", "これ", "kore", "这个"), word("は", "は", "wa", "主题助词"),
            word("本", "ほん", "hon", "书"), word("です", "です", "desu", "是"), period,
        ),
        "このねこは白い。" to example(
            "这只猫是白色的。", "This cat is white.", "このねこはしろい。", "kono neko wa shiroi.",
            word("この", "この", "kono", "这"), word("ねこ", "ねこ", "neko", "猫"), word("は", "は", "wa", "主题助词"),
            word("白い", "しろい", "shiroi", "白色的"), period,
        ),
        "日本に行く。" to example(
            "去日本。", "Go to Japan.", "にほんにいく。", "nihon ni iku.",
            word("日本", "にほん", "nihon", "日本"), word("に", "に", "ni", "方向助词"), word("行く", "いく", "iku", "去"), period,
        ),
    )
}

/** Cached text-only results can be copied into a new paste record without losing their spans. */
internal fun VariantDetail.toDraft(positions: List<KanaOccurrence>): AnalysisDraft = AnalysisDraft(
    version.translationZh, version.translationEn, version.readingKana, version.romaji, version.grammarZh,
    version.analysisModel, version.schemaVersion,
    tokens.map { TokenDraft(it.surface, it.kind, it.readingKana, it.romaji, it.meaningZh) },
    pronunciationSpans.mapNotNull { span ->
        positions.firstOrNull { it.startUtf16 == span.startUtf16 && it.endUtf16 == span.endUtf16 }
            ?.let { ConfirmedPronunciation(it, span.romaji) }
    },
)
