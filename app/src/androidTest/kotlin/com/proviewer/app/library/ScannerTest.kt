package com.proviewer.app.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.ProViewerApp
import com.proviewer.app.TestTree
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.library.db.SeriesEntity
import com.proviewer.app.library.scan.ChildLister
import com.proviewer.app.library.scan.LibraryScanner
import com.proviewer.app.library.scan.SafTree
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ScannerTest {

    private lateinit var app: ProViewerApp
    private lateinit var context: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fixtureUri get() = TestTree.treeUri("fixture").toString()

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context.applicationContext as ProViewerApp
        TestTree.reset()
        app.libraryDb.clearAllTables()
        app.libraryDb.libraryDao().upsertRoot(RootEntity(fixtureUri, "fixture", true, 1L))
    }

    @After
    fun tearDown() {
        scope.cancel()
        TestTree.reset()
    }

    private fun scanner(
        lister: ChildLister = SafTree(context.contentResolver),
        changed: (Collection<String>) -> Unit = {},
    ): LibraryScanner {
        val saf = SafTree(context.contentResolver)
        return LibraryScanner(
            scope = scope,
            dao = app.libraryDb.libraryDao(),
            access = FolderAccess(context),
            lister = lister,
            rootEntry = saf::rootEntry,
            onChaptersChanged = changed,
        )
    }

    private suspend fun summaries() = app.libraryDb.libraryDao().seriesSummaries().first()

    private suspend fun LibraryScanner.scanAndWait() {
        requestScan()
        withTimeout(30_000) { awaitIdle() }
    }

    @Test
    fun scan_fixture_builds_library() = runBlocking {
        val scanner = scanner()
        scanner.scanAndWait()
        val counts = summaries().associate { it.title to it.chapterCount }
        assertEquals(mapOf("Alpha" to 3, "Strip" to 1, "Loose Pics" to 1, "Oneshot" to 1), counts)
        assertFalse(scanner.scanning.value)
    }

    @Test
    fun scan_emits_batches_before_finishing() = runBlocking {
        val atStrip = CountDownLatch(1)
        val release = CountDownLatch(1)
        val saf = SafTree(context.contentResolver)
        val lister = ChildLister { dir ->
            if (dir.name == "Strip") {
                atStrip.countDown()
                release.await(20, TimeUnit.SECONDS)
            }
            saf.children(dir)
        }
        val scanner = scanner(lister)
        try {
            scanner.requestScan()
            assertTrue("scan never reached Strip", atStrip.await(20, TimeUnit.SECONDS))
            assertTrue(scanner.scanning.value)
            // Entries are classified in natural order, so Alpha was written before Strip blocks.
            assertTrue("Alpha" in summaries().map { it.title })
            assertTrue(scanner.scanning.value)
        } finally {
            release.countDown()
        }
        withTimeout(30_000) { scanner.awaitIdle() }
        assertEquals(4, summaries().size)
    }

    @Test
    fun second_request_during_scan_is_coalesced() = runBlocking {
        val atStrip = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rootListings = AtomicInteger()
        val saf = SafTree(context.contentResolver)
        val rootUri = saf.rootEntry(TestTree.treeUri("fixture")).uri
        val lister = ChildLister { dir ->
            if (dir.uri == rootUri) rootListings.incrementAndGet()
            if (dir.name == "Strip") {
                atStrip.countDown()
                release.await(20, TimeUnit.SECONDS)
            }
            saf.children(dir)
        }
        val scanner = scanner(lister)
        try {
            scanner.requestScan()
            assertTrue("scan never reached Strip", atStrip.await(20, TimeUnit.SECONDS))
            scanner.requestScan()
            scanner.requestScan()
            scanner.requestScan()
        } finally {
            release.countDown()
        }
        withTimeout(30_000) { scanner.awaitIdle() }
        assertEquals(2, rootListings.get())
    }

    @Test
    fun rescan_after_delete_removes_chapter_and_progress() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        val scanner = scanner()
        scanner.scanAndWait()
        val alpha = dao.seriesOfRoot(fixtureUri).first { it.title == "Alpha" }
        val chapters = dao.chaptersOfRoot(fixtureUri).filter { it.seriesUri == alpha.uri }
        val ch2 = chapters.first { it.title == "Chapter 2" }
        val ch10 = chapters.first { it.title == "Chapter 10" }
        assertEquals(2, ch10.ordinal)
        app.libraryDb.progressDao().upsert(ProgressEntity(ch2.uri, "Chapter 2", 1, null, false, 5L))

        TestTree.mutate { remove("Alpha/Chapter 2.cbz") }
        scanner.scanAndWait()

        assertNull(dao.chapter(ch2.uri))
        assertNull(app.libraryDb.progressDao().get(ch2.uri))
        assertEquals(1, dao.chapter(ch10.uri)!!.ordinal)
    }

    @Test
    fun changed_chapter_is_reported_and_loses_page_count() = runBlocking {
        val reported = CopyOnWriteArrayList<String>()
        val dao = app.libraryDb.libraryDao()
        val scanner = scanner(changed = { reported += it })
        scanner.scanAndWait()
        assertTrue(reported.isEmpty())
        val ch1 = dao.chaptersOfRoot(fixtureUri).first { it.title == "Chapter 1" }
        dao.setPageCount(ch1.uri, 9)

        scanner.scanAndWait()
        assertEquals(9, dao.chapter(ch1.uri)!!.pageCount)
        assertTrue(reported.isEmpty())

        TestTree.mutate { add("Alpha/Chapter 1.cbz", "two-page.cbz") }
        scanner.scanAndWait()

        assertEquals(listOf(ch1.uri), reported.toList())
        assertNull(dao.chapter(ch1.uri)!!.pageCount)
    }

    @Test
    fun failed_top_level_entry_skips_deletions() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        scanner().scanAndWait()
        assertEquals(4, summaries().size)

        val saf = SafTree(context.contentResolver)
        val flaky = scanner(
            ChildLister { dir ->
                if (dir.name == "Strip") throw IOException("boom")
                saf.children(dir)
            },
        )
        TestTree.mutate { remove("Alpha/Chapter 2.cbz") }
        flaky.scanAndWait()

        // Strip keeps its rows, and the removed chapter was not deleted either (deletion pass skipped).
        assertEquals(4, summaries().size)
        assertEquals(3, dao.chaptersOfRoot(fixtureUri).count { it.title.startsWith("Chapter") })
    }

    @Test
    fun revoked_root_is_marked_unavailable() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        val foreign = "content://com.example.none/tree/x"
        dao.upsertRoot(RootEntity(foreign, "gone", true, 2L))
        dao.applyBatch(listOf(SeriesEntity("content://com.example.none/doc/s", foreign, "Kept", false, null)), emptyList())

        scanner().scanAndWait()

        assertFalse(dao.rootList().first { it.treeUri == foreign }.available)
        assertEquals(listOf("Kept"), dao.seriesOfRoot(foreign).map { it.title })
        assertTrue(dao.rootList().first { it.treeUri == fixtureUri }.available)
    }

    @Test
    fun root_listing_failure_keeps_rows() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        scanner().scanAndWait()
        val before = dao.chaptersOfRoot(fixtureUri).map { it.uri }.sorted()
        assertEquals(6, before.size)

        val saf = SafTree(context.contentResolver)
        val rootUri = saf.rootEntry(TestTree.treeUri("fixture")).uri
        val broken = scanner(
            ChildLister { dir ->
                if (dir.uri == rootUri) throw IOException("root gone")
                saf.children(dir)
            },
        )
        broken.scanAndWait()

        assertEquals(before, dao.chaptersOfRoot(fixtureUri).map { it.uri }.sorted())
        assertEquals(4, summaries().size)
    }

    @Test
    fun unlistable_root_is_unavailable_with_rows_kept_until_a_good_scan() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        scanner().scanAndWait()
        assertTrue(dao.rootList().first { it.treeUri == fixtureUri }.available)
        val before = dao.chaptersOfRoot(fixtureUri).map { it.uri }.sorted()
        assertEquals(6, before.size)

        val saf = SafTree(context.contentResolver)
        val rootUri = saf.rootEntry(TestTree.treeUri("fixture")).uri
        val removedCard = scanner(
            ChildLister { dir ->
                if (dir.uri == rootUri) throw IOException("card removed")
                saf.children(dir)
            },
        )
        removedCard.scanAndWait()

        assertFalse(dao.rootList().first { it.treeUri == fixtureUri }.available)
        assertEquals(before, dao.chaptersOfRoot(fixtureUri).map { it.uri }.sorted())

        scanner().scanAndWait()

        assertTrue(dao.rootList().first { it.treeUri == fixtureUri }.available)
        assertEquals(before, dao.chaptersOfRoot(fixtureUri).map { it.uri }.sorted())
    }

    @Test
    fun changed_chapter_keeps_its_progress() = runBlocking {
        val dao = app.libraryDb.libraryDao()
        val scanner = scanner()
        scanner.scanAndWait()
        val ch1 = dao.chaptersOfRoot(fixtureUri).first { it.title == "Chapter 1" }
        app.libraryDb.progressDao().upsert(ProgressEntity(ch1.uri, "Chapter 1", 4, null, true, 7L))

        TestTree.mutate { add("Alpha/Chapter 1.cbz", "two-page.cbz") }
        scanner.scanAndWait()

        assertTrue(dao.chapter(ch1.uri)!!.size != ch1.size)
        val progress = app.libraryDb.progressDao().get(ch1.uri)!!
        assertEquals(4, progress.page)
        assertTrue(progress.read)
    }

    @Test
    fun series_of_a_single_top_level_entry_appear_before_it_finishes() = runBlocking {
        TestTree.mutate {
            add("Manga/G1/A/1.cbz", "two-page.cbz")
            add("Manga/G2/B/1.cbz", "two-page.cbz")
        }
        val atB = CountDownLatch(1)
        val release = CountDownLatch(1)
        val saf = SafTree(context.contentResolver)
        val lister = ChildLister { dir ->
            if (dir.name == "B") {
                atB.countDown()
                release.await(20, TimeUnit.SECONDS)
            }
            saf.children(dir)
        }
        val scanner = scanner(lister)
        try {
            scanner.requestScan()
            assertTrue("scan never reached B", atB.await(20, TimeUnit.SECONDS))
            // A comes from the same top-level entry (Manga) as the blocked B; the timed flush writes it.
            val deadline = System.currentTimeMillis() + 5_000
            while ("A" !in summaries().map { it.title } && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(50)
            }
            assertTrue("A" in summaries().map { it.title })
            assertFalse("B" in summaries().map { it.title })
            assertTrue(scanner.scanning.value)
        } finally {
            release.countDown()
        }
        withTimeout(30_000) { scanner.awaitIdle() }
        assertTrue("B" in summaries().map { it.title })
    }

    @Test
    fun request_on_cancelled_scope_does_not_hang_awaitIdle() = runBlocking {
        scope.cancel()
        val scanner = scanner()
        scanner.requestScan()
        withTimeout(5_000) { scanner.awaitIdle() }
        assertFalse(scanner.scanning.value)
    }

    @Test
    fun slow_lister_loses_no_series_around_the_flush_timeout() = runBlocking {
        val names = (1..8).map { "S$it" }
        TestTree.mutate { names.forEach { add("Big/G/$it/1.cbz", "two-page.cbz") } }
        val saf = SafTree(context.contentResolver)
        // ~220 ms per listing: series keep arriving right around the 200 ms flush timeout.
        val slow = ChildLister { dir ->
            Thread.sleep(220)
            saf.children(dir)
        }
        val dao = app.libraryDb.libraryDao()
        val scanner = scanner(slow)
        scanner.scanAndWait()
        val titles = summaries().map { it.title }.toSet()
        assertTrue("missing: ${names - titles}", titles.containsAll(names))
        val s1 = dao.seriesOfRoot(fixtureUri).first { it.title == "S1" }
        val ch = dao.chaptersOfRoot(fixtureUri).first { it.seriesUri == s1.uri }
        app.libraryDb.progressDao().upsert(ProgressEntity(ch.uri, "1", 1, null, false, 3L))

        // A rescan must not treat any series as gone (that would delete its progress).
        scanner.scanAndWait()
        assertEquals(12, summaries().size)
        assertEquals(1, app.libraryDb.progressDao().get(ch.uri)!!.page)
    }
}
