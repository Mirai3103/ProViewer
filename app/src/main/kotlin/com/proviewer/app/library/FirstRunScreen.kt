package com.proviewer.app.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import uniffi.proviewer_core.engineVersion

/**
 * Shown when no folder is granted yet: pick a comics folder (primary) or open a single file
 * (secondary). [onBenchmark] is non-null only in bench-enabled builds. The open's error and copy
 * progress show here because this is the screen that started the open. The engine version stays
 * in the footer (the Phase 0 macrobenchmark looks for `ProViewer core `).
 */
@Composable
fun FirstRunScreen(
    onPickFolder: () -> Unit,
    onOpenFile: () -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    copyProgress: Float? = null,
    onCancelCopy: () -> Unit = {},
    onBenchmark: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.first_run_headline),
                modifier = Modifier.testTag("first-run-headline"),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Button(
                onClick = onPickFolder,
                modifier = Modifier.heightIn(min = 56.dp).testTag("first-run-pick"),
            ) {
                Text(stringResource(R.string.first_run_pick_folder))
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onOpenFile,
                modifier = Modifier.heightIn(min = 48.dp).testTag("first-run-open"),
            ) {
                Text(stringResource(R.string.first_run_open_file))
            }
            if (onBenchmark != null) {
                OutlinedButton(
                    onClick = onBenchmark,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("first-run-benchmark"),
                ) {
                    Text(stringResource(R.string.benchmark))
                }
            }
            OpenStatus(error = error, copyProgress = copyProgress, onCancelCopy = onCancelCopy)
        }
        Text(
            text = stringResource(R.string.engine_version_footer, engineVersion()),
            modifier = Modifier.testTag("engine-version"),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
