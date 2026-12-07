package com.proviewer.app.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.LibraryDb
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.SettingsDao
import kotlinx.coroutines.flow.Flow
import com.proviewer.app.reader.newGlobalRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** [LibrarySortStore] against a real in-memory [LibraryDb]: the stored row, not a fake DAO. */
@RunWith(AndroidJUnit4::class)
class LibrarySortStoreTest {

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

    private fun store() = LibrarySortStore(scope, db.settingsDao(), Dispatchers.IO, Mutex())

    /** Polls the stored row until [ok] accepts it (the write is asynchronous). */
    private fun awaitRow(ok: (GlobalSettingsEntity) -> Boolean): GlobalSettingsEntity = runBlocking {
        withTimeout(5_000) {
            while (true) {
                val r = db.settingsDao().globalOnce()
                if (r != null && ok(r)) return@withTimeout r
                delay(20)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    @Test
    fun update_without_row_creates_it() {
        val store = store()

        store.update(LibrarySort.Name)

        val r = awaitRow { it.librarySort == LibrarySort.Name }
        assertEquals(newGlobalRow().copy(librarySort = LibrarySort.Name), r)
        assertEquals(LibrarySort.Name, store.sort.value)
    }

    @Test
    fun update_keeps_other_columns() {
        runBlocking { db.settingsDao().upsertGlobal(newGlobalRow().copy(menuButton = true, brightness = 0.3f)) }
        val store = store()

        store.update(LibrarySort.Name)

        val r = awaitRow { it.librarySort == LibrarySort.Name }
        assertTrue(r.menuButton)
        assertEquals(0.3f, r.brightness)
    }

    @Test
    fun a_missing_row_loads_as_recent() {
        val withoutRow = store()
        runBlocking { withTimeout(5_000) { withoutRow.sort.first { it != null } } }
        assertEquals(LibrarySort.Recent, withoutRow.sort.value)
    }

    @Test
    fun loads_stored_sort() {
        runBlocking { db.settingsDao().upsertGlobal(newGlobalRow().copy(librarySort = LibrarySort.Name)) }

        val loaded = runBlocking { withTimeout(5_000) { store().sort.first { it != null } } }

        assertEquals(LibrarySort.Name, loaded)
    }

    @Test
    fun update_before_load_wins() {
        runBlocking { db.settingsDao().upsertGlobal(newGlobalRow()) }
        val store = store()

        store.update(LibrarySort.Name)

        awaitRow { it.librarySort == LibrarySort.Name }
        // Give a late initial load the chance to (wrongly) overwrite the state.
        runBlocking { delay(300) }
        assertEquals(LibrarySort.Name, store.sort.value)
        assertEquals(LibrarySort.Name, runBlocking { db.settingsDao().globalOnce() }!!.librarySort)
    }

    @Test
    fun a_failed_read_falls_back_to_recent() {
        // A read that throws once must not leave the sort null for good (the library would stay blank).
        val failing = object : SettingsDao() {
            override fun global(): Flow<GlobalSettingsEntity?> = error("unused")
            override suspend fun globalOnce(): GlobalSettingsEntity? = throw java.io.IOException("read failed")
            override suspend fun upsertGlobal(g: GlobalSettingsEntity) = error("unused")
            override fun overrides(key: String): Flow<ReadingSettingsEntity?> = error("unused")
            override suspend fun overridesOnce(key: String): ReadingSettingsEntity? = error("unused")
            override suspend fun upsertOverrides(e: ReadingSettingsEntity) = error("unused")
            override suspend fun clearOverrides(key: String) = error("unused")
        }

        val store = LibrarySortStore(scope, failing, Dispatchers.IO, Mutex())

        val loaded = runBlocking { withTimeout(5_000) { store.sort.first { it != null } } }
        assertEquals(LibrarySort.Recent, loaded)
    }
}
