package com.proviewer.app.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * Test seam for the first-open tap-zone hint. The instrumentation runner switches it off so the
 * hint never covers the pages other tests read.
 */
internal object TapHint {
    @Volatile
    var enabled: Boolean = true
}

/** How long the first-open hint stays on screen. */
internal const val TAP_HINT_MS = 2_000L

/** The first-open hint: the zones of the current preset over the whole reader. No animation, no pointer input. */
@Composable
internal fun TapZoneHint(zones: TapZones, direction: Direction, webtoon: Boolean) {
    // The wrapper carries the hint's tag: the diagram tags itself, and one modifier chain keeps only one.
    Box(Modifier.fillMaxSize().testTag("tap-zone-hint")) {
        TapZoneDiagram(zones = zones, direction = direction, webtoon = webtoon, modifier = Modifier.fillMaxSize())
    }
}

/**
 * Whether the first-open hint is on screen now. The hint is due once the reader is past strip
 * detection with [TapHint.enabled], the stored controls loaded, a preset that has zones and
 * `tapHintShown` still false, and the host [allowed] it. It
 * then marks itself shown at once (so a reopen never repeats it, even if the reader is left within
 * the 2 s) and stays [TAP_HINT_MS]. One run per composition: the flag flipping must not end it, so
 * the wait is a one-shot read of the live values.
 */
@Composable
internal fun rememberTapHintVisible(controls: ReaderControlsHandle, detecting: Boolean, allowed: Boolean = true): Boolean {
    val handle by rememberUpdatedState(controls)
    val busy by rememberUpdatedState(detecting)
    val permitted by rememberUpdatedState(allowed)
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow {
            // `loaded`: before the stored row has arrived the controls are only defaults, and
            // marking the hint shown would write them over the user's preset and menu button.
            TapHint.enabled && permitted && handle.loaded && !busy &&
                !handle.controls.tapHintShown && handle.controls.tapZones != TapZones.Off
        }.first { it }
        visible = true
        handle.update(handle.controls.copy(tapHintShown = true))
        delay(TAP_HINT_MS)
        visible = false
    }
    return visible && controls.controls.tapZones != TapZones.Off
}
