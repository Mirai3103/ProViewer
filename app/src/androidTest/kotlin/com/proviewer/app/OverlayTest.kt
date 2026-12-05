package com.proviewer.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.nav.Route
import com.proviewer.app.reader.Layout
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The reader overlay (Material 3 Expressive): per-choice layout buttons next to the cycling
 * `reader-layout` control, the back button, the hidden state and the touch-target size. The book is
 * a loose file, so the route below the reader is the first-run screen (no folder is configured).
 */
@RunWith(AndroidJUnit4::class)
class OverlayTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun launch(): ActivityScenario<MainActivity> {
        val uri = Uri.parse("content://${TestCbzProvider.AUTHORITY}/seekable/mixed-small.cbz")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setDataAndType(uri, "application/zip")
        }
        runBlocking { (context.applicationContext as ProViewerApp).libraryDb.clearAllTables() }
        return ActivityScenario.launch(intent)
    }

    private fun grabVm(scenario: ActivityScenario<MainActivity>): ReaderViewModel {
        val holder = arrayOfNulls<ReaderViewModel>(1)
        scenario.onActivity { holder[0] = it.readerViewModel }
        return holder[0]!!
    }

    private fun topRoute(scenario: ActivityScenario<MainActivity>): Route? {
        var top: Route? = null
        scenario.onActivity { top = it.navViewModel.nav?.top }
        return top
    }

    private fun awaitAttached(vm: ReaderViewModel) {
        composeRule.waitUntil(60_000) { vm.state != null }
        composeRule.waitForIdle()
        composeRule.waitUntil(60_000) { vm.viewport != null }
    }

    private fun toggleOverlay(vm: ReaderViewModel, visible: Boolean) {
        composeRule.onNodeWithTag("reader-page-0").performTouchInput {
            click(Offset(visibleSize.width * 0.5f, visibleSize.height * 0.5f))
        }
        composeRule.waitUntil(10_000) { vm.state?.overlayVisible == visible }
    }

    @Test
    fun layout_choice_buttons_select_directly() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            toggleOverlay(vm, true)

            composeRule.onNodeWithTag("reader-layout-Webtoon").performClick()
            composeRule.waitUntil(10_000) { vm.state?.layoutChoice == LayoutChoice.Webtoon }
            assertEquals(Layout.Webtoon, vm.state!!.layout)

            // A choice jumps straight to itself, it does not step through the cycle.
            composeRule.onNodeWithTag("reader-layout-Single").performClick()
            composeRule.waitUntil(10_000) { vm.state?.layoutChoice == LayoutChoice.Single }
            assertEquals(Layout.Single, vm.state!!.layout)

            composeRule.onNodeWithTag("reader-layout-TwoPage").performClick()
            composeRule.waitUntil(10_000) { vm.state?.layoutChoice == LayoutChoice.TwoPage }
            composeRule.onNodeWithTag("reader-layout-Auto").performClick()
            composeRule.waitUntil(10_000) { vm.state?.layoutChoice == LayoutChoice.Auto }
        }
    }

    @Test
    fun back_button_has_a_description_and_pops_to_the_previous_route() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            toggleOverlay(vm, true)
            assertEquals(true, topRoute(scenario) is Route.Reader)

            composeRule.onNodeWithContentDescription("Back").performClick()

            composeRule.waitUntil(10_000) { topRoute(scenario) == Route.FirstRun }
            composeRule.onNodeWithTag("reader-root").assertDoesNotExist()
        }
    }

    @Test
    fun system_back_closes_the_overlay_first_then_leaves_the_reader() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            toggleOverlay(vm, true)

            // First Back: the overlay closes and the reader stays.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            composeRule.waitUntil(10_000) { vm.state?.overlayVisible == false }
            composeRule.waitForIdle()
            assertEquals(true, topRoute(scenario) is Route.Reader)
            composeRule.onNodeWithTag("reader-overlay").assertDoesNotExist()

            // Second Back, with the overlay hidden: the reader is left.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            composeRule.waitUntil(10_000) { topRoute(scenario) == Route.FirstRun }
            composeRule.onNodeWithTag("reader-root").assertDoesNotExist()
        }
    }

    @Test
    fun hidden_overlay_is_not_composed() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            composeRule.onNodeWithTag("reader-overlay").assertDoesNotExist()

            toggleOverlay(vm, true)
            composeRule.onNodeWithTag("reader-overlay").assertExists()

            toggleOverlay(vm, false)
            composeRule.onNodeWithTag("reader-overlay").assertDoesNotExist()
        }
    }

    @Test
    fun page_label_and_touch_targets() {
        launch().use { scenario ->
            val vm = grabVm(scenario)
            awaitAttached(vm)
            toggleOverlay(vm, true)

            composeRule.onNodeWithText("1 / 20").assertExists()
            val targets = listOf(
                "reader-layout" to composeRule.onNodeWithTag("reader-layout"),
                "reader-layout-Webtoon" to composeRule.onNodeWithTag("reader-layout-Webtoon"),
                "reader-dir" to composeRule.onNodeWithTag("reader-dir"),
                "back" to composeRule.onNodeWithContentDescription("Back"),
            )
            for ((name, node) in targets) {
                val bounds = node.getBoundsInRoot()
                val width = bounds.right - bounds.left
                val height = bounds.bottom - bounds.top
                assertTrue("$name is $width x $height", width >= 47.5.dp && height >= 47.5.dp)
            }
        }
    }
}

