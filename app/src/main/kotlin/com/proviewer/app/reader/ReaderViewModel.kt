package com.proviewer.app.reader

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.engine.PageRenderer
import com.proviewer.app.engine.TileSource
import com.proviewer.app.engine.UploadStrategy
import com.proviewer.app.open.BookOpener
import com.proviewer.app.open.OpenResult
import com.proviewer.app.reader.webtoon.WebtoonCommand
import com.proviewer.app.reader.webtoon.WebtoonLayout
import com.proviewer.app.reader.webtoon.WebtoonRestore
import com.proviewer.app.reader.webtoon.WebtoonSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The reader's UI state. [page], [direction] and [fitMode] live here so they survive rotation.
 * [page] stays the book page; [unit] is the pager unit currently shown ([ReaderUnit], one pager
 * page) and [layout] the resolved reading layout behind it.
 */
data class ReaderState(
    val title: String,
    val page: Int,
    val count: Int,
    val direction: Direction,
    val fitMode: FitMode,
    val overlayVisible: Boolean,
    val layoutChoice: LayoutChoice = LayoutChoice.Auto,
    val split: SplitChoice = SplitChoice.Auto,
    val shift: Boolean = false,
    val layout: Layout = Layout.Single,
    val unit: Int = 0,
    /** True while the strip detection is still running (no window update happens before it). */
    val detecting: Boolean = false,
    /** The chapter edge panel shown over the pages, or null. */
    val edgePanel: EdgePanel? = null,
)

/**
 * Owns the opened [NativeBook], its [PageRenderer], its [PageWindow] and the book's
 * [ReaderUnit]s, and survives rotation. It also runs the open itself ([open]) on
 * [viewModelScope], so a copy or open in flight survives rotation instead of being cancelled with
 * the Activity.
 *
 * Every public method must be called on the main thread.
 *
 * The window's render coroutines run on [viewModelScope] (the main dispatcher) so slot
 * publications are serialized on main, and `window.update` runs on the same dispatcher so image
 * releases (on eviction/re-size) are serialized with Compose's draw phase. The heavy
 * decode/resize stays on `PageRenderer`'s own `Dispatchers.Default` dispatcher.
 */
class ReaderViewModel : ViewModel() {

    /** The reader state, null before [attach] and after [release]. */
    var state: ReaderState? by mutableStateOf(null)
        private set

    internal var book: NativeBook? = null
        private set
    internal var renderer: PageRenderer? = null
        private set
    internal var window: PageWindow? = null
        private set
    internal var budget: ImageBudget? = null
        private set
    internal var sizes: PageSizes? = null
        private set

    /**
     * The Webtoon session while the layout is [Layout.Webtoon], else null. Snapshot state: the
     * reader swaps between the pager and the Webtoon viewport on it. Created when the layout
     * becomes Webtoon with its initial `scrollY` at the current book page's top (so switching
     * layouts keeps the book page) and closed — releasing all tiles — when the layout leaves
     * Webtoon; the pager's [PageWindow] is closed while the session owns the budget, and vice
     * versa. Null while the viewport is not known yet.
     */
    var webtoon: WebtoonSession? by mutableStateOf(null)
        private set

    /**
     * The page turns of the Webtoon viewport ([next]/[previous]/[goTo] emit these instead of
     * moving pager units while the layout is Webtoon); the viewport's collector scrolls.
     */
    private val webtoonCommandsInternal = MutableSharedFlow<WebtoonCommand>(extraBufferCapacity = 16)
    val webtoonCommands: SharedFlow<WebtoonCommand> = webtoonCommandsInternal

    /**
     * Test/benchmark seam: the [TileSource] the Webtoon session renders tiles through (defaults
     * to the renderer). Read once at session creation; set it before the session exists.
     */
    internal var webtoonTileSource: TileSource? = null

    /**
     * Test seam: a hook run (it may suspend) right before each page-size probe starts, so a test
     * can hold a chosen page's probe. Read once at [attach]; set it before the book is attached.
     */
    internal var sizesProbeHook: (suspend (Int) -> Unit)? = null

    /**
     * The reader's units (one pager page each), rebuilt from the current sizes, layout, split,
     * shift and direction. Snapshot state: the pager's page count is read from it. Rebuilt only
     * when those inputs change (never on page turns), keeping [ReaderState.page] fixed.
     */
    var units: List<ReaderUnit> by mutableStateOf(emptyList())
        private set

    /**
     * Whether the book detected as a vertical strip (webtoon), or null while the strip detection
     * is still running. Snapshot state: the overlay's resolved layout depends on it.
     */
    var isStrip: Boolean? by mutableStateOf(null)
        private set

    /** Re-runs [recomputeUnits] whenever [PageSizes.version] changes. */
    private var sizesJob: Job? = null

