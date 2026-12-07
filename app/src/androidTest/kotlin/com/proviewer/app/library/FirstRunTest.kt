package com.proviewer.app.library

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.MainActivity
import com.proviewer.app.ProViewerApp
import com.proviewer.app.R
import com.proviewer.app.TestTree
import com.proviewer.app.library.db.RootEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First-run and folder management. The DB is prepared BEFORE the Activity launches (a
 * `createAndroidComposeRule` would launch it first), and the system picker is never driven.
 */
@RunWith(AndroidJUnit4::class)
class FirstRunTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao get() = (context.applicationContext as ProViewerApp).libraryDb.libraryDao()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun clearRoots() {
        runBlocking { dao.rootList().forEach { dao.removeRoot(it.treeUri) } }
    }

    @After
    fun tearDown() {
        scenario?.close()
        runBlocking { dao.rootList().forEach { dao.removeRoot(it.treeUri) } }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    private fun insertFixtureRoot() {
        runBlocking {
            dao.upsertRoot(RootEntity(TestTree.treeUri("fixture").toString(), "fixture", true, System.currentTimeMillis()))
        }
    }

    @Test
    fun empty_library_launches_to_first_run() {
        launch()
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithTagCount("first-run-pick") > 0
        }
        composeRule.onNodeWithText(context.getString(R.string.first_run_pick_folder)).assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTagCount("engine-version"))
    }

    @Test
    fun existing_root_launches_to_library() {
        insertFixtureRoot()
        launch()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("library-grid") > 0 }
        composeRule.onNodeWithTag("library-overflow").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTagCount("first-run-pick"))
    }

    @Test
    fun settings_lists_root_and_removing_it_returns_to_first_run() {
        insertFixtureRoot()
        launch()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("library-overflow") > 0 }
        composeRule.onNodeWithTag("library-overflow").performClick()
        composeRule.onNodeWithTag("library-settings").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("settings-root-fixture") > 0 }
        composeRule.onNodeWithTag("settings-root-fixture").assertIsDisplayed()
        composeRule.onNodeWithTag("settings-remove-fixture").performClick()
        composeRule.onNodeWithTag("settings-remove-confirm").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("first-run-pick") > 0 }
        assertEquals(0, runBlocking { dao.rootList().size })
    }

    @Test
    fun failed_folder_grant_shows_error_and_keeps_first_run() {
        launch()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("first-run-pick") > 0 }
        // No persistable grant exists for this tree, so takePersistableUriPermission throws.
        val bogus = android.net.Uri.parse("content://no.such.authority/tree/x")
        scenario!!.onActivity { it.navViewModel.addRoot(bogus) }
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("open-error") > 0 }
        composeRule.onNodeWithText(context.getString(R.string.folder_add_failed)).assertIsDisplayed()
        composeRule.onNodeWithTag("first-run-pick").assertIsDisplayed()
        assertEquals(0, runBlocking { dao.rootList().size })
    }

    @Test
    fun settings_route_survives_recreation() {
        insertFixtureRoot()
        launch()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("library-overflow") > 0 }
        composeRule.onNodeWithTag("library-overflow").performClick()
        composeRule.onNodeWithTag("library-settings").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("settings-root-fixture") > 0 }
        scenario!!.recreate()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("settings-remove-fixture") > 0 }
        // The retained stack is live: removing the root after rotation still navigates.
        composeRule.onNodeWithTag("settings-remove-fixture").performClick()
        composeRule.onNodeWithTag("settings-remove-confirm").performClick()
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTagCount("first-run-pick") > 0 }
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
