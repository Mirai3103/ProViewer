package com.proviewer.app

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.bench.CorpusGenerator
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.library.db.LibraryDb
import com.proviewer.app.library.db.ProgressDao
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.open.OpenResult
import com.proviewer.app.reader.Layout
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.LocalReaderProbe
import com.proviewer.app.reader.ProgressRecorder
import com.proviewer.app.reader.ReaderAutomation
import com.proviewer.app.reader.ReaderProbe
import com.proviewer.app.reader.ReaderScreen
import com.proviewer.app.reader.ReaderViewModel
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.StartPosition
import com.proviewer.app.reader.startPositionFor
import com.proviewer.app.reader.webtoon.WebtoonTopPageKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/**
 * Saving and restoring the reading position (spec 5.4) end to end: the reader reports to a real
 * [ProgressRecorder] writing an in-memory [LibraryDb]; a second attach starts from what was
 * saved. Paged restore must open straight at the saved page (no frame of page 0), Webtoon restore
 * must land on the saved page and offset — also while that page's height is still an estimate.
 */
@RunWith(AndroidJUnit4::class)
class ProgressRestoreTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val key = "content://test/tree/series/chapter-1"

    private lateinit var db: LibraryDb
    private lateinit var dao: ProgressDao
    private lateinit var recorder: ProgressRecorder

    private val scopeErrors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
    private val mainScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> scopeErrors += e },
    )
    private val recorderScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val latestAutomation = AtomicReference<ReaderAutomation?>(null)
    private val probe = RecordingProbe()
    private val readerVm = ReaderViewModel()

    /** Records the book pages drawn as the current unit, in order. */
    private class RecordingProbe : ReaderProbe {
        private val lock = Any()
        private val sharpPages = mutableListOf<Int>()

        override fun onSharpPageDrawn(page: Int, drawNanos: Long) = synchronized(lock) {
            sharpPages += page
        }

        fun sharpPages(): List<Int> = synchronized(lock) { sharpPages.toList() }

        fun clear() = synchronized(lock) { sharpPages.clear() }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, LibraryDb::class.java).build()
        dao = db.progressDao()
        recorder = ProgressRecorder(recorderScope, dao, Dispatchers.IO, System::currentTimeMillis)
        composeRule.setContent {
            CompositionLocalProvider(LocalReaderProbe provides probe) {
                ReaderScreen(vm = readerVm, onBack = {}, onAutomation = { latestAutomation.set(it) })
            }
        }
    }

    @After
    fun tearDown() {
        composeRule.runOnIdle { readerVm.release() }
        mainScope.cancel()
        recorderScope.cancel()
        db.close()
    }

    // --- helpers ---------------------------------------------------------------

    private fun corpusFile(name: String): File {
        val dir = File(context.cacheDir, "progress-corpus").apply { mkdirs() }
        return runBlocking { CorpusGenerator.ensure(dir, 0.25f, listOf(name)) }.single()
    }

    private fun opened(file: File): OpenResult.Opened {
        val app = context.applicationContext as ProViewerApp
        return OpenResult.Opened(NativeBook(app.engine.openPath(file.absolutePath), copiedFile = null), file.name)
    }

    private fun savedRow(): ProgressEntity? = runBlocking { dao.get(key) }

    /**
     * Flushes the recorder and waits until the row satisfies [predicate]. Waits through the compose
     * rule (not a plain sleep): the viewport's settle debounce runs on the composition's virtual
     * clock, which only advances while the test is inside a rule wait.
     */
    private fun awaitRow(timeoutMs: Long = 15_000, predicate: (ProgressEntity) -> Boolean): ProgressEntity {
        var found: ProgressEntity? = null
        try {
            composeRule.waitUntil(timeoutMs) {
                runBlocking { recorder.flush() }
                found = savedRow()?.takeIf(predicate)
                found != null
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("row never matched; last=${savedRow()}", e)
        }
        return checkNotNull(found)
    }

    /** Lets [ms] of the composition's (virtual) time pass, then flushes whatever was reported. */
    private fun letTimePass(ms: Long) {
        composeRule.mainClock.advanceTimeBy(ms)
        composeRule.waitForIdle()
        runBlocking { recorder.flush() }
    }

    /** Attaches [file] in a paged layout pinned to Single without split (units == pages). */
    private fun attachPaged(
        file: File,
        start: StartPosition = StartPosition.Start,
        withSink: Boolean = true,
        withKey: Boolean = true,
    ) {
        composeRule.runOnIdle {
            readerVm.attach(
                opened(file),
                start = start,
                progressKey = key.takeIf { withKey },
                sink = recorder.takeIf { withSink },
            )
            readerVm.setLayoutChoice(LayoutChoice.Single)
            readerVm.setSplit(SplitChoice.Off)
        }
    }

    private fun awaitPagedReady() {
        composeRule.waitUntil(60_000) {
            readerVm.state?.detecting == false && readerVm.viewport != null && latestAutomation.get() != null
        }
        composeRule.waitForIdle()
    }

    private fun turnTo(page: Int) {
        val auto = checkNotNull(latestAutomation.get())
        mainScope.launch { auto.turnTo(page, animate = false) }
        composeRule.waitUntil(15_000) { readerVm.state?.page == page }
        composeRule.waitForIdle()
    }

    private fun assertNoScopeErrors() {
        val errors = synchronized(scopeErrors) { scopeErrors.toList() }
        if (errors.isNotEmpty()) throw AssertionError("automation scope failed", errors.first())
    }

    private fun semanticsTopPage(): Int =
        composeRule.onNodeWithTag("webtoon-viewport").fetchSemanticsNode()
            .config.getOrNull(WebtoonTopPageKey) ?: -1

    private fun awaitWebtoon() {
        composeRule.waitUntil(60_000) {
            readerVm.state?.layout == Layout.Webtoon && readerVm.webtoon != null && readerVm.viewport != null
        }
        composeRule.waitUntil(30_000) {
            composeRule.onAllNodesWithTag("webtoon-viewport").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    // --- paged -----------------------------------------------------------------

    @Test
    fun paged_position_is_restored_without_drawing_page_zero() {
        val file = corpusFile("mixed-small.cbz")
        attachPaged(file)
        awaitPagedReady()
        turnTo(4)
        val saved = awaitRow { it.page == 4 }
        assertFalse(saved.read)
        val count = checkNotNull(readerVm.state).count
        assertTrue("fixture needs more than 5 pages", count > 5)

        composeRule.runOnIdle { readerVm.release() }
        composeRule.waitForIdle()
        probe.clear()
        latestAutomation.set(null)

        val start = startPositionFor(savedRow(), count)
        assertEquals(4, start.page)
        attachPaged(file, start = start)
        // The state starts at the saved page at once, not after a frame of page 0.
        composeRule.runOnIdle { assertEquals(4, readerVm.state?.page) }
        composeRule.waitUntil(60_000) { probe.sharpPages().isNotEmpty() }
        assertEquals("the first page drawn is the saved one", 4, probe.sharpPages().first())
        awaitPagedReady()
        assertFalse("page 0 must never have been drawn", 0 in probe.sharpPages())
        assertNoScopeErrors()
    }

    @Test
    fun opening_without_turning_records_nothing() {
        val file = corpusFile("mixed-small.cbz")
        attachPaged(file)
        awaitPagedReady()
        letTimePass(500)
        assertNull("opening a chapter is not reading it", savedRow())
    }

    @Test
    fun nothing_is_recorded_without_key_or_sink() {
        val file = corpusFile("mixed-small.cbz")
        attachPaged(file, withSink = false)
        awaitPagedReady()
        turnTo(2)
        composeRule.runOnIdle { readerVm.release() }
        composeRule.waitForIdle()
        latestAutomation.set(null)
        attachPaged(file, withKey = false)
        awaitPagedReady()
        turnTo(3)
        letTimePass(500)
        assertNull(savedRow())
    }

    @Test
    fun reached_end_marks_read() {
        val file = corpusFile("mixed-small.cbz")
        attachPaged(file)
        awaitPagedReady()
        val last = checkNotNull(readerVm.state).count - 1
        turnTo(last)
        val row = awaitRow { it.page == last }
        assertTrue("the last unit shown marks the chapter read", row.read)

        // Going back keeps the flag, and a read chapter saved mid-way resumes there.
        turnTo(2)
        val back = awaitRow { it.page == 2 }
        assertTrue(back.read)
        assertEquals(2, startPositionFor(back, last + 1).page)
        assertEquals(0, startPositionFor(row, last + 1).page)
    }

    @Test
    fun two_page_last_spread_end_is_saved_at_the_last_page_and_restarts() {
        val file = stripCbz(List(5) { 400 }, name = "portrait-five")
        composeRule.runOnIdle {
            readerVm.attach(opened(file), progressKey = key, sink = recorder)
            readerVm.setLayoutChoice(LayoutChoice.TwoPage)
        }
        awaitPagedReady()
        composeRule.waitUntil(60_000) { (0 until 5).all { readerVm.sizes?.known(it) != null } }
        // Pick the pairing whose last unit is a spread of two pages (n-2, n-1).
        fun lastUnitPages() = composeRule.runOnIdle { readerVm.units.last().parts.map { it.page } }
        if (lastUnitPages().size != 2) composeRule.runOnIdle { readerVm.setShift(true) }
        composeRule.waitUntil(15_000) { lastUnitPages().size == 2 }
        assertEquals(listOf(3, 4), lastUnitPages())

        composeRule.runOnIdle { readerVm.goTo(3) }
        composeRule.waitUntil(15_000) { readerVm.state?.let { it.unit == readerVm.units.lastIndex } == true }
        val row = awaitRow { it.read }
        assertEquals("a finished chapter is saved at its last page", 4, row.page)
        assertNull(row.webtoonFraction)
        assertEquals(StartPosition.Start, startPositionFor(row, 5))
    }

    // --- webtoon ---------------------------------------------------------------

    @Test
    fun webtoon_position_is_restored_on_the_saved_page_and_offset() {
        val file = corpusFile("webtoon-long.cbz")
        composeRule.runOnIdle {
            readerVm.attach(opened(file), progressKey = key, sink = recorder)
        }
        awaitWebtoon()
        val session = checkNotNull(readerVm.webtoon)
        // Every page above the target is known, so no rebuild can shift the column under us.
        composeRule.waitUntil(60_000) { (0..1).all { !session.layout.isEstimated(it) } }
        composeRule.waitForIdle()
        val auto = checkNotNull(latestAutomation.get()?.webtoon)
        val target = session.layout.yOf(1, 0.4f)
        mainScope.launch { auto.scrollBy((target - session.scrollY).toFloat()) }
        composeRule.waitUntil(15_000) {
            val (page, fraction) = session.layout.fractionAt(session.scrollY)
            page == 1 && abs(fraction - 0.4f) <= 0.005f
        }
        composeRule.waitForIdle()

        val saved = awaitRow { it.page == 1 && it.webtoonFraction != null }
        assertEquals(0.4f, saved.webtoonFraction!!, 0.02f)
        val count = checkNotNull(readerVm.state).count

        composeRule.runOnIdle { readerVm.release() }
        composeRule.waitForIdle()
        latestAutomation.set(null)
        val start = startPositionFor(saved, count)
        assertEquals(1, start.page)
        composeRule.runOnIdle {
            readerVm.attach(opened(file), start = start, progressKey = key, sink = recorder)
        }
        awaitWebtoon()
        val restored = checkNotNull(readerVm.webtoon)
        composeRule.waitUntil(60_000) {
            !restored.layout.isEstimated(1) && composeRule.runOnIdle { restored.pendingRestore } == null
        }
        composeRule.waitUntil(15_000) { semanticsTopPage() == 1 }
        val layout = restored.layout
        val expected = layout.yOf(1, saved.webtoonFraction)
        assertTrue(
            "scrollY ${restored.scrollY} must be within 2% of page 1's height of $expected",
            abs(restored.scrollY - expected) <= 0.02 * layout.height(1),
        )

        // Restoring is not reading: once settled nothing is rewritten.
        letTimePass(600)
        assertEquals(saved, savedRow())
        assertNoScopeErrors()
    }

    @Test
    fun webtoon_restore_follows_the_page_while_its_height_is_an_estimate() {
        // Six 600 px pages and a 2400 px page 3: until page 3's size lands it is estimated at the
        // median (600), so the saved half-way point of page 3 sits at 300 px, not at 1200 px.
        val file = stripCbz(listOf(600, 600, 600, 2400, 600, 600))
        val release = CompletableDeferred<Unit>()
        readerVm.sizesProbeHook = { page -> if (page == 3) release.await() }
        runBlocking {
            dao.upsert(ProgressEntity(key, "strip", page = 3, webtoonFraction = 0.5f, read = false, updatedAt = 5L))
        }
        val start = startPositionFor(savedRow(), 6)
        assertEquals(3 to 0.5f, start.page to start.webtoonFraction)
        composeRule.runOnIdle {
            readerVm.attach(opened(file), start = start, progressKey = key, sink = recorder)
            readerVm.setLayoutChoice(LayoutChoice.Webtoon)
        }
        awaitWebtoon()
        val session = checkNotNull(readerVm.webtoon)
        composeRule.waitUntil(30_000) {
            (0..5).filter { it != 3 }.all { !session.layout.isEstimated(it) } && session.layout.isEstimated(3)
        }
        composeRule.waitForIdle()
        assertNotNull(
            "the restore is pending while the height is an estimate",
            composeRule.runOnIdle { session.pendingRestore },
        )
        val estimated = session.layout
        assertEquals(estimated.yOf(3, 0.5f), session.scrollY, 1.0)

        composeRule.runOnIdle { release.complete(Unit) }
        composeRule.waitUntil(30_000) { !session.layout.isEstimated(3) }
        composeRule.waitUntil(30_000) { composeRule.runOnIdle { session.pendingRestore } == null }
        val layout = session.layout
        assertTrue("page 3 is now taller than its estimate", layout.height(3) > estimated.height(3))
        assertTrue(
            "scrollY ${session.scrollY} must follow to the half of the real page ${layout.yOf(3, 0.5f)}",
            abs(session.scrollY - layout.yOf(3, 0.5f)) <= 0.02 * layout.height(3),
        )
        composeRule.waitUntil(15_000) { semanticsTopPage() == 3 }
        assertNoScopeErrors()
    }

    @Test
    fun webtoon_end_with_short_last_pages_is_saved_at_the_last_page_and_restarts() {
        // The last two pages are far shorter than the viewport, so at the bottom of the column
        // the page at the viewport's top is not the last one.
        val file = stripCbz(listOf(3000, 3000, 100, 100), name = "short-tail")
        composeRule.runOnIdle {
            readerVm.attach(opened(file), progressKey = key, sink = recorder)
            readerVm.setLayoutChoice(LayoutChoice.Webtoon)
        }
        awaitWebtoon()
        val session = checkNotNull(readerVm.webtoon)
        composeRule.waitUntil(60_000) { (0..3).all { !session.layout.isEstimated(it) } }
        composeRule.waitForIdle()
        val auto = checkNotNull(latestAutomation.get()?.webtoon)
        mainScope.launch { auto.scrollBy(auto.maxScroll.toFloat() - session.scrollY.toFloat()) }
        composeRule.waitUntil(15_000) { session.scrollY >= auto.maxScroll - 1.0 }
        val topPage = session.layout.pageAt(session.scrollY)
        assertTrue("precondition: the top page at the bottom is not the last ($topPage)", topPage < 3)

        val row = awaitRow { it.read }
        assertEquals("a finished chapter is saved at its last page", 3, row.page)
        assertNull(row.webtoonFraction)
        assertEquals(StartPosition.Start, startPositionFor(row, 4))
        assertNoScopeErrors()
    }

    /** A CBZ of 200 px wide solid JPEG pages with the given [heights]. */
    private fun stripCbz(heights: List<Int>, name: String = "uneven-strip"): File {
        val dir = File(context.cacheDir, "progress-corpus").apply { mkdirs() }
        val file = File(dir, "$name-${heights.joinToString("-")}.cbz")
        ZipOutputStream(file.outputStream()).use { zip ->
            heights.forEachIndexed { i, h ->
                val bitmap = Bitmap.createBitmap(200, h, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(AndroidColor.rgb(40 * (i + 1), 90, 200 - 30 * i))
                val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                bitmap.recycle()
                zip.putNextEntry(ZipEntry("%03d.jpg".format(i + 1)))
                zip.write(jpeg.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }
}
