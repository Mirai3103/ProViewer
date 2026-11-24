package com.proviewer.app.library

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.MainActivity
import com.proviewer.app.ProViewerApp
import com.proviewer.app.R
import com.proviewer.app.TestCbzProvider
import com.proviewer.app.TestTree
import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.library.db.SeriesEntity
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.reader.ProgressUpdate
import com.proviewer.app.reader.ReaderViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

/**
 * Library and series screens end to end against the debug fixture tree: natural order, opening a
 * chapter, position saved and continued, restore after (simulated) process death, image-folder
 * message, mark unread and scroll kept across the reader. The DB is prepared and scanned BEFORE
 * the Activity launches (a `createAndroidComposeRule` would launch it first).
 */
@RunWith(AndroidJUnit4::class)
class LibraryFlowTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private val dao get() = app.libraryDb.libraryDao()
    private val progressDao get() = app.libraryDb.progressDao()
    private val rootUri get() = TestTree.treeUri("fixture").toString()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = runBlocking {
        TestTree.reset()
        app.libraryDb.clearAllTables()
        dao.upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
        // Consume the once-per-process launch scan so it cannot run inside a test, then scan.
        app.requestInitialScan()
        app.scanner.requestScan()
        app.scanner.awaitIdle()
    }

    @After
    fun tearDown() {
        scenario?.close()
        TestTree.reset()
        runBlocking { app.libraryDb.clearAllTables() }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun count(tag: String, unmerged: Boolean = false): Int =
        composeRule.onAllNodes(hasTestTag(tag), useUnmergedTree = unmerged).fetchSemanticsNodes().size

    private fun waitForTag(tag: String, timeout: Long = 30_000) {
        composeRule.waitUntil(timeout) { count(tag) > 0 }
    }

    private fun readerVm(): ReaderViewModel {
        val holder = arrayOfNulls<ReaderViewModel>(1)
        scenario!!.onActivity { holder[0] = it.readerViewModel }
        return holder[0]!!
    }

    private fun back() {
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    }

    private fun seriesUriOf(title: String) = "synthetic://$title"

    /** Inserts non-standalone series with one chapter each (of [kind]) straight into the DB. */
    private fun insertSeries(vararg titles: String, kind: ChapterKind = ChapterKind.Archive) = runBlocking {
        val series = titles.map { SeriesEntity(seriesUriOf(it), rootUri, it, false, null) }
        val chapters = series.map {
            ChapterEntity("${it.uri}/c1", it.uri, "Chapter 1", 0, kind, 1L, 1L, null)
        }
        dao.applyBatch(series, chapters)
    }

    private fun chapterUri(series: String, chapter: String): String = runBlocking {
        val summary = dao.seriesSummaries().first().first { it.title == series }
        dao.chapterRows(summary.uri).first().first { it.chapter.title == chapter }.chapter.uri
    }

    /** Waits until the reader is attached, laid out and past strip detection (positions are recorded then). */
    private fun awaitReading(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitUntil(60_000) { vm.viewport != null && vm.state?.detecting == false }
    }

    private fun openChapter(series: String, chapter: String): ReaderViewModel {
        waitForTag("series-$series")
        composeRule.onNodeWithTag("series-$series").performClick()
        waitForTag("chapter-$chapter")
        composeRule.onNodeWithTag("chapter-$chapter").performClick()
        return readerVm().also { awaitReading(it) }
    }

    private fun flushProgress() {
        runBlocking { app.progressRecorder.flush() }
    }

    // --- library -----------------------------------------------------------------

    @Test
    fun library_lists_series_in_natural_order() {
        // "Vol 10" sorts before "Vol 2" as plain text, but not in natural order.
        insertSeries("Vol 10", "Vol 2")
        launch()
        waitForTag("series-Vol 10")
        val titles = listOf("Alpha", "Loose Pics", "Oneshot", "Strip", "Vol 2", "Vol 10")
        titles.forEach { composeRule.onNodeWithTag("series-$it").assertExists() }
        assertEquals(0, count("series-Empty"))
        val bounds = titles.map { composeRule.onNodeWithTag("series-$it").getBoundsInRoot() }
        // One row or several: reading order is by row, then by column.
        assertEquals(bounds, bounds.sortedWith(compareBy({ it.top }, { it.left })))
        composeRule.onNodeWithTag("series-marker-Alpha", useUnmergedTree = true).assertTextEquals("0/3")
        composeRule.onNodeWithTag("engine-version").assertExists()
    }

    @Test
    fun series_start_button_on_an_image_folder_shows_the_message() {
        insertSeries("Zine", kind = ChapterKind.ImageFolder)
        launch()
        waitForTag("series-Zine")
        composeRule.onNodeWithTag("series-Zine").performClick()
        waitForTag("series-continue")
        composeRule.onNodeWithTag("series-continue").performClick()
        val message = context.getString(R.string.image_folders_next_update)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasText(message)).fetchSemanticsNodes().isNotEmpty()
        }
        // No Reader route was pushed and nothing is opening.
        var top: Any? = null
        scenario!!.onActivity { top = it.navViewModel.nav!!.top }
        assertEquals(com.proviewer.app.nav.Route.Series(seriesUriOf("Zine")), top)
        assertNull(readerVm().state)
        assertEquals(0, count("opening-indicator"))
    }

    @Test
    fun engine_version_footer_is_the_last_grid_item() {
        launch()
        waitForTag("series-Strip")
        composeRule.onNodeWithTag("library-grid").performScrollToNode(hasTestTag("engine-version"))
        composeRule.onNodeWithTag("engine-version").assertIsDisplayed()
    }

    @Test
    fun open_chapter_turn_back_and_continue() {
        launch()
        val vm = openChapter("Alpha", "Chapter 2")
        // Covers are not rendered while a reader is open, and resume once it is left.
        composeRule.waitUntil(30_000) { app.covers.paused.value }
        repeat(3) { n ->
            composeRule.runOnIdle { vm.next() }
            composeRule.waitUntil(30_000) { vm.state?.page == n + 1 }
        }
        flushProgress()
        val count = vm.state!!.count

        back()
        waitForTag("chapter-Chapter 2")
        composeRule.waitUntil(30_000) { !app.covers.paused.value }
        composeRule.waitUntil(30_000) { count("chapter-state-Chapter 2", unmerged = true) > 0 }
        composeRule.onNodeWithTag("chapter-state-Chapter 2", useUnmergedTree = true).assertTextEquals("4 / $count")

        back()
        waitForTag("library-continue")
        composeRule.onNodeWithTag("library-continue").assertTextContains("Chapter 2", substring = true)
        composeRule.onNodeWithTag("library-continue").performClick()
        composeRule.waitUntil(60_000) { readerVm().state?.page == 3 }
    }

    @Test
    fun series_button_continues_inside_the_series() {
        launch()
        val vm = openChapter("Alpha", "Chapter 2")
        composeRule.runOnIdle { vm.next() }
        composeRule.waitUntil(30_000) { vm.state?.page == 1 }
        flushProgress()
        back()
        waitForTag("series-continue")
        composeRule.onNodeWithTag("series-continue").assertTextContains("Chapter 2", substring = true)
    }

    @Test
    fun process_death_restores_reader() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        composeRule.runOnIdle { vm.goTo(2) }
        composeRule.waitUntil(30_000) { vm.state?.page == 2 }
        flushProgress()
        assertEquals(2, runBlocking { progressDao.get(chapterUri("Alpha", "Chapter 1"))!!.page })

        scenario!!.onActivity { it.simulateFreshReaderForTest() }
        assertNull(vm.state)
        scenario!!.recreate()

        composeRule.waitUntil(60_000) { readerVm().state?.page == 2 }
        composeRule.onNodeWithTag("reader-root").assertExists()
    }

    @Test
    fun fresh_launch_shows_library() {
        launch()
        openChapter("Alpha", "Chapter 1")
        scenario!!.close()
        scenario = null

        launch()
        waitForTag("library-grid")
        assertEquals(0, count("reader-root"))
        waitForTag("series-Alpha")
    }

    @Test
    fun image_folder_chapter_shows_message() {
        launch()
        waitForTag("series-Loose Pics")
        composeRule.onNodeWithTag("series-Loose Pics").performClick()
        val message = context.getString(R.string.image_folders_next_update)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasText(message)).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(message).assertIsDisplayed()
        assertEquals(0, count("reader-root"))
    }

    @Test
    fun failed_chapter_shows_error_and_back_to_library() {
        TestTree.mutate { add("Broken/Chapter 1.cbz", "this is not a zip".toByteArray()) }
        runBlocking {
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        launch()
        waitForTag("series-Broken")
        composeRule.onNodeWithTag("series-Broken").performClick()
        waitForTag("chapter-Chapter 1")
        composeRule.onNodeWithTag("chapter-Chapter 1").performClick()
        waitForTag("open-error")
        waitForTag("open-back-to-library")
        composeRule.onNodeWithTag("open-back-to-library").performClick()
        waitForTag("chapter-Chapter 1")
        assertEquals(0, count("open-error"))
        assertNull(readerVm().state)
    }

    @Test
    fun mark_unread_resets() {
        val uri = chapterUri("Alpha", "Chapter 1")
        runBlocking {
            progressDao.upsertKeepingRead(uri, "Chapter 1", 5, null, reachedEnd = true, updatedAt = 10L)
        }
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("series-Alpha").performClick()
        waitForTag("chapter-Chapter 1")
        composeRule.waitUntil(30_000) { count("chapter-read-Chapter 1", unmerged = true) > 0 }
        composeRule.onNodeWithTag("chapter-Chapter 1").performTouchInput { longClick() }
        waitForTag("chapter-mark-unread")
        composeRule.onNodeWithTag("chapter-mark-unread").performClick()
        composeRule.waitUntil(30_000) { count("chapter-read-Chapter 1", unmerged = true) == 0 }
        val p = runBlocking { progressDao.get(uri)!! }
        assertEquals(0, p.page)
        assertFalse(p.read)
    }

    @Test
    fun back_preserves_grid_scroll() {
        runBlocking {
            val series = (1..40).map {
                SeriesEntity("synthetic://s$it", rootUri, "Zed %02d".format(it), false, null)
            }
            val chapters = series.map {
                ChapterEntity("${it.uri}/c1", it.uri, "Chapter 1", 0, ChapterKind.Archive, 1L, 1L, null)
            }
            dao.applyBatch(series, chapters)
        }
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("library-grid").performScrollToNode(hasTestTag("engine-version"))
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
        composeRule.onNodeWithTag("series-Zed 40").performClick()
        waitForTag("series-continue")
        back()
        waitForTag("library-grid")
        composeRule.waitUntil(10_000) { count("series-Zed 40") > 0 }
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
    }

    // --- loose files and progress rows -------------------------------------------

    @Test
    fun loose_file_is_recorded_under_its_uri() {
        val uri = Uri.parse("content://${TestCbzProvider.AUTHORITY}/seekable/mixed-small.cbz")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setDataAndType(uri, "application/zip")
        }
        scenario = ActivityScenario.launch(intent)
        val vm = readerVm()
        awaitReading(vm)
        composeRule.runOnIdle { vm.goTo(2) }
        composeRule.waitUntil(30_000) { vm.state?.page == 2 }
        flushProgress()
        assertEquals(2, runBlocking { progressDao.get(uri.toString())!!.page })
    }

    @Test
    fun progress_write_for_unknown_uri_is_stored() {
        // A chapter that vanished (or a loose file) has no chapter row; its progress still saves.
        app.progressRecorder.record(ProgressUpdate("content://gone/x.cbz", "x", 4, 10, null, false))
        flushProgress()
        val p: ProgressEntity? = runBlocking { progressDao.get("content://gone/x.cbz") }
        assertNotNull(p)
        assertTrue(p!!.page == 4 && !p.read)
    }
}
