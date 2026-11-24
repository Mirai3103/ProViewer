package com.proviewer.app.library.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NaturalOrderTest {
    private fun cmp(a: String, b: String): Int = NaturalOrder.compare(a, b)

    @Test
    fun natural_order_matches_engine_cases() {
        // numeric_runs_compare_by_value
        assertEquals(
            listOf("1.jpg", "2.jpg", "10.jpg"),
            listOf("10.jpg", "2.jpg", "1.jpg").sortedWith(NaturalOrder),
        )
        // text_is_case_insensitive
        assertTrue(cmp("a2", "B1") < 0)
        // fewer_leading_zeros_sorts_first_but_not_equal
        assertTrue(cmp("page1", "page01") < 0)
        assertNotEquals(0, cmp("page1", "page01"))
        // huge_digit_runs_do_not_overflow
        assertTrue(cmp("x99999999999999999999999", "x100000000000000000000000") < 0)
        // cjk_names_sort_numerically
        assertTrue(cmp("第3話.jpg", "第10話.jpg") < 0)

        assertEquals(
            listOf("Chapter 1", "chapter 2", "Chapter 10"),
            listOf("Chapter 10", "chapter 2", "Chapter 1").sortedWith(NaturalOrder),
        )
        assertTrue(cmp("Tập 2", "Tập 10") < 0)
        assertEquals(0, cmp("same", "same"))
    }
}
