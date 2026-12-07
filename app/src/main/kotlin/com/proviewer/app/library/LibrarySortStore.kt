package com.proviewer.app.library

import android.util.Log
import com.proviewer.app.library.db.SettingsDao
import com.proviewer.app.reader.newGlobalRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

/**
 * The library sort order, kept in the global settings row next to the reading defaults, the display
 * settings and the reader controls. Same semantics as `ReaderControlsStore`: [sort] changes at
 * once on [update], an earlier [update] is never overwritten by the initial load, database writes
 * are conflated, and each write reads the row and replaces only `librarySort` under the shared
 * [writeLock].
 */
class LibrarySortStore(
    private val scope: CoroutineScope,
    private val dao: SettingsDao,
    private val io: CoroutineDispatcher,
    private val writeLock: Mutex,
) {
    private val state = MutableStateFlow<LibrarySort?>(null)

    /**
     * The current sort: null until the row has been read (the grid must not guess), then the stored
     * value; a missing row means [LibrarySort.Recent]. A failed load also falls back to
     * [LibrarySort.Recent] (the library must not stay blank); nothing is written unless [update] is
     * called, and a write re-reads the row, so a stored sort is never overwritten by the fallback.
     */
    val sort: StateFlow<LibrarySort?> = state.asStateFlow()

    private val stateLock = Any()
    private var changed = false

    /** The value waiting for the writer; null while the writer is idle. */
    private val pending = AtomicReference<LibrarySort?>(null)

    init {
        scope.launch(io) {
            try {
                val row = dao.globalOnce()
                // A change made before the row arrived is newer than the row.
                synchronized(stateLock) {
                    if (!changed) state.value = row?.librarySort ?: LibrarySort.Recent
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading the library sort failed", e)
                synchronized(stateLock) { if (!changed) state.value = LibrarySort.Recent }
            }
        }
    }

    /** Applies [s] now and stores it in the background. */
    fun update(s: LibrarySort) {
        synchronized(stateLock) {
            changed = true
            state.value = s
        }
        // The first value after an idle writer starts one; later values only replace the pending one.
        if (pending.getAndSet(s) == null) scope.launch(io) { drain() }
    }

    private suspend fun drain() {
        while (true) {
            val s = pending.getAndSet(null) ?: return
            try {
                writeLock.withLock {
                    val row = dao.globalOnce()
                    dao.upsertGlobal(row?.copy(librarySort = s) ?: newGlobalRow().copy(librarySort = s))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "writing the library sort failed", e)
            }
        }
    }
}

private const val TAG = "LibrarySortStore"
