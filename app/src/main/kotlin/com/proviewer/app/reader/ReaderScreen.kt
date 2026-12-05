package com.proviewer.app.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.reader.display.LocalReaderDisplay
import com.proviewer.app.reader.display.brightnessPlan
import com.proviewer.app.reader.display.displayColorMatrix
import com.proviewer.app.reader.display.displayFilter
import com.proviewer.app.reader.webtoon.WebtoonViewport
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The paged reader over [ReaderUnit]s (spec 6.5): an LTR/RTL [HorizontalPager] whose pages are
 * the book's units (a whole page, a split half or a two-page spread), full-screen tap zones, an
 * overlay with the title, back button, page slider, the layout/split/shift controls (spec 5.1's
 * manual override) and the direction/fit toggles, and immersive system bars. Slider and label
 * keep working on book pages ("n / total", "n–m / total" for a Two-page pair).
 *
 * With [windowEffects] it applies [ReaderWindowEffects] itself (keep-screen-on, immersive bars,
 * window brightness); a host that applies them around it (the app's reader route, which keeps
 * them across a chapter change) passes false. [showTapHint] false keeps the first-open tap-zone hint
 * (and its stored flag) out of a host that drives the reader itself, like the in-app benchmark.
 */
@Composable
fun ReaderScreen(
    vm: ReaderViewModel,
    onBack: () -> Unit,
    onAutomation: (ReaderAutomation) -> Unit = {},
    windowEffects: Boolean = true,
    showTapHint: Boolean = true,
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

    // The tap-zone preset, the menu button and the first-open hint.
    val controls = LocalReaderControls.current
    val webtoonLayout = state.layout == Layout.Webtoon
    val hintVisible = rememberTapHintVisible(controls, state.detecting, allowed = showTapHint)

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
            if (it is DragInteraction.Start) {
                userScroll.set(true)
                vm.hideOverlay()
            }
        }
    }

    // A touch that stops a user-dragged pager settle is not a tap. A programmatic turn animation
    // (tap, volume key, slider) is never a stopper.
    val tapGate = remember { TapGate() }

    // ViewModel -> pager: animate to the current unit when it changes (tap zones, volume keys,
    // slider, automation). Skipped when the pager is already there (a settle from a user swipe).
    // When the units were rebuilt (a size batch adding splits or changing pairings before the
    // page, a layout/split/shift/direction change) the book page did not move — only its index —
    // so the pager snaps there instead of sliding through other units.
    val shownUnits = remember { arrayOfNulls<List<ReaderUnit>>(1) }
    // Programmatic turn animations in flight. A counter, not a flag: a retarget cancels the old
    // effect while the new one starts. While it is above zero the pager takes no user scroll, so it
    // does not grab a touch that lands mid-turn: that touch stays a tap (the zoomable's click turns
    // again) instead of being swallowed as a drag catch. A user drag or settle never counts.
    var programmaticTurns by remember { mutableIntStateOf(0) }
    val units = vm.units
    LaunchedEffect(state.unit, units) {
        val rebuilt = shownUnits[0] != null && shownUnits[0] !== units
        shownUnits[0] = units
        if (pagerState.currentPage != state.unit) {
            userScroll.set(false) // the VM now owns the target; a leftover fling must not report
            if (rebuilt) {
                pagerState.scrollToPage(state.unit)
            } else {
                programmaticTurns++
                try {
                    pagerState.animateScrollToPage(state.unit)
                } finally {
                    programmaticTurns--
                }
            }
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
                // The animated turn is also started by the VM effect's counted animation that
                // vm.goTo triggers; this one is not counted in programmaticTurns and relies on it.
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

    // Back closes an open overlay first and leaves the reader only once the overlay is hidden
    // (owner decision, Phase 4c). One handler, so no ordering between handlers is relied on.
    BackHandler {
        if (vm.state?.overlayVisible == true) vm.hideOverlay() else onBack()
    }

    Box(
        Modifier
            .fillMaxSize()
            .testTag("reader-root")
            .background(Color.Black)
            .onSizeChanged { vm.onViewport(it.width, it.height) },
    ) {
        // The pages (pager or Webtoon viewport) go through the colour filter as one layer.
        Box(Modifier.fillMaxSize().displayFilter(matrix)) {
            if (webtoonLayout && vm.webtoon != null) {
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
                    userScrollEnabled = programmaticTurns == 0,
                    modifier = Modifier
                        .fillMaxSize()
                        // Observes every pointer down without consuming it (Initial pass).
                        .pointerInput(pagerState) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                tapGate.onDown(userScroll.get() && pagerState.isScrollInProgress)
                            }
                        },
                ) { unitIndex ->
                    UnitSlotView(
                        unitIndex = unitIndex,
                        tapGate = tapGate,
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

        // The first-open tap-zone hint: over the dimming and outside the colour filter, no pointer
        // input (taps reach the pages) and not animated.
        if (hintVisible) TapZoneHint(controls.controls.tapZones, state.direction, webtoonLayout)

        // The chapter edge panel: outside the colour filter (its text must stay readable), over the
        // dimming, under the overlay. Not animated.
        val edgePanel = state.edgePanel
        val neighbors = vm.neighbors
        if (edgePanel != null && neighbors != null) {
            ChapterEdgePanel(edgePanel, neighbors) { forward -> vm.openNeighbor(forward) }
        }

        // The menu button: above the dimming and the edge panel, under the overlay (which replaces
        // it while shown). At the top end while the End panel takes the bottom centre.
        if (controls.controls.menuButtonShown && !state.overlayVisible) {
            ReaderMenuButton(atTop = edgePanel == EdgePanel.End, onClick = vm::toggleOverlay)
        }

        // Composes nothing while hidden; it stays composed only for the exit animation.
        ReaderOverlay(state, vm, onBack)
    }
}

@Composable
private fun UnitSlotView(
    unitIndex: Int,
    tapGate: TapGate,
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
    // (direction, size, the tap-zone preset) instead of capturing this recomposition's.
    val slotSize = remember { mutableStateOf(IntSize.Zero) }
    val zones by rememberUpdatedState(LocalReaderControls.current.controls.tapZones)
    val onUnitTap: (Offset) -> Unit = remember(vm, tapGate) {
        tap@{ offset: Offset ->
            // The touch that stopped a dragged settle is not a tap.
            if (!tapGate.admit()) return@tap
            val size = slotSize.value
            val action = tapZoneAction(
                x = offset.x,
                y = offset.y,
                width = size.width.toFloat(),
                height = size.height.toFloat(),
                zones = zones,
                direction = vm.state?.direction ?: Direction.Ltr,
                webtoon = false,
            )
            when (action) {
                TapAction.Previous -> vm.previous()
                TapAction.Next -> vm.next()
                TapAction.ToggleOverlay -> vm.toggleOverlay()
                // No zone here (Off): a tap still closes an open overlay, which the menu button
                // opened and nothing else could close in place.
                null -> vm.hideOverlay()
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
                    ErrorSlot(part.page, stringResource(R.string.reader_page_probe_failed))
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
            Text(stringResource(R.string.reader_page_error_title, page + 1), color = Color.LightGray)
            Text(reason, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}
