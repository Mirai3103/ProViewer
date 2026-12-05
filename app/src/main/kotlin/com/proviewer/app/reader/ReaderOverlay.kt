package com.proviewer.app.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.AppIcons
import com.proviewer.app.reader.display.DisplayPanel
import kotlin.math.roundToInt

/** The scrim behind the overlay's top and bottom bars. */
internal val OverlayScrim = Color(0xCC000000)

/**
 * The reader overlay in Material 3 Expressive: a top bar (back + title), a transparent middle that
 * takes no pointer input (a centre tap still reaches the page and toggles the overlay), and a
 * bottom panel (page label, slider, the layout choices as a [ButtonGroup] and the direction / fit /
 * split / shift / display controls in a [HorizontalFloatingToolbar]). The Display button swaps the
 * bottom panel for the display controls ([DisplayPanel]). The reader is always black, so the
 * overlay always uses the dark scheme. The bars enter and leave with one fade + slide each, driven
 * by the theme's motion scheme; nothing is composed (or animating) while the overlay is hidden, and
 * it only animates on a user toggle, never while pages turn.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ReaderOverlay(state: ReaderState, vm: ReaderViewModel, onBack: () -> Unit) {
    // Starts at the current visibility, so an overlay that is already shown (after rotation) does
    // not replay its enter animation. Compose stays alive only until the exit animation finishes.
    val shown = remember { MutableTransitionState(state.overlayVisible) }
    var displayOpen by rememberSaveable { mutableStateOf(false) }
    shown.targetState = state.overlayVisible
    if (!shown.currentState && !shown.targetState) {
        displayOpen = false // the next time the overlay shows, it starts with the usual controls
        return
    }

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
                if (displayOpen) {
                    DisplayPanel(scrim = OverlayScrim, onClose = { displayOpen = false })
                } else {
                    OverlayControls(state, vm, onDisplay = { displayOpen = true })
                }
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
private fun OverlayControls(state: ReaderState, vm: ReaderViewModel, onDisplay: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(OverlayScrim)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Page label, with "Reset to defaults" at its end while the book has its own settings.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pageLabel(state, vm.units),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (vm.canResetSettings) {
                TextButton(
                    onClick = vm::resetSettings,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("reader-reset-settings"),
                ) {
                    Text(stringResource(R.string.reader_reset_settings), maxLines = 1, softWrap = false)
                }
            }
        }

        val sliderState = remember(state.page, state.count) {
            SliderState(value = state.page.toFloat(), trackRange = 0f..(state.count - 1).coerceAtLeast(1).toFloat())
        }
        val sliderSpoken = stringResource(R.string.reader_slider_state, state.page + 1, state.count)
        // An RTL book runs from the right edge: the slider is mirrored with the reading direction.
        CompositionLocalProvider(
            LocalLayoutDirection provides if (state.direction == Direction.Rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
        ) {
            Slider(
                state = sliderState,
                onValueChange = { sliderState.value = it },
                onValueChangeFinished = { vm.goTo(sliderState.value.roundToInt()) },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { stateDescription = sliderSpoken }
                    .testTag("reader-slider"),
                track = { SliderDefaults.Track(sliderState = it, trackCornerSize = 12.dp) },
            )
        }

        LayoutChoices(state.layoutChoice, vm::setLayoutChoice)

        HorizontalFloatingToolbar(expanded = true, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            ToolbarButton(
                label = stringResource(if (state.direction == Direction.Ltr) R.string.reader_toolbar_ltr else R.string.reader_toolbar_rtl),
                tag = "reader-dir",
                onClick = { vm.setDirection(if (state.direction == Direction.Ltr) Direction.Rtl else Direction.Ltr) },
            )
            // Fit modes apply to fitted units; the Webtoon viewport has no fit modes.
            if (state.layout != Layout.Webtoon) {
                ToolbarMenuButton(
                    label = stringResource(fitToolbarLabel(state.fitMode)),
                    tag = "reader-fit",
                    choices = FitMode.entries,
                    selected = state.fitMode,
                    choiceLabel = ::fitLabel,
                    onChoose = vm::setFitMode,
                )
            }
            if (state.layout == Layout.Single) {
                ToolbarMenuButton(
                    label = stringResource(R.string.reader_toolbar_split),
                    tag = "reader-split",
                    choices = SplitChoice.entries,
                    selected = state.split,
                    choiceLabel = ::splitLabel,
                    onChoose = vm::setSplit,
                )
            }
            if (state.layout == Layout.TwoPage) {
                ToolbarButton(
                    label = stringResource(R.string.reader_toolbar_shift),
                    tag = "reader-shift",
                    onClick = { vm.setShift(!state.shift) },
                    checked = state.shift,
                )
            }
            ToolbarButton(label = stringResource(R.string.reader_display), tag = "reader-display", onClick = onDisplay)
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

/**
 * A toolbar text button. Labels are short (the toolbar must fit 360 dp at font scale 1.3 in every
 * language); a toggle shows its state as a check mark ([checked]) and as selected semantics.
 */
@Composable
private fun ToolbarButton(label: String, tag: String, onClick: () -> Unit, checked: Boolean = false) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { selected = checked }
            .testTag(tag),
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) {
        if (checked) {
            Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(label, maxLines = 1, softWrap = false)
    }
}

/**
 * A toolbar button that opens a menu of every choice instead of cycling through them: the button
 * shows the current choice; the items are tagged "<tag>-<choice name>" and the current one carries
 * a check mark and the selected state. The menu's open state is saved with the controls, so it is
 * gone with them when the overlay hides (it never outlives the overlay).
 */
@Composable
private fun <T : Enum<T>> ToolbarMenuButton(
    label: String,
    tag: String,
    choices: List<T>,
    selected: T,
    choiceLabel: (T) -> Int,
    onChoose: (T) -> Unit,
) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    Box {
        ToolbarButton(label = label, tag = tag, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in choices) {
                val isCurrent = choice == selected
                DropdownMenuItem(
                    text = { Text(stringResource(choiceLabel(choice))) },
                    leadingIcon = {
                        if (isCurrent) {
                            Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.testTag("$tag-check"))
                        } else {
                            Spacer(Modifier.size(24.dp))
                        }
                    },
                    onClick = {
                        onChoose(choice)
                        open = false
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { this.selected = isCurrent }
                        .testTag("$tag-${choice.name}"),
                )
            }
        }
    }
}

private fun fitLabel(mode: FitMode): Int = when (mode) {
    FitMode.Screen -> R.string.reader_fit_screen
    FitMode.Width -> R.string.reader_fit_width
    FitMode.Height -> R.string.reader_fit_height
}

/** The fit mode on the toolbar button: shorter than the menu item's label where a language needs it. */
private fun fitToolbarLabel(mode: FitMode): Int = when (mode) {
    FitMode.Screen -> R.string.reader_toolbar_fit_screen
    FitMode.Width -> R.string.reader_toolbar_fit_width
    FitMode.Height -> R.string.reader_toolbar_fit_height
}

private fun splitLabel(choice: SplitChoice): Int = when (choice) {
    SplitChoice.Auto -> R.string.reader_split_auto
    SplitChoice.On -> R.string.reader_split_on
    SplitChoice.Off -> R.string.reader_split_off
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

