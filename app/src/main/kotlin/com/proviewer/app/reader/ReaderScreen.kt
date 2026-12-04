package com.proviewer.app.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.proviewer.app.reader.display.LocalReaderDisplay
import com.proviewer.app.reader.display.brightnessPlan
import com.proviewer.app.reader.display.displayColorMatrix
import com.proviewer.app.reader.display.displayFilter
import com.proviewer.app.reader.webtoon.WebtoonViewport
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The paged reader over [ReaderUnit]s (spec 6.5): an LTR/RTL [HorizontalPager] whose pages are
 * the book's units (a whole page, a split half or a two-page spread), full-screen tap zones, an
 * overlay with the title, back button, page slider, the layout/split/shift controls (spec 5.1's
 * manual override) and the direction/fit toggles, and immersive system bars. Slider and label
 * keep working on book pages ("n / total", "n–m / total" for a Two-page pair).
 *
 * With [windowEffects] it applies [ReaderWindowEffects] itself (keep-screen-on, immersive bars,
 * window brightness); a host that applies them around it (the app's reader route, which keeps
 * them across a chapter change) passes false.
 */
@Composable
fun ReaderScreen(
    vm: ReaderViewModel,
    onBack: () -> Unit,
    onAutomation: (ReaderAutomation) -> Unit = {},
    windowEffects: Boolean = true,
) {
    val state = vm.state
    val probe = LocalReaderProbe.current

    if (state == null) {
        Box(Modifier.fillMaxSize().testTag("reader-root").background(Color.Black))
        return
    }

    // Immersive + keep-screen-on + window brightness while reading; system bars return while the
    // overlay is shown.
    if (windowEffects) ReaderWindowEffects(barsVisible = state.overlayVisible)

    // Display settings: the dimming scrim below the system minimum brightness (the window's own
    // brightness is set by ReaderWindowEffects), and the colour filter over the pages.
    val displaySettings = LocalReaderDisplay.current.settings
    val plan = remember(displaySettings) { brightnessPlan(displaySettings) }
    val matrix = remember(displaySettings) { displayColorMatrix(displaySettings) }

    val pagerState = rememberPagerState(initialPage = state.unit, pageCount = { vm.units.size })

    // A drag past the first or last unit is a pull past the chapter edge (the edge panel's input).
    val rtl = state.direction == Direction.Rtl
    val pullThresholdPx = with(LocalDensity.current) { EDGE_PULL_DP.dp.toPx() }
    val platformOverscroll = rememberOverscrollEffect() ?: NoOverscrollEffect
    val pagerOverscroll = remember(platformOverscroll, pullThresholdPx, rtl, vm) {
        EdgePullOverscroll(platformOverscroll, pullThresholdPx, rtl) { forward -> vm.onEdgePull(forward) }
    }

    // True from the start of a user drag on the pager until its scroll settles. Only such a
    // scroll may move the ViewModel: a programmatic animation that is interrupted by the next one
    // (two quick volume presses) briefly reports "not scrolling" at an intermediate unit, and
    // reporting that would snap the reader back to it.
    val userScroll = remember { AtomicBoolean(false) }
    LaunchedEffect(pagerState) {
        pagerState.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) userScroll.set(true)
        }
    }

    // ViewModel -> pager: animate to the current unit when it changes (tap zones, volume keys,
    // slider, automation). Skipped when the pager is already there (a settle from a user swipe).
    // When the units were rebuilt (a size batch adding splits or changing pairings before the
    // page, a layout/split/shift/direction change) the book page did not move — only its index —
    // so the pager snaps there instead of sliding through other units.
    val shownUnits = remember { arrayOfNulls<List<ReaderUnit>>(1) }
    val units = vm.units
    LaunchedEffect(state.unit, units) {
        val rebuilt = shownUnits[0] != null && shownUnits[0] !== units
        shownUnits[0] = units
        if (pagerState.currentPage != state.unit) {
            userScroll.set(false) // the VM now owns the target; a leftover fling must not report
            if (rebuilt) pagerState.scrollToPage(state.unit) else pagerState.animateScrollToPage(state.unit)
        }
    }

    // Pager -> ViewModel: report the settled unit after a user swipe, but not the intermediate
    // units a fling or a programmatic animation passes through.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage to pagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (unit, inProgress) ->
                if (!inProgress) vm.onUnitSettled(unit, fromUser = userScroll.getAndSet(false))
            }
    }

    // Each rendered unit publishes its ZoomableUnit automation; the current unit's is exposed.
    val unitZooms = remember { mutableStateMapOf<Int, ZoomAutomation>() }
    // The Webtoon viewport publishes its automation while it exists (null once it is disposed).
    val webtoonAutomation = remember { mutableStateOf<WebtoonAutomation?>(null) }
    val automation = remember(vm, pagerState) {
        object : ReaderAutomation {
            override suspend fun turnTo(page: Int, animate: Boolean) {
                vm.goTo(page)
                val unit = vm.state?.unit ?: return
                if (animate) pagerState.animateScrollToPage(unit) else pagerState.scrollToPage(unit)
            }

            override suspend fun awaitIdle() {
                vm.window?.awaitIdle()
            }

            override val zoom: ZoomAutomation? get() = unitZooms[vm.state?.unit]

            override val webtoon: WebtoonAutomation? get() = webtoonAutomation.value
        }
    }
    LaunchedEffect(automation) { onAutomation(automation) }

    BackHandler(onBack = onBack)

    Box(
        Modifier
            .fillMaxSize()
            .testTag("reader-root")
            .background(Color.Black)
            .onSizeChanged { vm.onViewport(it.width, it.height) },
    ) {
        // The pages (pager or Webtoon viewport) go through the colour filter as one layer.
        Box(Modifier.fillMaxSize().displayFilter(matrix)) {
            if (state.layout == Layout.Webtoon && vm.webtoon != null) {
                // Webtoon: one self-drawn viewport instead of the pager (whose window is closed).
                WebtoonViewport(
                    vm = vm,
                    session = vm.webtoon!!,
                    probe = probe,
                    onAutomation = { webtoonAutomation.value = it },
                )
            } else {
                HorizontalPager(
                    state = pagerState,
                    reverseLayout = state.direction == Direction.Rtl,
                    beyondViewportPageCount = 1,
                    overscrollEffect = pagerOverscroll,
                    modifier = Modifier.fillMaxSize(),
                ) { unitIndex ->
                    UnitSlotView(
                        unitIndex = unitIndex,
                        vm = vm,
                        direction = state.direction,
                        fitMode = state.fitMode,
                        probe = probe,
                        onZoom = { zoomAutomation ->
                            if (zoomAutomation == null) unitZooms.remove(unitIndex) else unitZooms[unitIndex] = zoomAutomation
                        },
                    )
                }
            }
        }

        // Dimming below the window's minimum brightness. It takes no pointer input, so taps pass through.
        if (plan.scrimAlpha > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("reader-dim-scrim")
                    .background(Color.Black.copy(alpha = plan.scrimAlpha)),
            )
        }

        // The chapter edge panel: outside the colour filter (its text must stay readable), over the
        // dimming, under the overlay. Not animated.
        val edgePanel = state.edgePanel
        val neighbors = vm.neighbors
        if (edgePanel != null && neighbors != null) {
            ChapterEdgePanel(edgePanel, neighbors) { forward -> vm.openNeighbor(forward) }
        }

        // Composes nothing while hidden; it stays composed only for the exit animation.
        ReaderOverlay(state, vm, onBack)
    }
}

