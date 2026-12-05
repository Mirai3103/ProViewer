package com.proviewer.app.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.LibraryDb
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderControls
import com.proviewer.app.reader.ReaderControlsStore
import com.proviewer.app.reader.ReadingSettings
import com.proviewer.app.reader.ReadingSettingsStore
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.display.DisplaySettings
import com.proviewer.app.reader.display.DisplayStore
import com.proviewer.app.reader.TapZones
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** [ReaderControlsStore] against a real in-memory [LibraryDb]: the stored row, not a fake DAO. */
@RunWith(AndroidJUnit4::class)
class ReaderControlsStoreTest {

    private lateinit var db: LibraryDb
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LibraryDb::class.java).build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun row(brightness: Float = 0.5f, tapZones: TapZones = TapZones.Default) = GlobalSettingsEntity(
        layout = LayoutChoice.Auto,
        direction = Direction.Ltr,
        fit = FitMode.Width,
        split = SplitChoice.Auto,
        followSystemBrightness = false,
        brightness = brightness,
        warm = false,
        warmStrength = 0.5f,
        invert = false,
        grayscale = false,
        tapZones = tapZones,
    )

    private fun store() = ReaderControlsStore(scope, db.settingsDao(), Dispatchers.IO, Mutex())

    /** Polls the stored row until [ok] accepts it (the write is asynchronous). */
    private fun awaitRow(ok: (GlobalSettingsEntity) -> Boolean): GlobalSettingsEntity = runBlocking {
        withTimeout(5_000) {
            while (true) {
                val r = db.settingsDao().globalOnce()
                if (r != null && ok(r)) return@withTimeout r
                kotlinx.coroutines.delay(20)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    @Test
    fun update_persists_and_keeps_other_fields() {
        runBlocking { db.settingsDao().upsertGlobal(row(brightness = 0.3f)) }
        val store = store()

        store.update(ReaderControls(TapZones.Off, menuButton = true, tapHintShown = true))

        val r = awaitRow { it.tapZones == TapZones.Off && it.menuButton && it.tapHintShown }
        assertEquals(0.3f, r.brightness)
        assertEquals(LayoutChoice.Auto, r.layout)
        assertEquals(ReaderControls(TapZones.Off, true, true), store.controls.value)
    }

    @Test
    fun update_before_load_wins() {
        runBlocking { db.settingsDao().upsertGlobal(row(tapZones = TapZones.Kindle)) }
        val store = store()

        store.update(ReaderControls(TapZones.Off))

        awaitRow { it.tapZones == TapZones.Off }
        // Give a late initial load the chance to (wrongly) overwrite the state.
        runBlocking { kotlinx.coroutines.delay(300) }
        assertEquals(TapZones.Off, store.controls.value.tapZones)
        assertEquals(TapZones.Off, runBlocking { db.settingsDao().globalOnce() }!!.tapZones)
    }

    @Test
    fun loads_stored_controls() {
        runBlocking {
            db.settingsDao().upsertGlobal(row(tapZones = TapZones.Kindle).copy(menuButton = true))
        }
        val store = store()

        val loaded = runBlocking {
            withTimeout(5_000) { store.controls.first { it.tapZones == TapZones.Kindle } }
        }
        assertEquals(ReaderControls(TapZones.Kindle, menuButton = true), loaded)
    }

    @Test
    fun first_update_without_a_row_creates_one() {
        val store = store()

        store.update(ReaderControls(TapZones.Kindle, tapHintShown = true))

        val r = awaitRow { it.tapHintShown }
        assertEquals(TapZones.Kindle, r.tapZones)
    }

    @Test
    fun loaded_is_set_after_the_load_with_or_without_a_row() {
        val withoutRow = store()
        runBlocking { withTimeout(5_000) { withoutRow.loaded.first { it } } }
        assertEquals(ReaderControls(), withoutRow.controls.value)

        runBlocking { db.settingsDao().upsertGlobal(row(tapZones = TapZones.Kindle)) }
        val withRow = store()
        runBlocking { withTimeout(5_000) { withRow.loaded.first { it } } }
        assertEquals(TapZones.Kindle, withRow.controls.value.tapZones)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun three_stores_share_the_global_row_without_clobbering() {
        val lock = Mutex()
        val io = Dispatchers.IO.limitedParallelism(1)
        val controls = ReaderControlsStore(scope, db.settingsDao(), io, lock)
        val display = DisplayStore(scope, db.settingsDao(), io, lock)
        val reading = ReadingSettingsStore(scope, db.settingsDao(), io, lock)

        controls.update(ReaderControls(TapZones.Kindle, menuButton = true, tapHintShown = true))
        awaitRow { it.tapZones == TapZones.Kindle && it.menuButton && it.tapHintShown }
        display.update(DisplaySettings.Off.copy(followSystem = false, brightness = 0.8f))
        awaitRow { it.brightness == 0.8f }
        reading.setGlobal(ReadingSettings.Default.copy(layout = LayoutChoice.Webtoon))

        val r = awaitRow { it.layout == LayoutChoice.Webtoon }
        assertEquals(TapZones.Kindle, r.tapZones)
        assertTrue(r.menuButton)
        assertTrue(r.tapHintShown)
        assertEquals(0.8f, r.brightness)
        assertFalse(r.followSystemBrightness)
        assertEquals(LayoutChoice.Webtoon, r.layout)
    }
}
