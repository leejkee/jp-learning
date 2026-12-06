package dev.example.jpcontext.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MockTextAnalyzerTest {
    @Test
    fun splitKeepsJapanesePunctuationAndAcceptsTitles() {
        assertEquals(
            listOf("「はい！」", "ねこです。", "カノン", "カメラ"),
            splitJapaneseSentences(" 「はい！」ねこです。\r\nカノン\n カメラ "),
        )
        assertEquals(emptyList<String>(), splitJapaneseSentences(" \n "))
    }

    @Test
    fun fixturesCoverTheOriginalAndDoNotInventUnknownTranslations() {
        for (sentence in MockTextAnalyzer.sampleInputs.flatMap(::splitJapaneseSentences)) {
            val result = requireNotNull(MockTextAnalyzer.analyze(sentence))
            assertEquals(sentence, result.tokens.joinToString("") { it.surface })
            assertNotNull(result.romaji)
        }
        assertNull(MockTextAnalyzer.analyze("未登録の文章です。"))
    }
}
