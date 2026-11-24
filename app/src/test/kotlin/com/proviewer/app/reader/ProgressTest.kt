package com.proviewer.app.reader

import com.proviewer.app.library.db.ProgressEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM tests for the saved-position to start-position mapping (spec 5.4). */
class ProgressTest {
    private fun saved(page: Int, fraction: Float? = null, read: Boolean = false) = ProgressEntity(
        uri = "u", title = "t", page = page, webtoonFraction = fraction, read = read, updatedAt = 1L,
    )

    @Test
    fun start_position_null_is_start() {
        assertEquals(StartPosition.Start, startPositionFor(null, 20))
    }

    @Test
    fun start_position_keeps_page_and_fraction() {
        assertEquals(StartPosition(7, 0.4f), startPositionFor(saved(7, 0.4f), 20))
    }

    @Test
    fun start_position_clamps_to_page_count() {
        // The chapter shrank on disk since the position was saved: clamp, and the fraction (which
        // belonged to another page) is dropped.
        val p = startPositionFor(saved(30, 0.5f), 20)
        assertEquals(19, p.page)
        assertNull(p.webtoonFraction)
    }

    @Test
    fun read_at_last_page_restarts() {
        assertEquals(StartPosition.Start, startPositionFor(saved(19, 0.3f, read = true), 20))
        // Past the end after a shrink also counts as the last page.
        assertEquals(StartPosition.Start, startPositionFor(saved(25, null, read = true), 20))
    }

    @Test
    fun read_mid_chapter_resumes() {
        assertEquals(StartPosition(5, null), startPositionFor(saved(5, null, read = true), 20))
    }

    @Test
    fun unread_at_last_page_resumes_there() {
        assertEquals(StartPosition(19, 0.2f), startPositionFor(saved(19, 0.2f), 20))
    }

    @Test
    fun empty_book_starts_at_zero() {
        assertEquals(StartPosition(0, null), startPositionFor(saved(3, 0.5f), 0))
    }
}
