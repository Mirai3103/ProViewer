package com.proviewer.app

import android.view.KeyEvent
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.db.ReadingSettingsEntity
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.nav.Route
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.Layout
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderViewModel
import com.proviewer.app.reader.ReadingSettings
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.display.DisplaySettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Next and previous chapter through the edge panels, end to end against the fixture tree: the
 * first step at an edge shows the panel, the second leaves the chapter (the route is replaced, the
 * series settings and the saved position apply to the new chapter), swipes past the last unit and
 * the Webtoon pull do the same, and standalone books never show a panel. The DB is prepared and
 * scanned BEFORE the Activity launches.
 */
@RunWith(AndroidJUnit4::class)
class ChapterNavTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private val libraryDao get() = app.libraryDb.libraryDao()
    private val progressDao get() = app.libraryDb.progressDao()
    private val settingsDao get() = app.libraryDb.settingsDao()
    private val rootUri get() = TestTree.treeUri("fixture").toString()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = runBlocking {
        TestTree.reset()
        app.libraryDb.clearAllTables()
        // The display store keeps its value in memory: a filter another test left on must not tint these pages.
        app.display.update(DisplaySettings.Off)
        libraryDao.upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
        setGlobalLayout(LayoutChoice.Single)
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

    /** Stores [choice] as the global layout and waits until the row says so. */
    private suspend fun setGlobalLayout(choice: LayoutChoice) {
        app.readingSettings.setGlobal(ReadingSettings(choice, Direction.Ltr, FitMode.Screen, SplitChoice.Auto, false))
        val deadline = System.currentTimeMillis() + 5_000
        while (settingsDao.globalOnce()?.layout != choice) {
            check(System.currentTimeMillis() < deadline) { "the global layout was not stored" }
            delay(50)
        }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun count(tag: String): Int = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun waitForTag(tag: String, timeout: Long = 30_000) {
        composeRule.waitUntil(timeout) { count(tag) > 0 }
    }

    private fun readerVm(): ReaderViewModel {
        val holder = arrayOfNulls<ReaderViewModel>(1)
        scenario!!.onActivity { holder[0] = it.readerViewModel }
        return holder[0]!!
    }

    private fun topRoute(): Route? {
        val holder = arrayOfNulls<Route>(1)
        scenario!!.onActivity { holder[0] = it.navViewModel.nav?.top }
        return holder[0]
    }

    private fun chapterUri(series: String, chapter: String): String = runBlocking {
        val summary = libraryDao.seriesSummaries().first().first { it.title == series }
        libraryDao.chapterRows(summary.uri).first().first { it.chapter.title == chapter }.chapter.uri
    }

    private fun seriesUri(title: String): String = runBlocking {
        libraryDao.seriesSummaries().first().first { it.title == title }.uri
    }

    /** Waits until the reader is attached, laid out and past strip detection. */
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

    /**
     * Waits until every page size is known: until then a late size batch can still add splits or
     * change pairings (the units), or move the Webtoon column's end away from under the test.
     */
    private fun awaitAllSizes(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { (0 until vm.state!!.count).all { vm.sizes?.known(it) != null } }
        composeRule.waitForIdle() // the units rebuild on the last batch
    }

    /** Shows the last pager unit (the last page may be a split half or a spread) and waits for the pager to settle. */
    private fun goToLastUnit(vm: ReaderViewModel) {
        awaitAllSizes(vm)
        composeRule.runOnIdle { vm.goTo(vm.state!!.count - 1) }
        composeRule.runOnIdle { while (vm.state!!.unit < vm.units.lastIndex) vm.next() }
        composeRule.waitUntil(30_000) {
            vm.units.isNotEmpty() && vm.state!!.unit == vm.units.lastIndex && vm.settledUnit == vm.units.lastIndex
        }
    }

    /** Waits until the reader route of [uri] is on top and the new chapter is open and laid out. */
    private fun awaitOpened(uri: String): ReaderViewModel {
        composeRule.waitUntil(30_000) { (topRoute() as? Route.Reader)?.uri == uri }
        val vm = readerVm()
        awaitReading(vm)
        assertEquals(uri, vm.openUri)
        return vm
    }

    private fun anyPanel(): Boolean =
        listOf("end", "start", "next", "last", "previous", "first").any { count("chapter-panel-$it") > 0 }

    @Test
    fun paged_next_at_end_shows_panel_then_opens_next() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        val first = chapterUri("Alpha", "Chapter 1")
        val second = chapterUri("Alpha", "Chapter 2")
        goToLastUnit(vm)

        composeRule.runOnIdle { vm.next() }
        waitForTag("chapter-panel-end")
        composeRule.onNode(hasTestTag("chapter-panel-end") and hasAnyDescendant(hasText("Chapter 2", substring = true)))
            .assertExists()
        assertEquals(first, vm.openUri)

        composeRule.runOnIdle { vm.next() }
        val opened = awaitOpened(second)
        assertEquals(0, opened.state!!.page)
        assertEquals(Route.Reader(second, second), topRoute())
        composeRule.waitUntil(10_000) { runBlocking { progressDao.get(first)?.read } == true }
    }

    @Test
    fun previous_at_start_opens_previous_at_saved_position() {
        val first = chapterUri("Alpha", "Chapter 1")
        val second = chapterUri("Alpha", "Chapter 2")
        runBlocking { progressDao.upsert(ProgressEntity(first, "Chapter 1", 3, null, false, 1L)) }
        launch()
        val vm = openChapter("Alpha", "Chapter 2")
        assertEquals(second, vm.openUri)

        composeRule.runOnIdle { vm.previous() }
        waitForTag("chapter-panel-start")
        composeRule.onNode(hasTestTag("chapter-panel-start") and hasAnyDescendant(hasText("Chapter 1", substring = true)))
            .assertExists()
        composeRule.runOnIdle { vm.previous() }
        val opened = awaitOpened(first)
        assertEquals(3, opened.state!!.page)
    }

    @Test
    fun last_chapter_shows_last_and_stays() {
        launch()
        val vm = openChapter("Alpha", "Chapter 10")
        val uri = chapterUri("Alpha", "Chapter 10")
        goToLastUnit(vm)

        composeRule.runOnIdle { vm.next() }
        waitForTag("chapter-panel-end")
        waitForTag("chapter-panel-last")
        composeRule.runOnIdle { vm.next() }
        composeRule.waitForIdle()
        assertEquals(uri, vm.openUri)
        assertEquals(Route.Reader(uri, uri), topRoute())
        assertTrue(count("chapter-panel-last") > 0)
        assertEquals(0, count("chapter-panel-next"))
    }

    @Test
    fun swipe_past_last_unit_ltr_and_rtl() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        goToLastUnit(vm)
        composeRule.onNodeWithTag("reader-root").performTouchInput { swipeLeft() }
        waitForTag("chapter-panel-end")

        // Back to the first unit (which hides the panel), then the same at the last unit in RTL.
        composeRule.runOnIdle { vm.goTo(0) }
        composeRule.waitUntil(30_000) { count("chapter-panel-end") == 0 }
        composeRule.runOnIdle { vm.setDirection(Direction.Rtl) }
        composeRule.waitUntil(30_000) { vm.state?.direction == Direction.Rtl }
        goToLastUnit(vm)
        composeRule.onNodeWithTag("reader-root").performTouchInput { swipeRight() }
        waitForTag("chapter-panel-end")
    }

    @Test
    fun webtoon_pull_at_end_opens_next() {
        TestTree.mutate { add("Strip/Ep 2.cbz", "webtoon-long.cbz") }
        runBlocking {
            app.scanner.requestScan()
            app.scanner.awaitIdle()
            setGlobalLayout(LayoutChoice.Auto) // the strip detection picks the Webtoon layout
        }
        launch()
        val vm = openChapter("Strip", "Ep 1")
        val second = chapterUri("Strip", "Ep 2")
        composeRule.waitUntil(60_000) { vm.state?.layout == Layout.Webtoon && vm.webtoon != null }
        waitForTag("webtoon-viewport")
        // The column's heights are estimates until every page size has landed.
        awaitAllSizes(vm)
        composeRule.runOnIdle {
            val session = vm.webtoon!!
            session.scrollY = session.layout.maxScroll(session.zoom)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("webtoon-viewport").performTouchInput {
            swipe(Offset(centerX, height * 0.8f), Offset(centerX, height * 0.2f), 200)
        }
        waitForTag("chapter-panel-end")
        composeRule.onNodeWithTag("webtoon-viewport").performTouchInput {
            swipe(Offset(centerX, height * 0.8f), Offset(centerX, height * 0.2f), 200)
        }
        val opened = awaitOpened(second)
        assertEquals(0, opened.state!!.page)
        val first = chapterUri("Strip", "Ep 1")
        composeRule.waitUntil(10_000) { runBlocking { progressDao.get(first)?.read } == true }
    }

    @Test
    fun panel_next_button_opens_next_chapter() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        val first = chapterUri("Alpha", "Chapter 1")
        val second = chapterUri("Alpha", "Chapter 2")
        goToLastUnit(vm)

        composeRule.runOnIdle { vm.next() }
        waitForTag("chapter-panel-next")
        composeRule.onNodeWithTag("chapter-panel-next").performClick()
        val opened = awaitOpened(second)
        assertEquals(0, opened.state!!.page)
        assertEquals(Route.Reader(second, second), topRoute())
        composeRule.waitUntil(10_000) { runBlocking { progressDao.get(first)?.read } == true }
    }

    @Test
    fun panel_previous_button_opens_previous_chapter() {
        launch()
        val vm = openChapter("Alpha", "Chapter 2")
        val first = chapterUri("Alpha", "Chapter 1")

        composeRule.runOnIdle { vm.previous() }
        waitForTag("chapter-panel-previous")
        composeRule.onNodeWithTag("chapter-panel-previous").performClick()
        awaitOpened(first)
        assertEquals(Route.Reader(first, first), topRoute())
    }

    @Test
    fun chapter_switch_keeps_screen_on() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        val second = chapterUri("Alpha", "Chapter 2")
        goToLastUnit(vm)
        composeRule.runOnIdle { vm.next() }
        waitForTag("chapter-panel-end")

        // Every frame drawn from here until the next chapter is open must keep the screen on (the
        // window effects used to be undone while the reader route showed its opening frame).
        val framesWithoutFlag = AtomicInteger()
        val frames = AtomicInteger()
        var listener: ViewTreeObserver.OnDrawListener? = null
        scenario!!.onActivity { activity ->
            val window = activity.window
            listener = ViewTreeObserver.OnDrawListener {
                frames.incrementAndGet()
                if (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON == 0) {
                    framesWithoutFlag.incrementAndGet()
                }
            }
            window.decorView.viewTreeObserver.addOnDrawListener(listener)
        }
        composeRule.runOnIdle { vm.next() }
        awaitOpened(second)
        composeRule.waitForIdle()
        scenario!!.onActivity { it.window.decorView.viewTreeObserver.removeOnDrawListener(listener) }
        assertTrue("no frame was drawn during the switch", frames.get() > 0)
        assertEquals(0, framesWithoutFlag.get())
    }

    @Test
    fun standalone_shows_no_panel() {
        launch()
        waitForTag("series-Oneshot")
        composeRule.onNodeWithTag("series-Oneshot").performClick()
        val vm = readerVm()
        awaitReading(vm)
        val uri = vm.openUri
        goToLastUnit(vm)

        composeRule.runOnIdle { vm.next() }
        composeRule.runOnIdle { vm.next() }
        composeRule.waitForIdle()
        assertNull(vm.state!!.edgePanel)
        assertNull(vm.neighbors)
        assertFalse(anyPanel())
        assertEquals(uri, vm.openUri)
        assertEquals(Route.Reader(uri!!, uri), topRoute())
    }

    @Test
    fun next_chapter_keeps_series_settings() {
        runBlocking {
            settingsDao.upsertOverrides(
                ReadingSettingsEntity(seriesUri("Alpha"), LayoutChoice.TwoPage, null, null, null, null),
            )
        }
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        assertEquals(LayoutChoice.TwoPage, vm.state!!.layoutChoice)
        val second = chapterUri("Alpha", "Chapter 2")
        goToLastUnit(vm)

        composeRule.runOnIdle { vm.next() }
        waitForTag("chapter-panel-end")
        composeRule.runOnIdle { vm.next() }
        val opened = awaitOpened(second)
        assertEquals(LayoutChoice.TwoPage, opened.state!!.layoutChoice)
    }

    @Test
    fun key_repeat_does_not_leave_chapter() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        val uri = chapterUri("Alpha", "Chapter 1")
        goToLastUnit(vm)

        val downTime = System.currentTimeMillis()
        fun key(repeat: Int) = scenario!!.onActivity {
            it.dispatchKeyEvent(KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, repeat))
        }
        key(0)
        waitForTag("chapter-panel-end")
        key(1) // a held key repeats: it must not leave the chapter
        composeRule.waitForIdle()
        assertEquals(uri, vm.openUri)
        assertNull(vm.chapterRequest)
        assertEquals(Route.Reader(uri, uri), topRoute())
        assertTrue(count("chapter-panel-end") > 0)
    }
}