    /** The strip detection of the current [attach]; cancelled by [releaseResources]. */
    private var detectJob: Job? = null

    /** The paged-layout position recorder of the current [attach]; cancelled by [releaseResources]. */
    private var recordJob: Job? = null

    /** The chapter key and sink positions are reported to; both null when nothing is recorded. */
    private var progressKey: String? = null
    private var progressSink: ProgressSink? = null

    /** Where setting changes are stored (and what a reset restores); null stores nothing. */
    private var binding: SettingsBinding? = null

    /**
     * The chapters around the open book, or null for a standalone book or a loose file (then no
     * edge panel ever shows). Snapshot state: the panel reads it.
     */
    var neighbors: ChapterNeighbors? by mutableStateOf(null)
        private set

    /**
     * The chapter the reader asked to move to (a second step at an edge, or the panel button).
     * Snapshot state, like [openedPending]: the host consumes it ([consumeChapterRequest]) and
     * replaces the reader route, so a request that arrives during a rotation is still served.
     */
    var chapterRequest: ChapterRef? by mutableStateOf(null)
        private set

    /** The Webtoon column's live edge flags (from [onWebtoonEdges]): the top / the bottom is shown. */
    private var webtoonAtStart = false
    private var webtoonAtEnd = false

    /**
     * The saved Webtoon offset (fraction of [startPage]'s height) still to be applied when the
     * Webtoon session is created, or null. Dropped once applied and when the reader moves to
     * another page first.
     */
    private var restoreFraction: Float? = null

    /** The (clamped) page the current [attach] opened at. */
    private var startPage = 0

    /** The last Webtoon position reported (or the start position), to skip unchanged settles. */
    private var lastWebtoon: WebtoonReport? = null

    private var viewW = 0
    private var viewH = 0

    /** True while a [PageWindow.update] is queued but not yet run; coalesces rapid state changes. */
    private var updatePending = false

    /** The last non-positive-guarded viewport, or null before the first [onViewport]. */
    internal val viewport: IntSize? get() = if (viewW > 0 && viewH > 0) IntSize(viewW, viewH) else null

    /** Why the last [open] failed, or null. Cleared when a new open starts. */
    var openError: String? by mutableStateOf(null)
        private set

    /** Copy progress (0..1) of the open in flight, or null when idle or the size is unknown. */
    var copyProgress: Float? by mutableStateOf(null)
        private set

    /**
     * True once an [open] has attached a book that the host has not yet shown; the host switches
     * to the reader and calls [consumeOpened]. State (not a callback) so a book that finishes
     * opening during a rotation is still picked up by the recreated Activity.
     */
    var openedPending: Boolean by mutableStateOf(false)
        private set

    /** The URI of the latest [open] call (the book behind [openedPending]); the host's route key. */
    var openUri: String? = null
        private set

    private var openJob: Job? = null

    /**
     * Opens [uri] through [opener] (which must hold the application context, never an Activity),
     * starts reading with the [OpenPlan] [prepare] resolves for the book's page count (position,
     * effective settings and their binding; it may suspend, e.g. database reads) and attaches it
     * on success; positions are then reported to [sink] under [progressKey]. A newer [open] or
     * [cancelOpen] cancels the one in flight; a book whose open completed just as it was cancelled
     * is closed.
     */
    fun open(
        opener: BookOpener,
        uri: Uri,
        progressKey: String,
        persistGrant: Boolean,
        prepare: suspend (pageCount: Int) -> OpenPlan,
        sink: ProgressSink,
    ) {
        openJob?.cancel()
        openUri = uri.toString()
        openError = null
        copyProgress = null
        openJob = viewModelScope.launch {
            val result = try {
                opener.open(uri, persistGrant) { copied, total ->
                    copyProgress = if (total != null && total > 0) copied.toFloat() / total else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                OpenResult.Failed(e::class.simpleName ?: "open failed")
            } finally {
                copyProgress = null
            }
            when (result) {
                is OpenResult.Opened -> {
                    val plan = try {
                        prepare(result.book.pageCount)
                    } catch (e: CancellationException) {
                        CoroutineScope(Dispatchers.IO).launch { result.book.closeAsync() }
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "open plan lookup failed", e)
                        OpenPlan(StartPosition.Start)
                    }
                    // No suspension between the plan and attach: the book cannot be dropped.
                    attach(
                        result,
                        start = plan.start,
                        progressKey = progressKey,
                        sink = sink,
                        settings = plan.settings,
                        binding = plan.binding,
                        neighbors = plan.neighbors,
                    )
                    openedPending = true
                }
                is OpenResult.Failed -> openError = result.reason
            }
        }
    }

