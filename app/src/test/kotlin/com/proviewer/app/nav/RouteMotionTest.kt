package com.proviewer.app.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteMotionTest {
    private val series = Route.Series("s")

    @Test
    fun push_series_is_forward() {
        assertEquals(RouteMotion.Forward, routeMotion(listOf(Route.Library), listOf(Route.Library, series)))
    }

    @Test
    fun pop_settings_is_back() {
        assertEquals(RouteMotion.Back, routeMotion(listOf(Route.Library, Route.Settings), listOf(Route.Library)))
    }

    @Test
    fun into_and_out_of_reader_fades() {
        val before = listOf(Route.Library, series)
        val after = before + Route.Reader("a", "a")
        assertEquals(RouteMotion.Fade, routeMotion(before, after))
        assertEquals(RouteMotion.Fade, routeMotion(after, before))
    }

    @Test
    fun next_chapter_is_none() {
        val a = Route.Reader("a", "a")
        val b = Route.Reader("b", "b")
        assertEquals(motionKey(a), motionKey(b))
        assertEquals(RouteMotion.None, routeMotion(listOf(Route.Library, a), listOf(Route.Library, b)))
    }

    @Test
    fun replace_all_fades() {
        assertEquals(RouteMotion.Fade, routeMotion(listOf(Route.FirstRun), listOf(Route.Library)))
    }
}
