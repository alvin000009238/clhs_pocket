package com.clhs.score.data

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

internal object TrendExportCache {
    const val SHARE_DIRECTORY = "trend-exports"
    const val PENDING_DIRECTORY = "trend-export-pending"

    private val lock = Any()
    private val epoch = AtomicLong()
    val generation: Long get() = epoch.get()

    fun requireActiveGeneration(generation: Long) {
        if (generation != epoch.get()) throw CancellationException("Trend export session ended")
    }

    fun <T> withActiveGeneration(generation: Long, block: () -> T): T = synchronized(lock) {
        requireActiveGeneration(generation)
        block()
    }

    fun clear(cacheDirectory: File) = synchronized(lock) {
        epoch.incrementAndGet()
        val failed = listOf(SHARE_DIRECTORY, PENDING_DIRECTORY)
            .map { File(cacheDirectory, it).deleteRecursively() }
            .any { !it }
        if (failed) throw IOException("Could not clear trend export cache")
    }
}
