package com.proviewer.app.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for the tap-zone preset table; every expectation is derived from the spec table. */
class TapZonesTest {

    private val w = 300f
    private val h = 600f

    private fun grid(zones: TapZones, direction: Direction, webtoon: Boolean): List<List<TapAction?>> =
        (0..2).map { r ->
            (0..2).map { c ->
                tapZoneAction(
                    x = (c + 0.5f) * w / 3f,
                    y = (r + 0.5f) * h / 3f,
                    width = w,
                    height = h,
                    zones = zones,
                    direction = direction,
                    webtoon = webtoon,
                )
            }
        }

    private val prev = TapAction.Previous
    private val next = TapAction.Next
    private val menu = TapAction.ToggleOverlay

    @Test
    fun default_paged_ltr_matches_table() {
        assertEquals(
            listOf(
                listOf(prev, prev, next),
                listOf(prev, menu, next),
                listOf(prev, next, next),
            ),
            grid(TapZones.Default, Direction.Ltr, webtoon = false),
        )
    }

    @Test
    fun default_paged_rtl_swaps_side_columns_only() {
        assertEquals(
            listOf(
                listOf(next, prev, prev),
                listOf(next, menu, prev),
                listOf(next, next, prev),
            ),
            grid(TapZones.Default, Direction.Rtl, webtoon = false),
        )
    }

    @Test
    fun kindle_paged_ltr_and_rtl() {
        assertEquals(
            listOf(
                listOf(prev, next, next),
                listOf(prev, menu, next),
                listOf(prev, next, next),
            ),
            grid(TapZones.Kindle, Direction.Ltr, webtoon = false),
        )
        assertEquals(
            listOf(
                listOf(next, next, prev),
                listOf(next, menu, prev),
                listOf(next, next, prev),
            ),
            grid(TapZones.Kindle, Direction.Rtl, webtoon = false),
        )
    }

    @Test
    fun webtoon_default_and_kindle_match() {
        val expected = listOf(
            listOf(prev, prev, prev),
            listOf(next, menu, next),
            listOf(next, next, next),
        )
        for (zones in listOf(TapZones.Default, TapZones.Kindle)) {
            for (direction in Direction.values()) {
                assertEquals("$zones $direction", expected, grid(zones, direction, webtoon = true))
            }
        }
    }

    @Test
    fun off_is_null_everywhere() {
        for (webtoon in listOf(false, true)) {
            for (direction in Direction.values()) {
                val rows = grid(TapZones.Off, direction, webtoon)
                assertTrue("$direction webtoon=$webtoon", rows.all { row -> row.all { it == null } })
                assertTrue(tapZoneLayout(TapZones.Off, direction, webtoon).isEmpty())
            }
        }
    }

    @Test
    fun boundaries_are_half_open() {
        fun at(x: Float, y: Float) =
            tapZoneAction(x, y, 300f, 300f, TapZones.Default, Direction.Ltr, webtoon = false)
        assertEquals(prev, at(99.9f, 150f))
        assertEquals(menu, at(100f, 150f))
        assertEquals(next, at(200f, 150f))
        assertEquals(next, at(300f, 300f))
        assertEquals(menu, at(150f, 100f))
        assertEquals(prev, at(150f, 99.9f))
    }

    @Test
    fun non_positive_size_is_null() {
        assertNull(tapZoneAction(10f, 10f, 0f, 300f, TapZones.Default, Direction.Ltr, webtoon = false))
        assertNull(tapZoneAction(10f, 10f, 300f, 0f, TapZones.Default, Direction.Ltr, webtoon = false))
        assertNull(tapZoneAction(10f, 10f, -5f, 300f, TapZones.Kindle, Direction.Rtl, webtoon = true))
    }

    @Test
    fun layouts_tile_the_unit_square() {
        for (zones in listOf(TapZones.Default, TapZones.Kindle)) {
            for (webtoon in listOf(false, true)) {
                for (direction in Direction.values()) {
                    val layout = tapZoneLayout(zones, direction, webtoon)
                    val label = "$zones $direction webtoon=$webtoon"
                    val area = layout.sumOf { ((it.right - it.left) * (it.bottom - it.top)).toDouble() }
                    assertEquals(label, 1.0, area, 1e-5)
                    for (i in layout.indices) {
                        for (j in i + 1 until layout.size) {
                            val a = layout[i]
                            val b = layout[j]
                            val overlapW = minOf(a.right, b.right) - maxOf(a.left, b.left)
                            val overlapH = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                            assertTrue("$label overlap $a $b", overlapW <= 1e-6f || overlapH <= 1e-6f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun tap_gate_blocks_only_the_stopping_touch() {
        val gate = TapGate()
        assertTrue("a fresh gate admits", gate.admit())
        gate.onDown(userMotion = true)
        assertFalse("a touch that stopped user motion is not a tap", gate.admit())
        gate.onDown(userMotion = false)
        assertTrue("the next plain touch is a tap again", gate.admit())
        assertTrue(TapGate().admit())
    }
}
