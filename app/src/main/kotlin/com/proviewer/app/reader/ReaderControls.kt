package com.proviewer.app.reader

import android.util.Log
import androidx.compose.runtime.compositionLocalOf
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import com.proviewer.app.reader.display.DisplaySettings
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

/** The global reader controls: the tap-zone preset, the menu button and whether the first-open hint was seen. */
data class ReaderControls(
    val tapZones: TapZones = TapZones.Default,
    val menuButton: Boolean = false,
    val tapHintShown: Boolean = false,
) {
    /** The menu button is shown when asked for, and always with [TapZones.Off] (the only way left to open the menu). */
    val menuButtonShown: Boolean get() = menuButton || tapZones == TapZones.Off
}

/**
 * The reader's controls and the callback that changes them; the default ignores changes. [loaded]
 * is false until the store has read the stored row: [controls] is then only the defaults, and
 * writing them back would replace the user's choices.
 */
data class ReaderControlsHandle(
    val controls: ReaderControls,
    val update: (ReaderControls) -> Unit,
    val loaded: Boolean = true,
)

// Not static: the first-open hint writes a flag at the first page render, and a static local would
// recompose the whole app tree for it. Only the readers of the value recompose.
val LocalReaderControls = compositionLocalOf { ReaderControlsHandle(ReaderControls(), {}) }

/**
 * The reader controls, kept in the global settings row next to the reading defaults and the display
 * settings. Same semantics as `DisplayStore`: [controls] changes at once on [update], an earlier
 * [update] is never overwritten by the initial load, database writes are conflated, and each write
 * reads the row and replaces only these fields under the shared [writeLock].
 */
class ReaderControlsStore(
    private val scope: CoroutineScope,
    private val dao: SettingsDao,
    private val io: CoroutineDispatcher,
    private val writeLock: Mutex,
) {
    private val state = MutableStateFlow(ReaderControls())

    /** The current controls: loaded from the row (the defaults while there is none). */
    val controls: StateFlow<ReaderControls> = state.asStateFlow()

    private val loadedState = MutableStateFlow(false)

    /**
     * True once [controls] is authoritative: the first load has landed (with or without a row), or
     * an [update] already replaced the value. It stays false when the load fails, so nothing writes
     * the defaults over a row that could not be read.
     */
    val loaded: StateFlow<Boolean> = loadedState.asStateFlow()

    private val stateLock = Any()
    private var changed = false

    /** The value waiting for the writer; null while the writer is idle. */
    private val pending = AtomicReference<ReaderControls?>(null)

    init {
        scope.launch(io) {
            try {
                val row = dao.globalOnce()
                // A change made before the row arrived is newer than the row.
                synchronized(stateLock) {
                    if (!changed && row != null) state.value = row.toControls()
                    loadedState.value = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading the reader controls failed", e)
            }
        }
    }

    /** Applies [c] now and stores it in the background. */
    fun update(c: ReaderControls) {
        synchronized(stateLock) {
            changed = true
            state.value = c
            loadedState.value = true
        }
        // The first value after an idle writer starts one; later values only replace the pending one.
        if (pending.getAndSet(c) == null) scope.launch(io) { drain() }
    }

    private suspend fun drain() {
        while (true) {
            val c = pending.getAndSet(null) ?: return
            try {
                writeLock.withLock {
                    val row = dao.globalOnce()
                    dao.upsertGlobal(row?.withControls(c) ?: newGlobalRow(c))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "writing the reader controls failed", e)
            }
        }
    }
}

private fun GlobalSettingsEntity.toControls() = ReaderControls(tapZones, menuButton, tapHintShown)

private fun GlobalSettingsEntity.withControls(c: ReaderControls) =
    copy(tapZones = c.tapZones, menuButton = c.menuButton, tapHintShown = c.tapHintShown)

/** A first global row: the reading defaults, the display filters off, the controls [c] and the default library sort. */
internal fun newGlobalRow(c: ReaderControls = ReaderControls()) = DisplaySettings.Off.let { off ->
    GlobalSettingsEntity(
        layout = ReadingSettings.Default.layout,
        direction = ReadingSettings.Default.direction,
        fit = ReadingSettings.Default.fit,
        split = ReadingSettings.Default.split,
        followSystemBrightness = off.followSystem,
        brightness = off.brightness,
        warm = off.warm,
        warmStrength = off.warmStrength,
        invert = off.invert,
        grayscale = off.grayscale,
        tapZones = c.tapZones,
        menuButton = c.menuButton,
        tapHintShown = c.tapHintShown,
    )
}

private const val TAG = "ReaderControlsStore"
