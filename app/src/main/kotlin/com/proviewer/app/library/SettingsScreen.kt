package com.proviewer.app.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.db.RootEntity

/**
 * Settings, Folders section: the granted roots with a Remove action (behind a confirmation
 * dialog), an Add-folder button and, in bench-enabled builds ([onBenchmark] non-null), the
 * Benchmark entry.
 */
@Composable
fun SettingsScreen(
    roots: List<RootEntity>,
    onAddFolder: () -> Unit,
    onRemoveFolder: (RootEntity) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onBenchmark: (() -> Unit)? = null,
    error: String? = null,
) {
    // The root awaiting confirmation, by tree URI so it survives rotation.
    var pendingRemoveUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingRemove = roots.firstOrNull { it.treeUri == pendingRemoveUri }

    Column(modifier = modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("settings-back")) {
                Icon(
                    AppIcons.BackArrow,
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
            Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge)
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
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
