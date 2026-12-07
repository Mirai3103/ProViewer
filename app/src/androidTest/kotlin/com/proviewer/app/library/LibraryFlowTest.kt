package com.proviewer.app.library

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.unit.height
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.BuildConfig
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.proviewer_core.engineVersion

/**
 * Library and series screens end to end against the debug fixture tree: natural order, opening a
 * chapter, position saved and continued, restore after (simulated) process death, image-folder
 * chapters, mark unread and scroll kept across the reader. The DB is prepared and scanned BEFORE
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
    private val settingsDao get() = app.libraryDb.settingsDao()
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
        // The sort lives in the process-wide store: put it back, and let its write land before the tables are cleared.
        if (app.librarySort.sort.value != LibrarySort.Recent) {
            app.librarySort.update(LibrarySort.Recent)
            val deadline = System.currentTimeMillis() + 10_000
            while (runBlocking { settingsDao.globalOnce() }?.librarySort != LibrarySort.Recent && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
        }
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
        assertEquals(0, count("engine-version"))
    }

    /** True when [a]'s tile comes before [b]'s in reading order: a higher row, or the same row and further left. */
    private fun tileBefore(a: String, b: String): Boolean {
        val x = composeRule.onNodeWithTag("series-$a").getUnclippedBoundsInRoot()
        val y = composeRule.onNodeWithTag("series-$b").getUnclippedBoundsInRoot()
        return x.top < y.top || (x.top == y.top && x.left < y.left)
    }

    @Test
    fun sort_control_switches_and_persists() {
        // "Zed" has a reading position (updatedAt > 0), "Alpha" has none.
        insertSeries("Zed")
        runBlocking {
            progressDao.upsertKeepingRead(
                "${seriesUriOf("Zed")}/c1", "Chapter 1", 2, null, reachedEnd = false, updatedAt = 50L, pageCount = null,
            )
        }
        launch()
        waitForTag("series-Zed")
        waitForTag("library-sort")
        composeRule.onNodeWithTag("library-sort")
            .assertTextEquals(context.getString(R.string.library_sort_label, context.getString(R.string.library_sort_recent)))
        assertTrue(tileBefore("Zed", "Alpha"))

        composeRule.onNodeWithTag("library-sort").performClick()
        waitForTag("library-sort-name")
        assertEquals(1, count("library-sort-recent"))
        composeRule.onNodeWithTag("library-sort-name").performClick()
        composeRule.waitUntil(30_000) { count("library-sort-name") == 0 }
        composeRule.onNodeWithTag("library-sort")
            .assertTextEquals(context.getString(R.string.library_sort_label, context.getString(R.string.library_sort_name)))
        composeRule.waitUntil(10_000) { tileBefore("Alpha", "Zed") }
        composeRule.waitUntil(10_000) { runBlocking { settingsDao.globalOnce() }?.librarySort == LibrarySort.Name }

        scenario!!.recreate()
        waitForTag("series-Alpha")
        waitForTag("series-Zed")
        assertTrue(tileBefore("Alpha", "Zed"))
    }

    @Test
    fun series_marker_has_a_spoken_description() {
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("series-marker-Alpha", useUnmergedTree = true)
            .assertContentDescriptionEquals("0 of 3 chapters read")
    }

    @Test
    fun continue_card_shows_cover_and_progress() {
        insertSeries("Zed")
        runBlocking {
            progressDao.upsertKeepingRead(
                "${seriesUriOf("Zed")}/c1", "Chapter 1", 4, null, reachedEnd = false, updatedAt = 50L, pageCount = 20,
            )
        }
        launch()
        waitForTag("library-continue")
        composeRule.onNodeWithTag("library-continue-cover", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("library-continue-progress", useUnmergedTree = true).assertExists()
    }

    @Test
    fun tile_progress_bar_shows_for_read_series() {
        runBlocking {
            val series = SeriesEntity(seriesUriOf("Duo"), rootUri, "Duo", false, null)
            val chapters = listOf(1, 2).map {
                ChapterEntity("${series.uri}/c$it", series.uri, "Chapter $it", it - 1, ChapterKind.Archive, 1L, 1L, null)
            }
            dao.applyBatch(listOf(series), chapters)
            progressDao.setRead("${series.uri}/c1", true)
        }
        launch()
        waitForTag("series-Duo")
        composeRule.waitUntil(30_000) { count("series-progress-Duo", unmerged = true) > 0 }
        waitForTag("series-Alpha")
        assertEquals(0, count("series-progress-Alpha", unmerged = true))
    }

    @Test
    fun series_start_button_opens_an_image_folder_chapter() {
        TestTree.mutate { addJpeg("Zine/Chapter 1/01.jpg", TestTree.PAGE_COLORS[0]); addJpeg("Zine/Chapter 1/02.jpg", TestTree.PAGE_COLORS[1]) }
        runBlocking {
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        launch()
        waitForTag("series-Zine")
        composeRule.onNodeWithTag("series-Zine").performClick()
        waitForTag("series-continue")
        composeRule.onNodeWithTag("series-continue").performClick()
        awaitReading(readerVm())
        assertEquals(2, readerVm().state!!.count)
    }

    @Test
    fun library_has_no_engine_version() {
        insertSeries("Zed Last")
        launch()
        waitForTag("series-Strip")
        composeRule.onNodeWithTag("library-grid").performScrollToNode(hasTestTag("series-Zed Last"))
        composeRule.onNodeWithTag("series-Zed Last").assertIsDisplayed()
        assertEquals(0, count("engine-version"))
    }

    @Test
    fun settings_title_is_heading_and_shows_about() {
        launch()
        waitForTag("library-overflow")
        composeRule.onNodeWithTag("library-overflow").performClick()
        waitForTag("library-settings")
        composeRule.onNodeWithTag("library-settings").performClick()
        waitForTag("settings-list")
        composeRule.onNode(isHeading() and hasText(context.getString(R.string.settings_title))).assertExists()
        composeRule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("about-core-version"))
        composeRule.onNodeWithTag("about-core-version").assertTextContains(engineVersion(), substring = true)
        composeRule.onNodeWithTag("about-app-version").assertTextContains(BuildConfig.VERSION_NAME, substring = true)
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
    fun image_folder_chapter_opens() {
        launch()
        waitForTag("series-Loose Pics")
        composeRule.onNodeWithTag("series-Loose Pics").performClick()
        val vm = readerVm()
        awaitReading(vm)
        assertEquals(3, vm.state!!.count)
        waitForTag("reader-root")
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
            progressDao.upsertKeepingRead(uri, "Chapter 1", 5, null, reachedEnd = true, updatedAt = 10L, pageCount = null)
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
    fun chapter_menu_button_marks_read() {
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("series-Alpha").performClick()
        waitForTag("chapter-more-Chapter 1")
        composeRule.onNodeWithTag("chapter-more-Chapter 1")
            .assertContentDescriptionEquals(context.getString(R.string.chapter_more, "Chapter 1"))
        composeRule.onNodeWithTag("chapter-more-Chapter 1").performClick()
        waitForTag("chapter-mark-read")
        composeRule.onNodeWithTag("chapter-mark-read").performClick()
        composeRule.waitUntil(30_000) { count("chapter-read-Chapter 1", unmerged = true) > 0 }
        val uri = chapterUri("Alpha", "Chapter 1")
        assertTrue(runBlocking { progressDao.get(uri)!!.read })
    }

    @Test
    fun chapter_menu_opens_at_its_button() {
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("series-Alpha").performClick()
        waitForTag("chapter-more-Chapter 1")
        val button = composeRule.onNodeWithTag("chapter-more-Chapter 1").fetchSemanticsNode()
        composeRule.onNodeWithTag("chapter-more-Chapter 1").performClick()
        waitForTag("chapter-mark-read")
        // The menu hangs from the button at the row's end edge, not from the row's start edge
        // (screen coordinates: the menu is a popup window of its own).
        val item = composeRule.onNodeWithTag("chapter-mark-read").fetchSemanticsNode()
        val itemRight = item.positionOnScreen.x + item.size.width
        assertTrue("menu right edge $itemRight should reach the button at ${button.positionOnScreen.x}", itemRight >= button.positionOnScreen.x)
    }

    @Test
    fun tiles_in_a_row_keep_the_same_height_with_or_without_a_bar() {
        // "Duo" has one of two chapters read (a bar); "Alpha" has none (no bar); both sit in the first row.
        runBlocking {
            val series = SeriesEntity("synthetic://Duo", rootUri, "Duo", false, null)
            val chapters = listOf(1, 2).map {
                ChapterEntity("${series.uri}/c$it", series.uri, "Chapter $it", it - 1, ChapterKind.Archive, 1L, 1L, null)
            }
            dao.applyBatch(listOf(series), chapters)
            progressDao.setRead("${series.uri}/c1", true)
        }
        launch()
        waitForTag("series-Duo")
        composeRule.waitUntil(30_000) { count("series-progress-Duo", unmerged = true) > 0 }
        waitForTag("series-Alpha")
        assertEquals(0, count("series-progress-Alpha", unmerged = true))
        val duo = composeRule.onNodeWithTag("series-Duo").getUnclippedBoundsInRoot()
        val alpha = composeRule.onNodeWithTag("series-Alpha").getUnclippedBoundsInRoot()
        assertEquals(alpha.top, duo.top)
        assertEquals(alpha.height, duo.height)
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
        composeRule.onNodeWithTag("library-grid").performScrollToNode(hasTestTag("series-Zed 40"))
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
        composeRule.onNodeWithTag("series-Zed 40").performClick()
        waitForTag("series-continue")
        back()
        waitForTag("library-grid")
        composeRule.waitUntil(10_000) { count("series-Zed 40") > 0 }
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
    }

    @Test
    fun series_push_animates() {
        launch()
        waitForTag("series-Alpha")
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithTag("series-Alpha").performClick()
            composeRule.mainClock.advanceTimeBy(100)
            // Mid-transition both screens are composed.
            assertEquals(1, count("library-grid"))
            assertEquals(1, count("series-list"))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitUntil(30_000) { count("library-grid") == 0 }
        waitForTag("series-list")
    }

    @Test
    fun back_during_forward_transition() {
        insertSeries(*(1..40).map { "Zed %02d".format(it) }.toTypedArray())
        launch()
        waitForTag("series-Alpha")
        composeRule.onNodeWithTag("library-grid").performScrollToNode(hasTestTag("series-Zed 40"))
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithTag("series-Zed 40").performClick()
            composeRule.mainClock.advanceTimeBy(50)
            // The forward transition is still running: both screens are composed.
            assertEquals(1, count("series-list"))
            assertEquals(1, count("library-grid"))
            back()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()
        waitForTag("library-grid")
        composeRule.waitUntil(30_000) { count("series-list") == 0 }
        composeRule.onNodeWithTag("series-Zed 40").assertIsDisplayed()
        assertNotEquals(Lifecycle.State.DESTROYED, scenario!!.state)
    }

    @Test
    fun leaving_the_reader_fades_without_the_opening_indicator() {
        launch()
        openChapter("Alpha", "Chapter 1")
        composeRule.mainClock.autoAdvance = false
        try {
            back()
            composeRule.mainClock.advanceTimeBy(50)
            assertEquals(0, count("opening-indicator", unmerged = true))
            // Still mid-fade: the series screen is composed under the fading reader.
            assertEquals(1, count("series-list"))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        waitForTag("chapter-Chapter 1")
    }

    /** The status and navigation bars (not `systemBars()`: its caption-bar part is never visible here). */
    private fun systemBarsVisible(): Boolean {
        val visible = arrayOfNulls<Boolean>(1)
        scenario!!.onActivity {
            val insets = ViewCompat.getRootWindowInsets(it.window.decorView)
            visible[0] = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) == true &&
                insets.isVisible(WindowInsetsCompat.Type.navigationBars())
        }
        return visible[0] == true
    }

    @Test
    fun leaving_the_reader_brings_the_system_bars_back_during_the_fade() {
        launch()
        waitForTag("series-Alpha")
        assertTrue("the bars are visible in the library", systemBarsVisible())
        openChapter("Alpha", "Chapter 1")
        // Reading with the overlay hidden: the bars are hidden.
        val hideDeadline = System.currentTimeMillis() + 10_000
        while (systemBarsVisible() && System.currentTimeMillis() < hideDeadline) Thread.sleep(50)
        assertFalse("the bars should be hidden while reading", systemBarsVisible())
        composeRule.mainClock.autoAdvance = false
        try {
            back()
            composeRule.mainClock.advanceTimeBy(50)
            // Still mid-fade: the series screen is composed under the fading reader.
            assertEquals(1, count("series-list"))
            // The bars return as soon as the reader is no longer the live route, not after the fade.
            val deadline = System.currentTimeMillis() + 5_000
            while (!systemBarsVisible() && System.currentTimeMillis() < deadline) Thread.sleep(50)
            assertTrue("the bars should be back while the reader fades out", systemBarsVisible())
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        waitForTag("chapter-Chapter 1")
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
