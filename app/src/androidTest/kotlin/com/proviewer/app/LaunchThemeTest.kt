package com.proviewer.app

import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The theme shown before Compose draws its first frame must follow the system's dark mode. */
@RunWith(AndroidJUnit4::class)
class LaunchThemeTest {
    private fun launchBackgroundLuminance(nightMode: Int): Double {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        }
        val themed = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_ProViewer)
        val attrs = themed.theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        val drawable = try { attrs.getDrawable(0) } finally { attrs.recycle() }
        val colour = (drawable as ColorDrawable).color
        return ColorUtils.calculateLuminance(colour)
    }

    @Test
    fun night_launch_background_is_dark() {
        val luminance = launchBackgroundLuminance(Configuration.UI_MODE_NIGHT_YES)
        assertTrue("night launch background luminance $luminance", luminance < 0.2)
    }

    @Test
    fun day_launch_background_is_light() {
        val luminance = launchBackgroundLuminance(Configuration.UI_MODE_NIGHT_NO)
        assertTrue("day launch background luminance $luminance", luminance > 0.8)
    }
}
