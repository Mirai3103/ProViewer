package com.proviewer.app

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.bench.CorpusGenerator
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.open.OpenResult
import com.proviewer.app.reader.Layout
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.LocalReaderProbe
import com.proviewer.app.reader.ReaderAutomation
import com.proviewer.app.reader.ReaderProbe
import com.proviewer.app.reader.ReaderScreen
import com.proviewer.app.reader.ReaderViewModel
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.display.DisplaySettings
import com.proviewer.app.reader.display.LocalReaderDisplay
import com.proviewer.app.reader.display.ReaderDisplay
import com.proviewer.app.reader.webtoon.TileSlot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

/**
 * The reader's display controls end to end: the colour filter over the pages (paged and Webtoon),
 * the window brightness with the dimming scrim, the overlay staying outside the filter, and the
 * Display panel storing its changes. The [ReaderScreen] is composed directly (the display settings
 * come from a test state), except for the panel test, which runs the real [MainActivity] flow.
 */
@RunWith(AndroidJUnit4::class)
class DisplayFilterTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private val settingsDao get() = app.libraryDb.settingsDao()

    private val scenarios = mutableListOf<ActivityScenario<*>>()
    private val vms = mutableListOf<ReaderViewModel>()
    private val mainScope = CoroutineScope(Dispatchers.Main)

    @After
    fun tearDown() {
        scenarios.forEach { it.close() }
        vms.forEach { it.release() }
        // The display store is process-wide: leave it (and its row) off for the other tests.
        app.display.update(DisplaySettings.Off)
        awaitStored { runBlocking { settingsDao.globalOnce() }?.let { !it.grayscale && !it.invert } ?: true }
        runBlocking { app.libraryDb.clearAllTables() }
        TestTree.reset()
    }

    // --- helpers ---------------------------------------------------------------

    /** Records the pages whose sharp bitmap was drawn as the current unit. */
    private class RecordingProbe : ReaderProbe {
        val sharpPages = CopyOnWriteArrayList<Int>()
        override fun onSharpPageDrawn(page: Int, drawNanos: Long) {
            sharpPages += page
        }
    }

    private class Reader(
        val scenario: ActivityScenario<ComponentActivity>,
        val vm: ReaderViewModel,
        val probe: RecordingProbe,
        val automation: CompletableDeferred<ReaderAutomation>,
        val showReader: MutableState<Boolean>,
    )

    private fun corpusFile(name: String): File {
        val dir = File(context.cacheDir, "display-corpus").apply { mkdirs() }
        return runBlocking { CorpusGenerator.ensure(dir, 0.25f, listOf(name)) }.single()
    }

    /** Composes [ReaderScreen] with the display settings of [display] and attaches [file]'s book. */
    private fun launchReader(file: File, display: MutableState<DisplaySettings>): Reader {
        val vm = ReaderViewModel()
        vms += vm
        val probe = RecordingProbe()
        val automation = CompletableDeferred<ReaderAutomation>()
        val showReader = mutableStateOf(true)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenarios += scenario
        scenario.onActivity { activity ->
            activity.setContent {
                CompositionLocalProvider(
                    LocalReaderProbe provides probe,
                    LocalReaderDisplay provides ReaderDisplay(display.value) { display.value = it },
                ) {
                    if (showReader.value) {
                        ReaderScreen(vm = vm, onBack = {}, onAutomation = { automation.complete(it) })
                    }
                }
            }
        }
        val book = NativeBook(app.engine.openPath(file.absolutePath), copiedFile = null)
        composeRule.runOnIdle { vm.attach(OpenResult.Opened(book, file.name)) }
        return Reader(scenario, vm, probe, automation, showReader)
    }

    /** Waits for the reader to attach and lay out (the 60 s budgets tolerate emulator stalls). */
    private fun awaitAttached(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitForIdle()
        composeRule.waitUntil(60_000) { vm.viewport != null }
    }

    private fun awaitSharp(reader: Reader, page: Int) {
        composeRule.waitUntil(60_000) { page in reader.probe.sharpPages }
        composeRule.waitForIdle()
    }

    private fun count(tag: String): Int = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size

    private fun errorTagCount(): Int = composeRule.onAllNodes(
        SemanticsMatcher("has a reader-error tag") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("reader-error-") == true
        },
    ).fetchSemanticsNodes().size

    private fun centrePixel(image: ImageBitmap): Triple<Int, Int, Int> {
        val out = IntArray(1)
        image.readPixels(out, startX = image.width / 2, startY = image.height / 2, width = 1, height = 1)
        val argb = out[0]
        return Triple((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
    }

    private fun awaitStored(timeoutMs: Long = 5_000, what: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!what()) {
            check(System.currentTimeMillis() < deadline) { "stored value did not arrive within $timeoutMs ms" }
            Thread.sleep(50)
        }
    }

    private fun noneLoading(vm: ReaderViewModel): Boolean =
        vm.webtoon?.tiles?.tiles?.values?.none { it is TileSlot.Loading } == true

    // --- tests -----------------------------------------------------------------

    @Test
    fun invert_changes_rendered_pixels_and_turning_still_works() {
        val display = mutableStateOf(DisplaySettings.Off)
        val reader = launchReader(corpusFile("mixed-small.cbz"), display)
        awaitAttached(reader.vm)
        composeRule.runOnIdle {
            reader.vm.setLayoutChoice(LayoutChoice.Single)
            reader.vm.setSplit(SplitChoice.Off)
        }
        awaitSharp(reader, 0)
        val before = centrePixel(composeRule.onNodeWithTag("reader-page-0").captureToImage())

        composeRule.runOnIdle { display.value = DisplaySettings.Off.copy(invert = true) }
        composeRule.waitForIdle()
        Thread.sleep(300)
        val after = centrePixel(composeRule.onNodeWithTag("reader-page-0").captureToImage())
        for ((name, b, a) in listOf(
            Triple("red", before.first, after.first),
            Triple("green", before.second, after.second),
            Triple("blue", before.third, after.third),
        )) {
            assertTrue("$name: inverted $a should be within 12 of ${255 - b}", abs(a - (255 - b)) <= 12)
        }

        // Turning pages keeps working through the filter layer.
        composeRule.runOnIdle { reader.vm.next() }
        awaitSharp(reader, 1)
        composeRule.onNodeWithTag("reader-page-1").assertExists()
        assertEquals("no page may fail to render", 0, errorTagCount())
    }

    @Test
    fun webtoon_renders_with_all_filters_on() {
        val display = mutableStateOf(
            DisplaySettings(followSystem = true, warm = true, warmStrength = 0.5f, invert = true, grayscale = true),
        )
        val reader = launchReader(corpusFile("webtoon-long.cbz"), display)
        composeRule.waitUntil(60_000) { reader.vm.state != null && reader.vm.viewport != null }
        composeRule.waitUntil(60_000) {
            reader.vm.state?.layout == Layout.Webtoon && reader.vm.webtoon != null
        }
        val auto = runBlocking { withTimeout(30_000) { reader.automation.await() } }
        composeRule.waitUntil(30_000) { auto.webtoon != null }
        val session = checkNotNull(reader.vm.webtoon)
        val viewportH = checkNotNull(reader.vm.viewport).height

        mainScope.launch { auto.webtoon!!.scrollBy(2f * viewportH) }
        composeRule.waitUntil(15_000) { session.scrollY > viewportH.toDouble() }
        // Past the settle trim, the tiles of the new position have been asked for and have landed.
        composeRule.waitForIdle()
        Thread.sleep(500)
        composeRule.waitUntil(60_000) { noneLoading(reader.vm) }
        composeRule.waitForIdle()

        val slots = session.tiles.tiles.values
        assertTrue("some tiles must be Ready", slots.any { it is TileSlot.Ready })
        assertTrue("no tile may fail", slots.none { it is TileSlot.Failed })
        assertEquals(0, errorTagCount())
    }

    @Test
    fun dim_sets_window_brightness_and_scrim_and_restores_on_exit() {
        val display = mutableStateOf(DisplaySettings(followSystem = false, brightness = 0.05f))
        val reader = launchReader(corpusFile("mixed-small.cbz"), display)
        awaitAttached(reader.vm)

        composeRule.waitUntil(15_000) { windowBrightness(reader.scenario) in 0.009f..0.011f }
        assertEquals(MIN, windowBrightness(reader.scenario), 1e-3f)
        assertEquals(1, count("reader-dim-scrim"))

        composeRule.runOnIdle { reader.showReader.value = false }
        composeRule.waitUntil(15_000) {
            windowBrightness(reader.scenario) == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        assertEquals(0, count("reader-dim-scrim"))
    }

    @Test
    fun overlay_is_outside_the_filter() {
        val display = mutableStateOf(DisplaySettings.Off.copy(invert = true))
        val reader = launchReader(corpusFile("mixed-small.cbz"), display)
        awaitAttached(reader.vm)
        awaitSharp(reader, 0)
        composeRule.runOnIdle { reader.vm.toggleOverlay() }
        composeRule.waitUntil(30_000) { count("reader-overlay") > 0 && count("reader-back") > 0 }
        composeRule.waitForIdle()
        Thread.sleep(500) // the enter animation

        // The top bar's row, away from the title: the scrim (0xCC000000) over the page. It would be
        // near white if the overlay were inverted with the pages.
        val bounds = composeRule.onNodeWithTag("reader-back").fetchSemanticsNode().boundsInRoot
        val image = composeRule.onRoot().captureToImage()
        val out = IntArray(1)
        image.readPixels(out, startX = (image.width * 0.9f).toInt(), startY = bounds.center.y.toInt(), width = 1, height = 1)
        val argb = out[0]
        for (shift in listOf(16, 8, 0)) {
            val channel = (argb shr shift) and 0xFF
            assertTrue("top bar channel $channel (pixel ${Integer.toHexString(argb)}) must stay dark", channel < 0x40)
        }
    }

    @Test
    fun warm_strength_disabled_while_warm_off() {
        val display = mutableStateOf(DisplaySettings.Off)
        val reader = launchReader(corpusFile("mixed-small.cbz"), display)
        awaitAttached(reader.vm)
        composeRule.runOnIdle { reader.vm.toggleOverlay() }
        composeRule.waitUntil(30_000) { count("reader-display") > 0 }
        composeRule.onNodeWithTag("reader-display").performClick()
        composeRule.waitUntil(30_000) { count("display-warm-strength") > 0 }

        composeRule.onNodeWithTag("display-warm-strength").assertIsNotEnabled()
        composeRule.onNodeWithTag("display-warm").performClick()
        composeRule.waitUntil(30_000) { display.value.warm }
        composeRule.onNodeWithTag("display-warm-strength").assertIsEnabled()
    }

    @Test
    fun display_panel_changes_persist() {
        runBlocking {
            TestTree.reset()
            app.libraryDb.clearAllTables()
            app.libraryDb.libraryDao().upsertRoot(
                RootEntity(TestTree.treeUri("fixture").toString(), "fixture", true, 1L),
            )
            // Consume the once-per-process launch scan so it cannot run inside the test, then scan.
            app.requestInitialScan()
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        scenarios += scenario
        fun readerVm(): ReaderViewModel {
            val holder = arrayOfNulls<ReaderViewModel>(1)
            scenario.onActivity { holder[0] = it.readerViewModel }
            return holder[0]!!
        }

        composeRule.waitUntil(30_000) { count("series-Alpha") > 0 }
        composeRule.onNodeWithTag("series-Alpha").performClick()
        composeRule.waitUntil(30_000) { count("chapter-Chapter 1") > 0 }
        composeRule.onNodeWithTag("chapter-Chapter 1").performClick()
        val vm = readerVm()
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitUntil(60_000) { vm.viewport != null && vm.state?.detecting == false }

        composeRule.runOnIdle { if (vm.state?.overlayVisible != true) vm.toggleOverlay() }
        composeRule.waitUntil(30_000) { count("reader-display") > 0 }
        composeRule.onNodeWithTag("reader-display").performClick()
        composeRule.waitUntil(30_000) { count("reader-display-panel") > 0 }
        composeRule.onNodeWithTag("display-grayscale").performClick()

        awaitStored { runBlocking { settingsDao.globalOnce() }?.grayscale == true }

        scenario.recreate()
        val recreated = readerVm()
        composeRule.waitUntil(60_000) { recreated.state != null }
        composeRule.runOnIdle { if (recreated.state?.overlayVisible != true) recreated.toggleOverlay() }
        composeRule.waitUntil(30_000) { count("reader-display") > 0 || count("reader-display-panel") > 0 }
        if (count("reader-display-panel") == 0) composeRule.onNodeWithTag("reader-display").performClick()
        composeRule.waitUntil(30_000) { count("display-grayscale") > 0 }
        composeRule.onNodeWithTag("display-grayscale").assertIsOn()
        assertEquals(true, runBlocking { app.display.settings.first() }.grayscale)
    }

    private fun windowBrightness(scenario: ActivityScenario<ComponentActivity>): Float {
        var value = Float.NaN
        scenario.onActivity { value = it.window.attributes.screenBrightness }
        return value
    }

    private companion object {
        const val MIN = 0.01f
    }
}
