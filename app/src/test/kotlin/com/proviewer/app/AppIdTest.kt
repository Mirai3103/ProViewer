package com.proviewer.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppIdTest {
    @Test
    fun application_id_is_final() {
        assertEquals("com.laffy.proviewer", BuildConfig.APPLICATION_ID)
        assertEquals("0.9.0", BuildConfig.VERSION_NAME)
    }
}
