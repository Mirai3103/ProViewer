package com.proviewer.app.reader.display

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.proviewer.app.R

/**
 * The display controls that replace the reader overlay's bottom controls: system brightness,
 * brightness, the warm filter with its strength, invert and grayscale. Every change goes through
 * [LocalReaderDisplay]'s `onChange`. [scrim] is the overlay's bar colour behind the panel.
 */
@Composable
internal fun DisplayPanel(scrim: Color, onClose: () -> Unit) {
    val display = LocalReaderDisplay.current
    val s = display.settings
    Column(
        Modifier
            .fillMaxWidth()
            .background(scrim)
            .windowInsetsPadding(WindowInsets.navigationBars)
            // At most half the window so the page stays visible while its filter is adjusted;
            // the rest of the rows are reached by scrolling (landscape, large fonts).
            .heightIn(max = (LocalConfiguration.current.screenHeightDp / 2).dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("reader-display-panel"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.display_title),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onClose,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("display-close"),
            ) {
                Text(stringResource(R.string.display_close), maxLines = 1, softWrap = false)
            }
        }

        SwitchRow(
            label = stringResource(R.string.display_follow_system),
            checked = s.followSystem,
            tag = "display-follow-system",
            onChecked = { display.onChange(s.copy(followSystem = it)) },
        )
        SliderRow(
            label = stringResource(R.string.display_brightness),
            value = s.brightness,
            enabled = !s.followSystem,
            tag = "display-brightness",
            onValue = { display.onChange(s.copy(brightness = it)) },
        )
        SwitchRow(
            label = stringResource(R.string.display_warm),
            checked = s.warm,
            tag = "display-warm",
            onChecked = { display.onChange(s.copy(warm = it)) },
        )
        SliderRow(
            label = stringResource(R.string.display_warm_strength),
            value = s.warmStrength,
            enabled = s.warm,
            tag = "display-warm-strength",
            onValue = { display.onChange(s.copy(warmStrength = it)) },
        )
        SwitchRow(
            label = stringResource(R.string.display_invert),
            checked = s.invert,
            tag = "display-invert",
            onChecked = { display.onChange(s.copy(invert = it)) },
        )
        SwitchRow(
            label = stringResource(R.string.display_grayscale),
            checked = s.grayscale,
            tag = "display-grayscale",
            onChecked = { display.onChange(s.copy(grayscale = it)) },
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, tag: String, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChecked, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun SliderRow(label: String, value: Float, tag: String, onValue: (Float) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.4f),
        )
        val sliderState = remember { SliderState(value = value, trackRange = 0f..1f) }
        // The stored value is the truth; this only differs from the thumb before a drag lands.
        LaunchedEffect(value) { if (sliderState.value != value) sliderState.value = value }
        Slider(
            state = sliderState,
            onValueChange = {
                sliderState.value = it
                onValue(it)
            },
            enabled = enabled,
            modifier = Modifier.weight(0.6f).testTag(tag),
        )
    }
}
