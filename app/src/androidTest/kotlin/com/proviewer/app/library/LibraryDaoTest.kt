package com.proviewer.app.library

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.LibraryDb
import com.proviewer.app.library.db.GlobalSettingsEntity
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.library.db.SeriesEntity
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.SplitChoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryDaoTest {

    private lateinit var db: LibraryDb

    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LibraryDb::class.java,
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LibraryDb::class.java)
            .allowMainThreadQueries()
            .build()
        db.clearAllTables()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun root(uri: String = "root1", available: Boolean = true) =
        RootEntity(treeUri = uri, name = "Root $uri", available = available, addedAt = 1L)

    private fun series(uri: String, rootUri: String = "root1", standalone: Boolean = false) =
        SeriesEntity(uri = uri, rootUri = rootUri, title = "Series $uri", standalone = standalone, coverImageUri = null)

    private fun chapter(uri: String, seriesUri: String, ordinal: Int) = ChapterEntity(
        uri = uri, seriesUri = seriesUri, title = "Chapter $uri", ordinal = ordinal,
        kind = ChapterKind.Archive, size = 10L, lastModified = 20L, pageCount = null,
    )

    private fun progress(uri: String, page: Int = 1, read: Boolean = false, updatedAt: Long = 100L) =
        ProgressEntity(uri = uri, title = "P $uri", page = page, webtoonFraction = null, read = read, updatedAt = updatedAt)

    private suspend fun seedTwoSeries() {
        db.libraryDao().upsertRoot(root())
        db.libraryDao().applyBatch(
            series = listOf(series("s1"), series("s2")),
            chapters = listOf(
                chapter("s1c2", "s1", 2), chapter("s1c0", "s1", 0), chapter("s1c1", "s1", 1),
                chapter("s2c0", "s2", 0),
            ),
        )
    }

    @Test
    fun apply_batch_then_summaries_count_chapters_and_reads() = runTest {
        seedTwoSeries()
        db.progressDao().upsert(progress("s1c0", read = true))
        db.progressDao().upsert(progress("s1c1", read = true))
        db.progressDao().upsert(progress("s1c2", read = false))

        val summaries = db.libraryDao().seriesSummaries().first().associateBy { it.uri }
        assertEquals(2, summaries.size)
        val s1 = summaries.getValue("s1")
        assertEquals(3, s1.chapterCount)
        assertEquals(2, s1.readCount)
        assertEquals("s1c0", s1.firstChapterUri)
        assertTrue(s1.rootAvailable)
        val s2 = summaries.getValue("s2")
        assertEquals(1, s2.chapterCount)
        assertEquals(0, s2.readCount)
        assertEquals("s2c0", s2.firstChapterUri)

        assertEquals("s1", db.libraryDao().series("s1").first()?.uri)
        assertNull(db.libraryDao().series("missing").first())
    }

    @Test
    fun summary_last_read_ignores_marked_only() = runTest {
        db.libraryDao().upsertRoot(root())
        db.libraryDao().applyBatch(
            series = listOf(series("a"), series("b"), series("c")),
            chapters = listOf(
                chapter("a0", "a", 0), chapter("a1", "a", 1),
                chapter("b0", "b", 0), chapter("c0", "c", 0),
            ),
        )
        db.progressDao().upsert(progress("a0", updatedAt = 300L))
        db.progressDao().upsert(progress("a1", updatedAt = 500L))
        db.progressDao().setRead("b0", true)

        val summaries = db.libraryDao().seriesSummaries().first().associateBy { it.uri }
        assertEquals(500L, summaries.getValue("a").lastReadAt)
        assertNull(summaries.getValue("b").lastReadAt)
        assertNull(summaries.getValue("c").lastReadAt)
        assertNull(db.libraryDao().series("b").first()!!.lastReadAt)
        assertEquals(500L, db.libraryDao().series("a").first()!!.lastReadAt)
    }

    @Test
    fun summary_first_chapter_progress() = runTest {
        db.libraryDao().upsertRoot(root())
        db.libraryDao().applyBatch(
            series = listOf(series("x", standalone = true), series("y", standalone = true), series("z", standalone = true)),
            chapters = listOf(
                chapter("x0", "x", 0).copy(pageCount = 20),
                chapter("y0", "y", 0).copy(pageCount = null),
                chapter("z0", "z", 0).copy(pageCount = 8),
            ),
        )
        db.progressDao().upsert(progress("x0", page = 4))
        db.progressDao().upsert(progress("y0", page = 6).copy(pageCount = 30))

        val summaries = db.libraryDao().seriesSummaries().first().associateBy { it.uri }
        assertEquals(4, summaries.getValue("x").firstPage)
        assertEquals(20, summaries.getValue("x").firstPageCount)
        assertEquals(6, summaries.getValue("y").firstPage)
        assertEquals(30, summaries.getValue("y").firstPageCount)
        // No progress row: no page, but the chapter's own count is still reported.
        assertNull(summaries.getValue("z").firstPage)
        assertEquals(8, summaries.getValue("z").firstPageCount)
    }

    @Test
    fun root_available_flag_is_reflected_in_summaries() = runTest {
        seedTwoSeries()
        db.libraryDao().setRootAvailable("root1", false)
        assertTrue(db.libraryDao().seriesSummaries().first().none { it.rootAvailable })
        assertFalse(db.libraryDao().roots().first().single().available)
        assertEquals(1, db.libraryDao().rootList().size)
    }

    @Test
    fun chapter_rows_join_progress_in_ordinal_order() = runTest {
        seedTwoSeries()
        db.progressDao().upsert(progress("s1c1", page = 7, read = true, updatedAt = 55L))

        val rows = db.libraryDao().chapterRows("s1").first()
        assertEquals(listOf("s1c0", "s1c1", "s1c2"), rows.map { it.chapter.uri })
        assertNull(rows[0].page)
        assertNull(rows[0].read)
        assertNull(rows[0].updatedAt)
        assertEquals(7, rows[1].page)
        assertEquals(true, rows[1].read)
        assertEquals(55L, rows[1].updatedAt)
        assertEquals(ChapterKind.Archive, rows[1].chapter.kind)
    }

    @Test
    fun remove_root_cascades_and_deletes_progress() = runTest {
        seedTwoSeries()
        db.libraryDao().upsertRoot(root("root2"))
        db.libraryDao().applyBatch(listOf(series("o1", "root2")), listOf(chapter("o1c0", "o1", 0)))
        db.progressDao().upsert(progress("s1c0"))
        db.progressDao().upsert(progress("s2c0"))
        db.progressDao().upsert(progress("o1c0"))
        db.progressDao().upsert(progress("loose-file"))

        db.libraryDao().removeRoot("root1")

        assertTrue(db.libraryDao().seriesOfRoot("root1").isEmpty())
        assertTrue(db.libraryDao().chaptersOfRoot("root1").isEmpty())
        assertNull(db.libraryDao().chapter("s1c0"))
        assertNull(db.progressDao().get("s1c0"))
        assertNull(db.progressDao().get("s2c0"))
        assertNotNull(db.progressDao().get("loose-file"))
        // The other root is untouched.
        assertNotNull(db.progressDao().get("o1c0"))
        assertEquals(listOf("root2"), db.libraryDao().rootList().map { it.treeUri })
        assertEquals(1, db.libraryDao().chaptersOfRoot("root2").size)
    }

    @Test
    fun delete_chapters_removes_their_progress() = runTest {
        seedTwoSeries()
        db.progressDao().upsert(progress("s1c0"))
        db.progressDao().upsert(progress("s1c1"))
        db.progressDao().upsert(progress("loose-file"))

        db.libraryDao().deleteChapters(listOf("s1c0"))

        assertNull(db.libraryDao().chapter("s1c0"))
        assertNull(db.progressDao().get("s1c0"))
        assertNotNull(db.libraryDao().chapter("s1c1"))
        assertNotNull(db.progressDao().get("s1c1"))
        assertNotNull(db.progressDao().get("loose-file"))
    }

    @Test
    fun delete_series_removes_chapters_and_their_progress() = runTest {
        seedTwoSeries()
        db.progressDao().upsert(progress("s1c0"))
        db.progressDao().upsert(progress("s2c0"))

        db.libraryDao().deleteSeries(listOf("s1"))

        assertTrue(db.libraryDao().chaptersOfRoot("root1").none { it.seriesUri == "s1" })
        assertNull(db.progressDao().get("s1c0"))
        assertNotNull(db.progressDao().get("s2c0"))
        assertEquals(listOf("s2"), db.libraryDao().seriesOfRoot("root1").map { it.uri })
    }

    @Test
    fun latest_returns_most_recent_and_latest_in_series_filters() = runTest {
        seedTwoSeries()
        assertNull(db.progressDao().latest().first())
        db.progressDao().upsert(progress("s1c0", updatedAt = 10L))
        db.progressDao().upsert(progress("s1c1", updatedAt = 30L))
        db.progressDao().upsert(progress("s2c0", updatedAt = 20L))
        db.progressDao().upsert(progress("loose-file", updatedAt = 40L))

        assertEquals("loose-file", db.progressDao().latest().first()?.uri)
        assertEquals("s1c1", db.progressDao().latestInSeries("s1").first()?.uri)
        assertEquals("s2c0", db.progressDao().latestInSeries("s2").first()?.uri)
        assertNull(db.progressDao().latestInSeries("missing").first())
    }

    @Test
    fun mark_unread_resets_page_and_flag() = runTest {
        db.progressDao().upsert(
            ProgressEntity("u", "T", page = 9, webtoonFraction = 0.5f, read = true, updatedAt = 77L),
        )
        db.progressDao().markUnread("u")
        val p = db.progressDao().get("u")!!
        assertFalse(p.read)
        assertEquals(0, p.page)
        assertNull(p.webtoonFraction)
        assertEquals(77L, p.updatedAt)
    }

    @Test
    fun set_read_on_missing_row_inserts() = runTest {
        seedTwoSeries()
        db.progressDao().setRead("s1c0", true)
        val p = db.progressDao().get("s1c0")!!
        assertEquals("Chapter s1c0", p.title)
        assertEquals(0, p.page)
        assertNull(p.webtoonFraction)
        assertTrue(p.read)
        assertEquals(0L, p.updatedAt)

        // Without a chapter row the title falls back to the uri.
        db.progressDao().setRead("loose-file", true)
        assertEquals("loose-file", db.progressDao().get("loose-file")!!.title)
    }

    @Test
    fun set_read_on_existing_row_changes_only_read() = runTest {
        db.progressDao().upsert(
            ProgressEntity("u", "T", page = 9, webtoonFraction = 0.25f, read = false, updatedAt = 77L),
        )
        db.progressDao().setRead("u", true)
        val p = db.progressDao().get("u")!!
        assertTrue(p.read)
        assertEquals(9, p.page)
        assertEquals(0.25f, p.webtoonFraction)
        assertEquals(77L, p.updatedAt)
    }

    @Test
    fun latest_ignores_rows_created_only_by_set_read() = runTest {
        seedTwoSeries()
        db.progressDao().setRead("s1c0", true)
        assertNull(db.progressDao().latest().first())
        assertNull(db.progressDao().latestInSeries("s1").first())

        db.progressDao().upsert(progress("s1c1", updatedAt = 5L))
        assertEquals("s1c1", db.progressDao().latest().first()?.uri)
        assertEquals("s1c1", db.progressDao().latestInSeries("s1").first()?.uri)
    }

    @Test
    fun reapplying_batch_keeps_chapters_and_progress() = runTest {
        seedTwoSeries()
        db.progressDao().upsert(progress("s1c0", page = 3, read = true))

        db.libraryDao().applyBatch(
            series = listOf(series("s1").copy(title = "Renamed")),
            chapters = listOf(
                chapter("s1c0", "s1", 0).copy(title = "New title", size = 999L, lastModified = 12345L),
            ),
        )

        assertEquals(3, db.libraryDao().chaptersOfRoot("root1").count { it.seriesUri == "s1" })
        val c = db.libraryDao().chapter("s1c0")!!
        assertEquals("New title", c.title)
        assertEquals(999L, c.size)
        assertEquals(12345L, c.lastModified)
        assertNotNull(db.libraryDao().chapter("s1c1"))
        val p = db.progressDao().get("s1c0")!!
        assertEquals(3, p.page)
        assertTrue(p.read)
        assertEquals("Renamed", db.libraryDao().series("s1").first()?.title)
        assertEquals(2, db.libraryDao().seriesOfRoot("root1").size)
    }

    @Test
    fun next_chapter_by_ordinal() = runTest {
        seedTwoSeries()
        assertEquals("s1c1", db.libraryDao().nextChapter("s1", 0)?.uri)
        assertEquals("s1c2", db.libraryDao().nextChapter("s1", 1)?.uri)
        assertNull(db.libraryDao().nextChapter("s1", 2))
        assertNull(db.libraryDao().nextChapter("s2", 0))
    }

    @Test
    fun set_page_count_updates_chapter() = runTest {
        seedTwoSeries()
        db.libraryDao().setPageCount("s1c0", 42)
        assertEquals(42, db.libraryDao().chapter("s1c0")?.pageCount)
    }

    @Test
    fun upsert_keeping_read_inserts_updates_and_keeps_the_flag() = runTest {
        val dao = db.progressDao()
        dao.upsertKeepingRead("c", "Title", page = 3, webtoonFraction = 0.25f, reachedEnd = false, updatedAt = 10L, pageCount = null)
        assertEquals(
            ProgressEntity("c", "Title", 3, 0.25f, read = false, updatedAt = 10L),
            dao.get("c"),
        )
        // Reaching the end sets the flag; a later position keeps it and replaces the rest.
        dao.upsertKeepingRead("c", "Title", page = 9, webtoonFraction = null, reachedEnd = true, updatedAt = 20L, pageCount = null)
        assertTrue(dao.get("c")!!.read)
        dao.upsertKeepingRead("c", "Title", page = 2, webtoonFraction = 0.5f, reachedEnd = false, updatedAt = 30L, pageCount = null)
        assertEquals(
            ProgressEntity("c", "Title", 2, 0.5f, read = true, updatedAt = 30L),
            dao.get("c"),
        )
        // Mark unread clears the flag, and the next position write does not bring it back.
        dao.markUnread("c")
        dao.upsertKeepingRead("c", "Title", page = 4, webtoonFraction = null, reachedEnd = false, updatedAt = 40L, pageCount = null)
        assertFalse(dao.get("c")!!.read)
    }

    @Test
    fun previous_chapter_by_ordinal() = runTest {
        seedTwoSeries()
        assertEquals("s1c1", db.libraryDao().previousChapter("s1", 2)?.uri)
        assertEquals("s1c0", db.libraryDao().previousChapter("s1", 1)?.uri)
        assertNull(db.libraryDao().previousChapter("s1", 0))
        assertNull(db.libraryDao().previousChapter("s2", 0))
    }

    private fun overrides(key: String) = ReadingSettingsEntity(
        key = key, layout = LayoutChoice.Webtoon, direction = Direction.Rtl, fit = null, split = SplitChoice.On, shift = true,
    )

    @Test
    fun delete_series_and_remove_root_drop_reading_settings() = runTest {
        seedTwoSeries()
        val settings = db.settingsDao()
        settings.upsertOverrides(overrides("s1"))
        settings.upsertOverrides(overrides("s2"))
        settings.upsertOverrides(overrides("loose-file"))

        db.libraryDao().deleteSeries(listOf("s1"))
        assertNull(settings.overridesOnce("s1"))
        assertNotNull(settings.overridesOnce("s2"))

        db.libraryDao().removeRoot("root1")
        assertNull(settings.overridesOnce("s2"))
        assertEquals(overrides("loose-file"), settings.overridesOnce("loose-file"))
    }

    @Test
    fun settings_dao_round_trip() = runTest {
        val settings = db.settingsDao()
        assertNull(settings.globalOnce())
        assertNull(settings.global().first())
        val g = GlobalSettingsEntity(
            layout = LayoutChoice.TwoPage, direction = Direction.Rtl, fit = FitMode.Width, split = SplitChoice.Off,
            followSystemBrightness = false, brightness = 0.25f, warm = true, warmStrength = 0.75f,
            invert = true, grayscale = true,
        )
        settings.upsertGlobal(g)
        assertEquals(g, settings.globalOnce())
        assertEquals(g, settings.global().first())
        settings.upsertGlobal(g.copy(brightness = 0.5f))
        assertEquals(0.5f, settings.globalOnce()!!.brightness)

        assertNull(settings.overridesOnce("k"))
        val o = ReadingSettingsEntity("k", layout = null, direction = Direction.Ltr, fit = FitMode.Height, split = null, shift = false)
        settings.upsertOverrides(o)
        assertEquals(o, settings.overridesOnce("k"))
        assertEquals(o, settings.overrides("k").first())
        settings.clearOverrides("k")
        assertNull(settings.overridesOnce("k"))
        assertNull(settings.overrides("k").first())
    }

    @Test
    fun schema_v1_exported() {
        migrationHelper.createDatabase(TEST_DB, 1).close()
    }

    private companion object {
        const val TEST_DB = "migration-test"
    }
}
