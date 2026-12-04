package com.proviewer.app.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.ProViewerApp
import com.proviewer.app.TestTree
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.engine.PageRenderer
import com.proviewer.app.engine.UploadStrategy
import com.proviewer.app.engine.DocumentFdOpener
import com.proviewer.app.library.scan.DocEntry
import com.proviewer.app.library.scan.SafTree
import com.proviewer.app.library.scan.listFolderFiles
import com.proviewer.app.open.BookOpener
import com.proviewer.app.open.OpenResult
import com.proviewer.app.reader.PageRegion
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uniffi.proviewer_core.EngineException
import uniffi.proviewer_core.ExternalEntry

/**
 * Image-folder chapters opened through `Engine.openEntries` and the fd callback, against the debug
 * fixture tree. `Twin/Chapter A` is the extracted twin of `Twin/Chapter B.cbz`.
 */
@RunWith(AndroidJUnit4::class)
class ImageFolderTest {

    private lateinit var context: Context
    private lateinit var app: ProViewerApp
    private lateinit var opener: BookOpener
    private val opened = ArrayList<NativeBook>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context.applicationContext as ProViewerApp
        runBlocking { app.libraryDb.clearAllTables() }
        TestTree.reset()
        TestTree.mutate {
            addExtracted("Twin/Chapter A", "mixed-small.cbz")
            add("Twin/Chapter B.cbz", "mixed-small.cbz")
        }
        opener = BookOpener(context, app.engine)
    }

    @After
    fun tearDown() {
        opened.forEach { it.close() }
        TestTree.reset()
    }

    private fun docUri(path: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(TestTree.treeUri("fixture"), "fixture/$path")

    private fun open(path: String): NativeBook {
        val result = runBlocking { opener.open(docUri(path), persistGrant = false) { _, _ -> } }
        return (result as OpenResult.Opened).book.also { opened += it }
    }

    private fun names(book: NativeBook) = (0 until book.pageCount).map { book.book.pageName(it.toUInt()) }

    private fun renderFirstPage(book: NativeBook): android.graphics.Bitmap {
        val info = book.pageInfo(0)
        val w = info.width.toInt()
        val h = info.height.toInt()
        val outH = (128L * h / w).toInt().coerceAtLeast(1)
        val image = runBlocking { PageRenderer(book, UploadStrategy.Software).render(0, PageRegion(0, 0, w, h, 128, outH)) }
        return image.bitmap!!
    }

    @Test
    fun image_folder_reads_like_its_cbz_twin() {
        val folder = open("Twin/Chapter A")
        val archive = open("Twin/Chapter B.cbz")
        assertTrue(folder.pageCount > 0)
        assertEquals(archive.pageCount, folder.pageCount)
        assertEquals(names(archive), names(folder))
        val a = renderFirstPage(folder)
        val b = renderFirstPage(archive)
        assertEquals(b.width, a.width)
        assertTrue("page 0 pixels differ between folder and archive", a.sameAs(b))
    }

    @Test
    fun deleted_page_fails_only_that_page() {
        val book = open("Twin/Chapter A")
        val gone = book.book.pageName(1u)
        TestTree.mutate { remove("Twin/Chapter A/$gone") }

        assertThrows(EngineException.Io::class.java) { book.pageInfo(1) }
        assertNotNull(renderFirstPage(book))
        assertNotNull(book.pageInfo(2))
        val renderer = PageRenderer(book, UploadStrategy.Software)
        val info = book.pageInfo(2)
        val image = runBlocking {
            renderer.render(2, PageRegion(0, 0, info.width.toInt(), info.height.toInt(), 32, 48))
        }
        assertNotNull(image.bitmap)
    }

    @Test
    fun opener_exception_becomes_page_error() {
        val dir = DocEntry(docUri("Loose Pics").toString(), "Loose Pics", true, 0, 0)
        val files = listFolderFiles(SafTree(context.contentResolver), dir).sortedBy { it.name }
        assertEquals(3, files.size)
        val uris = files.mapIndexed { i, f ->
            if (i == 1) docUri("Loose Pics/missing.jpg") else Uri.parse(f.uri)
        }
        val entries = files.map { ExternalEntry(it.name, it.size.toULong()) }
        val book = app.engine.openEntries(entries, DocumentFdOpener(context.contentResolver, uris))
        try {
            assertEquals(3u, book.pageCount())
            assertThrows(EngineException.Io::class.java) { book.pageInfo(1u) }
            assertNotNull(book.pageInfo(0u))
        } finally {
            book.destroy()
        }
    }
}
