package com.proviewer.app.library.scan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageNamesTest {
    @Test
    fun page_names() {
        assertTrue(isPageName("a.JPG"))
        assertTrue(isPageName("x.jfif"))
        assertTrue(isPageName("x.WebP"))
        assertTrue(isPageName("1.jpeg"))
        assertTrue(isPageName("1.png"))
        assertFalse(isPageName("a.gif"))
        assertFalse(isPageName(".hidden.jpg"))
        assertFalse(isPageName("._001.jpg"))
        assertFalse(isPageName("jpg"))
        assertFalse(isPageName("ComicInfo.xml"))
    }

    @Test
    fun archive_and_junk_names() {
        assertTrue(isArchiveName("v.CBZ"))
        assertTrue(isArchiveName("v.zip"))
        assertFalse(isArchiveName("v.rar"))
        assertFalse(isArchiveName("cbz"))
        assertTrue(isJunkName("__MACOSX"))
        assertTrue(isJunkName(".nomedia"))
        assertFalse(isJunkName("Chapter 1"))
    }
}
