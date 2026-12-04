package com.proviewer.app.reader

import android.util.Log
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import com.proviewer.app.reader.display.DisplaySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The reading choices that can be a global default and a per-series override. */
data class ReadingSettings(
    val layout: LayoutChoice,
    val direction: Direction,
    val fit: FitMode,
    val split: SplitChoice,
    val shift: Boolean,
) {
    companion object {
        val Default = ReadingSettings(LayoutChoice.Auto, Direction.Ltr, FitMode.Screen, SplitChoice.Auto, false)
    }
}

/** The settings a series reads with: each field is the series' override when set, else the global default. */
fun effectiveSettings(global: ReadingSettings, o: ReadingSettingsEntity?): ReadingSettings = ReadingSettings(
    layout = o?.layout ?: global.layout,
    direction = o?.direction ?: global.direction,
    fit = o?.fit ?: global.fit,
    split = o?.split ?: global.split,
    shift = o?.shift ?: global.shift,
)

/** One reading setting the user changed; only this field becomes an override. */
sealed interface SettingChange {
    data class Layout(val v: LayoutChoice) : SettingChange
    data class Dir(val v: Direction) : SettingChange
    data class Fit(val v: FitMode) : SettingChange
    data class Split(val v: SplitChoice) : SettingChange
    data class Shift(val v: Boolean) : SettingChange
}

/** [o] (or an empty row for [key]) with only the field of [change] set. */
fun applyChange(o: ReadingSettingsEntity?, key: String, change: SettingChange): ReadingSettingsEntity {
    val base = o ?: ReadingSettingsEntity(key, null, null, null, null, null)
    return when (change) {
        is SettingChange.Layout -> base.copy(layout = change.v)
        is SettingChange.Dir -> base.copy(direction = change.v)
        is SettingChange.Fit -> base.copy(fit = change.v)
        is SettingChange.Split -> base.copy(split = change.v)
        is SettingChange.Shift -> base.copy(shift = change.v)
    }
}

/** Where the reader stores overrides. Both calls are main-safe and return at once. */
interface SettingsSink {
    fun override(key: String, change: SettingChange)
    fun reset(key: String)
}

/** What a reader session stores its changes under: the settings [key], the defaults a reset restores, and the [sink]. */
data class SettingsBinding(val key: String, val defaults: ReadingSettings, val sink: SettingsSink)

/**
 * Reads and writes the global reading defaults and the per-key overrides through [dao]. Every
 * write runs on [io] (the application passes `Dispatchers.IO.limitedParallelism(1)`) and the
 * read-modify-write sequences hold [writeLock], so two quick changes of one key never lose an
 * update even though each DAO call suspends. The display store writes the same global row, so the
 * application gives both stores one lock.
 *
 * The global row also holds the display filters, which this store never touches: [setGlobal]
 * keeps an existing row's display fields. Global `shift` is not stored (it is per series only).
 */
class ReadingSettingsStore(
    private val scope: CoroutineScope,
    private val dao: SettingsDao,
    private val io: CoroutineDispatcher,
    private val writeLock: Mutex = Mutex(),
) : SettingsSink {

    /** The global reading defaults: the row's reading fields, [ReadingSettings.Default] without a row. */
    val global: Flow<ReadingSettings> = dao.global().map { it?.toReading() ?: ReadingSettings.Default }

    /** The settings for [key]: its overrides over the global defaults. Reads off the main thread. */
    suspend fun effective(key: String): ReadingSettings = withContext(io) {
        // Behind the write lock, so a change made just before this read has landed.
        writeLock.withLock { effectiveSettings(global.first(), dao.overridesOnce(key)) }
    }

    /** Stores [s] as the global default (layout, direction, fit and split); shift is ignored. */
    fun setGlobal(s: ReadingSettings) = write("global defaults") {
        val row = dao.globalOnce()
        dao.upsertGlobal(
            row?.copy(layout = s.layout, direction = s.direction, fit = s.fit, split = s.split)
                ?: newGlobalRow(s),
        )
    }

    override fun override(key: String, change: SettingChange) = write("override of $key") {
        dao.upsertOverrides(applyChange(dao.overridesOnce(key), key, change))
    }

    override fun reset(key: String) = write("reset of $key") { dao.clearOverrides(key) }

    private fun write(what: String, block: suspend () -> Unit) {
        scope.launch(io) {
            try {
                writeLock.withLock { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "writing the $what failed", e)
            }
        }
    }
}

private fun GlobalSettingsEntity.toReading() = ReadingSettings(layout, direction, fit, split, shift = false)

/** A first global row: the given reading fields with the display filters off ([DisplaySettings.Off]). */
private fun newGlobalRow(s: ReadingSettings) = DisplaySettings.Off.let { off ->
    GlobalSettingsEntity(
        layout = s.layout,
        direction = s.direction,
        fit = s.fit,
        split = s.split,
        followSystemBrightness = off.followSystem,
        brightness = off.brightness,
        warm = off.warm,
        warmStrength = off.warmStrength,
        invert = off.invert,
        grayscale = off.grayscale,
    )
}

private const val TAG = "ReadingSettings"
