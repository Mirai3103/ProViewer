package com.proviewer.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.bench.CorpusGenerator
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.open.OpenResult
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderScreen
import com.proviewer.app.reader.ReaderViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The overlay's toolbar on the narrowest realistic screen (360 x 640 dp) at the largest common
 * font scale (1.3), in each language: every button keeps a 48 dp touch target and its label is not
 * cut off. The screen is forced with [DeviceConfigurationOverride], not by resizing the emulator.
 */
@RunWith(AndroidJUnit4::class)
class OverlayNarrowTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as ProViewerApp
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var vm: ReaderViewModel? = null

    @After
    fun tearDown() {
        scenario?.close()
        vm?.release()
        runBlocking { app.libraryDb.clearAllTables() }
    }

    private fun showToolbar(language: String): ReaderViewModel {
        val dir = File(context.cacheDir, "overlay-narrow-corpus").apply { mkdirs() }
        val file = runBlocking { CorpusGenerator.ensure(dir, 0.25f, listOf("mixed-small.cbz")) }.single()
        val reader = ReaderViewModel().also { vm = it }
        scenario = ActivityScenario.launch(ComponentActivity::class.java).also { s ->
            s.onActivity { activity ->
                activity.setContent {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 640.dp))) {
                        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.3f)) {
                            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList(language))) {
                                ReaderScreen(vm = reader, onBack = {}, onAutomation = {})
                            }
                        }
                    }
                }
            }
        }
        val book = NativeBook(app.engine.openPath(file.absolutePath), copiedFile = null)
        composeRule.runOnIdle { reader.attach(OpenResult.Opened(book, file.name)) }
        composeRule.waitUntil(60_000) { reader.state != null }
        composeRule.waitForIdle()
        composeRule.waitUntil(60_000) { reader.viewport != null }
        composeRule.runOnIdle { reader.toggleOverlay() }
        composeRule.waitUntil(30_000) {
            composeRule.onAllNodes(hasTestTag("reader-display")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        Thread.sleep(500) // the enter animation
        return reader
    }

    private fun assertToolbarFits(language: String, choice: LayoutChoice, tags: List<String>) {
        val reader = showToolbar(language)
        composeRule.runOnIdle { reader.setLayoutChoice(choice) }
        composeRule.waitUntil(30_000) {
            tags.all { composeRule.onAllNodes(hasTestTag(it)).fetchSemanticsNodes().isNotEmpty() }
        }
        composeRule.waitForIdle()
        // Dp from pixels at the device's density (the node bounds are reported at the real density).
        val density = context.resources.displayMetrics.density
        for (tag in tags) {
            val bounds = composeRule.onNodeWithTag(tag).getBoundsInRoot()
            val width = bounds.right - bounds.left
            assertTrue("[$language $choice] $tag is $width wide", width >= 48.dp)
            assertTrue("[$language $choice] $tag ends at ${bounds.right}", bounds.right <= 360.dp)

            // Its label (laid out on one line at its natural width) must fit inside the button
            // minus the 10 dp of padding on each side, or it is cut off.
            val label = composeRule.onNode(
                hasAnyAncestor(hasTestTag(tag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            label.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            val text = label.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            val labelDp = layouts.single().multiParagraph.maxIntrinsicWidth / density
            assertTrue(
                "[$language $choice] $tag label \"$text\" needs ${labelDp + 20f}dp but the button is ${width.value}dp",
                labelDp + 20f <= width.value + 0.5f,
            )
        }
    }

    private val singleTags = listOf("reader-dir", "reader-fit", "reader-split", "reader-display")
    private val twoPageTags = listOf("reader-dir", "reader-fit", "reader-shift", "reader-display")

    @Test
    fun single_toolbar_fits_in_english() = assertToolbarFits("en", LayoutChoice.Single, singleTags)

    @Test
    fun single_toolbar_fits_in_vietnamese() = assertToolbarFits("vi", LayoutChoice.Single, singleTags)

    @Test
    fun two_page_toolbar_fits_in_english() = assertToolbarFits("en", LayoutChoice.TwoPage, twoPageTags)

    @Test
    fun two_page_toolbar_fits_in_vietnamese() = assertToolbarFits("vi", LayoutChoice.TwoPage, twoPageTags)
}
