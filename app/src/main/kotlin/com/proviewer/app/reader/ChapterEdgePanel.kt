package com.proviewer.app.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.proviewer.app.R

/**
 * The chapter edge panel: docked at the bottom ([EdgePanel.End]: "<current> finished", then a
 * button to the next chapter or "Last chapter") or at the top ([EdgePanel.Start]: a button to the
 * previous chapter or "First chapter"), on the overlay's scrim colour. It is not animated and not
 * a `Surface`: only the button takes pointer input, so a swipe that starts on the panel's other
 * parts still reaches the pages below (the second pull of a Webtoon chapter change). The button
 * sits in the end part of the panel so a pull from the centre of the screen's edge never starts on it.
 * It stays clear of the system bars and display cutouts on its edge and the sides, and is a polite
 * live region (a screen reader announces changes to its text; whether its first appearance is
 * announced is not verified).
 */
@Composable
internal fun ChapterEdgePanel(
    panel: EdgePanel,
    neighbors: ChapterNeighbors,
    onOpen: (forward: Boolean) -> Unit,
) {
    val atEnd = panel == EdgePanel.End
    // The reader is always black, so the panel always uses the dark scheme (like the overlay).
    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(Modifier.fillMaxSize(), contentAlignment = if (atEnd) Alignment.BottomCenter else Alignment.TopCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(OverlayScrim)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            (if (atEnd) WindowInsetsSides.Bottom else WindowInsetsSides.Top) +
                                WindowInsetsSides.Horizontal,
                        ),
                    )
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag(if (atEnd) "chapter-panel-end" else "chapter-panel-start"),
            ) {
                if (atEnd) {
                    Text(
                        stringResource(R.string.chapter_edge_finished, neighbors.currentTitle),
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val target = if (atEnd) neighbors.next else neighbors.previous
                if (target != null) {
                    TextButton(
                        onClick = { onOpen(atEnd) },
                        modifier = Modifier
                            .align(Alignment.End)
                            .fillMaxWidth(BUTTON_WIDTH_FRACTION)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(if (atEnd) "chapter-panel-next" else "chapter-panel-previous"),
                    ) {
                        Text(
                            stringResource(
                                if (atEnd) R.string.chapter_edge_next else R.string.chapter_edge_previous,
                                target.title,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        stringResource(if (atEnd) R.string.chapter_edge_last else R.string.chapter_edge_first),
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .padding(vertical = 12.dp)
                            .testTag(if (atEnd) "chapter-panel-last" else "chapter-panel-first"),
                    )
                }
            }
        }
    }
}

/** The button's share of the panel width, kept right of the screen's centre column. */
private const val BUTTON_WIDTH_FRACTION = 0.45f
