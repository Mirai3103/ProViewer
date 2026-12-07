package com.proviewer.app.library

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.db.RootEntity
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.ReaderControls
import com.proviewer.app.reader.ReadingSettings
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.TapZoneDiagram
import com.proviewer.app.reader.TapZones

/** The About section's content: the app's version name and the Rust core's version. */
data class AboutInfo(val appVersion: String, val coreVersion: String)

/**
 * Settings, under a top app bar with a back button (`settings-back`) and the title as a heading.
 * Folders section: the granted roots with a Remove action (behind a confirmation
 * dialog), an Add-folder button and, in bench-enabled builds ([onBenchmark] non-null), the
 * Benchmark entry. The Reading defaults section edits the global [defaults] (layout, direction,
 * fit and split) through [onDefaultsChange]; it is hidden while [defaults] is still loading. The
 * Reader controls section edits the global [controls] (tap-zone preset, menu button) through
 * [onControlsChange]; it is left out when [controls] is null (the default, for hosts without
 * reader controls: the app always passes the stored value). The About section (app and core
 * versions and a privacy-policy link, [onOpenPrivacy]) closes the list and is left out when [about]
 * is null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    roots: List<RootEntity>,
    onAddFolder: () -> Unit,
    onRemoveFolder: (RootEntity) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBenchmark: (() -> Unit)? = null,
    error: String? = null,
    defaults: ReadingSettings? = null,
    onDefaultsChange: (ReadingSettings) -> Unit = {},
    controls: ReaderControls? = null,
    onControlsChange: (ReaderControls) -> Unit = {},
    about: AboutInfo? = null,
    onOpenPrivacy: () -> Unit = {},
) {
    // The root awaiting confirmation, by tree URI so it survives rotation.
    var pendingRemoveUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingRemove = roots.firstOrNull { it.treeUri == pendingRemoveUri }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.settings_title),
                        modifier = Modifier.semantics { heading() },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings-back")) {
                        Icon(
                            AppIcons.BackArrow,
                            contentDescription = stringResource(R.string.settings_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize().testTag("settings-list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.settings_folders),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            items(roots, key = { it.treeUri }) { root ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .testTag("settings-root-${root.name}"),
                ) {
                    Text(
                        root.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { pendingRemoveUri = root.treeUri },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings-remove-${root.name}"),
                    ) {
                        Text(stringResource(R.string.settings_remove_folder))
                    }
                }
            }
            if (error != null) {
                item {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("open-error"),
                    )
                }
            }
            item {
                Button(
                    onClick = onAddFolder,
                    modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp).testTag("settings-add-folder"),
                ) {
                    Text(stringResource(R.string.settings_add_folder))
                }
            }
            if (defaults != null) {
                item {
                    Text(
                        stringResource(R.string.settings_reading_defaults),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                    )
                }
                item {
                    DefaultChoice(R.string.settings_default_layout, "layout", LayoutChoice.entries, defaults.layout, ::layoutLabel) {
                        onDefaultsChange(defaults.copy(layout = it))
                    }
                }
                item {
                    DefaultChoice(R.string.settings_default_direction, "direction", Direction.entries, defaults.direction, ::directionLabel) {
                        onDefaultsChange(defaults.copy(direction = it))
                    }
                }
                item {
                    DefaultChoice(R.string.settings_default_fit, "fit", FitMode.entries, defaults.fit, ::fitLabel) {
                        onDefaultsChange(defaults.copy(fit = it))
                    }
                }
                item {
                    DefaultChoice(R.string.settings_default_split, "split", SplitChoice.entries, defaults.split, ::splitLabel) {
                        onDefaultsChange(defaults.copy(split = it))
                    }
                }
            }
            if (controls != null) {
                readerControlsSection(controls, onControlsChange)
            }
            if (onBenchmark != null) {
                item {
                    OutlinedButton(
                        onClick = onBenchmark,
                        modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp).testTag("settings-benchmark"),
                    ) {
                        Text(stringResource(R.string.benchmark))
                    }
                }
            }
            if (about != null) {
                item {
                    Column(Modifier.fillMaxWidth().testTag("settings-about")) {
                        Text(
                            stringResource(R.string.settings_about),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                        )
                        Text(
                            stringResource(R.string.about_app_version, about.appVersion),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("about-app-version"),
                        )
                        Text(
                            stringResource(R.string.about_core_version, about.coreVersion),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("about-core-version"),
                        )
                        TextButton(
                            onClick = onOpenPrivacy,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("about-privacy"),
                        ) {
                            Text(stringResource(R.string.about_privacy_policy))
                        }
                    }
                }
            }
        }
    }

    pendingRemove?.let { root ->
        AlertDialog(
            onDismissRequest = { pendingRemoveUri = null },
            title = { Text(stringResource(R.string.settings_remove_title)) },
            text = { Text(stringResource(R.string.settings_remove_message, root.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemoveUri = null
                        onRemoveFolder(root)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings-remove-confirm"),
                ) {
                    Text(stringResource(R.string.settings_remove_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRemoveUri = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_remove_cancel))
                }
            },
        )
    }
}

/** The Reader controls section: the tap-zone preset with a diagram of it, and the menu button switch. */
private fun LazyListScope.readerControlsSection(controls: ReaderControls, onChange: (ReaderControls) -> Unit) {
    item {
        Text(
            stringResource(R.string.settings_reader_controls),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
    }
    item {
        DefaultChoice(R.string.settings_tap_zones, "tapzones", TapZones.entries, controls.tapZones, ::tapZonesLabel) {
            // A new preset starts the first-open hint over; choosing the current one changes nothing.
            if (it != controls.tapZones) onChange(controls.copy(tapZones = it, tapHintShown = false))
        }
    }
    if (controls.tapZones != TapZones.Off) {
        item {
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                TapZoneDiagram(controls.tapZones, Direction.Ltr, webtoon = false, modifier = Modifier.size(96.dp, 160.dp))
            }
        }
    }
    item {
        val forced = controls.tapZones == TapZones.Off
        Column(Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .testTag("settings-menu-button")
                    .toggleable(
                        value = controls.menuButtonShown,
                        enabled = !forced,
                        role = Role.Switch,
                        onValueChange = { onChange(controls.copy(menuButton = it)) },
                    ),
            ) {
                Text(
                    stringResource(R.string.settings_menu_button),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = controls.menuButtonShown, onCheckedChange = null, enabled = !forced)
            }
            if (forced) {
                Text(
                    stringResource(R.string.settings_menu_button_forced),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One Reading defaults row: a caption over a single-choice segmented row, tagged `default-<tag>-<entry>`. */
@Composable
private fun <T : Enum<T>> DefaultChoice(
    caption: Int,
    tag: String,
    entries: List<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(stringResource(caption), style = MaterialTheme.typography.bodyMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = entry == selected,
                    onClick = { onSelect(entry) },
                    shape = SegmentedButtonDefaults.itemShape(index, entries.size),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("default-$tag-${entry.name}"),
                    label = { Text(stringResource(label(entry)), maxLines = 1) },
                )
            }
        }
    }
}

private fun layoutLabel(c: LayoutChoice): Int = when (c) {
    LayoutChoice.Auto -> R.string.reader_layout_auto
    LayoutChoice.Single -> R.string.reader_layout_single
    LayoutChoice.TwoPage -> R.string.reader_layout_two_page
    LayoutChoice.Webtoon -> R.string.reader_layout_webtoon
}

private fun directionLabel(d: Direction): Int =
    if (d == Direction.Ltr) R.string.reader_dir_ltr else R.string.reader_dir_rtl

private fun fitLabel(f: FitMode): Int = when (f) {
    FitMode.Screen -> R.string.reader_fit_screen
    FitMode.Width -> R.string.reader_fit_width
    FitMode.Height -> R.string.reader_fit_height
}

private fun tapZonesLabel(z: TapZones): Int = when (z) {
    TapZones.Default -> R.string.tap_zones_default
    TapZones.Kindle -> R.string.tap_zones_kindle
    TapZones.Off -> R.string.tap_zones_off
}

private fun splitLabel(s: SplitChoice): Int = when (s) {
    SplitChoice.Auto -> R.string.settings_split_auto
    SplitChoice.On -> R.string.settings_split_on
    SplitChoice.Off -> R.string.settings_split_off
}