    /**
     * Whether a host showing [uri] must start its open: nothing is attached, and no open of
     * [uri] is running or has failed (a failure stays shown until [dismiss]).
     */
    fun needsOpen(uri: String): Boolean =
        state == null && !(openUri == uri && (openJob?.isActive == true || openError != null))

    /** Forgets the last open failure (the user started something else). */
    fun clearOpenError() {
        openError = null
    }

    /** Cancels the open in flight, if any (a partial copy is deleted by the opener). */
    fun cancelOpen() {
        openJob?.cancel()
        openJob = null
    }

    /** Leaves the reader screen for good: cancels an open, releases the book, forgets any failure. */
    fun dismiss() {
        cancelOpen()
        release()
        openedPending = false
        openError = null
        copyProgress = null
    }

    /** Acknowledges [openedPending]; returns whether there was an unshown opened book. */
    fun consumeOpened(): Boolean {
        val pending = openedPending
        openedPending = false
        return pending
    }

    /**
     * Attaches [opened] and starts reading at [start] (the saved position; its page is clamped into
     * the book). While [progressKey] and [sink] are both set, the reading position is reported to
     * [sink] under that key: on every page change in the paged layouts and when a Webtoon scroll
     * settles ([onWebtoonSettled]). With either null nothing is recorded.
     *
     * The reader starts with [settings] (layout choice, direction, fit, split and shift). While a
     * [binding] is set, every later change of one of them is stored through its sink under its key
     * (only that field), and [resetSettings] restores the binding's defaults. Without a binding
     * nothing is stored. [neighbors] are the chapters around the book, null without chapter navigation.
     */
    fun attach(
        opened: OpenResult.Opened,
        strategy: UploadStrategy = UploadStrategy.Hardware,
        start: StartPosition = StartPosition.Start,
        progressKey: String? = null,
        sink: ProgressSink? = null,
        settings: ReadingSettings = ReadingSettings.Default,
        binding: SettingsBinding? = null,
        neighbors: ChapterNeighbors? = null,
    ) {
        releaseResources()
        val book = opened.book
        val clampedStart = start.page.coerceIn(0, (book.pageCount - 1).coerceAtLeast(0))
        this.progressKey = progressKey
        this.progressSink = sink
        this.binding = binding
        this.neighbors = neighbors
        startPage = clampedStart
        restoreFraction = if (clampedStart == start.page) start.webtoonFraction else null
        lastWebtoon = WebtoonReport(clampedStart, restoreFraction ?: 0f, atEnd = false)
        val renderer = PageRenderer(book, strategy)
        // Bytes freed outside the window (detail images, tiles) must let budget-skipped window
        // targets and tile renders retry: every release pokes both update paths.
        val budget = ImageBudget(onReleased = { postWindowUpdate(); postWebtoonPoke() })
        val window = PageWindow(viewModelScope, renderer, budget)
        val sizes = PageSizes(viewModelScope, renderer, sizesProbeHook ?: {})
        this.book = book
        this.renderer = renderer
        this.budget = budget
        this.window = window
        this.sizes = sizes
        movingForward = true
        // Page sizes arrive in the background; every batch of them can change the units (split
        // decisions, pairing) and unlock more window targets.
        sizesJob = viewModelScope.launch {
            snapshotFlow { sizes.version }.collect { recomputeUnits() }
        }
        sizes.start()
        state = ReaderState(
            title = opened.title,
            page = clampedStart,
            count = book.pageCount,
            direction = settings.direction,
            fitMode = settings.fit,
            overlayVisible = false,
            layoutChoice = settings.layout,
            split = settings.split,
            shift = settings.shift,
            // While the detection is running the reader shows the Single layout's loading state;
            // Auto re-resolves (Webtoon for a strip, else by orientation) once it has finished.
            layout = resolvedLayout(settings.layout),
            detecting = true,
        )
        recomputeUnits()
        detectJob = viewModelScope.launch { detectStripMode() }
    }

    /**
     * The mode detection (spec 5.1): waits until the probes of the first `min(DETECT_SAMPLE_PAGES,
     * count)` pages have finished (success or failure; off-main header reads through [PageSizes],
     * already started by [attach]), decides whether the book is a vertical strip ([detectStrip]),
     * and re-resolves the layout for [LayoutChoice.Auto]. While it runs no window update happens
     * ([scheduleWindowUpdate] holds), so no page of a possibly wrong layout is rendered; the first
     * page of the settled layout is rendered right after.
     */
    private suspend fun detectStripMode() {
        val sizes = this.sizes ?: return
        val n = minOf(DETECT_SAMPLE_PAGES, state?.count ?: 0)
        val started = SystemClock.elapsedRealtime()
        sizes.awaitFirst(n)
        val strip = detectStrip(List(n) { sizes.known(it) })
        Log.i(
            TAG,
            "strip detection took ${SystemClock.elapsedRealtime() - started} ms ($n sampled): " +
                "strip=$strip",
        )
        isStrip = strip
        val s = state ?: return
        // A manual choice made during the detection wins; Auto re-resolves with the strip
        // decision (an orientation change re-resolves through [onViewport]).
        state = s.copy(layout = resolvedLayout(s.layoutChoice), detecting = false)
        recomputeUnits()
        scheduleWindowUpdate()
        startRecordingPagedPositions()
    }

