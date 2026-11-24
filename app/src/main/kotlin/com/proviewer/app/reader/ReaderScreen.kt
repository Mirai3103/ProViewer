package com.proviewer.app.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.proviewer.app.R
import com.proviewer.app.library.AppIcons
import com.proviewer.app.reader.webtoon.WebtoonViewport
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * The paged reader over [ReaderUnit]s (spec 6.5): an LTR/RTL [HorizontalPager] whose pages are
 * the book's units (a whole page, a split half or a two-page spread), full-screen tap zones, an
 * overlay with the title, back button, page slider, the layout/split/shift controls (spec 5.1's
 * manual override) and the direction/fit toggles, and immersive system bars. Slider and label
 * keep working on book pages ("n / total", "n–m / total" for a Two-page pair).
 */
@Composable
fun ReaderScreen(
    vm: ReaderViewModel,
    onBack: () -> Unit,
    onAutomation: (ReaderAutomation) -> Unit = {},
) {
    val state = vm.state
    val probe = LocalReaderProbe.current
    val context = LocalContext.current

    if (state == null) {
        Box(Modifier.fillMaxSize().testTag("reader-root").background(Color.Black))
        return
    }

    // Immersive + keep-screen-on while reading; system bars return while the overlay is shown.
    DisposableEffect(state.overlayVisible) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsVisible(window, state.overlayVisible)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setSystemBarsVisible(window, true)
        }
    }

    val pagerState = rememberPagerState(initialPage = state.unit, pageCount = { vm.units.size })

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

/** The scrim behind the overlay's top and bottom bars. */
private val OverlayScrim = Color(0xCC000000)

