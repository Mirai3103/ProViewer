package com.proviewer.app

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.cancel
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.down
import androidx.compose.ui.test.up
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.EdgePanel
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderControls
import com.proviewer.app.reader.ReadingSettings
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.TapHint
import com.proviewer.app.reader.TapZoneDiagram
import com.proviewer.app.reader.TapZones
import com.proviewer.app.reader.ReaderViewModel
import com.proviewer.app.reader.webtoon.WebtoonTopPageKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Telephoto reports a click after this window (the platform double-tap timeout). */
private const val DOUBLE_TAP_MS = 300L

/**
 * Reader controls that hide the overlay (a page turn, a drag) or keep it (the slider, the layout
 * controls), and the stopper rule: a touch that stops a user-started fling or pager settle is not
 * a tap, while a tap during a programmatic turn animation still is.
 */
@RunWith(AndroidJUnit4::class)
class ReaderControlsTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private val rootUri get() = TestTree.treeUri("fixture").toString()
    private var hintWas = true

    /** Stores [c] as the reader controls (the store applies it at once and writes the row in the background). */
    private fun setControls(c: ReaderControls) {
        app.readerControls.update(c)
        assertEquals(c, app.readerControls.controls.value)
    }

    @Before
    fun setUp() {
        hintWas = TapHint.enabled
        runBlocking { app.libraryDb.clearAllTables() }
        // The store keeps its value in memory: start every test with the default zones and no hint.
        setControls(ReaderControls(tapHintShown = true))
    }

    @After
    fun tearDown() {
        TapHint.enabled = hintWas
        TestTree.reset()
        runBlocking { app.libraryDb.clearAllTables() }
        // The in-memory controls must not leak a preset into the next test class.
        app.readerControls.update(ReaderControls())
    }

    private fun launch(clear: Boolean = true): ActivityScenario<MainActivity> {
        val uri = Uri.parse("content://${TestCbzProvider.AUTHORITY}/seekable/mixed-small.cbz")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setDataAndType(uri, "application/zip")
        }
        if (clear) runBlocking { app.libraryDb.clearAllTables() }
        return ActivityScenario.launch(intent)
    }

    private fun grabVm(scenario: ActivityScenario<MainActivity>): ReaderViewModel {
        val holder = arrayOfNulls<ReaderViewModel>(1)
        scenario.onActivity { holder[0] = it.readerViewModel }
        return holder[0]!!
    }

    private fun awaitAttached(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitForIdle()
        composeRule.waitUntil(60_000) { vm.viewport != null }
    }

    private fun tap(node: SemanticsNodeInteraction, fx: Float, fy: Float) {
        node.performTouchInput { click(Offset(visibleSize.width * fx, visibleSize.height * fy)) }
    }

    private fun page(unit: Int) = composeRule.onNodeWithTag("reader-page-$unit")

    private fun showOverlay(vm: ReaderViewModel, node: () -> SemanticsNodeInteraction) {
        tap(node(), 0.5f, 0.5f)
        composeRule.waitUntil(10_000) { vm.state?.overlayVisible == true }
    }

    private fun switchToWebtoon(vm: ReaderViewModel) {
        composeRule.runOnIdle { vm.setLayoutChoice(LayoutChoice.Webtoon) }
        composeRule.waitUntil(30_000) {
            composeRule.onAllNodes(hasTestTag("webtoon-viewport"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun webtoon() = composeRule.onNodeWithTag("webtoon-viewport")

    private fun topPage(): Int =
        webtoon().fetchSemanticsNode().config.getOrNull(WebtoonTopPageKey) ?: -1

    @Test
    fun next_tap_and_volume_key_hide_overlay() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            showOverlay(vm) { page(0) }

            tap(page(0), 0.9f, 0.5f)
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
            composeRule.waitUntil(10_000) { vm.state?.unit == 1 }
            assertEquals(1, vm.state!!.unit)

            showOverlay(vm) { page(1) }
            scenario.onActivity {
                it.onKeyDown(
                    KeyEvent.KEYCODE_VOLUME_DOWN,
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN),
                )
            }
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
        }
    }

    @Test
    fun pager_drag_hides_overlay() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            showOverlay(vm) { page(0) }

            page(0).performTouchInput { swipeLeft() }
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
        }
    }

    @Test
    fun slider_and_layout_controls_keep_overlay() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            showOverlay(vm) { page(0) }

            composeRule.onNodeWithTag("reader-slider")
                .performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
            composeRule.waitUntil(10_000) { vm.state?.page == 5 }
            composeRule.waitForIdle()
            assertEquals(5, vm.state!!.page)
            assertTrue("the slider keeps the overlay", vm.state!!.overlayVisible)

            composeRule.onNodeWithTag("reader-layout-Single").performClick()
            composeRule.waitUntil(10_000) { vm.state?.layoutChoice == LayoutChoice.Single }
            composeRule.waitForIdle()
            assertTrue("a layout control keeps the overlay", vm.state!!.overlayVisible)
        }
    }

    @Test
    fun quick_double_turn_by_taps_moves_two_units() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            composeRule.waitForIdle()
            val clock = composeRule.mainClock
            val root = composeRule.onNodeWithTag("reader-root")
            // Bottom row, right of centre: Next on the page the finger is over while the next page
            // slides in (the cell under the finger changes with the animation's progress).
            fun tapNext() = root.performTouchInput {
                click(Offset(visibleSize.width * 0.95f, visibleSize.height * 0.9f))
            }

            // The clock is driven by hand so the second tap lands at a known point of the first
            // turn. The taps are further apart than the double-tap window, so they are two taps
            // and not a double-tap zoom.
            clock.autoAdvance = false
            try {
                tapNext()
                clock.advanceTimeBy(DOUBLE_TAP_MS + 100)
                composeRule.waitUntil(10_000) { vm.state?.unit == 1 }
                // Step frames until page 1 is more than a third in (so the finger is over its
                // centre or right column) while the turn has not finished.
                fun page1Left() = composeRule.onNodeWithTag("reader-page-1").getBoundsInRoot().left
                val rootBounds = root.getBoundsInRoot()
                val width = rootBounds.right - rootBounds.left
                var frames = 0
                while (page1Left() > width * 0.6f && frames++ < 30) clock.advanceTimeByFrame()
                val left = page1Left()
                assertTrue("first turn must still animate (page 1 left=$left, width=$width)", left > 0.dp && left <= width * 0.6f)

                tapNext()
                clock.advanceTimeBy(DOUBLE_TAP_MS + 100)
            } finally {
                clock.autoAdvance = true
            }
            composeRule.waitUntil(10_000) { vm.state?.unit == 2 }
            composeRule.waitForIdle()
            assertEquals(2, vm.state!!.unit)
        }
    }

    @Test
    fun tap_that_stops_a_fling_does_nothing_then_next_tap_toggles() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            switchToWebtoon(vm)
            assertTrue("the overlay starts hidden", !vm.state!!.overlayVisible)

            // A fast fling (its drag hides nothing here: the overlay is already hidden), then a
            // centre tap while it still runs: the tap only stops it, so the overlay stays hidden.
            // One touch-input scope: Compose would otherwise wait for the fling animation to end
            // before injecting the tap.
            webtoon().performTouchInput {
                swipeUp(durationMillis = 80)
                advanceEventTime(400)
                down(Offset(visibleSize.width * 0.5f, visibleSize.height * 0.5f))
                advanceEventTime(40)
                up()
            }
            // Compose resolves a pending single tap (its double-tap window) only when the next
            // pointer event arrives, by event time. A touch that goes down 1 s later and is
            // cancelled flushes that tap without becoming one itself.
            webtoon().performTouchInput {
                advanceEventTime(1_000)
                down(Offset(visibleSize.width * 0.5f, visibleSize.height * 0.5f))
                cancel()
            }
            composeRule.waitForIdle()
            assertTrue("the stopping tap must not toggle the overlay", !vm.state!!.overlayVisible)
            // The fling really stopped: the page stays where the tap left it.
            val stopped = topPage()
            Thread.sleep(600)
            composeRule.waitForIdle()
            assertEquals(stopped, topPage())

            webtoon().performTouchInput {
                advanceEventTime(1_000) // keep this tap out of the stopped touch's double-tap window
                click(Offset(visibleSize.width * 0.5f, visibleSize.height * 0.5f))
            }
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == true }
        }
    }

    @Test
    fun webtoon_drag_hides_overlay() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            switchToWebtoon(vm)
            showOverlay(vm) { webtoon() }
            val before = topPage()

            webtoon().performTouchInput { swipeUp(durationMillis = 600) }
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
            assertTrue("the drag scrolled the column", topPage() >= before)
        }
    }

    private fun count(tag: String): Int = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun overlayShown(vm: ReaderViewModel) = vm.state?.overlayVisible == true

    @Test
    fun kindle_preset_turns_from_centre_column() {
        setControls(ReaderControls(TapZones.Kindle, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)

            // The centre column's top cell is Next in Kindle (Previous in Default).
            tap(page(0), 0.5f, 0.1f)
            composeRule.waitUntil(10_000) { vm.state?.unit == 1 }
            assertEquals(1, vm.state!!.unit)
            assertTrue(!overlayShown(vm))

            // The centre box still toggles the overlay.
            showOverlay(vm) { page(1) }
        }
    }

    @Test
    fun off_preset_ignores_taps_but_swipe_turns() {
        setControls(ReaderControls(TapZones.Off, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)

            for (fx in listOf(0.1f, 0.5f, 0.9f)) {
                // Event time apart, or the second tap lands in the first one's double-tap window
                // and is a zoom gesture, not a click (a real sleep does not move event time).
                page(0).performTouchInput {
                    advanceEventTime(DOUBLE_TAP_MS + 400)
                    click(Offset(visibleSize.width * fx, visibleSize.height * 0.5f))
                }
                Thread.sleep(DOUBLE_TAP_MS + 200) // a click is reported after the double-tap window
                composeRule.waitForIdle()
            }
            assertEquals("no tap turns a page with Off", 0, vm.state!!.unit)
            assertTrue("no tap opens the overlay with Off", !overlayShown(vm))

            page(0).performTouchInput { swipeLeft() }
            composeRule.waitUntil(10_000) { vm.state?.unit == 1 }
            assertEquals(1, vm.state!!.unit)
        }
    }

    @Test
    fun off_forces_menu_button() {
        setControls(ReaderControls(TapZones.Off, menuButton = false, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)

            composeRule.onNodeWithTag("reader-menu-button")
                .assertExists()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitUntil(10_000) { overlayShown(vm) }
            composeRule.waitUntil(10_000) { count("reader-menu-button") == 0 }

            // Off has no zones, yet the open overlay must close in place: a page tap hides it
            // and the button is back.
            tap(page(0), 0.5f, 0.5f)
            composeRule.waitUntil(10_000) { !overlayShown(vm) }
            composeRule.waitUntil(10_000) { count("reader-menu-button") == 1 }
            assertEquals("the page did not turn", 0, vm.state!!.unit)
        }
    }

    @Test
    fun off_overlay_closes_by_page_tap_in_webtoon() {
        setControls(ReaderControls(TapZones.Off, menuButton = false, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            switchToWebtoon(vm)
            val before = topPage()

            composeRule.onNodeWithTag("reader-menu-button").performClick()
            composeRule.waitUntil(10_000) { overlayShown(vm) }
            composeRule.waitUntil(10_000) { count("reader-menu-button") == 0 }

            // The webtoon tap is reported after the double-tap window.
            tap(webtoon(), 0.5f, 0.5f)
            composeRule.waitUntil(10_000) { !overlayShown(vm) }
            composeRule.waitUntil(10_000) { count("reader-menu-button") == 1 }
            assertEquals("the column did not scroll", before, topPage())
        }
    }

    @Test
    fun menu_button_clears_the_gesture_edge() {
        setControls(ReaderControls(TapZones.Off, menuButton = true, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            composeRule.onNodeWithTag("reader-menu-button").assertExists()
            composeRule.waitForIdle()

            // The system gesture insets stay reported while the bars are hidden: the button's
            // 48 dp target must start 16 dp inside them (Compose's safeGestures is these three).
            val inset = arrayOfNulls<androidx.core.graphics.Insets>(1)
            scenario.onActivity {
                val all = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)!!
                val types = androidx.core.view.WindowInsetsCompat.Type.systemGestures() or
                    androidx.core.view.WindowInsetsCompat.Type.mandatorySystemGestures() or
                    androidx.core.view.WindowInsetsCompat.Type.tappableElement()
                inset[0] = all.getInsets(types)
            }
            val density = context.resources.displayMetrics.density
            val rightInset = inset[0]!!.right / density
            val rootBounds = composeRule.onNodeWithTag("reader-root").getBoundsInRoot()
            val button = composeRule.onNodeWithTag("reader-menu-button").getBoundsInRoot()
            val gap = rootBounds.right.value - button.right.value
            assertTrue(
                "button right gap $gap dp must be at least 16 + gesture inset $rightInset dp",
                gap >= 16f + rightInset - 0.5f,
            )
            val bottomGap = rootBounds.bottom.value - button.bottom.value
            val bottomInset = inset[0]!!.bottom / density
            assertTrue(
                "button bottom gap $bottomGap dp must be at least 16 + gesture inset $bottomInset dp",
                bottomGap >= 16f + bottomInset - 0.5f,
            )
        }
    }

    @Test
    fun menu_button_hidden_by_default_and_shown_when_on() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            composeRule.waitForIdle()
            assertEquals("no menu button by default", 0, count("reader-menu-button"))

            setControls(app.readerControls.controls.value.copy(menuButton = true))
            composeRule.waitUntil(10_000) { count("reader-menu-button") == 1 }
        }
    }

    @Test
    fun menu_button_moves_above_end_panel() {
        // Loose files have no edge panel: open a library chapter that has a next chapter.
        TestTree.reset()
        runBlocking {
            app.libraryDb.clearAllTables()
            app.libraryDb.libraryDao().upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
            app.readingSettings.setGlobal(
                ReadingSettings(LayoutChoice.Single, Direction.Ltr, FitMode.Screen, SplitChoice.Auto, false),
            )
            // Consume the once-per-process launch scan so it cannot run inside the test, then scan.
            app.requestInitialScan()
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        setControls(ReaderControls(TapZones.Default, menuButton = true, tapHintShown = true))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                composeRule.waitUntil(30_000) { count("series-Alpha") > 0 }
                composeRule.onNodeWithTag("series-Alpha").performClick()
                composeRule.waitUntil(30_000) { count("chapter-Chapter 1") > 0 }
                composeRule.onNodeWithTag("chapter-Chapter 1").performClick()
                val vm = grabVm(scenario)
                composeRule.waitUntil(60_000) { vm.state != null }
                composeRule.waitUntil(60_000) { vm.viewport != null && vm.state?.detecting == false }
                // Every page size known: a late size batch could still change the units.
                composeRule.waitUntil(60_000) { (0 until vm.state!!.count).all { vm.sizes?.known(it) != null } }
                composeRule.waitForIdle()

                composeRule.runOnIdle { vm.goTo(vm.state!!.count - 1) }
                composeRule.runOnIdle { while (vm.state!!.unit < vm.units.lastIndex) vm.next() }
                composeRule.waitUntil(30_000) {
                    vm.state!!.unit == vm.units.lastIndex && vm.settledUnit == vm.units.lastIndex
                }
                composeRule.onNodeWithTag("reader-menu-button").assertExists()
                tap(composeRule.onNodeWithTag("reader-root"), 0.95f, 0.5f) // Next at the last unit
                composeRule.waitUntil(30_000) { vm.state?.edgePanel == EdgePanel.End }
                composeRule.waitUntil(10_000) { count("chapter-panel-end") > 0 }

                // The End panel is at the bottom centre: the button is in the upper half and tappable.
                val rootBounds = composeRule.onNodeWithTag("reader-root").getBoundsInRoot()
                val rootHeight = rootBounds.bottom - rootBounds.top
                val button = composeRule.onNodeWithTag("reader-menu-button")
                val top = button.getBoundsInRoot().top
                assertTrue("button top $top must be in the upper half of $rootHeight", top < rootHeight / 2)
                button.performClick()
                composeRule.waitUntil(10_000) { overlayShown(vm) }
            }
        } finally {
            runBlocking {
                app.readingSettings.setGlobal(ReadingSettings.Default)
            }
        }
    }

    @Test
    fun hint_shows_once_then_never_again() {
        TapHint.enabled = true
        setControls(ReaderControls())
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            composeRule.waitUntil(30_000) { count("tap-zone-hint") > 0 }
            // Both tags survive: the hint's own wrapper and the diagram inside it.
            assertTrue("the hint holds the diagram", count("tap-zone-diagram") > 0)
            composeRule.waitUntil(3_000) { count("tap-zone-hint") == 0 }
            assertTrue(app.readerControls.controls.value.tapHintShown)
            val settingsDao = app.libraryDb.settingsDao()
            composeRule.waitUntil(5_000) { runBlocking { settingsDao.globalOnce()?.tapHintShown } == true }
        }

        // The relaunch keeps the stored row (and the in-memory flag): no hint for 1 s.
        launch(clear = false).use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            // Past strip detection: from here on the hint would be due, so the window tests something.
            composeRule.waitUntil(60_000) { vm.state?.detecting == false }
            val end = System.currentTimeMillis() + 1_000
            while (System.currentTimeMillis() < end) {
                assertEquals("the hint must not show again", 0, count("tap-zone-hint"))
                Thread.sleep(50)
            }
        }
    }

    @Test
    fun changed_preset_shows_hint_again() {
        TapHint.enabled = true
        setControls(ReaderControls())
        launch().use { scenario ->
            awaitAttached(grabVm(scenario))
            composeRule.waitUntil(30_000) { count("tap-zone-hint") > 0 }
            composeRule.waitUntil(3_000) { count("tap-zone-hint") == 0 }
        }
        assertTrue(app.readerControls.controls.value.tapHintShown)

        // Settings resets the flag when the preset changes (Task 5); here the store is called directly.
        setControls(app.readerControls.controls.value.copy(tapZones = TapZones.Kindle, tapHintShown = false))
        launch(clear = false).use { scenario ->
            awaitAttached(grabVm(scenario))
            composeRule.waitUntil(30_000) { count("tap-zone-hint") > 0 }
        }
    }

    @Test
    fun off_preset_ignores_taps_in_webtoon() {
        setControls(ReaderControls(TapZones.Off, tapHintShown = true))
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            switchToWebtoon(vm)
            val before = topPage()

            for (fy in listOf(0.1f, 0.5f, 0.9f)) {
                // Event time apart (not a real sleep), or the taps merge into a double-tap zoom.
                webtoon().performTouchInput {
                    advanceEventTime(DOUBLE_TAP_MS + 400)
                    click(Offset(visibleSize.width * 0.5f, visibleSize.height * fy))
                }
                Thread.sleep(DOUBLE_TAP_MS + 200) // a click is reported after the double-tap window
                composeRule.waitForIdle()
            }
            assertEquals("no tap scrolls the column with Off", before, topPage())
            assertTrue("no tap opens the overlay with Off", !overlayShown(vm))
        }
    }

    /** A library with one folder, then Settings: the way the reading-defaults flow test gets there. */
    private fun launchSettings(): ActivityScenario<MainActivity> {
        TestTree.reset()
        runBlocking {
            app.libraryDb.clearAllTables()
            app.libraryDb.libraryDao().upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
            // Consume the once-per-process launch scan so it cannot run inside the test, then scan.
            app.requestInitialScan()
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        setControls(ReaderControls(tapHintShown = true))
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitUntil(30_000) { count("library-overflow") > 0 }
        composeRule.onNodeWithTag("library-overflow").performClick()
        composeRule.waitUntil(30_000) { count("library-settings") > 0 }
        composeRule.onNodeWithTag("library-settings").performClick()
        composeRule.waitUntil(30_000) { count("settings-list") > 0 }
        return scenario
    }

    private fun scrollSettingsTo(tag: String) {
        composeRule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag(tag))
    }

    private fun storedRow() = runBlocking { app.libraryDb.settingsDao().globalOnce() }

    private fun awaitStored(what: () -> Boolean) {
        composeRule.waitUntil(5_000) { what() }
    }

    @Test
    fun tap_zone_choice_persists_and_resets_hint() {
        launchSettings().use {
            scrollSettingsTo("default-tapzones-Kindle")
            composeRule.onNodeWithTag("default-tapzones-Kindle").performClick()
            composeRule.waitUntil(10_000) { app.readerControls.controls.value.tapZones == TapZones.Kindle }
            // The choice starts the first-open hint over for the new preset.
            assertEquals(false, app.readerControls.controls.value.tapHintShown)
            composeRule.onNodeWithTag("default-tapzones-Kindle").assertIsSelected()
            awaitStored { storedRow()?.let { it.tapZones == TapZones.Kindle && !it.tapHintShown } == true }

            scrollSettingsTo("tap-zone-diagram")
            composeRule.onNodeWithTag("tap-zone-diagram").assertExists()
        }
    }

    @Test
    fun menu_switch_toggles() {
        launchSettings().use {
            scrollSettingsTo("settings-menu-button")
            composeRule.onNodeWithTag("settings-menu-button")
                .assertHeightIsAtLeast(48.dp)
                .assertIsOff()
                .performClick()
            composeRule.waitUntil(10_000) { app.readerControls.controls.value.menuButton }
            composeRule.onNodeWithTag("settings-menu-button").assertIsOn()
            awaitStored { storedRow()?.menuButton == true }

            composeRule.onNodeWithTag("settings-menu-button").performClick()
            composeRule.waitUntil(10_000) { !app.readerControls.controls.value.menuButton }
            awaitStored { storedRow()?.menuButton == false }
        }
    }

    @Test
    fun off_shows_menu_switch_on_and_disabled() {
        launchSettings().use {
            scrollSettingsTo("default-tapzones-Off")
            composeRule.onNodeWithTag("default-tapzones-Off").performClick()
            composeRule.waitUntil(10_000) { app.readerControls.controls.value.tapZones == TapZones.Off }

            scrollSettingsTo("settings-menu-button")
            composeRule.onNodeWithTag("settings-menu-button").assertIsOn().assertIsNotEnabled()
            composeRule.onNodeWithText("Always on while tap zones are off").assertExists()
            // The forced state is display only: the stored choice is untouched, and no diagram without zones.
            assertEquals(false, app.readerControls.controls.value.menuButton)
            assertEquals("no diagram for Off", 0, count("tap-zone-diagram"))
        }
    }

    @Test
    fun diagram_survives_an_unbounded_parent() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        TapZoneDiagram(TapZones.Default, Direction.Ltr, webtoon = false)
                    }
                }
            }
            composeRule.waitUntil(10_000) { count("tap-zone-diagram") > 0 }
            composeRule.onNodeWithTag("tap-zone-diagram").assertExists()
        }
    }

    @Test
    fun fling_pinned_at_the_column_edge_ends_so_the_next_tap_toggles() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            switchToWebtoon(vm)
            assertEquals("the column starts at its top edge", 0, topPage())
            assertTrue(!overlayShown(vm))

            // A hard fling toward the top edge the column already sits at: the clamp absorbs every
            // step, yet the spline (about a second and more) would keep running. The clock is
            // driven by hand so that 300 ms of it have run when the tap lands.
            val clock = composeRule.mainClock
            clock.autoAdvance = false
            try {
                webtoon().performTouchInput { swipeDown(durationMillis = 80) }
                clock.advanceTimeBy(300)
                webtoon().performTouchInput {
                    advanceEventTime(300)
                    click(Offset(visibleSize.width * 0.5f, visibleSize.height * 0.5f))
                }
                clock.advanceTimeBy(DOUBLE_TAP_MS + 100)
            } finally {
                clock.autoAdvance = true
            }
            // The column did not move, so nothing was left to stop: the tap is a tap.
            composeRule.waitUntil(10_000) { overlayShown(vm) }
        }
    }
}
