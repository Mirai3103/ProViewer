package com.proviewer.app.library

import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.ChapterRow
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.scan.ChapterKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM tests for the Continue-reading choice (spec 5.4): by position, not by the read flag. */
class ContinueReadingTest {
    private fun chapter(n: Int, pageCount: Int? = 20) = ChapterEntity(
        uri = "c$n", seriesUri = "s", title = "Chapter $n", ordinal = n, kind = ChapterKind.Archive,
        size = 1L, lastModified = 1L, pageCount = pageCount,
    )

    private fun progress(n: Int, page: Int, read: Boolean = false) = ProgressEntity(
        uri = "c$n", title = "Chapter $n", page = page, webtoonFraction = null, read = read, updatedAt = 10L,
    )

    private fun row(n: Int, p: ProgressEntity? = null, pageCount: Int? = 20) =
        ChapterRow(chapter(n, pageCount), p?.page, p?.read, p?.updatedAt)

    @Test
    fun no_progress_no_target() {
        assertNull(continueTarget(null, null, null, null))
        assertNull(continueTarget(null, chapter(1), "Series", chapter(2)))
    }

    @Test
    fun unfinished_chapter_continues_at_page() {
        val target = continueTarget(progress(2, 13), chapter(2), "One Piece", chapter(3))
        assertEquals(ContinueTarget("c2", "Chapter 2", "One Piece", 13, 20), target)
    }

    @Test
    fun finished_chapter_points_to_next_at_page_0() {
        val target = continueTarget(progress(2, 19, read = true), chapter(2), "One Piece", chapter(3, pageCount = 30))
        assertEquals(ContinueTarget("c3", "Chapter 3", "One Piece", 0, 30), target)
    }

    @Test
    fun finished_last_chapter_hides() {
        assertNull(continueTarget(progress(3, 19, read = true), chapter(3), "One Piece", null))
    }

    @Test
    fun loose_file_continues() {
        val loose = ProgressEntity("content://x/book.cbz", "book", 4, null, read = false, updatedAt = 10L)
        assertEquals(
            ContinueTarget("content://x/book.cbz", "book", null, 4, null),
            continueTarget(loose, null, null, null),
        )
    }

    @Test
    fun unknown_page_count_continues_at_page() {
        // The page count is only known once the chapter has been opened: no finished decision yet.
        val target = continueTarget(progress(2, 19), chapter(2, pageCount = null), "One Piece", chapter(3))
        assertEquals(ContinueTarget("c2", "Chapter 2", "One Piece", 19, null), target)
    }

    @Test
    fun series_without_progress_starts_first_chapter() {
        val target = seriesStartTarget(listOf(row(1), row(2)), null, "One Piece")
        assertEquals(ContinueTarget("c1", "Chapter 1", "One Piece", 0, 20, isStart = true), target)
    }

    @Test
    fun series_continues_inside_the_series() {
        val rows = listOf(row(1), row(2), row(3))
        assertEquals(
            ContinueTarget("c2", "Chapter 2", "One Piece", 5, 20),
            seriesStartTarget(rows, progress(2, 5), "One Piece"),
        )
        assertEquals(
            ContinueTarget("c3", "Chapter 3", "One Piece", 0, 20),
            seriesStartTarget(rows, progress(2, 19, read = true), "One Piece"),
        )
    }

    @Test
    fun finished_last_chapter_of_series_has_no_target() {
        assertNull(seriesStartTarget(listOf(row(1), row(2)), progress(2, 19, read = true), "One Piece"))
    }

    @Test
    fun empty_series_has_no_target() {
        assertNull(seriesStartTarget(emptyList(), null, "One Piece"))
    }

    @Test
    fun progress_of_a_vanished_chapter_starts_over() {
        val target = seriesStartTarget(listOf(row(1), row(2)), progress(9, 3), "One Piece")
        assertEquals(ContinueTarget("c1", "Chapter 1", "One Piece", 0, 20, isStart = true), target)
    }

    @Test
    fun finished_loose_file_hides() {
        val loose = ProgressEntity("content://x/book.cbz", "book", 9, null, read = true, updatedAt = 10L, pageCount = 10)
        assertNull(continueTarget(loose, null, null, null))
    }

    @Test
    fun loose_file_uses_progress_page_count() {
        val loose = ProgressEntity("content://x/book.cbz", "book", 3, null, read = false, updatedAt = 10L, pageCount = 10)
        assertEquals(
            ContinueTarget("content://x/book.cbz", "book", null, 3, 10),
            continueTarget(loose, null, null, null),
        )
    }

    @Test
    fun unavailable_root_hides() {
        assertNull(continueTarget(progress(2, 5), chapter(2), "One Piece", chapter(3), rootAvailable = false))
        assertNull(continueTarget(progress(2, 19), chapter(2), "One Piece", chapter(3), rootAvailable = false))
    }
}
