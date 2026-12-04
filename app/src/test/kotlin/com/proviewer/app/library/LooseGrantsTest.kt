package com.proviewer.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LooseGrantsTest {
    @Test
    fun oldest_loose_grants_beyond_cap_are_released_and_trees_kept() {
        val loose = (1..70).map { Grant("loose-$it", isTree = false, persistedTime = it.toLong()) }
        val trees = listOf(
            Grant("tree-a", isTree = true, persistedTime = 0L),
            Grant("tree-b", isTree = true, persistedTime = 1L),
        )
        // Shuffled input: the order of the list must not matter.
        val released = grantsToRelease((trees + loose).shuffled(java.util.Random(7)), max = 64)
        assertEquals((1..6).map { "loose-$it" }.toSet(), released.toSet())
        assertEquals(6, released.size)
    }

    @Test
    fun at_or_below_cap_releases_nothing() {
        val loose = (1..64).map { Grant("loose-$it", isTree = false, persistedTime = it.toLong()) }
        assertTrue(grantsToRelease(loose, max = 64).isEmpty())
        assertTrue(grantsToRelease(emptyList(), max = 64).isEmpty())
    }
}
