package com.proviewer.app.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.proviewer.app.reader.display.LocalReaderDisplay
import com.proviewer.app.reader.display.brightnessPlan

/**
 * The reader's window state while it is composed: the screen kept on, immersive system bars (shown
 * only while [barsVisible], i.e. the overlay is up) and the window brightness of the display
 * settings ([LocalReaderDisplay]). Leaving the composition undoes all three (the system brightness
 * and the bars return).
 *
 * [ReaderScreen] applies it itself unless told not to. The app's reader route applies it once
 * around both its opening frame and the [ReaderScreen], so moving to another chapter (the book is
 * dropped and the next one opens) does not flash the bars or the system brightness in between.
 */
@Composable
fun ReaderWindowEffects(barsVisible: Boolean) {
    val context = LocalContext.current
    val window = remember(context) { context.findActivity()?.window }
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setSystemBarsVisible(window, true)
        }
    }
    DisposableEffect(window, barsVisible) {
        setSystemBarsVisible(window, barsVisible)
        onDispose {}
    }
    // Below the system minimum the reader dims with a scrim instead (ReaderScreen draws it).
    val displaySettings = LocalReaderDisplay.current.settings
    val brightness = remember(displaySettings) { brightnessPlan(displaySettings).windowBrightness }
    DisposableEffect(window, brightness) {
        setWindowBrightness(window, brightness)
        onDispose { setWindowBrightness(window, WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Sets the window's own brightness; a negative value is `BRIGHTNESS_OVERRIDE_NONE` (the system's). */
private fun setWindowBrightness(window: Window?, brightness: Float) {
    if (window == null) return
    val attributes = window.attributes
    attributes.screenBrightness = brightness
    window.attributes = attributes
}

private fun setSystemBarsVisible(window: Window?, visible: Boolean) {
    if (window == null) return
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (visible) {
        controller.show(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
