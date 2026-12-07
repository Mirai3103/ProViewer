package com.proviewer.app.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.db.SeriesSummary
import kotlinx.coroutines.launch

/**
 * The Library: a collapsing large app bar (rescan with a loading indicator while scanning,
 * overflow with Open file / Settings / Benchmark), the open status of a loose file, the
 * Continue-reading card and the grid of series and standalone books. The grid renders from the
 * database; the scan only adds to it.
 *
 * Series, standalone books and chapters open through the callbacks; an unavailable folder
 * explains itself in a snackbar instead. The grid state is remembered here
 * (saved while the route is on the stack by the host's saveable-state provider).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    onOpenSeries: (String) -> Unit,
    onOpenChapter: (String) -> Unit,
    onPickFolder: () -> Unit,
    onOpenFile: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onBenchmark: (() -> Unit)? = null,
    error: String? = null,
    copyProgress: Float? = null,
    onCancelCopy: () -> Unit = {},
) {
    val seriesOrNull by vm.series.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val continueTarget by vm.continueTarget.collectAsState()
    val sort by vm.sort.collectAsState()
    val gridState = rememberLazyGridState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val unavailableMessage = stringResource(R.string.series_unavailable_message)
    val pickAgain = stringResource(R.string.series_pick_again)

    fun openTile(tile: SeriesSummary) {
        when {
            !tile.rootAvailable -> scope.launch {
                val result = snackbar.showSnackbar(unavailableMessage, actionLabel = pickAgain)
                if (result == SnackbarResult.ActionPerformed) onPickFolder()
            }
            tile.standalone -> tile.firstChapterUri?.let(onOpenChapter)
            else -> onOpenSeries(tile.uri)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.library_title), modifier = Modifier.testTag("library-title")) },
                actions = {
                    IconButton(onClick = vm::rescan, modifier = Modifier.testTag("library-rescan")) {
                        if (scanning) {
                            LoadingIndicator(modifier = Modifier.size(24.dp).testTag("library-scanning"))
                        }
                        Icon(
                            AppIcons.Refresh,
                            contentDescription = stringResource(R.string.library_rescan),
                            modifier = Modifier.alpha(if (scanning) 0f else 1f),
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("library-overflow")) {
                            Icon(AppIcons.MoreVert, contentDescription = stringResource(R.string.library_more))
                        }
                        // The menu is its own window: expose its tags to UiAutomator (StartupBenchmark
                        // opens the Benchmark screen through it) as the root Box in MainActivity does.
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            modifier = Modifier.semantics { testTagsAsResourceId = true },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.open_file)) },
                                onClick = { menuOpen = false; onOpenFile() },
                                modifier = Modifier.testTag("library-open"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.library_settings)) },
                                onClick = { menuOpen = false; onSettings() },
                                modifier = Modifier.testTag("library-settings"),
                            )
                            if (onBenchmark != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.benchmark)) },
                                    onClick = { menuOpen = false; onBenchmark() },
                                    modifier = Modifier.testTag("library-benchmark"),
                                )
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        val series = seriesOrNull ?: return@Scaffold
        val direction = LocalLayoutDirection.current
        LazyVerticalGrid(
            columns = GridCells.Adaptive(112.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize().testTag("library-grid"),
            contentPadding = PaddingValues(
                start = inner.calculateStartPadding(direction) + 16.dp,
                end = inner.calculateEndPadding(direction) + 16.dp,
                top = inner.calculateTopPadding() + 8.dp,
                bottom = inner.calculateBottomPadding() + 16.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (error != null || copyProgress != null) {
                item(key = "open-status", span = { GridItemSpan(maxLineSpan) }) {
                    OpenStatus(error = error, copyProgress = copyProgress, onCancelCopy = onCancelCopy)
                }
            }
            continueTarget?.let { target ->
                item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                    ContinueCard(target, vm, onClick = { onOpenChapter(target.uri) })
                }
            }
            sort?.let { current ->
                if (series.isNotEmpty()) {
                    item(key = "sort", span = { GridItemSpan(maxLineSpan) }) {
                        SortControl(current, onChoose = vm::setSort)
                    }
                }
            }
            if (series.isEmpty() && !scanning) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    EmptyLibrary(onPickFolder)
                }
            }
            items(series, key = { it.uri }) { tile ->
                SeriesTile(tile, vm, onClick = { openTile(tile) })
            }
        }
    }
}

@Composable
private fun ContinueCard(target: ContinueTarget, vm: LibraryViewModel, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("library-continue"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            target.cover?.let { cover ->
                CoverImage(cover, vm, Modifier.width(56.dp).testTag("library-continue-cover"), contentDescription = null)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.library_continue_heading), style = MaterialTheme.typography.labelLarge)
                Text(
                    text = target.seriesTitle?.let { stringResource(R.string.library_continue_title, it, target.title) }
                        ?: target.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = target.pageCount?.let { stringResource(R.string.library_continue_page, target.page + 1, it) }
                        ?: stringResource(R.string.library_continue_page_only, target.page + 1),
                    style = MaterialTheme.typography.bodyMedium,
                )
                target.pageCount?.takeIf { it > 0 }?.let { count ->
                    // Decorative: the page line above already says where the position is.
                    val fill = ((target.page + 1).toFloat() / count).coerceIn(0f, 1f)
                    LinearProgressIndicator(
                        progress = { fill },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clearAndSetSemantics { testTag = "library-continue-progress" },
                    )
                }
            }
        }
    }
}

/** "Sort: <current> v" with a menu of the two orders; the current one carries a check mark. */
@Composable
private fun SortControl(current: LibrarySort, onChoose: (LibrarySort) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag("library-sort"),
        ) {
            Text(stringResource(R.string.library_sort_label, stringResource(sortLabel(current))))
            Icon(AppIcons.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (choice in LibrarySort.entries) {
                val isCurrent = choice == current
                DropdownMenuItem(
                    text = { Text(stringResource(sortLabel(choice))) },
                    leadingIcon = {
                        if (isCurrent) {
                            Icon(AppIcons.Check, contentDescription = null)
                        } else {
                            Spacer(Modifier.size(24.dp))
                        }
                    },
                    onClick = {
                        onChoose(choice)
                        open = false
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { selected = isCurrent }
                        .testTag(if (choice == LibrarySort.Recent) "library-sort-recent" else "library-sort-name"),
                )
            }
        }
    }
}

