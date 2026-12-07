package com.proviewer.app.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.proviewer.app.ProViewerApp
import com.proviewer.app.library.cover.CoverRequest
import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.ChapterRow
import com.proviewer.app.library.db.SeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * State of the Library and Series screens, read from the database. Held by the Activity, so it
 * (and the grid it feeds) survives rotation and going into the reader and back. The library
 * scan is requested once per process, right after the database delivered its first series list,
 * so the grid always renders from the database before any scanning starts (spec 6.3).
 */
class LibraryViewModel(private val app: ProViewerApp) : ViewModel() {
    private val libraryDao = app.libraryDb.libraryDao()
    private val progressDao = app.libraryDb.progressDao()

    /**
     * Series and standalone books in the chosen [sort] order (recently read, or natural order of the
     * titles); null until the database has answered and the sort is known (an empty list must not
     * flash "empty", and the grid must never show one order and then jump to another). Collected
     * only while a screen shows it (plus a short grace period for rotation): the summary query
     * reads the progress table, so while a reader is open every page turn would otherwise re-run
     * it. The last list is kept when collection stops, so the grid is back at once. The launch
     * scan is requested after the first answer ([ProViewerApp.requestInitialScan] does nothing
     * on later restarts).
     */
    val series: StateFlow<List<SeriesSummary>?> =
        combine(libraryDao.seriesSummaries(), app.librarySort.sort.filterNotNull(), ::sortSeries)
            .onEach { app.requestInitialScan() }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** The library sort; null until it is known (the sort control stays hidden meanwhile). */
    val sort: StateFlow<LibrarySort?> get() = app.librarySort.sort

    fun setSort(s: LibrarySort) {
        app.librarySort.update(s)
    }

    /**
     * Where "Continue reading" opens, or null when there is nothing to continue. Re-resolved when
     * the latest position or the (sorted) series list changes; idle with the screens.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val continueTarget: StateFlow<ContinueTarget?> = combine(progressDao.latest(), series.filterNotNull(), ::Pair)
        .mapLatest { (latest, all) ->
            latest ?: return@mapLatest null
            val chapter = libraryDao.chapter(latest.uri)
            val series = chapter?.let { libraryDao.series(it.seriesUri).first() }
            val next = chapter?.let { libraryDao.nextChapter(it.seriesUri, it.ordinal) }
            continueTarget(
                latest, chapter, series?.title?.takeUnless { series.standalone }, next,
                rootAvailable = series?.rootAvailable ?: true,
            )?.let { target ->
                // The cover is the series of the chapter that opens (the next chapter is in the same series).
                target.copy(cover = chapter?.let { c -> all.firstOrNull { it.uri == c.seriesUri } })
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** True while a scan runs. */
    val scanning: StateFlow<Boolean> get() = app.scanner.scanning

    fun summary(seriesUri: String): Flow<SeriesSummary?> = libraryDao.series(seriesUri)

    fun chapters(seriesUri: String): Flow<List<ChapterRow>> = libraryDao.chapterRows(seriesUri)

    /** The series' primary button target ("Continue: ..." or "Start"). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun seriesTarget(seriesUri: String): Flow<ContinueTarget?> =
        libraryDao.series(seriesUri).flatMapLatest { summary ->
            if (summary == null) {
                flowOf(null)
            } else {
                combine(chapters(seriesUri), progressDao.latestInSeries(seriesUri)) { rows, latest ->
                    seriesStartTarget(rows, latest, summary.title)
                }
            }
        }

    suspend fun chapter(uri: String): ChapterEntity? = libraryDao.chapter(uri)

    fun rescan() {
        app.requestScan()
    }

    /** Marking read keeps the position; marking unread rewinds it (spec 5.4). */
    fun markRead(uri: String, read: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (read) progressDao.setRead(uri, true) else progressDao.markUnread(uri)
        }
    }

    /**
     * The cover file of [series] at about [widthPx], or null. The cache key is the series' first
     * chapter's size and modified time (a cover image carries none of its own).
     */
    suspend fun cover(series: SeriesSummary, widthPx: Int): File? {
        val first = series.firstChapterUri?.let { libraryDao.chapter(it) }
        if (series.coverImageUri == null && first == null) return null
        return app.covers.cover(
            CoverRequest(
                seriesUri = series.uri,
                coverImageUri = series.coverImageUri,
                chapterUri = first?.uri,
                chapterSize = first?.size ?: 0L,
                chapterModified = first?.lastModified ?: 0L,
                kind = first?.kind,
                widthPx = widthPx,
            ),
        )
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
