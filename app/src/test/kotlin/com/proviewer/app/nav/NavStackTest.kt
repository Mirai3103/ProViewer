package com.proviewer.app.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {

    @Test
    fun push_and_pop_follow_stack_order() {
        val nav = NavStack(listOf(Route.Library))
        nav.push(Route.Settings)
        nav.push(Route.Series("content://a/b"))
        assertEquals(Route.Series("content://a/b"), nav.top)
        assertTrue(nav.pop())
        assertEquals(Route.Settings, nav.top)
        assertTrue(nav.pop())
        assertEquals(Route.Library, nav.top)
    }

    @Test
    fun pushing_the_route_already_on_top_is_ignored() {
        val nav = NavStack(listOf(Route.Library))
        nav.push(Route.Reader("content://a/1", "content://a/1"))
        nav.push(Route.Reader("content://a/1", "content://a/1")) // double tap
        assertEquals(2, nav.toList().size)
        assertTrue(nav.pop())
        assertEquals(Route.Library, nav.top)
        // A different route, or the same one after something else, is pushed as usual.
        nav.push(Route.Series("s"))
        nav.push(Route.Reader("content://a/1", "content://a/1"))
        assertEquals(3, nav.toList().size)
    }

    @Test
    fun a_reader_is_not_pushed_over_a_reader() {
        val nav = NavStack(listOf(Route.Library))
        nav.push(Route.Reader("content://a/1", "content://a/1"))
        nav.push(Route.Reader("content://a/2", "content://a/2")) // second quick tap, other chapter
        assertEquals(Route.Reader("content://a/1", "content://a/1"), nav.top)
        assertEquals(2, nav.toList().size)
        // Non-reader routes still stack over a reader.
        nav.push(Route.Settings)
        assertEquals(Route.Settings, nav.top)
    }

    @Test
    fun a_saved_stack_with_a_reader_on_top_restores_it_on_top() {
        val saved = NavStack(
            listOf(Route.Library, Route.Series("content://a"), Route.Reader("content://a/1", "content://a/1")),
        ).save()
        val restored = NavStack.restore(saved)
        assertEquals(Route.Reader("content://a/1", "content://a/1"), restored.top)
        assertEquals(3, restored.toList().size)
    }

    @Test
    fun pop_returns_false_at_the_root_and_keeps_it() {
        val nav = NavStack(listOf(Route.FirstRun))
        assertFalse(nav.pop())
        assertEquals(Route.FirstRun, nav.top)
    }

    @Test
    fun replaceAll_leaves_a_single_entry() {
        val nav = NavStack(listOf(Route.FirstRun, Route.Settings, Route.Benchmark))
        nav.replaceAll(Route.Library)
        assertEquals(Route.Library, nav.top)
        assertFalse(nav.pop())
    }

    @Test
    fun replace_top_keeps_the_rest() {
        val nav = NavStack(listOf(Route.Library, Route.Series("s"), Route.Reader("content://a/1", "content://a/1")))
        nav.replaceTop(Route.Reader("content://a/2", "content://a/2"))
        assertEquals(
            listOf(Route.Library, Route.Series("s"), Route.Reader("content://a/2", "content://a/2")),
            nav.toList(),
        )
        assertTrue(nav.pop())
        assertEquals(Route.Series("s"), nav.top)
    }

    @Test
    fun restore_round_trips_every_route() {
        val tricky = "content://com.android.externalstorage.documents/tree/primary%3AComics%2FOne Piece/déjà vu 漫画|x=1&y=2%25+%"
        val routes = listOf(
            Route.FirstRun,
            Route.Library,
            Route.Series(tricky),
            Route.Reader(tricky, "$tricky/ch 1"),
            Route.Settings,
            Route.Benchmark,
        )
        val nav = NavStack(routes)
        val restored = NavStack.restore(nav.save())
        assertEquals(routes, restored.toList())
        assertEquals(Route.Benchmark, restored.top)
    }

    @Test
    fun restore_skips_malformed_entries() {
        val restored = NavStack.restore(listOf("bogus", "library", "reader|only-one"))
        assertEquals(Route.Library, restored.top)
        assertFalse(restored.pop())
    }
}
