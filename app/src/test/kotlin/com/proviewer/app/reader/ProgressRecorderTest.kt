package com.proviewer.app.reader

import com.proviewer.app.library.db.ProgressDao
import com.proviewer.app.library.db.ProgressEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressRecorderTest {

    /** In-memory [ProgressDao]; counts upserts. */
    private class FakeProgressDao : ProgressDao() {
        val rows = mutableMapOf<String, ProgressEntity>()
        val upserts = mutableListOf<ProgressEntity>()

        override suspend fun upsert(p: ProgressEntity) {
            upserts += p
            rows[p.uri] = p
        }

        override suspend fun get(uri: String): ProgressEntity? = rows[uri]
        override fun latest(): Flow<ProgressEntity?> = emptyFlow()
        override fun latestInSeries(seriesUri: String): Flow<ProgressEntity?> = emptyFlow()
        override suspend fun markUnread(uri: String) = error("unused")
        override suspend fun updateRead(uri: String, read: Boolean): Int = error("unused")
        override suspend fun chapterTitle(uri: String): String? = error("unused")
    }

    private fun update(key: String = "k", page: Int, end: Boolean = false, fraction: Float? = null) =
        ProgressUpdate(key, "Title $key", page, 20, fraction, end)

    private fun TestScope.recorder(dao: ProgressDao, now: () -> Long = { 100L }) =
        ProgressRecorder(this, dao, StandardTestDispatcher(testScheduler), now)

    @Test
    fun recorder_coalesces_to_latest() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        for (p in 1..10) r.record(update(page = p))
        advanceUntilIdle()
        assertEquals(1, dao.upserts.size)
        assertEquals(10, dao.upserts.single().page)
    }

    @Test
    fun reached_end_sets_read_and_it_sticks() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update(page = 19, end = true))
        advanceUntilIdle()
        assertTrue(dao.rows.getValue("k").read)
        r.record(update(page = 3))
        advanceUntilIdle()
        val row = dao.rows.getValue("k")
        assertEquals(3, row.page)
        assertTrue("read must stick when re-reading", row.read)
    }

    @Test
    fun not_reached_end_stays_unread() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update(page = 4, fraction = 0.25f))
        advanceUntilIdle()
        val row = dao.rows.getValue("k")
        assertFalse(row.read)
        assertEquals(0.25f, row.webtoonFraction)
        assertEquals("Title k", row.title)
        assertEquals(100L, row.updatedAt)
    }

    @Test
    fun recorder_flush_writes_pending() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update(page = 7))
        // The writer has not run (the io dispatcher is not advanced): nothing is written yet.
        assertTrue(dao.upserts.isEmpty())
        r.flush()
        assertEquals(7, dao.rows.getValue("k").page)
        assertEquals(1, dao.upserts.size)
        // The writer coroutine finds nothing left to do.
        advanceUntilIdle()
        assertEquals(1, dao.upserts.size)
    }

    @Test
    fun keys_are_independent() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update("a", page = 2))
        r.record(update("b", page = 9, end = true))
        r.record(update("a", page = 3))
        advanceUntilIdle()
        assertEquals(2, dao.upserts.size)
        assertEquals(3, dao.rows.getValue("a").page)
        assertFalse(dao.rows.getValue("a").read)
        assertEquals(9, dao.rows.getValue("b").page)
        assertTrue(dao.rows.getValue("b").read)
    }

    @Test
    fun record_after_idle_schedules_a_new_write() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update(page = 1))
        advanceUntilIdle()
        r.record(update(page = 2))
        advanceUntilIdle()
        assertEquals(listOf(1, 2), dao.upserts.map { it.page })
        assertNotNull(dao.rows["k"])
    }

    @Test
    fun page_count_is_written() = runTest {
        val dao = FakeProgressDao()
        val r = recorder(dao)
        r.record(update(page = 4))
        advanceUntilIdle()
        assertEquals(20, dao.rows.getValue("k").pageCount)
    }
}
