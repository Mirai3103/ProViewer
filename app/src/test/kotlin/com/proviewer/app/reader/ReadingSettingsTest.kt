package com.proviewer.app.reader

import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingSettingsTest {

    private val global = ReadingSettings(LayoutChoice.Single, Direction.Rtl, FitMode.Width, SplitChoice.On, false)

    private fun overrides(
        layout: LayoutChoice? = null,
        direction: Direction? = null,
        fit: FitMode? = null,
        split: SplitChoice? = null,
        shift: Boolean? = null,
    ) = ReadingSettingsEntity("k", layout, direction, fit, split, shift)

    @Test
    fun unset_fields_follow_global() {
        assertEquals(global, effectiveSettings(global, null))
        assertEquals(global, effectiveSettings(global, overrides()))
        val eff = effectiveSettings(global, overrides(layout = LayoutChoice.TwoPage, shift = true))
        assertEquals(ReadingSettings(LayoutChoice.TwoPage, Direction.Rtl, FitMode.Width, SplitChoice.On, true), eff)
    }

    @Test
    fun override_sets_only_that_field() {
        val e = applyChange(null, "k", SettingChange.Layout(LayoutChoice.TwoPage))
        assertEquals(overrides(layout = LayoutChoice.TwoPage), e)
        assertNull(e.direction)
        assertNull(e.fit)
        assertNull(e.split)
        assertNull(e.shift)
    }

    @Test
    fun global_change_reaches_unset_fields() {
        val o = applyChange(null, "k", SettingChange.Layout(LayoutChoice.TwoPage))
        val changed = global.copy(fit = FitMode.Height, layout = LayoutChoice.Webtoon)
        val eff = effectiveSettings(changed, o)
        assertEquals(LayoutChoice.TwoPage, eff.layout) // overridden: the global change does not reach it
        assertEquals(FitMode.Height, eff.fit) // unset: follows the new global
    }

    @Test
    fun later_change_replaces_same_field() {
        var o = applyChange(null, "k", SettingChange.Dir(Direction.Ltr))
        o = applyChange(o, "k", SettingChange.Fit(FitMode.Height))
        o = applyChange(o, "k", SettingChange.Dir(Direction.Rtl))
        assertEquals(overrides(direction = Direction.Rtl, fit = FitMode.Height), o)
        o = applyChange(o, "k", SettingChange.Split(SplitChoice.Off))
        o = applyChange(o, "k", SettingChange.Shift(true))
        assertEquals(overrides(direction = Direction.Rtl, fit = FitMode.Height, split = SplitChoice.Off, shift = true), o)
    }

    // --- store -----------------------------------------------------------------

    /** In-memory [SettingsDao]; reads suspend for a while so unserialized read-modify-writes would interleave. */
    private class FakeSettingsDao : SettingsDao() {
        val globalRow = MutableStateFlow<GlobalSettingsEntity?>(null)
        val overrideRows = mutableMapOf<String, ReadingSettingsEntity>()

        override fun global(): Flow<GlobalSettingsEntity?> = globalRow
        override suspend fun globalOnce(): GlobalSettingsEntity? = globalRow.value
        override suspend fun upsertGlobal(g: GlobalSettingsEntity) {
            globalRow.value = g
        }

        override fun overrides(key: String): Flow<ReadingSettingsEntity?> = globalRow.map { overrideRows[key] }
        override suspend fun overridesOnce(key: String): ReadingSettingsEntity? {
            val row = overrideRows[key]
            delay(10)
            return row
        }

        override suspend fun upsertOverrides(e: ReadingSettingsEntity) {
            delay(10)
            overrideRows[e.key] = e
        }

        override suspend fun clearOverrides(key: String) {
            overrideRows.remove(key)
        }
    }

    private fun TestScope.store(dao: SettingsDao) =
        ReadingSettingsStore(this, dao, StandardTestDispatcher(testScheduler))

    @Test
    fun store_global_defaults_without_a_row_and_shift_is_not_stored() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        assertEquals(ReadingSettings.Default, store.global.first())
        store.setGlobal(global.copy(shift = true))
        advanceUntilIdle()
        assertEquals(global.copy(shift = false), store.global.first())
    }

    @Test
    fun set_global_creates_row_with_display_defaults_and_keeps_existing_display_fields() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        store.setGlobal(global)
        advanceUntilIdle()
        val created = dao.globalRow.value!!
        assertEquals(true, created.followSystemBrightness)
        assertEquals(0.5f, created.brightness)
        assertEquals(false, created.warm)
        assertEquals(0.5f, created.warmStrength)
        assertEquals(false, created.invert)
        assertEquals(false, created.grayscale)

        dao.globalRow.value = created.copy(followSystemBrightness = false, brightness = 0.2f, warm = true, invert = true)
        store.setGlobal(global.copy(layout = LayoutChoice.Webtoon))
        advanceUntilIdle()
        val kept = dao.globalRow.value!!
        assertEquals(LayoutChoice.Webtoon, kept.layout)
        assertEquals(false, kept.followSystemBrightness)
        assertEquals(0.2f, kept.brightness)
        assertEquals(true, kept.warm)
        assertEquals(true, kept.invert)
    }

    @Test
    fun overrides_of_one_key_do_not_lose_updates() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        store.override("k", SettingChange.Layout(LayoutChoice.TwoPage))
        store.override("k", SettingChange.Dir(Direction.Rtl))
        store.override("k", SettingChange.Fit(FitMode.Height))
        advanceUntilIdle()
        assertEquals(
            ReadingSettingsEntity("k", LayoutChoice.TwoPage, Direction.Rtl, FitMode.Height, null, null),
            dao.overrideRows["k"],
        )
        assertEquals(
            ReadingSettings(LayoutChoice.TwoPage, Direction.Rtl, FitMode.Height, SplitChoice.Auto, false),
            store.effective("k"),
        )
    }

    @Test
    fun reset_clears_the_key_only() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        store.override("a", SettingChange.Layout(LayoutChoice.TwoPage))
        store.override("b", SettingChange.Layout(LayoutChoice.Webtoon))
        advanceUntilIdle()
        store.reset("a")
        advanceUntilIdle()
        assertNull(dao.overrideRows["a"])
        assertEquals(LayoutChoice.Webtoon, dao.overrideRows["b"]?.layout)
    }
}
