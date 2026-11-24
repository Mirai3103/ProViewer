package com.proviewer.app.library

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.stringResource
import com.proviewer.app.R
import com.proviewer.app.library.scan.ChapterKind
import kotlinx.coroutines.launch

/**
 * The one way a screen opens a chapter by uri: an image-folder chapter (it arrives in 4b) says so
 * in [snackbar] and opens nothing; anything else goes to [onOpenChapter]. Used by the Library
 * tiles, the Continue card, the series' chapter rows and its Continue / Start button.
 */
@Composable
internal fun rememberChapterOpener(
    vm: LibraryViewModel,
    snackbar: SnackbarHostState,
    onOpenChapter: (String) -> Unit,
): (String) -> Unit {
    val scope = rememberCoroutineScope()
    val message = stringResource(R.string.image_folders_next_update)
    val open by rememberUpdatedState(onOpenChapter)
    return remember(vm, snackbar, message) {
        { uri ->
            scope.launch {
                if (vm.chapter(uri)?.kind == ChapterKind.ImageFolder) snackbar.showSnackbar(message) else open(uri)
            }
        }
    }
}
