package com.proviewer.app

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.RootEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import uniffi.proviewer_core.engineVersion

class EngineHelloTest {
    // Settings (with the About section) is reachable from the Library, not from First run, so a
    // library is seeded before the Activity launches (an AndroidComposeRule would launch it first).
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ProViewerApp
        runBlocking { app.libraryDb.clearAllTables() }
    }

    @Test
    fun installed_package_is_final() {
        assertEquals("com.laffy.proviewer", InstrumentationRegistry.getInstrumentation().targetContext.packageName)
    }

    @Test
    fun engine_version_is_exposed_to_kotlin() {
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(engineVersion()))
    }

    @Test
    fun settings_about_shows_engine_version() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ProViewerApp
        val rootUri = TestTree.treeUri("fixture").toString()
        runBlocking {
            TestTree.reset()
            app.libraryDb.clearAllTables()
            app.libraryDb.libraryDao().upsertRoot(RootEntity(rootUri, "fixture", true, 1L))
            // Consume the once-per-process launch scan so it cannot run during the test, then scan.
            app.requestInitialScan()
            app.scanner.requestScan()
            app.scanner.awaitIdle()
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitForTag("library-overflow")
        composeRule.onNodeWithTag("library-overflow").performClick()
        waitForTag("library-settings")
        composeRule.onNodeWithTag("library-settings").performClick()
        waitForTag("settings-list")
        composeRule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("about-core-version"))
        composeRule.onNodeWithTag("about-core-version")
            .assertTextContains(engineVersion(), substring = true)
    }

    private fun waitForTag(tag: String) {
        composeRule.waitUntil(30_000) {
            composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
    }
}
