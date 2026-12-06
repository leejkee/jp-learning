package dev.example.jpcontext.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import dev.example.jpcontext.domain.KanaKind
import dev.example.jpcontext.domain.KanaScript
import dev.example.jpcontext.domain.LearningState
import dev.example.jpcontext.domain.ReviewResult

@Entity(tableName = "entries", indices = [Index("normalizedText")])
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val normalizedText: String,
    val createdAt: Long,
    val updatedAt: Long,
)

// This receipt deliberately survives deletion so a stale retry cannot recreate a deleted record.
@Entity(tableName = "import_receipts", primaryKeys = ["eventId", "ordinal"])
internal data class ImportReceipt(val eventId: String, val ordinal: Int, val entryId: Long?)

@Entity(
    tableName = "entry_analysis_variants",
    foreignKeys = [ForeignKey(Entry::class, ["id"], ["entryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["entryId", "confirmedAt"])],
)
data class AnalysisVersion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val confirmedAt: Long,
    val readingKana: String?,
    val romaji: String?,
    val translationZh: String,
    val translationEn: String,
    val grammarZh: String?,
    val analysisModel: String?,
    val schemaVersion: Int?,
)

enum class SourceKind { PASTE, MANUAL, IMAGE }
enum class TokenKind { WORD, SEPARATOR }

@Entity(
    tableName = "entry_sources",
    foreignKeys = [ForeignKey(AnalysisVersion::class, ["id"], ["variantId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("variantId")],
)
data class EntrySource(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val variantId: Long,
    val kind: SourceKind,
    val label: String?,
    val createdAt: Long,
)

@Entity(tableName = "words", indices = [Index(value = ["surface", "readingKana", "meaningZh"], unique = true)])
internal data class Word(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val surface: String,
    val readingKana: String,
    val meaningZh: String,
    val romaji: String?,
    val pos: String?,
    val origin: String?,
)

@Entity(
    tableName = "entry_tokens",
    primaryKeys = ["variantId", "ordinal"],
    foreignKeys = [
        ForeignKey(AnalysisVersion::class, ["id"], ["variantId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Word::class, ["id"], ["wordId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("wordId")],
)
data class EntryToken(
    val variantId: Long,
    val ordinal: Int,
    val wordId: Long?,
    val surface: String,
    val readingKana: String?,
    val romaji: String?,
    val meaningZh: String?,
    val kind: TokenKind,
    val startUtf16: Int,
    val endUtf16: Int,
)

@Entity(
    tableName = "pronunciation_spans",
    primaryKeys = ["variantId", "startUtf16", "endUtf16"],
    foreignKeys = [ForeignKey(AnalysisVersion::class, ["id"], ["variantId"], onDelete = ForeignKey.CASCADE)],
)
data class PronunciationSpan(val variantId: Long, val startUtf16: Int, val endUtf16: Int, val romaji: String)

@Entity(tableName = "kana_definitions")
internal data class KanaRow(
    @PrimaryKey val key: String,
    val script: KanaScript,
    val kind: KanaKind,
    val baseKey: String?,
    val builtIn: Boolean,
    val analysisModel: String?,
)

@Entity(
    tableName = "kana_readings",
    foreignKeys = [ForeignKey(KanaRow::class, ["key"], ["kanaKey"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("kanaKey")],
)
internal data class ReadingRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kanaKey: String,
    val romaji: String?,
    val usageZh: String,
)

@Entity(
    tableName = "kana_progress",
    foreignKeys = [ForeignKey(KanaRow::class, ["key"], ["kanaKey"])],
)
data class KanaProgress(
    @PrimaryKey val kanaKey: String,
    val state: LearningState = LearningState.SEEN,
    val exposureCount: Int,
    val correctStreak: Int = 0,
    val lastReviewAt: Long? = null,
    val firstStreakCorrectAt: Long? = null,
    val dueAt: Long? = null,
    val lastResult: ReviewResult? = null,
)

@Entity(
    tableName = "reviews",
    foreignKeys = [
        ForeignKey(KanaRow::class, ["key"], ["kanaKey"]),
        ForeignKey(AnalysisVersion::class, ["id"], ["variantId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("kanaKey"), Index("variantId")],
)
data class ReviewRow(
    @PrimaryKey val attemptId: String,
    val kanaKey: String,
    val variantId: Long?,
    val startUtf16: Int,
    val endUtf16: Int,
    val expectedRomaji: String,
    val answer: String?,
    val result: ReviewResult,
    val reviewedAt: Long,
)

internal data class StoredKana(
    @Embedded val row: KanaRow,
    @Relation(parentColumn = "key", entityColumn = "kanaKey") val readings: List<ReadingRow>,
)

data class EntryDetail(val entry: Entry, val variants: List<VariantDetail>)
data class VariantDetail(val version: AnalysisVersion, val tokens: List<EntryToken>, val sources: List<EntrySource>, val pronunciationSpans: List<PronunciationSpan>)

@Dao
internal interface LearningDao {
    @Insert fun insertEntry(entry: Entry): Long
    @Insert fun insertVersion(version: AnalysisVersion): Long
    @Insert fun insertPronunciationSpans(spans: List<PronunciationSpan>)
    @Insert fun insertSource(source: EntrySource)
    @Insert fun insertTokens(tokens: List<EntryToken>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun insertWord(word: Word): Long
    @Insert fun insertReceipt(receipt: ImportReceipt)
    @Insert fun insertKana(rows: List<KanaRow>)
    @Insert fun insertReadings(rows: List<ReadingRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putProgress(progress: KanaProgress)
    @Insert fun insertReview(review: ReviewRow)

    @Query("SELECT * FROM import_receipts WHERE eventId = :eventId AND ordinal = :ordinal")
    fun receipt(eventId: String, ordinal: Int): ImportReceipt?

    @Query("SELECT * FROM entries WHERE normalizedText = :text ORDER BY id DESC")
    fun exactMatches(text: String): List<Entry>

    @Query("SELECT id FROM words WHERE surface = :surface AND readingKana = :reading AND meaningZh = :meaning")
    fun wordId(surface: String, reading: String, meaning: String): Long

    @Query("SELECT * FROM entries WHERE id = :id")
    fun entry(id: Long): Entry?

    @Query("SELECT * FROM entries WHERE normalizedText = :text ORDER BY id DESC LIMIT 1")
    fun latestMatch(text: String): Entry?

    @Query(
        """SELECT DISTINCT entries.* FROM entries JOIN entry_analysis_variants v ON v.entryId = entries.id
            WHERE instr(entries.normalizedText, :query) > 0
               OR instr(lower(v.translationZh), lower(:query)) > 0
               OR instr(lower(v.translationEn), lower(:query)) > 0
            ORDER BY entries.createdAt DESC, entries.id DESC LIMIT :limit OFFSET :offset""",
    )
    fun search(query: String, limit: Int, offset: Int): List<Entry>

    @Query("SELECT * FROM entries WHERE id > :after ORDER BY id LIMIT :limit")
    fun scan(after: Long, limit: Int): List<Entry>

    @Query("SELECT * FROM entry_analysis_variants WHERE entryId = :entryId ORDER BY confirmedAt DESC, id DESC")
    fun versions(entryId: Long): List<AnalysisVersion>

    @Query("SELECT * FROM entry_analysis_variants WHERE entryId = :entryId ORDER BY confirmedAt DESC, id DESC LIMIT 1")
    fun latestVersion(entryId: Long): AnalysisVersion?

    @Query("SELECT * FROM entry_analysis_variants WHERE id = :id")
    fun version(id: Long): AnalysisVersion?

    @Query("SELECT * FROM entry_tokens WHERE variantId = :variantId ORDER BY ordinal")
    fun tokens(variantId: Long): List<EntryToken>

    @Query("SELECT * FROM pronunciation_spans WHERE variantId = :id ORDER BY startUtf16, endUtf16")
    fun pronunciationSpans(id: Long): List<PronunciationSpan>

    @Query("SELECT * FROM entry_sources WHERE variantId = :variantId ORDER BY id")
    fun sources(variantId: Long): List<EntrySource>

    @Query("UPDATE entries SET updatedAt = :at WHERE id = :entryId")
    fun touchEntry(entryId: Long, at: Long)

    @Query("DELETE FROM entries WHERE id = :entryId")
    fun deleteEntry(entryId: Long): Int

    @Query("DELETE FROM words WHERE NOT EXISTS (SELECT 1 FROM entry_tokens WHERE wordId = words.id)")
    fun deleteUnusedWords()

    @Transaction
    @Query("SELECT * FROM kana_definitions ORDER BY key")
    fun catalog(): List<StoredKana>

    @Query("SELECT EXISTS(SELECT 1 FROM kana_definitions WHERE builtIn = 1)")
    fun isSeeded(): Boolean

    @Query("SELECT * FROM kana_progress WHERE kanaKey = :key")
    fun progress(key: String): KanaProgress?

    @Query("SELECT * FROM kana_progress")
    fun allProgress(): List<KanaProgress>

    @Query("SELECT * FROM reviews WHERE attemptId = :id")
    fun review(id: String): ReviewRow?
}

@Database(
    entities = [Entry::class, ImportReceipt::class, AnalysisVersion::class, EntrySource::class,
        Word::class, EntryToken::class, PronunciationSpan::class, KanaRow::class, ReadingRow::class, KanaProgress::class, ReviewRow::class,
        AudioAsset::class, PronunciationAudio::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
abstract class LearningDatabase : RoomDatabase() {
    internal abstract fun learningDao(): LearningDao
    internal abstract fun audioDao(): AudioDao

    companion object {
        @Volatile private var instance: LearningDatabase? = null

        fun open(context: Context): LearningDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LearningDatabase::class.java, "learning.db")
                .build().also { instance = it }
        }
    }
}
