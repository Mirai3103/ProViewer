package com.proviewer.app.reader.display

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf

/**
 * How the reader's picture is adjusted: brightness (the system's, or an own value that also
 * reaches below the system minimum), a warm (blue-light) filter, invert and grayscale.
 * [brightness] is 0..1 and only matters while [followSystem] is false; [warmStrength] is 0..1 and
 * only matters while [warm] is on.
 */
data class DisplaySettings(
    val followSystem: Boolean = true,
    val brightness: Float = 0.5f,
    val warm: Boolean = false,
    val warmStrength: Float = 0.5f,
    val invert: Boolean = false,
    val grayscale: Boolean = false,
) {
    companion object {
        /** Nothing adjusted. The one place the display defaults live. */
        val Off = DisplaySettings()
    }
}

/** The lowest brightness setting that is still the window's own range; below it the scrim dims further. */
const val DIM_RANGE = 0.2f

/** The most opaque the dimming scrim gets (at brightness 0). */
const val MAX_SCRIM = 0.8f

/** The window brightness at the bottom of the window's range (0 would switch some panels off). */
const val MIN_WINDOW_BRIGHTNESS = 0.01f

/** [windowBrightness] below 0 means `BRIGHTNESS_OVERRIDE_NONE` (the system's own brightness). */
data class BrightnessPlan(val windowBrightness: Float, val scrimAlpha: Float)

/**
 * Splits [DisplaySettings.brightness] into a window brightness and a black scrim. The upper
 * `1 - DIM_RANGE` of the slider spans the window's brightness range; the lower [DIM_RANGE] keeps the
 * window at its minimum and darkens it further with a scrim, up to [MAX_SCRIM].
 */
fun brightnessPlan(d: DisplaySettings): BrightnessPlan {
    if (d.followSystem) return BrightnessPlan(-1f, 0f)
    val b = d.brightness.coerceIn(0f, 1f)
    return if (b >= DIM_RANGE) {
        BrightnessPlan(MIN_WINDOW_BRIGHTNESS + (1f - MIN_WINDOW_BRIGHTNESS) * (b - DIM_RANGE) / (1f - DIM_RANGE), 0f)
    } else {
        BrightnessPlan(MIN_WINDOW_BRIGHTNESS, MAX_SCRIM * (DIM_RANGE - b) / DIM_RANGE)
    }
}

private val GRAYSCALE = floatArrayOf(
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

private val INVERT = floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f,
)

private fun warmMatrix(strength: Float): FloatArray = floatArrayOf(
    1f, 0f, 0f, 0f, 0f,
    0f, 1f - 0.2f * strength, 0f, 0f, 0f,
    0f, 0f, 1f - 0.6f * strength, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)

/** The matrix that applies [first] and then [after] (both 4x5, row-major, translation in 0..255). */
private fun then(first: FloatArray, after: FloatArray): FloatArray {
    val out = FloatArray(20)
    for (row in 0..3) {
        for (col in 0..4) {
            var sum = 0f
            for (k in 0..3) sum += after[row * 5 + k] * first[k * 5 + col]
            if (col == 4) sum += after[row * 5 + 4]
            out[row * 5 + col] = sum
        }
    }
    return out
}

/**
 * The colour filter for the enabled effects as a 4x5 row-major matrix (Android's `ColorMatrix`
 * layout, translations in 0..255), or null when none is on. Effects apply in this order:
 * grayscale (Rec. 709 luma), invert, warm (green x `1 - 0.2s`, blue x `1 - 0.6s`, `s` = strength).
 */
fun displayColorMatrix(d: DisplaySettings): FloatArray? {
    val steps = buildList {
        if (d.grayscale) add(GRAYSCALE)
        if (d.invert) add(INVERT)
        if (d.warm) add(warmMatrix(d.warmStrength.coerceIn(0f, 1f)))
    }
    if (steps.isEmpty()) return null
    return steps.reduce { acc, step -> then(acc, step) }
}

/** The display settings the reader shows and the callback that changes them. */
class ReaderDisplay(val settings: DisplaySettings, val onChange: (DisplaySettings) -> Unit)

/** The reader's display settings; the default changes nothing and ignores changes. */
val LocalReaderDisplay: ProvidableCompositionLocal<ReaderDisplay> =
    compositionLocalOf { ReaderDisplay(DisplaySettings.Off) {} }
