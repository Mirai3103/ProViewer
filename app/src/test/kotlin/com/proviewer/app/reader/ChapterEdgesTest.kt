package com.proviewer.app.reader

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterEdgesTest {
    private val prev = ChapterRef("u/1", "Chapter 1")
    private val next = ChapterRef("u/3", "Chapter 3")
    private val both = ChapterNeighbors("Chapter 2", prev, next)
    private val onlyPrev = ChapterNeighbors("Chapter 3", prev, null)
    private val onlyNext = ChapterNeighbors("Chapter 1", null, next)

    @Test
    fun forward_with_start_panel_hides_it() {
        assertEquals(EdgeOutcome.Show(null), edgeStep(EdgePanel.Start, forward = true, atFirst = true, atLast = false, both))
    }

    @Test
    fun forward_at_last_with_end_panel_opens_next() {
        assertEquals(EdgeOutcome.Open(next), edgeStep(EdgePanel.End, forward = true, atFirst = false, atLast = true, both))
    }

    @Test
    fun forward_at_last_without_panel_shows_end() {
        assertEquals(EdgeOutcome.Show(EdgePanel.End), edgeStep(null, forward = true, atFirst = false, atLast = true, both))
    }

    @Test
    fun backward_with_end_panel_hides_it() {
        assertEquals(EdgeOutcome.Show(null), edgeStep(EdgePanel.End, forward = false, atFirst = false, atLast = true, both))
    }

    @Test
    fun backward_at_first_with_start_panel_opens_previous() {
        assertEquals(EdgeOutcome.Open(prev), edgeStep(EdgePanel.Start, forward = false, atFirst = true, atLast = false, both))
    }

    @Test
    fun backward_at_first_without_panel_shows_start() {
        assertEquals(EdgeOutcome.Show(EdgePanel.Start), edgeStep(null, forward = false, atFirst = true, atLast = false, both))
    }

    @Test
    fun anything_else_is_none() {
        // In the middle of the chapter, with or without a stale panel.
        assertEquals(EdgeOutcome.None, edgeStep(null, forward = true, atFirst = false, atLast = false, both))
        assertEquals(EdgeOutcome.None, edgeStep(null, forward = false, atFirst = false, atLast = false, both))
        assertEquals(EdgeOutcome.None, edgeStep(EdgePanel.End, forward = true, atFirst = false, atLast = false, both))
        assertEquals(EdgeOutcome.None, edgeStep(EdgePanel.Start, forward = false, atFirst = false, atLast = false, both))
        assertEquals(EdgeOutcome.None, edgeStep(EdgePanel.End, forward = false, atFirst = false, atLast = false, null))
    }

    @Test
    fun no_neighbors_is_none() {
        for (forward in listOf(true, false)) {
            for (panel in listOf(null, EdgePanel.Start, EdgePanel.End)) {
                assertEquals(
                    EdgeOutcome.None,
                    edgeStep(panel, forward, atFirst = true, atLast = true, n = null),
                )
            }
        }
    }

    @Test
    fun last_chapter_second_step_is_none() {
        assertEquals(EdgeOutcome.Show(EdgePanel.End), edgeStep(null, forward = true, atFirst = false, atLast = true, onlyPrev))
        assertEquals(EdgeOutcome.None, edgeStep(EdgePanel.End, forward = true, atFirst = false, atLast = true, onlyPrev))
    }

    @Test
    fun first_chapter_second_step_is_none() {
        assertEquals(EdgeOutcome.Show(EdgePanel.Start), edgeStep(null, forward = false, atFirst = true, atLast = false, onlyNext))
        assertEquals(EdgeOutcome.None, edgeStep(EdgePanel.Start, forward = false, atFirst = true, atLast = false, onlyNext))
    }

    @Test
    fun key_repeat_does_not_leave_chapter() {
        assertEquals(
            EdgeOutcome.None,
            edgeStep(EdgePanel.End, forward = true, atFirst = false, atLast = true, both, repeat = true),
        )
        assertEquals(
            EdgeOutcome.None,
            edgeStep(EdgePanel.Start, forward = false, atFirst = true, atLast = false, both, repeat = true),
        )
        // A repeat still shows the panel (only leaving the chapter is blocked).
        assertEquals(
            EdgeOutcome.Show(EdgePanel.End),
            edgeStep(null, forward = true, atFirst = false, atLast = true, both, repeat = true),
        )
    }
}
