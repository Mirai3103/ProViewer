package com.proviewer.app.library.scan

import android.net.Uri
import android.util.Log
import com.proviewer.app.library.FolderAccess
import com.proviewer.app.library.db.LibraryDao
import com.proviewer.app.library.db.RootEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * Walks every granted root and keeps the library tables in sync with it.
 *
 * Each root's top-level entries are classified one at a time, lazily, and the series found are
 * written with [LibraryDao.applyBatch] every 50 series or 200 ms (and at the end of each entry), so
 * the UI fills in progressively even for one huge folder; deletions happen once the root's walk
 * has completed. A failed listing never deletes anything: if the root cannot be listed, or any
 * top-level entry throws, that root's deletion pass is skipped for this scan.
 *
 * At most one scan runs. [requestScan] during a scan queues a single follow-up. All work runs on
 * [io]; [onChaptersChanged] is called (on [io]) with the uris of chapters whose file changed.
 */
class LibraryScanner(
    private val scope: CoroutineScope,
    private val dao: LibraryDao,
    private val access: FolderAccess,
    private val lister: ChildLister,
    private val rootEntry: (Uri) -> DocEntry,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val onChaptersChanged: (Collection<String>) -> Unit = {},
) {
    private val classifier = FolderClassifier(lister)
    private val lock = Any()
    private var running = false
    private var followUp = false
    private var generation = 0L
    private val _scanning = MutableStateFlow(false)

    /** True from the start of a scan until it, and its queued follow-up if any, finished. */
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    fun requestScan() {
        val token: Long
        synchronized(lock) {
            if (running) {
                followUp = true
                return
            }
            running = true
            followUp = false
            _scanning.value = true
            token = ++generation
        }
        val job = scope.launch {
            do {
                withContext(io) { scanAll() }
            } while (continueWithFollowUp())
        }
        // Covers cancellation, an exception and a scope that never ran the body: awaitIdle must not hang.
        job.invokeOnCompletion {
            synchronized(lock) {
                if (running && generation == token) {
                    running = false
                    followUp = false
                    _scanning.value = false
                }
            }
        }
    }

    /**
     * Decides atomically whether another pass is needed: either consumes the follow-up flag, or
     * marks the scanner idle. One critical section, so a request can never slip in between.
     */
    private fun continueWithFollowUp(): Boolean = synchronized(lock) {
        if (followUp) {
            followUp = false
            true
        } else {
            running = false
            _scanning.value = false
            false
        }
    }

    /** Suspends until no scan is running. */
    suspend fun awaitIdle() {
        _scanning.first { !it }
    }

    private suspend fun scanAll() {
        val start = System.nanoTime()
        var seriesCount = 0
        var chapterCount = 0
        try {
            for (root in dao.rootList()) {
                currentCoroutineContext().ensureActive()
                try {
                    val scanned = scanRoot(root) ?: continue
                    seriesCount += scanned.size
                    chapterCount += scanned.sumOf { it.chapters.size }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "scan of root ${root.name} failed", e)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "scan failed", e)
            return
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        Log.i(TAG, "scan took $ms ms ($seriesCount series, $chapterCount chapters)")
    }

    /** Returns what was scanned, or null when the root is not granted; a root that is not granted or cannot be listed is marked unavailable. */
    @OptIn(ExperimentalCoroutinesApi::class) // select's onTimeout
    private suspend fun scanRoot(root: RootEntity): List<ScannedSeries>? {
        val treeUri = Uri.parse(root.treeUri)
        if (!access.isGranted(treeUri)) {
            dao.setRootAvailable(root.treeUri, false)
            return null
        }

        val storedSeries = dao.seriesOfRoot(root.treeUri)
        val storedChapters = dao.chaptersOfRoot(root.treeUri)
        val storedByUri = storedChapters.associateBy { it.uri }

        val entries = try {
            lister.children(rootEntry(treeUri)).sortedWith(compareBy(NaturalOrder) { it.name })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // E.g. the SD card was removed: the grant is still held but nothing can be listed.
            Log.w(TAG, "cannot list root ${root.name}; marking it unavailable, keeping its rows", e)
            dao.setRootAvailable(root.treeUri, false)
            return emptyList()
        }
        dao.setRootAvailable(root.treeUri, true)

        val scanned = ArrayList<ScannedSeries>()
        val pending = ArrayList<ScannedSeries>()
        val changed = ArrayList<String>()
        var lastFlush = System.nanoTime()

        suspend fun flush() {
            if (pending.isNotEmpty()) {
                val plan = planUpserts(root.treeUri, pending, storedByUri)
                dao.applyBatch(plan.upsertSeries, plan.upsertChapters)
                changed += plan.changedChapters
                pending.clear()
            }
            lastFlush = System.nanoTime()
        }

        var failed = false
        for (entry in entries) {
            currentCoroutineContext().ensureActive()
            // The (blocking, possibly slow) classification runs in its own coroutine so that found
            // series can still be flushed on a timer while it waits on a listing.
            val found = Channel<ScannedSeries>(Channel.UNLIMITED)
            var failure: Throwable? = null
            coroutineScope {
                launch {
                    try {
                        for (series in classifier.classifyTopLevelSequence(entry)) {
                            ensureActive()
                            found.trySend(series)
                        }
                    } catch (e: CancellationException) {
                        // Close with the cause so a non-job cancellation counts as a failed entry
                        // (no deletions) instead of a clean end; a real job cancellation stops the consumer anyway.
                        found.close(e)
                        throw e
                    } catch (e: Exception) {
                        found.close(e)
                    } finally {
                        // Idempotent, first close wins: a close(e) above is never masked. Also
                        // wakes the consumer when a non-job CancellationException ends the walk.
                        found.close()
                    }
                }
                while (true) {
                    val result = if (pending.isEmpty()) {
                        found.receiveCatching()
                    } else {
                        val remainingMs = FLUSH_MS - (System.nanoTime() - lastFlush) / 1_000_000
                        // select is atomic: unlike withTimeoutOrNull { receive } a timeout can never
                        // swallow an element that was just handed over.
                        select<ChannelResult<ScannedSeries>?> {
                            found.onReceiveCatching { it }
                            onTimeout(maxOf(remainingMs, 0L)) { null }
                        }
                    }
                    if (result == null) {
                        flush()
                        continue
                    }
                    if (result.isClosed) {
                        failure = result.exceptionOrNull()
                        break
                    }
                    val series = result.getOrThrow()
                    scanned += series
                    pending += series
                    if (pending.size >= FLUSH_SERIES) flush()
                }
            }
            failure?.let {
                Log.w(TAG, "cannot classify ${entry.name}; skipping deletions for this scan", it)
                failed = true
            }
            // Also after a failure: what was found before the exception is valid and is kept.
            flush()
        }

        if (!failed) {
            val plan = planSync(root.treeUri, scanned, storedSeries, storedChapters)
            if (plan.deleteChapters.isNotEmpty()) dao.deleteChapters(plan.deleteChapters)
            if (plan.deleteSeries.isNotEmpty()) dao.deleteSeries(plan.deleteSeries)
        }
        if (changed.isNotEmpty()) onChaptersChanged(changed)
        return scanned
    }

    private companion object {
        const val TAG = "LibraryScanner"
        const val FLUSH_SERIES = 50
        const val FLUSH_MS = 200L
    }
}
