package com.proviewer.app.nav

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** The process-death path: the saved stack (as written to the Activity's Bundle) is restored as is. */
@RunWith(AndroidJUnit4::class)
class NavViewModelRestoreTest {

    @Test
    fun saved_stack_with_a_reader_on_top_keeps_the_reader_route() {
        val reader = Route.Reader("content://a/doc/1", "content://a/doc/1")
        val saved = NavStack(listOf(Route.Library, Route.Series("content://a/doc/s"), reader)).save()

        val vm = NavViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm.start(saved)

        assertNotNull(vm.nav)
        assertEquals(reader, vm.nav!!.top)
        assertEquals(3, vm.nav!!.toList().size)

        // A second Activity instance calling start again does not replace the stack.
        vm.start(NavStack(listOf(Route.FirstRun)).save())
        assertEquals(reader, vm.nav!!.top)
    }
}
