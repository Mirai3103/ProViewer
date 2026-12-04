package com.proviewer.app.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgePullOverscrollTest {
    /** A pager already at its edge: it scrolls nothing, so the whole delta is left over. */
    private fun EdgePullOverscroll.drag(dx: Float) {
        applyToScroll(Offset(dx, 0f), NestedScrollSource.UserInput) { Offset.Zero }
    }

    @Test
    fun fires_once_per_drag_when_the_pull_is_consumed() {
        val pulls = mutableListOf<Boolean>()
        val effect = EdgePullOverscroll(NoOverscrollEffect, thresholdPx = 10f, rtl = false) { pulls += it; true }
        effect.drag(-6f)
        assertEquals(emptyList<Boolean>(), pulls)
        effect.drag(-6f)
        effect.drag(-6f)
        assertEquals(listOf(true), pulls) // finger moved left in LTR: forward, once
    }

    @Test
    fun a_pull_that_did_nothing_is_offered_again() {
        // The reader was not at its edge yet for the first offers (its unit updates on settle).
        val results = ArrayDeque(listOf(false, false, true))
        var calls = 0
        val effect = EdgePullOverscroll(NoOverscrollEffect, thresholdPx = 10f, rtl = false) {
            calls++
            results.removeFirst()
        }
        repeat(5) { effect.drag(-12f) }
        assertEquals(3, calls)
    }

    @Test
    fun the_next_drag_starts_a_new_pull() = runTest {
        var calls = 0
        val effect = EdgePullOverscroll(NoOverscrollEffect, thresholdPx = 10f, rtl = true) { forward ->
            assertEquals(true, forward) // finger moved right in RTL: forward
            calls++
            true
        }
        effect.drag(12f)
        effect.applyToFling(Velocity.Zero) { it }
        effect.drag(12f)
        assertEquals(2, calls)
    }
}
