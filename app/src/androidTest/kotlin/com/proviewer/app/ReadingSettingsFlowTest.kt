package com.proviewer.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Per-series reading overrides and the global reading defaults, end to end: a change in the
 * overlay is stored for the series (field by field) and reaches its other chapters, a standalone
 * book keeps its own entry, "Reset to defaults" clears the overrides, and a changed global default
 * reaches only the fields a series has not overridden. The DB is prepared and scanned BEFORE the
 * Activity launches.
 */
@RunWith(AndroidJUnit4::class)
class ReadingSettingsFlowTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private val libraryDao get() = app.libraryDb.libraryDao()
    private val settingsDao get() = app.libraryDb.settingsDao()
    private val rootUri get() = TestTree.treeUri("fixture").toString()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = runBlocking {
        TestTree.reset()
        app.libraryDb.clearAllTables()
        libraryDao.upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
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

    private fun count(tag: String): Int = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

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

    /** Back closes an open reader overlay first, so leaving the reader takes a second Back. */
    private fun leaveReader(vm: ReaderViewModel) {
        if (vm.state?.overlayVisible == true) {
            back()
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
            composeRule.waitForIdle()
        }
        back()
    }

    private fun seriesUri(title: String): String = runBlocking {
        libraryDao.seriesSummaries().first().first { it.title == title }.uri
    }

    private fun awaitReading(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitUntil(60_000) { vm.viewport != null && vm.state?.detecting == false }
    }

    private fun openChapter(series: String, chapter: String): ReaderViewModel {
        waitForTag("series-$series")
        composeRule.onNodeWithTag("series-$series").performClick()
        return openChapterFromSeries(chapter)
    }

    private fun openChapterFromSeries(chapter: String): ReaderViewModel {
        waitForTag("chapter-$chapter")
        composeRule.onNodeWithTag("chapter-$chapter").performClick()
        return readerVm().also { awaitReading(it) }
    }

    private fun showOverlay(vm: ReaderViewModel) {
        if (vm.state?.overlayVisible != true) composeRule.runOnIdle { vm.toggleOverlay() }
        waitForTag("reader-overlay")
    }

    /** Polls [what] for up to [timeoutMs]; the settings writes are asynchronous. */
    private fun awaitStored(timeoutMs: Long = 5_000, what: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!what()) {
            check(System.currentTimeMillis() < deadline) { "stored value did not arrive within $timeoutMs ms" }
            Thread.sleep(50)
        }
    }

    /** In the open Alpha chapter: choose Two-page and flip the direction, wait until both are stored. */
    private fun overrideAlphaLayoutAndDirection(vm: ReaderViewModel) {
        showOverlay(vm)
        composeRule.onNodeWithTag("reader-layout-TwoPage").performClick()
        composeRule.waitUntil(30_000) { vm.state?.layoutChoice == LayoutChoice.TwoPage }
        composeRule.onNodeWithTag("reader-dir").performClick()
        composeRule.waitUntil(30_000) { vm.state?.direction == Direction.Rtl }
        val alpha = seriesUri("Alpha")
        awaitStored {
            runBlocking { settingsDao.overridesOnce(alpha) }
                ?.let { it.layout == LayoutChoice.TwoPage && it.direction == Direction.Rtl } == true
        }
    }

    @Test
    fun series_override_applies_to_other_chapters_and_survives_recreate() {
        launch()
        val first = openChapter("Alpha", "Chapter 1")
        overrideAlphaLayoutAndDirection(first)
        // Only the changed fields are stored; the others keep following the global default.
        val stored = runBlocking { settingsDao.overridesOnce(seriesUri("Alpha")) }!!
        assertNull(stored.fit)
        assertNull(stored.split)
        assertNull(stored.shift)

        leaveReader(first)
        val second = openChapterFromSeries("Chapter 2")
        assertEquals(LayoutChoice.TwoPage, second.state!!.layoutChoice)
        assertEquals(Direction.Rtl, second.state!!.direction)
        assertEquals(FitMode.Screen, second.state!!.fitMode)

        scenario!!.onActivity { it.simulateFreshReaderForTest() }
        assertNull(second.state)
        scenario!!.recreate()
        composeRule.waitUntil(60_000) { readerVm().state != null }
        val restored = readerVm().state!!
        assertEquals(LayoutChoice.TwoPage, restored.layoutChoice)
        assertEquals(Direction.Rtl, restored.direction)
        assertEquals(FitMode.Screen, restored.fitMode)
    }

    @Test
    fun standalone_book_has_its_own_entry() {
        launch()
        val vm0 = openChapter("Alpha", "Chapter 1")
        overrideAlphaLayoutAndDirection(vm0)
        leaveReader(vm0) // series
        back() // library

        waitForTag("series-Oneshot")
        composeRule.onNodeWithTag("series-Oneshot").performClick()
        val vm = readerVm()
        awaitReading(vm)
        assertEquals(LayoutChoice.Auto, vm.state!!.layoutChoice)
        assertEquals(Direction.Ltr, vm.state!!.direction)
        assertNull(runBlocking { settingsDao.overridesOnce(seriesUri("Oneshot")) })
    }

    @Test
    fun reset_restores_defaults_and_clears_overrides() {
        launch()
        val vm = openChapter("Alpha", "Chapter 1")
        overrideAlphaLayoutAndDirection(vm)

        waitForTag("reader-reset-settings")
        composeRule.onNodeWithTag("reader-reset-settings").performClick()
        composeRule.waitUntil(30_000) { vm.state?.layoutChoice == LayoutChoice.Auto }
        assertEquals(Direction.Ltr, vm.state!!.direction)
        val alpha = seriesUri("Alpha")
        awaitStored { runBlocking { settingsDao.overridesOnce(alpha) } == null }
    }

    @Test
    fun global_default_reaches_unset_fields_only() {
        launch()
        val first = openChapter("Alpha", "Chapter 1")
        // The Alpha layout override: Two-page (the direction override from the helper is unset by reset below).
        showOverlay(first)
        composeRule.onNodeWithTag("reader-layout-TwoPage").performClick()
        val alpha = seriesUri("Alpha")
        awaitStored { runBlocking { settingsDao.overridesOnce(alpha) }?.layout == LayoutChoice.TwoPage }
        leaveReader(first) // series
        back() // library

        waitForTag("library-overflow")
        composeRule.onNodeWithTag("library-overflow").performClick()
        waitForTag("library-settings")
        composeRule.onNodeWithTag("library-settings").performClick()
        waitForTag("settings-list")

        composeRule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("default-fit-Width"))
        composeRule.onNodeWithTag("default-fit-Width").performClick()
        // The second click builds on the first one's stored row (the screen shows the stored defaults).
        awaitStored { runBlocking { settingsDao.globalOnce() }?.fit == FitMode.Width }
        composeRule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("default-layout-Single"))
        composeRule.onNodeWithTag("default-layout-Single").performClick()
        awaitStored { runBlocking { settingsDao.globalOnce() }?.layout == LayoutChoice.Single }
        val global = runBlocking { settingsDao.globalOnce() }
        assertNotNull(global)
        assertEquals(FitMode.Width, global!!.fit)

        composeRule.onNodeWithTag("settings-back").performClick()
        val vm = openChapter("Alpha", "Chapter 1")
        assertEquals(FitMode.Width, vm.state!!.fitMode)
        assertEquals(LayoutChoice.TwoPage, vm.state!!.layoutChoice)
    }
}
