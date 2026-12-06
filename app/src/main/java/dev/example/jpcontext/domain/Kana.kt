package dev.example.jpcontext.domain

import java.text.Normalizer

enum class KanaScript { HIRAGANA, KATAKANA, SHARED }
enum class KanaKind { BASIC, EXTENDED, COMBINATION, CONTEXTUAL }

data class KanaReading(val romaji: String?, val usageZh: String)
data class KanaDefinition(
    val key: String,
    val script: KanaScript,
    val kind: KanaKind,
    val readings: List<KanaReading>,
    val baseKey: String? = null,
)

object KanaCatalog {
    private val basicChars = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん"
    private val basicSounds = "a i u e o ka ki ku ke ko sa shi su se so ta chi tsu te to na ni nu ne no ha hi fu he ho ma mi mu me mo ya yu yo ra ri ru re ro wa o n"
    val definitions: Map<String, KanaDefinition> = buildMap {
        fun addPair(hiragana: String, sound: String?, kind: KanaKind, base: Char? = null, usage: String = "通常读音") {
            val katakana = hiragana.map { it + 0x60 }.joinToString("")
            val alternate = when (hiragana) {
                "は" -> KanaReading("wa", "用作主题助词")
                "へ" -> KanaReading("e", "用作方向助词")
                else -> null
            }
            val reading = KanaReading(sound, if (alternate == null) usage else "独立或普通词内")
            put(hiragana, KanaDefinition(hiragana, KanaScript.HIRAGANA, kind, listOfNotNull(reading, alternate), base?.toString()))
            put(katakana, KanaDefinition(katakana, KanaScript.KATAKANA, kind, listOf(reading), base?.plus(0x60)?.toString()))
        }
        for ((kana, sound) in basicChars.toList().zip(basicSounds.split(' '))) {
            addPair(kana.toString(), sound, KanaKind.BASIC)
        }
        val voiced = "がぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽゔ"
        val voicedBases = "かきくけこさしすせそたちつてとはひふへほはひふへほう"
        val voicedSounds = "ga gi gu ge go za ji zu ze zo da ji zu de do ba bi bu be bo pa pi pu pe po vu"
        voicedSounds.split(' ').forEachIndexed { i, sound ->
            addPair(voiced[i].toString(), sound, KanaKind.EXTENDED, voicedBases[i])
        }
        for ((kana, sound) in "ぁぃぅぇぉゃゅょゎゕゖ".toList().zip("a i u e o ya yu yo wa ka ke".split(' '))) {
            addPair(kana.toString(), sound, KanaKind.EXTENDED, usage = "小假名，结合前音")
        }
        addPair("っ", null, KanaKind.CONTEXTUAL, usage = "促音，停顿后接下一个辅音")
        put("ー", KanaDefinition("ー", KanaScript.SHARED, KanaKind.CONTEXTUAL, listOf(KanaReading(null, "延长前一个元音"))))
        for ((kana, stem) in "きぎしじちぢにひびぴみり".toList().zip("ky gy sh j ch j ny hy by py my ry".split(' '))) {
            for ((small, vowel) in "ゃゅょ".zip("auo")) {
                addPair("$kana$small", stem + vowel, KanaKind.COMBINATION, usage = "拗音组合")
            }
        }
        val foreignSounds = mapOf(
            "イェ" to "ye", "ウィ" to "wi", "ウェ" to "we", "ウォ" to "wo",
            "シェ" to "she", "ジェ" to "je", "チェ" to "che",
            "ティ" to "ti", "ディ" to "di", "トゥ" to "tu", "ドゥ" to "du",
            "ファ" to "fa", "フィ" to "fi", "フェ" to "fe", "フォ" to "fo",
            "ヴァ" to "va", "ヴィ" to "vi", "ヴェ" to "ve", "ヴォ" to "vo",
            "ツァ" to "tsa", "ツィ" to "tsi", "ツェ" to "tse", "ツォ" to "tso",
        )
        for ((kana, sound) in foreignSounds) {
            put(kana, KanaDefinition(kana, KanaScript.KATAKANA, KanaKind.COMBINATION, listOf(KanaReading(sound, "外来语组合"))))
        }
    }

    fun isKana(code: Int): Boolean =
        code in 0x3041..0x3096 || code in 0x309D..0x309F ||
            code in 0x30A1..0x30FA || code in 0x30FC..0x30FF || code in 0x31F0..0x31FF ||
            code in 0x1B000..0x1B16F
}

data class KanaOccurrence(val key: String, val startUtf16: Int, val endUtf16: Int)

fun normalizeEntryText(text: String): String = Normalizer.normalize(
    text.replace("\r\n", "\n").replace('\r', '\n').trim(),
    Normalizer.Form.NFC,
)

object KanaText {
    fun characters(text: String): List<KanaOccurrence> = buildList {
        var start = 0
        while (start < text.length) {
            val code = text.codePointAt(start)
            var end = start + Character.charCount(code)
            while (end < text.length && text[end] in "\u3099\u309A\uFF9E\uFF9F") {
                end++
            }
            val original = text.substring(start, end)
            val form = if (code in 0xFF66..0xFF9D) Normalizer.Form.NFKC else Normalizer.Form.NFC
            val normalized = Normalizer.normalize(original, form)
            if (KanaCatalog.isKana(normalized.codePointAt(0))) {
                add(KanaOccurrence(normalized, start, end))
            }
            start = end
        }
    }

    fun occurrences(
        text: String,
        definitions: Map<String, KanaDefinition> = KanaCatalog.definitions,
    ): List<KanaOccurrence> {
        val chars = characters(text)
        val groups = chars.zipWithNext().mapNotNull { (first, second) ->
            val pair = first.key + second.key
            if (first.endUtf16 == second.startUtf16 && definitions[pair]?.kind == KanaKind.COMBINATION) {
                KanaOccurrence(pair, first.startUtf16, second.endUtf16)
            } else {
                null
            }
        }
        return (chars + groups).sortedWith(compareBy(KanaOccurrence::startUtf16, KanaOccurrence::endUtf16))
    }
}