/**
 * The reader overlay in Material 3 Expressive: a top bar (back + title), a transparent middle that
 * takes no pointer input (a centre tap still reaches the page and toggles the overlay), and a
 * bottom panel (page label, slider, the layout choices as a [ButtonGroup] and the direction / fit /
 * split / shift controls in a [HorizontalFloatingToolbar]). The reader is always black, so the
 * overlay always uses the dark scheme. The bars enter and leave with one fade + slide each, driven
 * by the theme's motion scheme; nothing is composed (or animating) while the overlay is hidden, and
 * it only animates on a user toggle, never while pages turn.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReaderOverlay(state: ReaderState, vm: ReaderViewModel, onBack: () -> Unit) {
    // Starts at the current visibility, so an overlay that is already shown (after rotation) does
    // not replay its enter animation. Compose stays alive only until the exit animation finishes.
    val shown = remember { MutableTransitionState(state.overlayVisible) }
    shown.targetState = state.overlayVisible
    if (!shown.currentState && !shown.targetState) return

    val motion = MaterialTheme.motionScheme
    val enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it }
    val exit = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { it }
    val enterFromTop = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { -it }
    val exitToTop = fadeOut(motion.fastEffectsSpec()) + slideOutVertically(motion.fastSpatialSpec()) { -it }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(Modifier.fillMaxSize().testTag("reader-overlay")) {
            AnimatedVisibility(shown, enter = enterFromTop, exit = exitToTop) {
                OverlayTopBar(state.title, onBack)
            }
            // Transparent middle: has no pointer input, so a centre tap still reaches the page below.
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(shown, enter = enter, exit = exit) {
                OverlayControls(state, vm)
            }
        }
    }
}

@Composable
private fun OverlayTopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(OverlayScrim)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("reader-back")) {
            Icon(AppIcons.BackArrow, contentDescription = stringResource(R.string.nav_back), tint = Color.White)
        }
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OverlayControls(state: ReaderState, vm: ReaderViewModel) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(OverlayScrim)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Page label, with the one-tap cycle through the layout choices (Auto -> Single -> TwoPage
        // -> Webtoon -> Auto) at its end.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pageLabel(state, vm.units),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { vm.setLayoutChoice(nextLayoutChoice(state.layoutChoice)) },
                modifier = Modifier.size(48.dp).testTag("reader-layout"),
            ) {
                Icon(AppIcons.Refresh, contentDescription = stringResource(R.string.reader_layout_cycle), tint = Color.White)
            }
        }

        val sliderState = remember(state.page, state.count) {
            SliderState(value = state.page.toFloat(), trackRange = 0f..(state.count - 1).coerceAtLeast(1).toFloat())
        }
        Slider(
            state = sliderState,
            onValueChange = { sliderState.value = it },
            onValueChangeFinished = { vm.goTo(sliderState.value.roundToInt()) },
            modifier = Modifier.fillMaxWidth().testTag("reader-slider"),
            track = { SliderDefaults.Track(sliderState = it, trackCornerSize = 12.dp) },
        )

        LayoutChoices(state.layoutChoice, vm::setLayoutChoice)

        HorizontalFloatingToolbar(expanded = true, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            ToolbarButton(
                label = stringResource(if (state.direction == Direction.Ltr) R.string.reader_dir_ltr else R.string.reader_dir_rtl),
                tag = "reader-dir",
                onClick = { vm.setDirection(if (state.direction == Direction.Ltr) Direction.Rtl else Direction.Ltr) },
            )
            // Fit modes apply to fitted units; the Webtoon viewport has no fit modes.
            if (state.layout != Layout.Webtoon) {
                ToolbarButton(
                    label = stringResource(
                        when (state.fitMode) {
                            FitMode.Screen -> R.string.reader_fit_screen
                            FitMode.Width -> R.string.reader_fit_width
                            FitMode.Height -> R.string.reader_fit_height
                        },
                    ),
                    tag = "reader-fit",
                    onClick = { vm.setFitMode(nextFitMode(state.fitMode)) },
                )
            }
            if (state.layout == Layout.Single) {
                ToolbarButton(
                    label = stringResource(
                        when (state.split) {
                            SplitChoice.Auto -> R.string.reader_split_auto
                            SplitChoice.On -> R.string.reader_split_on
                            SplitChoice.Off -> R.string.reader_split_off
                        },
                    ),
                    tag = "reader-split",
                    onClick = { vm.setSplit(nextSplitChoice(state.split)) },
                )
            }
            if (state.layout == Layout.TwoPage) {
                ToolbarButton(
                    label = stringResource(if (state.shift) R.string.reader_shift_on else R.string.reader_shift_off),
                    tag = "reader-shift",
                    onClick = { vm.setShift(!state.shift) },
                )
            }
        }
    }
}

/** The layout choices as a single-select [ButtonGroup]; choices that do not fit move to a menu. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LayoutChoices(selected: LayoutChoice, onSelect: (LayoutChoice) -> Unit) {
    ButtonGroup(
        overflowIndicator = { menu ->
            IconButton(onClick = { if (menu.isShowing) menu.dismiss() else menu.show() }, modifier = Modifier.size(48.dp)) {
                Icon(AppIcons.MoreVert, contentDescription = stringResource(R.string.reader_layout_more), tint = Color.White)
            }
        },
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        for (choice in LayoutChoice.entries) {
            val label = layoutChoiceLabel(choice)
            customItem(
                buttonGroupContent = {
                    val interactionSource = remember { MutableInteractionSource() }
                    ToggleButton(
                        checked = choice == selected,
                        onCheckedChange = { onSelect(choice) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .animateWidth(interactionSource)
                            .testTag("reader-layout-${choice.name}"),
                        interactionSource = interactionSource,
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(stringResource(label), maxLines = 1, softWrap = false)
                    }
                },
                menuContent = { menu ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            onSelect(choice)
                            menu.dismiss()
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun ToolbarButton(label: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag(tag),
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) {
        Text(label, maxLines = 1, softWrap = false)
    }
}

private fun layoutChoiceLabel(choice: LayoutChoice): Int = when (choice) {
    LayoutChoice.Auto -> R.string.reader_layout_auto
    LayoutChoice.Single -> R.string.reader_layout_single
    LayoutChoice.TwoPage -> R.string.reader_layout_two_page
    LayoutChoice.Webtoon -> R.string.reader_layout_webtoon
}

/**
 * The page label on book pages: "n / total" for a one-page unit (Single, a split half, a cover or
 * spread unit in Two-page) and "n–m / total" for a Two-page pair (spec 5.3/5.4).
 */
private fun pageLabel(state: ReaderState, units: List<ReaderUnit>): String {
    val unit = units.getOrNull(state.unit)
    return if (state.layout == Layout.TwoPage && unit != null && unit.parts.size == 2) {
        "${unit.parts[0].page + 1}\u2013${unit.parts[1].page + 1} / ${state.count}"
    } else {
        "${state.page + 1} / ${state.count}"
    }
}

/** The layout choice cycle: Auto -> Single -> TwoPage -> Webtoon -> Auto. */
private fun nextLayoutChoice(choice: LayoutChoice): LayoutChoice = when (choice) {
    LayoutChoice.Auto -> LayoutChoice.Single
    LayoutChoice.Single -> LayoutChoice.TwoPage
    LayoutChoice.TwoPage -> LayoutChoice.Webtoon
    LayoutChoice.Webtoon -> LayoutChoice.Auto
}

/** The split choice cycle: Auto -> On -> Off -> Auto. */
private fun nextSplitChoice(choice: SplitChoice): SplitChoice = when (choice) {
    SplitChoice.Auto -> SplitChoice.On
    SplitChoice.On -> SplitChoice.Off
    SplitChoice.Off -> SplitChoice.Auto
}

private fun nextFitMode(mode: FitMode): FitMode = when (mode) {
    FitMode.Screen -> FitMode.Width
    FitMode.Width -> FitMode.Height
    FitMode.Height -> FitMode.Screen
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun setSystemBarsVisible(window: Window?, visible: Boolean) {
    if (window == null) return
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (visible) {
        controller.show(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
