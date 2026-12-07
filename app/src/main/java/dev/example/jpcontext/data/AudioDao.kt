package dev.example.jpcontext.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

internal enum class AudioStatus { PENDING, GENERATING, READY, FAILED, MISSING }
internal enum class AudioKind { SENTENCE, WORD, KANJI_READING, KANA }

@Entity(tableName = "audio_assets", indices = [Index("status", "createdAt")])
internal data class AudioAsset(
    @PrimaryKey val id: String,
    val kind: AudioKind,
    val synthesisText: String,
    val region: String,
    val model: String,
    val voice: String,
    val status: AudioStatus = AudioStatus.PENDING,
    val filePath: String? = null,
    val fileSha256: String? = null,
    val fileSize: Long? = null,
    val durationMs: Long? = null,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "pronunciation_audio",
    primaryKeys = ["variantId", "target"],
    foreignKeys = [
        ForeignKey(AnalysisVersion::class, ["id"], ["variantId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(AudioAsset::class, ["id"], ["audioId"]),
    ],
    indices = [Index("audioId"), Index("target")],
)
internal data class PronunciationAudio(val variantId: Long, val target: String, val audioId: String)

@Dao
internal interface AudioDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(asset: AudioAsset): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun link(link: PronunciationAudio)
    @Query("SELECT * FROM pronunciation_audio WHERE variantId = :version")
    suspend fun links(version: Long): List<PronunciationAudio>

    @Query("""SELECT a.* FROM audio_assets a JOIN pronunciation_audio p ON p.audioId = a.id
        WHERE p.variantId = :version AND p.target = :target""")
    fun observe(version: Long, target: String): Flow<AudioAsset?>

    @Query("""SELECT DISTINCT a.* FROM audio_assets a JOIN pronunciation_audio p ON p.audioId = a.id
        WHERE p.variantId = :version""")
    fun observeVersion(version: Long): Flow<List<AudioAsset>>

    @Query("""SELECT a.* FROM audio_assets a JOIN pronunciation_audio p ON p.audioId = a.id
        WHERE p.target = :target ORDER BY (a.status = 'READY') DESC, p.variantId DESC LIMIT 1""")
    fun observeKana(target: String): Flow<AudioAsset?>

    @Query("SELECT * FROM audio_assets WHERE id = :id")
    suspend fun get(id: String): AudioAsset?

    @Query("""SELECT * FROM audio_assets WHERE status IN ('PENDING','GENERATING')
        AND EXISTS (SELECT 1 FROM pronunciation_audio WHERE audioId = audio_assets.id)
        ORDER BY createdAt, id LIMIT 1""")
    suspend fun next(): AudioAsset?

    @Query("""UPDATE audio_assets SET status = :status, lastError = :error
        WHERE id = :id AND status = :previous""")
    suspend fun transition(id: String, previous: AudioStatus, status: AudioStatus, error: String? = null): Int

    @Query("""UPDATE audio_assets SET status = 'PENDING', lastError = NULL
        WHERE id = :id AND status IN ('FAILED', 'MISSING')""")
    suspend fun requeue(id: String): Int

    @Query("""UPDATE audio_assets SET status = 'READY', filePath = :path, fileSha256 = :sha, fileSize = :size,
        durationMs = :duration, lastError = NULL WHERE id = :id AND status = 'GENERATING'""")
    suspend fun ready(id: String, path: String, sha: String, size: Long, duration: Long)

    @Query("""INSERT OR IGNORE INTO pronunciation_audio (variantId, target, audioId)
        SELECT :toVersion, target, audioId FROM pronunciation_audio WHERE variantId = :fromVersion""")
    suspend fun copyLinks(fromVersion: Long, toVersion: Long)
}
