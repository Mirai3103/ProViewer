package com.proviewer.app.reader.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayTest {

    private val manual = DisplaySettings(followSystem = false)

    /** Applies a 4x5 row-major colour matrix to an opaque (r, g, b) in 0..255, without clamping. */
    private fun apply(m: FloatArray, r: Float, g: Float, b: Float): FloatArray = FloatArray(3) { row ->
        val o = row * 5
        m[o] * r + m[o + 1] * g + m[o + 2] * b + m[o + 3] * 255f + m[o + 4]
    }

    private fun assertRgb(expected: FloatArray, actual: FloatArray, delta: Float = 0.5f) {
        for (i in 0..2) assertEquals("channel $i", expected[i], actual[i], delta)
    }

    // --- brightness plan --------------------------------------------------------

    @Test
    fun follow_system_overrides_nothing() {
        val plan = brightnessPlan(DisplaySettings(followSystem = true, brightness = 0f))
        assertEquals(BrightnessPlan(-1f, 0f), plan)
    }

    @Test
    fun top_of_range_is_full_brightness() {
        val plan = brightnessPlan(manual.copy(brightness = 1f))
        assertEquals(1f, plan.windowBrightness, 1e-6f)
        assertEquals(0f, plan.scrimAlpha, 1e-6f)
    }

    @Test
    fun split_point_is_continuous() {
        val plan = brightnessPlan(manual.copy(brightness = DIM_RANGE))
        assertEquals(MIN_WINDOW_BRIGHTNESS, plan.windowBrightness, 1e-6f)
        assertEquals(0f, plan.scrimAlpha, 1e-6f)
    }

    @Test
    fun dim_range_adds_scrim_up_to_cap() {
        val bottom = brightnessPlan(manual.copy(brightness = 0f))
        assertEquals(MIN_WINDOW_BRIGHTNESS, bottom.windowBrightness, 1e-6f)
        assertEquals(0.8f, bottom.scrimAlpha, 1e-6f)
        val mid = brightnessPlan(manual.copy(brightness = 0.1f))
        assertEquals(MIN_WINDOW_BRIGHTNESS, mid.windowBrightness, 1e-6f)
        assertEquals(0.4f, mid.scrimAlpha, 1e-5f)
    }

    // --- colour matrix ----------------------------------------------------------

    @Test
    fun all_off_is_null() {
        assertNull(displayColorMatrix(DisplaySettings.Off))
        // Strength alone does nothing while the warm filter is off.
        assertNull(displayColorMatrix(DisplaySettings.Off.copy(warmStrength = 1f)))
    }

    @Test
    fun grayscale_makes_channels_equal() {
        val m = displayColorMatrix(DisplaySettings.Off.copy(grayscale = true))
        assertNotNull(m)
        val out = apply(m!!, 200f, 100f, 50f)
        val luma = 0.2126f * 200f + 0.7152f * 100f + 0.0722f * 50f
        assertRgb(floatArrayOf(luma, luma, luma), out)
    }

    @Test
    fun invert_maps_white_to_black() {
        val m = displayColorMatrix(DisplaySettings.Off.copy(invert = true))
        assertNotNull(m)
        assertRgb(floatArrayOf(0f, 0f, 0f), apply(m!!, 255f, 255f, 255f))
        assertRgb(floatArrayOf(255f, 255f, 255f), apply(m, 0f, 0f, 0f))
        assertRgb(floatArrayOf(55f, 155f, 205f), apply(m, 200f, 100f, 50f))
    }

    @Test
    fun warm_reduces_green_and_blue_only() {
        val m = displayColorMatrix(DisplaySettings.Off.copy(warm = true, warmStrength = 1f))
        assertNotNull(m)
        assertRgb(floatArrayOf(100f, 80f, 40f), apply(m!!, 100f, 100f, 100f))
    }

    @Test
    fun grayscale_then_invert_then_warm() {
        val s = DisplaySettings.Off.copy(grayscale = true, invert = true, warm = true, warmStrength = 0.5f)
        val m = displayColorMatrix(s)
        assertNotNull(m)
        val r = 200f
        val g = 100f
        val b = 50f
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val inverted = 255f - luma
        val expected = floatArrayOf(inverted, inverted * (1f - 0.2f * 0.5f), inverted * (1f - 0.6f * 0.5f))
        assertRgb(expected, apply(m!!, r, g, b))
    }

    @Test
    fun matrix_keeps_alpha() {
        val m = displayColorMatrix(DisplaySettings.Off.copy(grayscale = true, invert = true, warm = true))!!
        assertEquals(20, m.size)
        assertEquals(listOf(0f, 0f, 0f, 1f, 0f), m.slice(15..19))
    }
}
