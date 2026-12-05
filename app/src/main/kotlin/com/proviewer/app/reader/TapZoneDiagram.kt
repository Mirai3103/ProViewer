package com.proviewer.app.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import kotlin.math.roundToInt

/**
 * The tap zones of [zones] drawn over the area it is given: each [TapZone] a translucent fill, one
 * colour per action, with its label. It takes no pointer input, so what is under it stays tappable;
 * the area is the page (or the Webtoon column) the zones apply to. Give it a size or a bounded
 * parent; in an unbounded one it falls back to 96 x 160 dp instead of failing.
 */
@Composable
fun TapZoneDiagram(
    zones: TapZones,
    direction: Direction,
    webtoon: Boolean,
    modifier: Modifier = Modifier,
) {
    val layout = remember(zones, direction, webtoon) { tapZoneLayout(zones, direction, webtoon) }
    Layout(
        content = { layout.forEach { ZoneCell(it.action) } },
        modifier = modifier.testTag("tap-zone-diagram"),
    ) { measurables, constraints ->
        // An unbounded side (a scrolling parent, no size given) falls back to a small preview size.
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else FALLBACK_WIDTH.roundToPx().coerceAtLeast(constraints.minWidth)
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else FALLBACK_HEIGHT.roundToPx().coerceAtLeast(constraints.minHeight)
        layout(width, height) {
            measurables.forEachIndexed { i, measurable ->
                val zone = layout[i]
                val left = (zone.left * width).roundToInt()
                val top = (zone.top * height).roundToInt()
                val right = (zone.right * width).roundToInt()
                val bottom = (zone.bottom * height).roundToInt()
                measurable
                    .measure(Constraints.fixed((right - left).coerceAtLeast(0), (bottom - top).coerceAtLeast(0)))
                    .place(left, top)
            }
        }
    }
}

@Composable
private fun ZoneCell(action: TapAction) {
    val (color, label) = when (action) {
        TapAction.Previous -> PREVIOUS_COLOR to stringResource(R.string.tap_hint_previous)
        TapAction.Next -> NEXT_COLOR to stringResource(R.string.tap_hint_next)
        TapAction.ToggleOverlay -> MENU_COLOR to stringResource(R.string.tap_hint_menu)
    }
    Box(Modifier.padding(2.dp).background(color.copy(alpha = ZONE_ALPHA)), contentAlignment = Alignment.Center) {
        // A dark chip keeps the white label readable on any page behind the translucent fill.
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier
                .background(Color.Black.copy(alpha = LABEL_CHIP_ALPHA), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private val PREVIOUS_COLOR = Color(0xFF29B6F6)
private val NEXT_COLOR = Color(0xFF66BB6A)
private val MENU_COLOR = Color(0xFFFFA726)
private const val ZONE_ALPHA = 0.55f
private const val LABEL_CHIP_ALPHA = 0.7f
private val FALLBACK_WIDTH = 96.dp
private val FALLBACK_HEIGHT = 160.dp