@Composable
private fun UnitSlotView(
    unitIndex: Int,
    vm: ReaderViewModel,
    direction: Direction,
    fitMode: FitMode,
    probe: ReaderProbe,
    onZoom: (ZoomAutomation?) -> Unit,
) {
    val state = vm.state ?: return
    val unit = vm.units.getOrNull(unitIndex)
    val viewport = vm.viewport
    val renderer = vm.renderer
    val budget = vm.budget
    val sizes = vm.sizes

    // Read the snapshot-tracked inputs before the geometry branch: the size prober's maps and the
    // viewport are not snapshot state, so this composable must subscribe to the window's slots
    // and the prober's version to recompose once they land (otherwise a unit whose page sizes
    // were unknown at the first composition would stay a placeholder forever).
    val slotMap: Map<UnitPart, PageSlot> =
        unit?.parts?.associateWith { part -> vm.window?.slots?.get(part) ?: PageSlot.Loading } ?: emptyMap()
    // Subscription read: `version` is snapshot state while the size maps are not; its value is
    // not used beyond triggering this recomposition.
    sizes?.version

    // Telephoto 0.19.0 captures zoomable's onClick once (its tap node only swaps the handler when
    // the parameter's nullability flips), so the handler must resolve the live values itself
    // instead of capturing this recomposition's direction and size.
    val slotSize = remember { mutableStateOf(IntSize.Zero) }
    val onUnitTap: (Offset) -> Unit = remember(vm) {
        { offset: Offset ->
            when (tapAction(offset.x, slotSize.value.width.toFloat(), vm.state?.direction ?: Direction.Ltr)) {
                TapAction.Previous -> vm.previous()
                TapAction.Next -> vm.next()
                TapAction.ToggleOverlay -> vm.toggleOverlay()
            }
        }
    }

    val geometry = if (unit != null && viewport != null) {
        unitGeometry(
            unit = unit,
            sizeOf = { page -> sizes?.known(page) ?: renderer?.knownPageSize(page) },
            viewW = viewport.width,
            viewH = viewport.height,
            mode = fitMode,
            direction = direction,
        )
    } else {
        null
    }

    Box(
        Modifier
            .fillMaxSize()
            // The pager page is the unit; in Single without split it is the book page itself.
            .testTag("reader-page-$unitIndex")
            .onSizeChanged { slotSize.value = it }
            .then(
                if (geometry != null) {
                    // The rendered unit handles taps through its zoomable gestures.
                    Modifier
                } else {
                    Modifier.pointerInput(direction) { detectTapGestures(onTap = onUnitTap) }
                },
            ),
    ) {
        if (unit != null && geometry != null && renderer != null && budget != null) {
            ZoomableUnit(
                unitIndex = unitIndex,
                geometry = geometry,
                slots = slotMap,
                renderer = renderer,
                budget = budget,
                probe = probe,
                isCurrent = unitIndex == state.unit,
                mode = fitMode,
                onTap = onUnitTap,
                onZoom = onZoom,
            )
        } else if (unit != null) {
            // No geometry: at least one part's page size is unknown (not probed yet, or its size
            // probe failed). Probe-failed parts never get a window target, so they would
            // otherwise render as a blank box: show the error placeholder for them.
            RowFillPlaceholders(unit, sizes)
        } else {
            Box(Modifier.fillMaxSize().background(Color(0xFF111111)))
        }
    }
}

/** Whole-slot placeholders for a unit whose geometry is unknown (a part's size is unknown). */
@Composable
private fun RowFillPlaceholders(unit: ReaderUnit, sizes: PageSizes?) {
    Row(Modifier.fillMaxSize()) {
        for (part in unit.parts) {
            Box(Modifier.weight(1f).fillMaxSize()) {
                if (sizes?.failed(part.page) == true) {
                    ErrorSlot(part.page, "size probe failed")
                } else {
                    Box(Modifier.fillMaxSize().background(Color(0xFF111111)))
                }
            }
        }
    }
}

@Composable
private fun ErrorSlot(page: Int, reason: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF111111))
            .testTag("reader-error-$page"),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Page ${page + 1}", color = Color.LightGray)
            Text(reason, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}
