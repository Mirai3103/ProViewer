package com.proviewer.app.reader

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.AppIcons

/**
 * The floating button that opens the reader menu, for readers who turned it on and for the Off tap
 * preset (which has no menu zone). A 40 dp round button inside a 48 dp touch target, translucent so it
 * stays out of the page. It sits at the bottom end, or at the top end while the chapter's End edge
 * panel occupies the bottom centre ([atTop]), clear of the system bars, cutouts and the system
 * gesture edges (the gesture insets are still reported while the bars are hidden, which is when
 * the button is shown). Darker while pressed. Not animated.
 */
@Composable
internal fun ReaderMenuButton(atTop: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.safeGestures))
            .padding(16.dp),
        contentAlignment = if (atTop) Alignment.TopEnd else Alignment.BottomEnd,
    ) {
        Box(
            Modifier
                .testTag("reader-menu-button")
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClickLabel = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Only the disc is translucent: the icon stays full white and a thin ring shows on black pages.
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = if (pressed) PRESSED_FILL_ALPHA else FILL_ALPHA))
                    .border(1.dp, Color.White.copy(alpha = RING_ALPHA), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Menu,
                    contentDescription = stringResource(R.string.reader_menu_button),
                    tint = Color.White,
                )
            }
        }
    }
}

private const val FILL_ALPHA = 0.6f
private const val PRESSED_FILL_ALPHA = 0.9f
private const val RING_ALPHA = 0.35f
