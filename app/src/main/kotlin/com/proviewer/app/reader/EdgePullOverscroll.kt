package com.proviewer.app.reader

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs

/**
 * The pager's overscroll effect that also reports a pull past a chapter edge: it forwards
 * everything to [delegate] (so the usual stretch/glow still shows) and accumulates the horizontal
 * delta a user drag leaves unconsumed because the pager is already at its first or last page. Once
 * the accumulated pull reaches [thresholdPx] it calls [onPull], and keeps offering the pull on
 * every further leftover until [onPull] returns true (it consumed the pull: an edge step happened;
 * false when the reader did not count as at its edge yet). After that the drag reports nothing
 * more; the next fling (the drag's release) starts a new pull.
 *
 * [onPull]'s argument is the reading direction of the pull: toward later pages when the finger
 * moves left in LTR, or right in [rtl] (the pager is mirrored there).
 */
class EdgePullOverscroll(
    private val delegate: OverscrollEffect,
    private val thresholdPx: Float,
    private val rtl: Boolean,
    private val onPull: (forward: Boolean) -> Boolean,
) : OverscrollEffect {
    private var pull = 0f
    private var fired = false

    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset {
        // Only what the pager itself leaves: the delegate may first spend part of the delta on
        // releasing its own stretch before offering the rest to the pager.
        var offered = Offset.Zero
        var scrolled = Offset.Zero
        val consumed = delegate.applyToScroll(delta, source) { d ->
            offered = d
            performScroll(d).also { scrolled = it }
        }
        if (source == NestedScrollSource.UserInput) {
            val leftover = offered.x - scrolled.x
            if (leftover != 0f) {
                // A pull the other way (back toward the content) starts over instead of cancelling out.
                pull = if (pull != 0f && (pull > 0f) != (leftover > 0f)) leftover else pull + leftover
                if (!fired && abs(pull) >= thresholdPx) {
                    fired = onPull(if (rtl) pull > 0f else pull < 0f)
                }
            }
        }
        return consumed
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        pull = 0f
        fired = false
        delegate.applyToFling(velocity, performFling)
    }

    override val isInProgress: Boolean get() = delegate.isInProgress

    override val node: DelegatableNode get() = delegate.node
}

/** An overscroll effect that shows nothing (the platform has none to delegate to). */
internal object NoOverscrollEffect : OverscrollEffect {
    override fun applyToScroll(
        delta: Offset,
        source: NestedScrollSource,
        performScroll: (Offset) -> Offset,
    ): Offset = performScroll(delta)

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        performFling(velocity)
    }

    override val isInProgress: Boolean get() = false
}
