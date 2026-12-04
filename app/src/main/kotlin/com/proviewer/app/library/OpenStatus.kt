package com.proviewer.app.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.proviewer.app.R

/**
 * The state of a loose-file open, shown on the screen that started it: the last failure text and
 * the copy progress (with Cancel) while an archive is being copied to the cache.
 */
@Composable
fun OpenStatus(
    error: String?,
    copyProgress: Float?,
    onCancelCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        error?.let { message ->
            Text(
                text = message,
                modifier = Modifier.padding(top = 12.dp).testTag("open-error"),
                color = MaterialTheme.colorScheme.error,
            )
        }
        copyProgress?.let { progress ->
            Column(
                modifier = Modifier.padding(top = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(0.7f).testTag("open-copy-progress"),
                )
                TextButton(onClick = onCancelCopy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.open_cancel))
                }
            }
        }
    }
}

/**
 * The reader route's frame while its book is not attached yet (the open runs, e.g. a library
 * chapter, the next chapter, or one restored after process death) or its open failed: the Phase 2
 * error text with a "Back to library" button, or the opening indicator with the copy progress and
 * Cancel. Black with the dark scheme, like the reader around it (no light flash between chapters).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OpeningChapter(
    error: String?,
    copyProgress: Float?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier = modifier.fillMaxSize(), color = Color.Black, contentColor = Color.White) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (error == null) {
                    LoadingIndicator(modifier = Modifier.testTag("opening-indicator"))
                    Text(stringResource(R.string.reader_opening), modifier = Modifier.padding(top = 12.dp))
                }
                OpenStatus(error = error, copyProgress = copyProgress, onCancelCopy = onBack)
                if (error != null) {
                    Button(
                        onClick = onBack,
                        modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp).testTag("open-back-to-library"),
                    ) {
                        Text(stringResource(R.string.open_back_to_library))
                    }
                }
            }
        }
    }
}
