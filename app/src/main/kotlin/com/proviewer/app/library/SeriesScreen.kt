package com.proviewer.app.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.proviewer.app.R
import com.proviewer.app.library.db.ChapterRow

/**
 * One series: header (cover, title, chapter and read counts), the primary Continue / Start
 * button, and the chapters in order with their state (`page / count`, a check mark once read).
 * Long-press a chapter, or tap its menu button, for Mark read / Mark unread.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SeriesScreen(
    vm: LibraryViewModel,
    seriesUri: String,
    onBack: () -> Unit,
    onOpenChapter: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summaryFlow = remember(seriesUri) { vm.summary(seriesUri) }
    val rowsFlow = remember(seriesUri) { vm.chapters(seriesUri) }
    val targetFlow = remember(seriesUri) { vm.seriesTarget(seriesUri) }
    val summary by summaryFlow.collectAsState(initial = null)
    val rows by rowsFlow.collectAsState(initial = emptyList())
    val target by targetFlow.collectAsState(initial = null)
    val listState = rememberLazyListState()
    // The chapter whose long-press menu is open, by uri so it survives rotation.
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(summary?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("series-back")) {
                        Icon(AppIcons.BackArrow, contentDescription = stringResource(R.string.nav_back))
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("series-list"),
            contentPadding = PaddingValues(
                top = inner.calculateTopPadding() + 8.dp,
                bottom = inner.calculateBottomPadding() + 16.dp,
            ),
        ) {
            summary?.let { s ->
                item(key = "header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CoverImage(s, vm, modifier = Modifier.width(96.dp), contentDescription = null)
                        Column(Modifier.weight(1f).align(Alignment.CenterVertically)) {
                            Text(s.title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(
                                pluralStringResource(R.plurals.series_summary, s.chapterCount, s.chapterCount, s.readCount),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.testTag("series-summary"),
                            )
                        }
                    }
                }
            }
            target?.let { t ->
                item(key = "primary") {
                    Button(
                        onClick = { onOpenChapter(t.uri) },
                        modifier = Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 48.dp).testTag("series-continue"),
                    ) {
                        Text(
                            if (t.isStart) stringResource(R.string.series_start) else stringResource(R.string.series_continue, t.title),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            items(rows, key = { it.chapter.uri }) { row ->
                ChapterItem(
                    row = row,
                    menuOpen = menuFor == row.chapter.uri,
                    onClick = { onOpenChapter(row.chapter.uri) },
                    onLongClick = { menuFor = row.chapter.uri },
                    onDismissMenu = { menuFor = null },
                    onMark = { read ->
                        menuFor = null
                        vm.markRead(row.chapter.uri, read)
                    },
                )
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChapterItem(
    row: ChapterRow,
    menuOpen: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onMark: (Boolean) -> Unit,
) {
    val title = row.chapter.title
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag("chapter-$title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The row itself and the menu button are separate targets, so a screen reader can
        // reach the button instead of it being merged into the row.
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                // The row's end padding (not the button's) keeps the state 8 dp from the button,
                // so no strip between them goes unhandled.
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val page = row.page
            when {
                row.read == true -> Icon(
                    AppIcons.Check,
                    contentDescription = stringResource(R.string.chapter_read),
                    modifier = Modifier.size(20.dp).testTag("chapter-read-$title"),
                )
                page != null && page > 0 -> Text(
                    text = row.chapter.pageCount?.let { "${page + 1} / $it" } ?: "${page + 1}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("chapter-state-$title"),
                )
            }
        }
        // The menu is anchored at the button, so it opens at the row's end edge (a long press on
        // the row opens it there too).
        Box {
            IconButton(onClick = onLongClick, modifier = Modifier.testTag("chapter-more-$title")) {
                Icon(AppIcons.MoreVert, contentDescription = stringResource(R.string.chapter_more, title))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = onDismissMenu) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chapter_mark_read)) },
                    onClick = { onMark(true) },
                    modifier = Modifier.testTag("chapter-mark-read"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chapter_mark_unread)) },
                    onClick = { onMark(false) },
                    modifier = Modifier.testTag("chapter-mark-unread"),
                )
            }
        }
    }
}
