package com.proviewer.app.reader.display

import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReadingSettings
import com.proviewer.app.reader.SplitChoice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayStoreTest {

    private class FakeSettingsDao(initial: GlobalSettingsEntity? = null) : SettingsDao() {
        val globalRow = MutableStateFlow(initial)
        var upserts = 0

        override fun global(): Flow<GlobalSettingsEntity?> = globalRow
        override suspend fun globalOnce(): GlobalSettingsEntity? = globalRow.value
        override suspend fun upsertGlobal(g: GlobalSettingsEntity) {
            upserts++
            globalRow.value = g
        }

        override fun overrides(key: String): Flow<ReadingSettingsEntity?> = error("unused")
        override suspend fun overridesOnce(key: String): ReadingSettingsEntity? = error("unused")
        override suspend fun upsertOverrides(e: ReadingSettingsEntity) = error("unused")
        override suspend fun clearOverrides(key: String) = error("unused")
    }

    private fun row(
        layout: LayoutChoice = LayoutChoice.Auto,
        direction: Direction = Direction.Ltr,
        fit: FitMode = FitMode.Screen,
        split: SplitChoice = SplitChoice.Auto,
    ) = GlobalSettingsEntity(
        layout = layout, direction = direction, fit = fit, split = split,
        followSystemBrightness = true, brightness = 0.5f, warm = false, warmStrength = 0.5f,
        invert = false, grayscale = false,
    )

    private fun TestScope.store(dao: SettingsDao) =
        DisplayStore(this, dao, StandardTestDispatcher(testScheduler), Mutex())

    @Test
    fun display_store_coalesces_to_latest() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        advanceUntilIdle() // the initial load
        repeat(20) { i -> store.update(DisplaySettings(followSystem = false, brightness = i / 20f)) }
        val last = DisplaySettings(followSystem = false, brightness = 19 / 20f)
        assertEquals(last, store.settings.value)
        assertEquals(0, dao.upserts)
        advanceUntilIdle()
        assertEquals(1, dao.upserts)
        val written = dao.globalRow.value!!
        assertEquals(false, written.followSystemBrightness)
        assertEquals(19 / 20f, written.brightness)
    }

    @Test
    fun loads_the_row_and_is_off_without_one() = runTest {
        assertEquals(DisplaySettings.Off, store(FakeSettingsDao()).settings.value)

        val stored = row().copy(
            followSystemBrightness = false, brightness = 0.1f, warm = true, warmStrength = 0.7f, invert = true,
        )
        val loaded = store(FakeSettingsDao(stored))
        advanceUntilIdle()
        assertEquals(DisplaySettings(false, 0.1f, true, 0.7f, true, false), loaded.settings.value)
    }

    @Test
    fun an_update_before_the_load_finishes_wins() = runTest {
        val store = store(FakeSettingsDao(row().copy(invert = true)))
        val mine = DisplaySettings(grayscale = true)
        store.update(mine)
        advanceUntilIdle()
        assertEquals(mine, store.settings.value)
    }

    @Test
    fun write_keeps_the_reading_fields_of_an_existing_row() = runTest {
        val existing = row(LayoutChoice.Webtoon, Direction.Rtl, FitMode.Height, SplitChoice.Off)
        val dao = FakeSettingsDao(existing)
        val store = store(dao)
        store.update(
            DisplaySettings(followSystem = false, brightness = 0.3f, warm = true, warmStrength = 0.9f, invert = true, grayscale = true),
        )
        advanceUntilIdle()
        assertEquals(
            existing.copy(
                followSystemBrightness = false, brightness = 0.3f, warm = true, warmStrength = 0.9f,
                invert = true, grayscale = true,
            ),
            dao.globalRow.value,
        )
    }

    @Test
    fun write_without_a_row_uses_the_reading_defaults() = runTest {
        val dao = FakeSettingsDao()
        val store = store(dao)
        store.update(DisplaySettings(invert = true))
        advanceUntilIdle()
        val created = dao.globalRow.value
        assertNotNull(created)
        val d = ReadingSettings.Default
        assertEquals(
            listOf(d.layout, d.direction, d.fit, d.split),
            listOf(created!!.layout, created.direction, created.fit, created.split),
        )
        assertEquals(true, created.invert)
    }
}
