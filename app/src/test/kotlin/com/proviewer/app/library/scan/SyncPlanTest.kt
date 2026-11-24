package com.proviewer.app.library.scan

import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.SeriesEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlanTest {

    private val root = "root://a"

    private fun chapter(uri: String, size: Long = 10, mtime: Long = 1) =
        ScannedChapter(uri, uri.substringAfterLast('/'), ChapterKind.Archive, size, mtime)

    private fun series(uri: String, vararg chapters: ScannedChapter, standalone: Boolean = false) =
        ScannedSeries(uri, uri.substringAfterLast('/'), standalone, null, chapters.toList())

    private fun storedSeries(uri: String, rootUri: String = root) =
        SeriesEntity(uri, rootUri, uri.substringAfterLast('/'), false, null)

    private fun storedChapter(
        uri: String,
        seriesUri: String,
        ordinal: Int = 0,
        size: Long = 10,
        mtime: Long = 1,
        pageCount: Int? = 20,
    ) = ChapterEntity(uri, seriesUri, uri.substringAfterLast('/'), ordinal, ChapterKind.Archive, size, mtime, pageCount)

    @Test
    fun new_root_upserts_everything_with_ordinals() {
        val scanned = listOf(
            series("A", chapter("A/1"), chapter("A/2"), chapter("A/10")),
            series("B", chapter("B/x"), standalone = true),
        )
        val plan = planSync(root, scanned, emptyList(), emptyList())
        assertEquals(listOf("A", "B"), plan.upsertSeries.map { it.uri })
        assertTrue(plan.upsertSeries.all { it.rootUri == root })
        assertEquals(true, plan.upsertSeries.first { it.uri == "B" }.standalone)
        assertEquals(
            listOf("A/1" to 0, "A/2" to 1, "A/10" to 2, "B/x" to 0),
            plan.upsertChapters.map { it.uri to it.ordinal },
        )
        assertEquals(listOf("A", "A", "A", "B"), plan.upsertChapters.map { it.seriesUri })
        assertTrue(plan.upsertChapters.all { it.pageCount == null })
        assertTrue(plan.deleteSeries.isEmpty())
        assertTrue(plan.deleteChapters.isEmpty())
        assertTrue(plan.changedChapters.isEmpty())
    }

    @Test
    fun unchanged_chapter_keeps_page_count() {
        val plan = planSync(
            root,
            listOf(series("A", chapter("A/1"), chapter("A/2"))),
            listOf(storedSeries("A")),
            listOf(storedChapter("A/1", "A", 0, pageCount = 33), storedChapter("A/2", "A", 1, pageCount = null)),
        )
        assertEquals(listOf(33, null), plan.upsertChapters.map { it.pageCount })
        assertTrue(plan.changedChapters.isEmpty())
    }

    @Test
    fun reordered_chapter_keeps_page_count_with_new_ordinal() {
        val plan = planSync(
            root,
            listOf(series("A", chapter("A/10"))),
            listOf(storedSeries("A")),
            listOf(storedChapter("A/2", "A", 1), storedChapter("A/10", "A", 2, pageCount = 7)),
        )
        val c = plan.upsertChapters.single()
        assertEquals(0, c.ordinal)
        assertEquals(7, c.pageCount)
        assertEquals(listOf("A/2"), plan.deleteChapters)
        assertTrue(plan.changedChapters.isEmpty())
    }

    @Test
    fun changed_size_resets_page_count_and_is_listed_changed() {
        val plan = planSync(
            root,
            listOf(series("A", chapter("A/1", size = 99), chapter("A/2", mtime = 5), chapter("A/3"))),
            listOf(storedSeries("A")),
            listOf(
                storedChapter("A/1", "A", 0, pageCount = 33),
                storedChapter("A/2", "A", 1, pageCount = 12),
                storedChapter("A/3", "A", 2, pageCount = 4),
            ),
        )
        assertEquals(listOf(null, null, 4), plan.upsertChapters.map { it.pageCount })
        assertEquals(listOf("A/1", "A/2"), plan.changedChapters)
    }

    @Test
    fun missing_series_and_chapters_are_deleted() {
        val other = "root://other"
        val plan = planSync(
            root,
            listOf(series("A", chapter("A/1"))),
            listOf(storedSeries("A"), storedSeries("Gone"), storedSeries("Foreign", other)),
            listOf(
                storedChapter("A/1", "A"),
                storedChapter("A/2", "A", 1),
                storedChapter("Gone/1", "Gone"),
            ),
        )
        assertEquals(listOf("Gone"), plan.deleteSeries)
        assertEquals(listOf("A/2", "Gone/1"), plan.deleteChapters.sorted())
    }

    @Test
    fun empty_scan_deletes_all_of_the_root() {
        val plan = planSync(
            root,
            emptyList(),
            listOf(storedSeries("A")),
            listOf(storedChapter("A/1", "A")),
        )
        assertTrue(plan.upsertSeries.isEmpty())
        assertTrue(plan.upsertChapters.isEmpty())
        assertEquals(listOf("A"), plan.deleteSeries)
        assertEquals(listOf("A/1"), plan.deleteChapters)
    }
}
