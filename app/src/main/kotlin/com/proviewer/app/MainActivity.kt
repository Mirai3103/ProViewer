package com.proviewer.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.proviewer.app.bench.VariantFeatures
import com.proviewer.app.library.FirstRunScreen
import com.proviewer.app.library.LibraryScreen
import com.proviewer.app.library.LibraryViewModel
import com.proviewer.app.library.OpeningChapter
import com.proviewer.app.library.SeriesScreen
import com.proviewer.app.library.SettingsScreen
import com.proviewer.app.nav.FolderError
import com.proviewer.app.nav.NavStack
import com.proviewer.app.nav.NavViewModel
import com.proviewer.app.nav.Route
import com.proviewer.app.open.BookOpener
import com.proviewer.app.reader.ReaderScreen
import com.proviewer.app.reader.ReaderViewModel
import com.proviewer.app.reader.StartPosition
import com.proviewer.app.reader.TapAction
import com.proviewer.app.reader.keyAction
import com.proviewer.app.reader.startPositionFor
import com.proviewer.app.ui.ProViewerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

/**
 * Single Activity hosting every screen through a saveable [NavStack] (no navigation library).
 * The first frame is a neutral loading surface while the roots are read off the main thread; the
 * initial route is then [Route.FirstRun] (no folder yet) or [Route.Library]. A library chapter
 * opens by pushing its [Route.Reader]; the reader route starts the open itself while no book is
 * attached, which also reopens the reader from the database after process death. `ACTION_VIEW`
 * intents and the "Open file" picker open a loose file, and the reader route is pushed over the
 * current screen once it is open. The reader's [ReaderViewModel] survives rotation and also runs
 * the open (copy progress, errors), so an open in flight survives rotation too.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as ProViewerApp
    private val opener by lazy { BookOpener(applicationContext, app.engine) }

    /** The reader ViewModel, exposed to instrumented tests (same module, `internal`). */
    internal val readerViewModel: ReaderViewModel by viewModels()

    /** Owns the navigation stack across rotation and runs the folder add/remove work. */
    internal val navViewModel: NavViewModel by viewModels()

    /** Created on first use, i.e. when the Library or a Series is first shown. */
    private val libraryViewModel: LibraryViewModel by viewModels {
        viewModelFactory { initializer { LibraryViewModel(application as ProViewerApp) } }
    }

    private val nav: NavStack? get() = navViewModel.nav

    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        navViewModel.clearFolderError()
        uri?.let { openInReader(it, it.toString(), persistGrant = true) }
    }
    private val openDocumentTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        readerViewModel.clearOpenError()
        if (uri == null) navViewModel.clearFolderError() else navViewModel.addRoot(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val viewUri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
            if (viewUri != null) openInReader(viewUri, viewUri.toString(), persistGrant = true)
        }
        navViewModel.start(savedInstanceState?.getStringArrayList(KEY_NAV))
        setContent {
            ProViewerTheme {
                val stack = navViewModel.nav
                if (stack == null) {
                    Surface(modifier = Modifier.fillMaxSize()) {} // neutral loading frame
                } else {
                    AppContent(stack)
                }
            }
        }
    }

    @Composable
    private fun AppContent(stack: NavStack) {
        // A finished loose open pushes the reader, also when it finished mid-rotation or before
        // the initial route was resolved (the effect re-runs when [stack] appears). A library
        // chapter's reader route is already on top and needs no push.
        val openedPending = readerViewModel.openedPending
        LaunchedEffect(openedPending, stack) {
            if (readerViewModel.consumeOpened() && stack.top !is Route.Reader) {
                val uri = readerViewModel.openUri.orEmpty()
                stack.push(Route.Reader(uri, uri))
            }
        }
        // Cover rendering waits while a reader is open (the store is built off the main thread)
        // and resumes when the reader route leaves the stack or the Activity is destroyed.
        val readerOnTop = stack.top is Route.Reader
        LaunchedEffect(readerOnTop) {
            if (!readerOnTop) return@LaunchedEffect
            try {
                withContext(Dispatchers.IO) { app.covers.paused.value = true }
                awaitCancellation()
            } finally {
                app.covers.paused.value = false
            }
        }
        // The reader and the benchmark host their own back handling.
        BackHandler(enabled = stack.top !is Route.Reader && stack.top !is Route.Benchmark) {
            if (!stack.pop()) finish()
        }
        val saveable = rememberSaveableStateHolder()
        // The keys that had saved state at the last stack change (saved itself, so a route that a
        // later replaceAll drops after a rotation is still forgotten). Scroll positions of the
        // screens below the top live in the holder; a route that left the stack drops its own.
        val kept = rememberSaveable { arrayListOf<String>() }
        val onStack = stack.toList().map { it.toString() }
        LaunchedEffect(onStack) {
            (kept - onStack.toSet()).forEach { saveable.removeState(it) }
            kept.clear()
            kept.addAll(onStack)
        }
        val route = stack.top
        if (route is Route.Reader || route is Route.Benchmark) {
            RouteContent(stack, route)
        } else {
            saveable.SaveableStateProvider(route.toString()) { RouteContent(stack, route) }
        }
    }

    @Composable
    private fun RouteContent(stack: NavStack, route: Route) {
        val folderError = navViewModel.folderError?.let {
            stringResource(if (it == FolderError.Add) R.string.folder_add_failed else R.string.folder_remove_failed)
        }
        val benchmark: (() -> Unit)? =
            if (VariantFeatures.benchmarkAvailable) ({ stack.push(Route.Benchmark) }) else null
        when (route) {
            Route.FirstRun -> Surface(modifier = Modifier.fillMaxSize()) {
                FirstRunScreen(
                    onPickFolder = { openDocumentTree.launch(null) },
                    onOpenFile = { openDocument.launch(MIME_TYPES) },
                    error = readerViewModel.openError ?: folderError,
                    copyProgress = readerViewModel.copyProgress,
                    onCancelCopy = { readerViewModel.cancelOpen() },
                    onBenchmark = benchmark,
                )
            }
            Route.Library -> LibraryScreen(
                vm = libraryViewModel,
                onOpenSeries = { stack.push(Route.Series(it)) },
                onOpenChapter = { stack.push(Route.Reader(it, it)) },
                onPickFolder = { openDocumentTree.launch(null) },
                onOpenFile = { openDocument.launch(MIME_TYPES) },
                onSettings = { stack.push(Route.Settings) },
                onBenchmark = benchmark,
                error = readerViewModel.openError ?: folderError,
                copyProgress = readerViewModel.copyProgress,
                onCancelCopy = { readerViewModel.cancelOpen() },
            )
            Route.Settings -> Surface(modifier = Modifier.fillMaxSize()) {
                val rootsFlow = remember { app.libraryDb.libraryDao().roots() }
                val roots by rootsFlow.collectAsState(initial = emptyList())
                SettingsScreen(
                    roots = roots,
                    onAddFolder = { openDocumentTree.launch(null) },
                    onRemoveFolder = navViewModel::removeRoot,
                    error = folderError,
                    onBack = { stack.pop() },
                    onBenchmark = benchmark,
                )
            }
            is Route.Series -> SeriesScreen(
                vm = libraryViewModel,
                seriesUri = route.uri,
                onBack = { stack.pop() },
                onOpenChapter = { stack.push(Route.Reader(it, it)) },
            )
            is Route.Reader -> {
                // No book attached: a library chapter was just tapped, or the process was killed
                // and this route was restored. Open it with the position saved in the database.
                LaunchedEffect(route) {
                    if (readerViewModel.needsOpen(route.uri)) {
                        openInReader(Uri.parse(route.uri), route.progressKey, persistGrant = false)
                    }
                }
                if (readerViewModel.state == null) {
                    OpeningChapter(
                        error = readerViewModel.openError,
                        copyProgress = readerViewModel.copyProgress,
                        onBack = { exitReader(stack) },
                    )
                } else {
                    ReaderScreen(vm = readerViewModel, onBack = { exitReader(stack) })
                }
            }
            Route.Benchmark -> VariantFeatures.BenchmarkScreen(onBack = { stack.pop() })
        }
    }

    /**
     * Opens [uri] in the reader, saving its position under [progressKey]. A loose file (picked or
     * `ACTION_VIEW`) asks for a persistable grant; a library chapter's tree grant already covers it.
     */
    private fun openInReader(uri: Uri, progressKey: String, persistGrant: Boolean) {
        readerViewModel.open(
            opener = opener,
            uri = uri,
            progressKey = progressKey,
            persistGrant = persistGrant,
            positionFor = { pageCount -> savedPosition(uri.toString(), progressKey, pageCount) },
            sink = app.progressRecorder,
        )
    }

    /** Records the page count of a library chapter and reads the saved position, both off the main thread. */
    private suspend fun savedPosition(uri: String, progressKey: String, pageCount: Int): StartPosition =
        withContext(Dispatchers.IO) {
            try {
                app.libraryDb.libraryDao().setPageCount(uri, pageCount)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "recording the page count of $uri failed", e)
            }
            startPositionFor(app.libraryDb.progressDao().get(progressKey), pageCount)
        }

    /** Test seam: makes the retained reader ViewModel look fresh, as after process death. */
    @VisibleForTesting
    internal fun simulateFreshReaderForTest() {
        readerViewModel.release()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        navViewModel.nav?.let { outState.putStringArrayList(KEY_NAV, it.save()) }
    }

    /** The last reading position must reach the database before the process can be killed. */
    override fun onStop() {
        super.onStop()
        app.flushProgress()
    }

    /** Volume keys turn pages only while the reader is shown, and are consumed there. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (nav?.top is Route.Reader) {
            when (keyAction(keyCode)) {
                TapAction.Next -> {
                    readerViewModel.next()
                    return true
                }
                TapAction.Previous -> {
                    readerViewModel.previous()
                    return true
                }
                TapAction.ToggleOverlay -> {
                    readerViewModel.toggleOverlay()
                    return true
                }
                null -> Unit
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun exitReader(stack: NavStack) {
        stack.pop()
        readerViewModel.dismiss()
    }

    private companion object {
        const val TAG = "MainActivity"
        const val KEY_NAV = "nav"
        val MIME_TYPES = arrayOf("application/zip", "application/x-cbz", "application/vnd.comicbook+zip")
    }
}
