package com.proviewer.app.library

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.ProViewerApp
import com.proviewer.app.TestTree
import com.proviewer.app.library.cover.CoverRequest
import com.proviewer.app.library.cover.CoverStore
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.library.scan.LibraryScanner
import com.proviewer.app.library.scan.SafTree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class CoverStoreTest {

    private lateinit var app: ProViewerApp
    private lateinit var context: Context
    private lateinit var store: CoverStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fixtureUri get() = TestTree.treeUri("fixture").toString()
    private val dao get() = app.libraryDb.libraryDao()
    private val coversDir get() = File(context.cacheDir, "covers")

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context.applicationContext as ProViewerApp
        TestTree.reset()
        app.libraryDb.clearAllTables()
        coversDir.deleteRecursively()
        dao.upsertRoot(RootEntity(fixtureUri, "fixture", true, 1L))
        val saf = SafTree(context.contentResolver)
        val scanner = LibraryScanner(
            scope = scope,
            dao = dao,
            access = FolderAccess(context),
            lister = saf,
            rootEntry = saf::rootEntry,
        )
        scanner.requestScan()
        withTimeout(30_000) { scanner.awaitIdle() }
        store = CoverStore(context, app.engine, dao)
    }

    @After
    fun tearDown() {
        scope.cancel()
        TestTree.reset()
        coversDir.deleteRecursively()
    }

    private suspend fun requestFor(title: String, widthPx: Int = 200): CoverRequest {
        val s = dao.seriesSummaries().first().first { it.title == title }
        val chapter = dao.chapter(s.firstChapterUri!!)!!
        return CoverRequest(
            seriesUri = s.uri,
            coverImageUri = s.coverImageUri,
            chapterUri = chapter.uri,
            chapterSize = chapter.size,
            chapterModified = chapter.lastModified,
            kind = chapter.kind,
            widthPx = widthPx,
        )
    }

    @Test
    fun renders_first_page_of_archive_and_caches() = runBlocking {
        val req = requestFor("Oneshot")
        val bucket = 256 // ceil(200 / 64) * 64
        val file = store.cover(req)
        assertNotNull(file)
        file!!
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        assertTrue(bounds.outWidth > 0 && bounds.outHeight > 0)
        assertTrue(bounds.outWidth <= bucket)
        assertTrue(bounds.outHeight <= bucket * 3 / 2)
        assertEquals("covers", file.parentFile!!.name)
        assertNotNull(dao.chapter(req.chapterUri!!)!!.pageCount)

        file.setLastModified(1_000_000_000_000L)
        val again = store.cover(req)
        assertEquals(file.path, again!!.path)
        assertEquals(1_000_000_000_000L, again.lastModified())
        assertTrue(coversDir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun uses_cover_image_when_present() = runBlocking {
        val req = requestFor("Alpha")
        assertNotNull(req.coverImageUri)
        val file = store.cover(req)
        assertNotNull(file)
        val bmp = BitmapFactory.decodeFile(file!!.path)
        val px = bmp.getPixel(bmp.width / 2, bmp.height / 2)
        val want = TestTree.COVER_COLOR
        for (shift in intArrayOf(16, 8, 0)) {
            val d = abs(((px shr shift) and 0xFF) - ((want shr shift) and 0xFF))
            assertTrue("channel shift $shift off by $d", d <= 8)
        }
        bmp.recycle()
    }

    @Test
    fun paused_store_waits() = runBlocking {
        val req = requestFor("Oneshot")
        store.paused.value = true
        val job = async(Dispatchers.Default) { store.cover(req) }
        delay(300)
        assertFalse(job.isCompleted)
        store.paused.value = false
        val file = withTimeout(30_000) { job.await() }
        assertNotNull(file)
    }

    @Test
    fun invalidate_forces_rerender() = runBlocking {
        val req = requestFor("Oneshot")
        val first = store.cover(req)!!
        val old = 1_000_000_000_000L
        first.setLastModified(old)
        store.invalidate(listOf(req.chapterUri!!))
        val second = store.cover(req)!!
        assertEquals(first.path, second.path)
        assertTrue("file was not re-rendered", second.lastModified() != old)
    }

    @Test
    fun cover_of_image_folder_chapter() = runBlocking {
        val req = requestFor("Loose Pics")
        assertNull(req.coverImageUri)
        assertEquals(ChapterKind.ImageFolder, req.kind)
        val file = store.cover(req)
        assertNotNull(file)
        val bmp = BitmapFactory.decodeFile(file!!.path)
        val px = bmp.getPixel(bmp.width / 2, bmp.height / 2)
        val want = TestTree.PAGE_COLORS[0]
        for (shift in intArrayOf(16, 8, 0)) {
            val d = abs(((px shr shift) and 0xFF) - ((want shr shift) and 0xFF))
            assertTrue("channel shift $shift off by $d", d <= 8)
        }
        bmp.recycle()
        assertEquals(3, dao.chapter(req.chapterUri!!)!!.pageCount)
    }

    @Test
    fun identical_concurrent_requests_render_once() = runBlocking {
        val req = requestFor("Oneshot")
        val results = (1..5).map { async(Dispatchers.Default) { store.cover(req) } }.map { it.await() }
        assertTrue(results.all { it != null && it.path == results[0]!!.path })
        assertEquals(1, store.renders.get())
    }

    @Test
    fun requests_while_paused_stay_pending_and_pause_is_rechecked() = runBlocking {
        val oneshot = requestFor("Oneshot")
        val alpha = requestFor("Alpha")
        store.paused.value = true
        val a = async(Dispatchers.Default) { store.cover(oneshot) }
        val b = async(Dispatchers.Default) { store.cover(alpha) }
        delay(300)
        assertFalse(a.isCompleted)
        assertFalse(b.isCompleted)
        assertEquals(0, store.renders.get())

        store.paused.value = false
        withTimeout(30_000) { a.await(); b.await() }
        assertEquals(2, store.renders.get())

        // Paused again: a request for an uncached size must not render until resumed.
        store.paused.value = true
        val c = async(Dispatchers.Default) { store.cover(oneshot.copy(widthPx = 400)) }
        delay(300)
        assertFalse(c.isCompleted)
        assertEquals(2, store.renders.get())
        store.paused.value = false
        assertNotNull(withTimeout(30_000) { c.await() })
        assertEquals(3, store.renders.get())
    }

    @Test
    fun other_buckets_are_kept_and_older_versions_dropped() = runBlocking {
        val req = requestFor("Oneshot")
        val small = store.cover(req)!!
        val big = store.cover(req.copy(widthPx = 400))!!
        assertTrue(small.exists() && big.exists())
        val newer = store.cover(req.copy(chapterModified = req.chapterModified + 1))!!
        assertTrue(newer.exists())
        assertFalse("older version should be dropped", small.exists())
        assertFalse("older version should be dropped", big.exists())
    }
}
