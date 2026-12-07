package dev.example.jpcontext.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import dev.example.jpcontext.data.settings.QwenProfile
import dev.example.jpcontext.data.settings.SpeechProfile
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AudioPersistenceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun migrationPreservesExistingTextAndSupportsAudioAssociations() = runBlocking {
        val filename = "audio-migration-${UUID.randomUUID()}.db"
        try {
            val schema = instrumentation.context.assets.open("dev.example.jpcontext.data.LearningDatabase/1.json")
                .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject.getValue("database").jsonObject }
            context.openOrCreateDatabase(filename, 0, null).use { old ->
                schema.getValue("entities").jsonArray.forEach { item ->
                    val entity = item.jsonObject
                    val table = entity.getValue("tableName").jsonPrimitive.content
                    fun sql(value: String) = value.replace("\${TABLE_NAME}", table)
                    old.execSQL(sql(entity.getValue("createSql").jsonPrimitive.content))
                    entity["indices"]?.jsonArray?.forEach { index ->
                        old.execSQL(sql(index.jsonObject.getValue("createSql").jsonPrimitive.content))
                    }
                }
                schema.getValue("setupQueries").jsonArray.forEach { old.execSQL(it.jsonPrimitive.content) }
                old.execSQL("INSERT INTO entries (text, normalizedText, createdAt, updatedAt) VALUES ('本', '本', 1, 1)")
                old.version = 1
            }
            val database = Room.databaseBuilder(context, LearningDatabase::class.java, filename).build()
            try {
                val learning = LearningRepository.create(database)
                assertEquals("本", learning.matchingEntries("本").single().text)
                val dao = database.audioDao()
                val audio = AudioRepository(context, database)
                val profile = QwenProfile(configured = true, speech = SpeechProfile(enabled = true))
                val draft = AnalysisDraft("猫", "cat", tokens = listOf(TokenDraft("猫", TokenKind.WORD, "ねこ", "neko", "猫")))
                val candidate = ImportCandidate(0, "猫", draft)
                val first = requireNotNull(learning.saveImport("first", SourceKind.PASTE, listOf(candidate)).single())
                val second = requireNotNull(learning.saveImport("second", SourceKind.PASTE, listOf(candidate)).single())
                audio.register(listOf(first, second), profile)
                val one = requireNotNull(learning.detail(first)).variants.single().version.id
                val two = requireNotNull(learning.detail(second)).variants.single().version.id
                val sentence = requireNotNull(dao.observe(one, SENTENCE_AUDIO).first())
                assertEquals(sentence.id, dao.observe(two, SENTENCE_AUDIO).first()?.id)
                assertNotEquals(sentence.id, dao.observe(two, wordAudio(0)).first()?.id)
                assertEquals("ねこ", dao.observe(two, kanjiAudio(0)).first()?.synthesisText)
                dao.transition(sentence.id, AudioStatus.PENDING, AudioStatus.FAILED, "invalid WAV")
                audio.register(listOf(first, second), profile)
                assertEquals(AudioStatus.FAILED, dao.get(sentence.id)?.status)
                audio.register(listOf(second), profile, two)
                assertEquals(AudioStatus.PENDING, dao.get(sentence.id)?.status)
                assertEquals(null, dao.get(sentence.id)?.lastError)
                learning.delete(first)
                assertNotNull(dao.get(sentence.id))
                assertEquals(sentence.id, dao.observe(two, SENTENCE_AUDIO).first()?.id)
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(filename)
        }
        Unit
    }
}