private fun sortLabel(sort: LibrarySort): Int = when (sort) {
    LibrarySort.Recent -> R.string.library_sort_recent
    LibrarySort.Name -> R.string.library_sort_name
}

@Composable
private fun EmptyLibrary(onPickFolder: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp).testTag("library-empty"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.library_empty),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onPickFolder, modifier = Modifier.heightIn(min = 48.dp).testTag("library-pick-another")) {
            Text(stringResource(R.string.library_pick_another))
        }
    }
}

/** The gap above a tile's progress bar plus the bar itself ([LinearProgressIndicator]'s 4 dp track). */
private val TileProgressSpace = 8.dp

@Composable
private fun SeriesTile(series: SeriesSummary, vm: LibraryViewModel, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag("series-${series.title}")) {
        // Only the cover and title dim when the folder is gone; the "Unavailable" label stays at full contrast.
        val dim = Modifier.alpha(if (series.rootAvailable) 1f else 0.5f)
        Column(Modifier.padding(8.dp)) {
            Column(dim) {
                Box {
                    CoverImage(series, vm, modifier = Modifier.fillMaxWidth())
                    ReadMarker(series, Modifier.align(Alignment.BottomEnd).padding(4.dp))
                }
                // Decorative: the read marker already carries the state for TalkBack.
                // The bar's space (4 dp gap + 4 dp bar) is always reserved, so tiles in a row stay
                // the same height whether or not they have been read.
                Box(Modifier.fillMaxWidth().height(TileProgressSpace)) {
                    tileProgress(series)?.let { fill ->
                        LinearProgressIndicator(
                            progress = { fill },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .clearAndSetSemantics { testTag = "series-progress-${series.title}" },
                        )
                    }
                }
            }
            Text(
                text = series.title,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = dim.padding(top = 6.dp),
            )
            if (!series.rootAvailable) {
                Text(
                    text = stringResource(R.string.series_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** "read/total", or a check mark with a description once every chapter is read (never colour only). */
@Composable
private fun ReadMarker(series: SeriesSummary, modifier: Modifier) {
    val allRead = series.chapterCount > 0 && series.readCount >= series.chapterCount
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
    ) {
        if (allRead) {
            Icon(
                AppIcons.Check,
                contentDescription = stringResource(R.string.series_all_read),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp).size(16.dp).testTag("series-done-${series.title}"),
            )
        } else {
            val spoken = stringResource(R.string.series_read_marker, series.readCount, series.chapterCount)
            Text(
                text = "${series.readCount}/${series.chapterCount}",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .semantics { contentDescription = spoken }
                    .testTag("series-marker-${series.title}"),
            )
        }
    }
}
