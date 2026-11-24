package com.proviewer.app.library.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanRequestsTest {

    @Test
    fun adding_the_first_folder_then_the_library_launch_scan_scans_once() {
        var scans = 0
        val requests = ScanRequests { scans++ }
        requests.now() // addRoot
        requests.initial() // the Library's first database emission
        requests.initial()
        assertEquals(1, scans)
    }

    @Test
    fun normal_launch_scans_once_after_the_first_emission() {
        var scans = 0
        val requests = ScanRequests { scans++ }
        requests.initial()
        requests.initial() // later emissions and restarts
        assertEquals(1, scans)
    }

    @Test
    fun explicit_scans_always_run() {
        var scans = 0
        val requests = ScanRequests { scans++ }
        requests.initial()
        requests.now()
        requests.now()
        assertEquals(3, scans)
    }
}
