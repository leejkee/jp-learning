package dev.example.jpcontext.domain

import kotlin.random.Random

/** Reservoir of one. The current row is eligible only if there are no other matching rows. */
internal class ExampleSampler<T>(private val currentId: Long?, private val random: Random) {
    private var matches = 0L
    private var current: T? = null
    private var next: T? = null

    fun offer(id: Long, row: T) {
        if (id == currentId) {
            current = row
        } else if (random.nextLong(++matches) == 0L) {
            next = row
        }
    }

    fun result(): T? = next ?: current
}
