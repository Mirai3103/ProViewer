package com.proviewer.app.reader

import android.util.Log
import com.proviewer.app.library.db.ProgressDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Writes reading positions to the [ProgressDao] off the main thread, coalescing bursts: [record]
 * only stores the update (the latest per key wins) and schedules one writer on [io]; page turns
 * and fling stops therefore cost a map put on the caller's thread, never a database access.
 *
 * Each write is `upsert(key, title, page, fraction, read = previousRead || reachedEnd, now, pageCount)`: the
 * read flag is sticky, so re-reading a finished chapter keeps it. [flush] writes whatever is
 * pending and returns once it (and any write already running) has completed; call it when the app
 * goes to the background so the last position is never lost.
 */
class ProgressRecorder(
    private val scope: CoroutineScope,
    private val dao: ProgressDao,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val onError: (Throwable) -> Unit = { Log.w(TAG, "progress write failed", it) },
) : ProgressSink {

    /** Guards [pending] and [writerScheduled]; held only for map operations, never across a write. */
    private val lock = Any()
    private val pending = LinkedHashMap<String, ProgressUpdate>()
    private var writerScheduled = false

    /** Serializes database writes and the removal of the update they write, keeping order per key. */
    private val writeMutex = Mutex()

    override fun record(update: ProgressUpdate) {
        val schedule = synchronized(lock) {
            pending[update.key] = update
            if (writerScheduled) {
                false
            } else {
                writerScheduled = true
                true
            }
        }
        if (schedule) scope.launch(io) { drain() }
    }

    /** Writes everything pending (and waits for a write in flight). Safe to call at any time. */
    suspend fun flush() {
        withContext(io) {
            var more = true
            // Every writeOne waits behind a write already in flight (it holds the mutex while it
            // removes and writes its update), so the final empty pass returns after that write.
            while (more) more = writeOne(releaseWriterWhenEmpty = false)
        }
    }

    /** The scheduled writer: drains the pending updates, then lets the next [record] reschedule. */
    private suspend fun drain() {
        var more = true
        while (more) more = writeOne(releaseWriterWhenEmpty = true)
    }

    /**
     * Takes the oldest pending update and writes it, under [writeMutex] so a concurrent [flush]
     * and the writer never reorder two writes of one key. Returns false when nothing was pending.
     */
    private suspend fun writeOne(releaseWriterWhenEmpty: Boolean): Boolean = writeMutex.withLock {
        val next = synchronized(lock) {
            val it = pending.entries.iterator()
            if (it.hasNext()) {
                it.next().value.also { _ -> it.remove() }
            } else {
                if (releaseWriterWhenEmpty) writerScheduled = false
                null
            }
        } ?: return@withLock false
        try {
            dao.upsertKeepingRead(
                uri = next.key,
                title = next.title,
                page = next.page,
                webtoonFraction = next.webtoonFraction,
                reachedEnd = next.reachedEnd,
                updatedAt = clock(),
                pageCount = next.pageCount,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
        true
    }
}

private const val TAG = "ProgressRecorder"
