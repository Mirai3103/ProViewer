package com.proviewer.app.reader.display

import android.util.Log
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import com.proviewer.app.reader.ReadingSettings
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
 * The display settings, kept in the global settings row next to the reading defaults. [settings]
 * changes at once on [update]; the database write is conflated (while one is pending or running
 * only the latest value is kept), so dragging a slider writes a handful of times, not per frame.
 *
 * The row is also written by `ReadingSettingsStore`, so both read-modify-write it under the same
 * [writeLock]: this store replaces the display fields and keeps the reading fields.
 */
class DisplayStore(
    private val scope: CoroutineScope,
    private val dao: SettingsDao,
    private val io: CoroutineDispatcher,
    private val writeLock: Mutex,
) {
    private val state = MutableStateFlow(DisplaySettings.Off)

    /** The current settings: loaded from the row ([DisplaySettings.Off] while there is none). */
    val settings: StateFlow<DisplaySettings> = state.asStateFlow()

    private val stateLock = Any()
    private var changed = false

    /** The value waiting for the writer; null while the writer is idle. */
    private val pending = AtomicReference<DisplaySettings?>(null)

    init {
        scope.launch(io) {
            try {
                val row = dao.globalOnce() ?: return@launch
                // A change made before the row arrived is newer than the row.
                synchronized(stateLock) { if (!changed) state.value = row.toDisplay() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading the display settings failed", e)
            }
        }
    }

    /** Applies [d] now and stores it in the background. */
    fun update(d: DisplaySettings) {
        synchronized(stateLock) {
            changed = true
            state.value = d
        }
        // The first value after an idle writer starts one; later values only replace the pending one.
        if (pending.getAndSet(d) == null) scope.launch(io) { drain() }
    }

    private suspend fun drain() {
        while (true) {
            val d = pending.getAndSet(null) ?: return
            try {
                writeLock.withLock {
                    val row = dao.globalOnce()
                    dao.upsertGlobal(row?.withDisplay(d) ?: newRow(d))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "writing the display settings failed", e)
            }
        }
    }
}

private fun GlobalSettingsEntity.toDisplay() = DisplaySettings(
    followSystem = followSystemBrightness,
    brightness = brightness,
    warm = warm,
    warmStrength = warmStrength,
    invert = invert,
    grayscale = grayscale,
)

private fun GlobalSettingsEntity.withDisplay(d: DisplaySettings) = copy(
    followSystemBrightness = d.followSystem,
    brightness = d.brightness,
    warm = d.warm,
    warmStrength = d.warmStrength,
    invert = d.invert,
    grayscale = d.grayscale,
)

/** A first global row: the reading defaults with the display values [d]. */
private fun newRow(d: DisplaySettings) = GlobalSettingsEntity(
    layout = ReadingSettings.Default.layout,
    direction = ReadingSettings.Default.direction,
    fit = ReadingSettings.Default.fit,
    split = ReadingSettings.Default.split,
    followSystemBrightness = d.followSystem,
    brightness = d.brightness,
    warm = d.warm,
    warmStrength = d.warmStrength,
    invert = d.invert,
    grayscale = d.grayscale,
)

private const val TAG = "DisplayStore"
