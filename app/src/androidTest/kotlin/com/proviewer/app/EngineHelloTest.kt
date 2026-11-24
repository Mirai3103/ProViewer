package com.proviewer.app

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import uniffi.proviewer_core.engineVersion

class EngineHelloTest {
    // The first-run screen (with the version footer) only shows for an empty library, so the DB is
    // cleared before the Activity launches (an AndroidComposeRule would launch it first).
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun tearDown() {
        scenario?.close()
    }

    @Test
    fun engine_version_is_exposed_to_kotlin() {
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(engineVersion()))
    }

    @Test
    fun main_screen_shows_engine_version() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as ProViewerApp
        runBlocking { app.libraryDb.libraryDao().rootList().forEach { app.libraryDb.libraryDao().removeRoot(it.treeUri) } }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodes(hasTestTag("engine-version")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("engine-version")
            .assertTextContains(engineVersion(), substring = true)
    }
}
