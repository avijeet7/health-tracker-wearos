package com.avijeet.healthtracker.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Durable on-watch buffer of samples waiting to be uploaded (one JSON object per line).
 * Samples survive app restarts and offline periods; the server de-duplicates re-sends.
 */
class SampleQueue private constructor(private val file: File) {
    private val lock = Mutex()
    private val _size = MutableStateFlow(countLines())
    val size: StateFlow<Int> = _size

    suspend fun append(samples: List<SampleDto>) {
        if (samples.isEmpty()) return
        withContext(Dispatchers.IO) {
            lock.withLock {
                trimIfTooLarge(samples.size)
                file.appendText(samples.joinToString("") { json.encodeToString(SampleDto.serializer(), it) + "\n" })
                _size.value = countLines()
            }
        }
    }

    /** Returns up to [max] oldest samples without removing them. */
    suspend fun peek(max: Int): List<SampleDto> = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!file.exists()) return@withLock emptyList()
            file.useLines { lines ->
                lines.filter { it.isNotBlank() }.take(max)
                    .mapNotNull { runCatching { json.decodeFromString(SampleDto.serializer(), it) }.getOrNull() }
                    .toList()
            }
        }
    }

    /** Removes the [n] oldest samples (after they were uploaded). */
    suspend fun remove(n: Int) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!file.exists()) return@withLock
            val rest = file.readLines().filter { it.isNotBlank() }.drop(n)
            file.writeText(rest.joinToString("") { "$it\n" })
            _size.value = rest.size
        }
    }

    private fun trimIfTooLarge(incoming: Int) {
        val current = countLines()
        if (current + incoming <= MAX_QUEUED) return
        // Offline for a long time: drop the oldest so the file can't grow without bound.
        val keep = file.readLines().filter { it.isNotBlank() }.takeLast(MAX_QUEUED - incoming)
        file.writeText(keep.joinToString("") { "$it\n" })
    }

    private fun countLines(): Int =
        if (file.exists()) file.useLines { l -> l.count { it.isNotBlank() } } else 0

    companion object {
        private const val MAX_QUEUED = 50_000
        private val json = Json { ignoreUnknownKeys = true }

        @Volatile private var instance: SampleQueue? = null

        fun get(context: Context): SampleQueue = instance ?: synchronized(this) {
            instance ?: SampleQueue(File(context.applicationContext.filesDir, "pending_samples.jsonl"))
                .also { instance = it }
        }
    }
}
