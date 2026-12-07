package com.proviewer.app.library

import com.proviewer.app.library.db.SeriesSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM tests for the library grid order: "Recently read" (the default) and by name. */
class LibraryOrderTest {
    private fun s(title: String, lastReadAt: Long?) = SeriesSummary(
        uri = "u-$title", title = title, standalone = false, coverImageUri = null, rootAvailable = true,
        chapterCount = 1, readCount = 0, firstChapterUri = null, lastReadAt = lastReadAt,
    )

    private fun titles(list: List<SeriesSummary>) = list.map { it.title }

    private val mixed = listOf(s("b", 100), s("a", null), s("c", 300), s("a10", null), s("a2", null))

    @Test
    fun recent_puts_read_series_first_newest_first() {
        assertEquals(listOf("c", "b", "a", "a2", "a10"), titles(sortSeries(mixed, LibrarySort.Recent)))
    }

    @Test
    fun recent_with_no_reading_is_name_order() {
        val none = listOf(s("a10", null), s("b", null), s("a2", null), s("a", null))
        assertEquals(listOf("a", "a2", "a10", "b"), titles(sortSeries(none, LibrarySort.Recent)))
    }

    @Test
    fun recent_ties_by_name() {
        assertEquals(listOf("x", "y"), titles(sortSeries(listOf(s("y", 100), s("x", 100)), LibrarySort.Recent)))
    }

    @Test
    fun name_ignores_last_read() {
        assertEquals(listOf("a", "a2", "a10", "b", "c"), titles(sortSeries(mixed, LibrarySort.Name)))
    }

    private fun p(
        standalone: Boolean = false, chapters: Int = 1, read: Int = 0, page: Int? = null, pageCount: Int? = null,
    ) = SeriesSummary(
        uri = "u", title = "t", standalone = standalone, coverImageUri = null, rootAvailable = true,
        chapterCount = chapters, readCount = read, firstChapterUri = null, firstPage = page, firstPageCount = pageCount,
    )

    @Test
    fun series_progress_is_read_over_total() {
        assertEquals(0.25f, tileProgress(p(chapters = 12, read = 3))!!, 0f)
    }

    @Test
    fun series_nothing_read_has_no_bar() {
        assertNull(tileProgress(p(chapters = 12, read = 0)))
        assertNull(tileProgress(p(chapters = 0, read = 0)))
    }

    @Test
    fun standalone_progress_by_page() {
        assertEquals(0.25f, tileProgress(p(standalone = true, page = 4, pageCount = 20))!!, 0f)
    }

    @Test
    fun standalone_page_zero_has_no_bar() {
        assertNull(tileProgress(p(standalone = true, page = 0, pageCount = 20)))
        assertNull(tileProgress(p(standalone = true, page = null, pageCount = 20)))
    }

    @Test
    fun standalone_unknown_count_has_no_bar() {
        assertNull(tileProgress(p(standalone = true, page = 4, pageCount = null)))
        assertNull(tileProgress(p(standalone = true, page = 4, pageCount = 0)))
    }

    @Test
    fun standalone_read_is_full() {
        assertEquals(1f, tileProgress(p(standalone = true, read = 1, page = 4, pageCount = 20))!!, 0f)
        assertEquals(1f, tileProgress(p(standalone = true, read = 1))!!, 0f)
    }
}