    /**
     * Reports the position of the paged layouts to the sink: one report per settled change of the
     * book page (or of whether the last unit is shown), started once the detection has chosen the
     * layout. Webtoon positions are reported by [onWebtoonSettled] instead. The first value is
     * skipped when it is just the position the reader opened at (opening must not count as
     * reading), unless it already shows the last unit.
     */
    private fun startRecordingPagedPositions() {
        val key = progressKey ?: return
        val sink = progressSink ?: return
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            var first = true
            snapshotFlow {
                state?.takeIf { it.layout != Layout.Webtoon }
                    ?.let { it.page to (it.unit == units.lastIndex) }
            }.distinctUntilChanged().collect { position ->
                val isFirst = first
                first = false
                val (page, reachedEnd) = position ?: return@collect
                if (isFirst && page == startPage && !reachedEnd) return@collect
                val s = state ?: return@collect
                // A finished chapter is saved at its last page (so it reopens at page 1), even
                // when the last unit is a spread that starts earlier.
                val saved = if (reachedEnd) (s.count - 1).coerceAtLeast(0) else page
                sink.record(ProgressUpdate(key, s.title, saved, s.count, null, reachedEnd))
            }
        }
    }

    /**
     * Called by the Webtoon viewport once its scroll has been still for the settle delay: [page]
     * and [fraction] (of the page's laid-out height) are the position at the viewport's top and
     * [atEnd] says the bottom of the column is shown. Reports it to the sink unless it equals the
     * last reported one (or the opening position). A no-op without a progress key and sink.
     */
    fun onWebtoonSettled(page: Int, fraction: Float, atEnd: Boolean) {
        val key = progressKey ?: return
        val sink = progressSink ?: return
        val s = state ?: return
        val last = lastWebtoon
        if (last != null && last.page == page && last.atEnd == atEnd &&
            abs(last.fraction - fraction) < FRACTION_EPSILON
        ) {
            return
        }
        lastWebtoon = WebtoonReport(page, fraction, atEnd)
        // At the bottom of the column the chapter is finished: saved at its last page without an
        // offset (so it reopens at page 1), whichever page happens to be at the viewport's top.
        if (atEnd) {
            recordFinished()
        } else {
            sink.record(ProgressUpdate(key, s.title, page, s.count, fraction, false))
        }
    }

    /**
     * Reports the chapter as finished (saved at its last page, read) to the sink. Also called right
     * before moving on to the next chapter: that must not depend on the Webtoon settle delay or the
     * paged position recording, which the chapter change cuts short. A no-op without a progress key
     * and sink.
     */
    private fun recordFinished() {
        val key = progressKey ?: return
        val sink = progressSink ?: return
        val s = state ?: return
        sink.record(ProgressUpdate(key, s.title, (s.count - 1).coerceAtLeast(0), s.count, null, true))
    }

    /**
     * Jumps to book page [page], snapping to the first unit that contains it (the slider snaps to
     * the first half of a split page). While the layout is Webtoon the jump is delivered to the
     * viewport as a [WebtoonCommand.ToPage] instead (the page updates when the scroll lands,
     * through [onWebtoonTopPage]). A no-op when the state already matches.
     */
    fun goTo(page: Int) {
        val s = state ?: return
        val clamped = page.coerceIn(0, (s.count - 1).coerceAtLeast(0))
        if (emitWebtoonCommand(WebtoonCommand.ToPage(clamped))) return
        val unit = unitIndexOf(units, clamped).coerceAtLeast(0)
        if (clamped == s.page && unit == s.unit) return
        if (unit != s.unit) movingForward = unit > s.unit
        dropRestore()
        state = s.copy(page = clamped, unit = unit, edgePanel = if (unit != s.unit) null else s.edgePanel)
        scheduleWindowUpdate()
    }

    /**
     * Called when the pager settles on [unit]. Only a settle after a user swipe ([fromUser])
     * moves the reader (to [unit]'s first book page); a programmatic animation's settle only
     * updates [settledUnit], so an interrupted animation can never pull the reader back to the
     * unit it was interrupted at.
     */
    fun onUnitSettled(unit: Int, fromUser: Boolean) {
        settledUnit = unit
        settledPage = units.getOrNull(unit)?.parts?.firstOrNull()?.page
        if (!fromUser) return
        val s = state ?: return
        val target = units.getOrNull(unit) ?: return
        if (unit == s.unit) return
        movingForward = unit > s.unit
        dropRestore()
        state = s.copy(unit = unit, page = target.parts.first().page, edgePanel = null)
        scheduleWindowUpdate()
    }

    /** The reader moved on by itself: the saved Webtoon offset no longer belongs to the page. */
    private fun dropRestore() {
        restoreFraction = null
    }

    /**
     * Whether the reader last moved toward later units. Units are in reading order whatever the
     * direction (RTL only mirrors the pager), so this — not [ReaderState.direction] — says which
     * side of the window is ahead.
     */
    private var movingForward = true

    /** The unit the pager last settled on; a test seam to await an animation's end. */
    internal var settledUnit: Int? = null
        private set

    /** The first book page of the settled unit (equal to it in Single without split). */
    internal var settledPage: Int? = null
        private set

    /**
     * Turns to the next unit; in Webtoon, scrolls one tap page down instead. At the last unit (the
     * bottom of the column) it is an edge step first ([edgeStep]); [repeat] marks a held key's
     * repeat, which never leaves the chapter.
     */
    fun next(repeat: Boolean = false) {
        hideOverlay()
        if (applyEdgeStep(forward = true, repeat)) return
        if (emitWebtoonCommand(WebtoonCommand.Page(+1))) return
        moveUnit(+1)
    }

    /** Turns to the previous unit; in Webtoon, scrolls one tap page up instead; edge step at the first unit. */
    fun previous(repeat: Boolean = false) {
        hideOverlay()
        if (applyEdgeStep(forward = false, repeat)) return
        if (emitWebtoonCommand(WebtoonCommand.Page(-1))) return
        moveUnit(-1)
    }

    /**
     * A pull past a chapter edge (the pager overscroll or the Webtoon drag): the edge step only,
     * never a page turn. Returns whether the step was consumed (a panel shown or hidden, or a
     * chapter change requested); false while the reader does not count as at that edge yet (the
     * pager's unit only moves on settle), so the gesture offers the pull again. [atEdge] is the
     * Webtoon drag's hint that its clamp just stopped the scroll at the column's edge in the pull's
     * direction: the edge counts as shown for this step even when the viewport's asynchronous edge
     * flags ([onWebtoonEdges]) have not caught up.
     */
    fun onEdgePull(forward: Boolean, atEdge: Boolean = false): Boolean =
        applyEdgeStep(forward, repeat = false, atEdge = atEdge)

    /**
     * The Webtoon viewport live edge flags: the top / the bottom of the column is shown. Leaving
     * an edge hides that edge panel.
     */
    fun onWebtoonEdges(atStart: Boolean, atEnd: Boolean) {
        webtoonAtStart = atStart
        webtoonAtEnd = atEnd
        val s = state ?: return
        val stale = (!atStart && s.edgePanel == EdgePanel.Start) || (!atEnd && s.edgePanel == EdgePanel.End)
        if (stale) state = s.copy(edgePanel = null)
    }

    /**
     * The panel button: asks the host to open the [forward] (next) or previous chapter, when there
     * is one. Moving on to the next chapter first records this one as finished ([recordFinished]).
     */
    fun openNeighbor(forward: Boolean) {
        val n = neighbors ?: return
        val target = (if (forward) n.next else n.previous) ?: return
        if (forward) recordFinished()
        chapterRequest = target
    }

    /** Takes the pending [chapterRequest] (null when there is none). */
    fun consumeChapterRequest(): ChapterRef? {
        val request = chapterRequest
        chapterRequest = null
        return request
    }

    /**
     * Runs the edge step of one page turn; true when it consumed the turn. The first / last unit
     * (or the Webtoon column top / bottom) is the edge; while the layout is not settled there is none.
     * [atEdge] (Webtoon only, see [onEdgePull]) counts the edge in the [forward] direction as shown.
     */
    private fun applyEdgeStep(forward: Boolean, repeat: Boolean, atEdge: Boolean = false): Boolean {
        val s = state ?: return false
        if (neighbors == null || s.detecting) return false
        val atFirst: Boolean
        val atLast: Boolean
        if (s.layout == Layout.Webtoon) {
            if (webtoon == null) return false
            atFirst = webtoonAtStart || (atEdge && !forward)
            atLast = webtoonAtEnd || (atEdge && forward)
        } else {
            if (units.isEmpty()) return false
            atFirst = s.unit == 0
            atLast = s.unit == units.lastIndex
        }
        return when (val outcome = edgeStep(s.edgePanel, forward, atFirst, atLast, neighbors, repeat)) {
            EdgeOutcome.None -> false
            is EdgeOutcome.Show -> {
                state = s.copy(edgePanel = outcome.panel)
                true
            }
            is EdgeOutcome.Open -> {
                if (forward) recordFinished()
                chapterRequest = outcome.target
                true
            }
        }
    }

    private fun moveUnit(delta: Int) {
        val s = state ?: return
        val target = s.unit + delta
        val targetUnit = units.getOrNull(target) ?: return
        movingForward = delta > 0
        dropRestore()
        state = s.copy(unit = target, page = targetUnit.parts.first().page, edgePanel = null)
        scheduleWindowUpdate()
    }

    /**
     * Delivers [command] to the Webtoon viewport; returns false when the layout is not Webtoon
     * (the pager's page turns apply). Never blocks: the buffer absorbs bursts of volume presses.
     */
    private fun emitWebtoonCommand(command: WebtoonCommand): Boolean {
        val s = state ?: return false
        if (s.layout != Layout.Webtoon || webtoon == null) return false
        webtoonCommandsInternal.tryEmit(command)
        return true
    }

    /**
     * Called by the Webtoon viewport whenever the page at the viewport's top edge changed: the
     * current page for the overlay and mode switches ([spec 5.2]), the size prober's priority
     * (so estimated heights near the reading position land first) and the engine's prefetch hint
     * (a fit-width hint — Webtoon tiles render at fit width). Must be called on the main thread.
     */
    fun onWebtoonTopPage(page: Int, forward: Boolean) {
        val s = state ?: return
        val clamped = page.coerceIn(0, (s.count - 1).coerceAtLeast(0))
        if (clamped != s.page) state = s.copy(page = clamped)
        sizes?.prioritize(
            windowPages(clamped, s.count, WEBTOON_PRIORITIZE_AHEAD, WEBTOON_PRIORITIZE_BEHIND, forward),
        )
        renderer?.prefetchHint(clamped, forward, viewW, viewH, FitMode.Width)
    }

    /** Sets the layout choice and rebuilds the units, keeping the book page. */
    fun setLayoutChoice(c: LayoutChoice) {
        val s = state ?: return
        if (s.layoutChoice == c) return
        state = s.copy(layoutChoice = c, layout = resolvedLayout(c), edgePanel = null)
        recomputeUnits()
        store(SettingChange.Layout(c))
    }

    /** Sets the split choice (Single only) and rebuilds the units, keeping the book page. */
    fun setSplit(c: SplitChoice) {
        val s = state ?: return
        if (s.split == c) return
        state = s.copy(split = c)
        recomputeUnits()
        store(SettingChange.Split(c))
    }

    /** Sets the two-page shift (the opening pair only) and rebuilds the units, keeping the book page. */
    fun setShift(on: Boolean) {
        val s = state ?: return
        if (s.shift == on) return
        state = s.copy(shift = on)
        recomputeUnits()
        store(SettingChange.Shift(on))
    }

    fun setDirection(d: Direction) {
        val s = state ?: return
        if (s.direction == d) return
        state = s.copy(direction = d)
        recomputeUnits()
        store(SettingChange.Dir(d))
    }

    fun setFitMode(m: FitMode) {
        val s = state ?: return
        if (s.fitMode == m) return
        state = s.copy(fitMode = m)
        scheduleWindowUpdate()
        store(SettingChange.Fit(m))
    }

    /** True while the open book's settings are stored under a key, so [resetSettings] has something to restore. */
    val canResetSettings: Boolean get() = binding != null

    /**
     * Applies the binding's defaults to the reader (units rebuilt, the book page kept) and clears
     * the stored overrides of the binding's key. A no-op without a binding.
     */
    fun resetSettings() {
        val b = binding ?: return
        val s = state ?: return
        val d = b.defaults
        state = s.copy(
            layoutChoice = d.layout,
            layout = resolvedLayout(d.layout),
            direction = d.direction,
            fitMode = d.fit,
            split = d.split,
            shift = d.shift,
        )
        recomputeUnits()
        b.sink.reset(b.key)
    }

    /** Stores [change] as an override of the bound key (a no-op without a binding). */
    private fun store(change: SettingChange) {
        val b = binding ?: return
        b.sink.override(b.key, change)
    }

    fun toggleOverlay() {
        val s = state ?: return
        state = s.copy(overlayVisible = !s.overlayVisible)
    }

    /** Hides the overlay; a no-op when it is already hidden or there is no state. */
    fun hideOverlay() {
        val s = state ?: return
        if (s.overlayVisible) state = s.copy(overlayVisible = false)
    }

    /**
     * Records the viewport and re-renders when it changes; non-positive sizes are ignored. While
     * the layout choice is Auto, a viewport change (a rotation) re-runs the orientation rule: the
     * strip decision is kept (it does not depend on the orientation), landscape resolves TwoPage
     * and portrait Single, keeping the book page (through [recomputeUnits]).
     */
    fun onViewport(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w == viewW && h == viewH) return
        viewW = w
        viewH = h
        val s = state
        if (s != null && s.layoutChoice == LayoutChoice.Auto) {
            val newLayout = resolvedLayout(s.layoutChoice)
            if (newLayout != s.layout) {
                state = s.copy(layout = newLayout)
                recomputeUnits()
            }
        }
        syncWebtoon()
        scheduleWindowUpdate()
    }

    /** Releases the window and the book (used by back/exit and by [onCleared]). */
    fun release() {
        releaseResources()
        state = null
    }

    override fun onCleared() {
        release()
    }

    /**
     * The layout for a layout choice: a manual choice always wins; [LayoutChoice.Auto] applies
     * the detection rules ([resolveLayout]) with the current strip decision and viewport. While
     * the detection is still running (`isStrip == null`) it resolves as if not a strip, i.e. by
     * orientation — and [detectStripMode] re-resolves once the decision is in.
     */
    private fun resolvedLayout(choice: LayoutChoice): Layout =
        resolveLayout(choice, isStrip ?: false, viewW, viewH)

    /**
     * Rebuilds [units] from the current state, keeping the reader on the same book page (its
     * first unit). Called when the sizes version, layout choice, split, shift or direction
     * changes — never on page turns, so `buildUnits` (O(pages)) does not run per update.
     */
    private fun recomputeUnits() {
        val s = state ?: run {
            units = emptyList()
            return
        }
        val built = buildUnits(s.count, pageSizeLookup(), s.layout, s.split, s.direction, s.shift) { p ->
            sizes?.failed(p) == true
        }
        // Stay on the part being read (the second half of a split spread stays there when a size
        // batch lands), not just on the first unit of the book page.
        val unit = unitIndexKeeping(built, units.getOrNull(s.unit), s.page).coerceAtLeast(0)
        if (built != units) units = built
        // A rebuild that moves the unit, or leaves it off the panel's edge, hides the edge panel
        // (Webtoon's panel follows the column edges instead, see onWebtoonEdges).
        val panel = s.edgePanel?.takeIf { p ->
            unit == s.unit && (
                s.layout == Layout.Webtoon ||
                    (p == EdgePanel.End && unit == built.lastIndex) ||
                    (p == EdgePanel.Start && unit == 0)
                )
        }
        if (unit != s.unit || panel != s.edgePanel) state = s.copy(unit = unit, edgePanel = panel)
        syncWebtoon()
        scheduleWindowUpdate()
    }

    /** Combines the prober's landed sizes with the renderer's cached page info. */
    private fun pageSizeLookup(): (Int) -> IntSize? {
        val sizes = this.sizes
        val renderer = this.renderer
        return { page -> sizes?.known(page) ?: renderer?.knownPageSize(page) }
    }

    /** [scheduleWindowUpdate] from any thread: budget releases happen on render threads. */
    private fun postWindowUpdate() {
        viewModelScope.launch(Dispatchers.Main) { scheduleWindowUpdate() }
    }

    /**
     * Reconciles the window to the current state. At most one update is ever queued: rapid page
     * jumps (mashing volume keys, dragging the slider) coalesce into the latest state instead of
     * queueing a render per page passed. The coroutine runs on the main dispatcher (deferred, not
     * immediate) so image releases on eviction or re-size never happen mid-frame while Compose is
     * still drawing the old bitmap; the heavy decode/resize stays off-main inside [PageRenderer].
     */
    private fun scheduleWindowUpdate() {
        if (updatePending) return
        updatePending = true
        viewModelScope.launch(Dispatchers.Main) {
            updatePending = false
            val s = state ?: return@launch
            // The strip detection is still running: the layout may still change (a strip book
            // flips to Webtoon, a landscape viewport to TwoPage), so no window update happens
            // before it has finished — the reader shows the Single layout's loading state.
            if (s.detecting) return@launch
            // A closed book (release, or a close that raced a scheduled update) can serve neither
            // new targets nor a prefetch hint; its slots already carry the failure.
            if (book?.isClosed == true) return@launch
            val w = viewW
            val h = viewH
            if (w <= 0 || h <= 0) return@launch
            val window = window ?: return@launch
            val sizes = sizes ?: return@launch
            val currentUnits = units
            if (currentUnits.isEmpty()) return@launch
            val unit = s.unit.coerceIn(0, currentUnits.size - 1)
            val forward = movingForward
            val sizeOf = pageSizeLookup()
            // The window's pages (the parts of the current unit and its neighbours), prioritized
            // so the prober lands them before the rest of the book.
            sizes.prioritize(
                windowPages(unit, currentUnits.size, WINDOW_AHEAD, WINDOW_BEHIND, forward)
                    .flatMap { u -> currentUnits[u].parts.map { it.page } }
                    .distinct(),
            )
            val targets = windowTargets(currentUnits, unit, WINDOW_AHEAD, WINDOW_BEHIND, forward) { target ->
                unitGeometry(target, sizeOf, w, h, s.fitMode, s.direction)
            }
            // The engine prefetches whole pages fitted to the viewport it is given. A split half
            // shows half the page width in the whole viewport, i.e. the whole page fitted to a
            // viewport twice as wide: hint that while reading split halves, so the prefetched
            // decode is sharp enough for them (the cache serves a sharper decode to a blurrier
            // request, never the other way round).
            val onHalf = currentUnits[unit].parts.any { it.part != Part.Whole }
            window.update(targets, PrefetchRequest(s.page, forward, if (onHalf) w * 2 else w, h, s.fitMode))
        }
    }

    /**
     * Reconciles the Webtoon session with the current state: creates it (with the session's
     * initial `scrollY` at the current book page's top and the pager's window closed) when the
     * layout is Webtoon and the viewport is known, closes it — releasing every tile — when the
     * layout leaves Webtoon (recreating the pager's window), and does nothing otherwise. Called
     * from [recomputeUnits] and [onViewport]; idempotent and cheap to repeat.
     */
    private fun syncWebtoon() {
        val s = state
        if (s == null || renderer == null || budget == null) {
            closeWebtoon()
            return
        }
        val active = s.layout == Layout.Webtoon && viewport != null
        if (active) {
            if (webtoon == null) {
                val w = viewW
                val h = viewH
                val sizeOf = pageSizeLookup()
                val layout = WebtoonLayout.build(s.count, w, h, sizeOf) { p -> sizes?.failed(p) == true }
                val session = WebtoonSession(viewModelScope, layout, webtoonTileSource ?: renderer!!, budget!!)
                // Switching layouts keeps the book page: the column opens at that page's top, or
                // at the saved offset within it when this is the restore of a saved position. The
                // page's height may still be an estimate: the session re-applies the restore on
                // every layout rebuild until the real height is known or the reader moves.
                val fraction = restoreFraction?.takeIf { startPage == s.page }
                restoreFraction = null
                if (fraction != null) {
                    session.scrollY = layout.yOf(s.page, fraction).coerceIn(0.0, layout.maxScroll(1f))
                    if (layout.isEstimated(s.page)) session.pendingRestore = WebtoonRestore(s.page, fraction)
                } else {
                    session.scrollY = layout.top(s.page).coerceIn(0.0, layout.maxScroll(1f))
                }
                webtoon = session
                // The pager's window is closed while the session owns the tiles (its bytes return).
                val win = window
                window = null
                win?.close()
            }
        } else {
            if (webtoon != null) closeWebtoon()
            if (window == null && renderer != null && budget != null) {
                window = PageWindow(viewModelScope, renderer!!, budget!!)
                scheduleWindowUpdate()
            }
        }
    }

    /** Closes the Webtoon session, releasing all its tiles. */
    private fun closeWebtoon() {
        val session = webtoon
        webtoon = null
        webtoonAtStart = false
        webtoonAtEnd = false
        session?.close()
    }

    /** [postWebtoonPoke] from any thread: budget releases happen on render threads. */
    private fun postWebtoonPoke() {
        viewModelScope.launch(Dispatchers.Main) { webtoon?.poke() }
    }

    private fun releaseResources() {
        detectJob?.cancel()
        detectJob = null
        recordJob?.cancel()
        recordJob = null
        progressKey = null
        progressSink = null
        binding = null
        neighbors = null
        chapterRequest = null
        restoreFraction = null
        lastWebtoon = null
        isStrip = null
        sizesJob?.cancel()
        sizesJob = null
        sizes?.close()
        sizes = null
        closeWebtoon()
        val window = this.window
        this.window = null
        window?.close()
        budget = null
        val book = this.book
        this.book = null
        this.renderer = null
        if (book != null) {
            // Close off the main thread on a throwaway scope so it survives viewModelScope's cancel.
            CoroutineScope(Dispatchers.IO).launch { book.closeAsync() }
        }
    }
}

/** A reported Webtoon position, kept to skip a settle that changed nothing. */
private data class WebtoonReport(val page: Int, val fraction: Float, val atEnd: Boolean)

/** Fractions closer than this (a fraction of a pixel on any realistic page) are the same position. */
private const val FRACTION_EPSILON = 1e-4f

/** Units kept rendered ahead of / behind the current one. */
private const val WINDOW_AHEAD = 3
private const val WINDOW_BEHIND = 1

/** Pages around the Webtoon viewport's top page whose size probes are prioritized. */
private const val WEBTOON_PRIORITIZE_AHEAD = 8
private const val WEBTOON_PRIORITIZE_BEHIND = 4

/** Log tag for the reader's own reconciliation (strip detection timing, later additions). */
private const val TAG = "ReaderVM"
