package dev.example.jpcontext.domain

import java.time.Clock
import java.util.Locale
import kotlin.random.Random

enum class LearningState { SEEN, LEARNING, MASTERED }
enum class ReviewResult { CORRECT, WRONG, REVEAL }

data class ReviewProgress(
    val state: LearningState = LearningState.SEEN,
    val correctStreak: Int = 0,
    val firstStreakCorrectAt: Long? = null,
    val lastReviewAt: Long? = null,
    val dueAt: Long? = null,
    val lastResult: ReviewResult? = null,
)

class ReviewScheduler(private val clock: Clock = Clock.systemUTC()) {
    fun apply(previous: ReviewProgress, result: ReviewResult): ReviewProgress {
        val now = clock.millis()
        if (result != ReviewResult.CORRECT) {
            return ReviewProgress(LearningState.LEARNING, lastReviewAt = now, dueAt = now + TEN_MINUTES, lastResult = result)
        }

        val streak = previous.correctStreak + 1
        val first = previous.firstStreakCorrectAt ?: now
        val mastered = streak >= 3 && now - first >= DAY
        val interval = when {
            mastered -> 7 * DAY
            streak == 1 -> TEN_MINUTES
            else -> DAY
        }
        return ReviewProgress(
            if (mastered) LearningState.MASTERED else LearningState.LEARNING,
            streak, first, now, now + interval, result,
        )
    }

    fun prioritize(
        candidates: Map<String, ReviewProgress>,
        limit: Int = 10,
        random: Random = Random.Default,
    ): List<String> {
        val now = clock.millis()
        return candidates.keys.shuffled(random).sortedBy { key ->
            val progress = candidates.getValue(key)
            when {
                progress.dueAt?.let { it <= now } == true -> 0
                progress.lastResult == ReviewResult.WRONG || progress.lastResult == ReviewResult.REVEAL -> 1
                progress.lastReviewAt == null -> 2
                else -> 3
            }
        }.take(limit)
    }

    companion object {
        private const val TEN_MINUTES = 600_000L
        private const val DAY = 86_400_000L

        fun grade(expected: String, answer: String): ReviewResult {
            val accepted = when (expected) {
                "shi" -> "si"
                "chi" -> "ti"
                "tsu" -> "tu"
                "fu" -> "hu"
                "ji" -> "zi"
                "sha" -> "sya"
                "shu" -> "syu"
                "sho" -> "syo"
                "cha" -> "tya"
                "chu" -> "tyu"
                "cho" -> "tyo"
                else -> null
            }
            val normalized = answer.trim().lowercase(Locale.ROOT)
            return if (normalized == expected || normalized == accepted) ReviewResult.CORRECT else ReviewResult.WRONG
        }
    }
}
