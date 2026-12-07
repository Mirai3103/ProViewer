package com.proviewer.app.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.ui.PRIVACY_POLICY_URL
import com.proviewer.app.ui.ProViewerTheme
import com.proviewer.app.ui.openPrivacyPolicy
import com.proviewer.app.ui.privacyPolicyIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The About section's privacy-policy link: the intent, the Settings row and the no-browser case. */
@RunWith(AndroidJUnit4::class)
class SettingsAboutTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun privacy_intent_points_at_policy() {
        val intent = privacyPolicyIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Uri.parse(PRIVACY_POLICY_URL), intent.data)
    }

    @Test
    fun privacy_link_invokes_callback() {
        var opened = 0
        composeRule.setContent {
            ProViewerTheme {
                SettingsScreen(
                    roots = emptyList(),
                    onAddFolder = {},
                    onRemoveFolder = {},
                    onBack = {},
                    about = AboutInfo("1.0", "2.0"),
                    onOpenPrivacy = { opened++ },
                )
            }
        }
        composeRule.onNodeWithTag("about-privacy").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun open_privacy_without_browser_returns_false() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val noBrowser = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent) = throw ActivityNotFoundException()
        }
        assertFalse((noBrowser as Context).openPrivacyPolicy())
    }
}
