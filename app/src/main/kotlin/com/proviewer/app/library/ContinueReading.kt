package com.proviewer.app.library

import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.ChapterRow
import com.proviewer.app.library.db.ProgressEntity
import com.proviewer.app.library.db.SeriesSummary

/**
 * Where "Continue reading" (or a series' primary button) opens: the chapter [uri] at [page].
 * [seriesTitle] is null for loose files and standalone books; [pageCount] is null until the
 * chapter has been opened once. [isStart] marks the "Start" of a series that was never read.
 */
data class ContinueTarget(
    val uri: String,
    val title: String,
    val seriesTitle: String?,
    val page: Int,
    val pageCount: Int?,
    val isStart: Boolean = false,
    /** The target's series (a standalone book included) for the cover; null for a loose file. */
    val cover: SeriesSummary? = null,
)

/**
 * The Continue-reading choice (spec 5.4): the chapter with the latest position at that page, or
 * the start of the next chapter of its series when that page is the chapter's last one (nothing
 * when it was the last chapter). Uses the position, never the read flag. [chapter] is null for a
 * loose file, which continues at its saved page under the title kept with the progress. The page
 * count is the chapter's, else the one stored with the progress (a loose file has no chapter row);
 * a finished loose file is hidden. Nothing is offered while the chapter's root is unavailable.
 */
fun continueTarget(
    latest: ProgressEntity?,
    chapter: ChapterEntity?,
    seriesTitle: String?,
    next: ChapterEntity?,
    rootAvailable: Boolean = true,
): ContinueTarget? {
    if (latest == null || !rootAvailable) return null
    val count = chapter?.pageCount ?: latest.pageCount
    if (count != null && latest.page >= count - 1) {
        return if (chapter != null) next?.let { ContinueTarget(it.uri, it.title, seriesTitle, 0, it.pageCount) } else null
    }
    return ContinueTarget(latest.uri, chapter?.title ?: latest.title, seriesTitle, latest.page, count)
}

/**
 * The same rule inside one series, for its primary button. [rows] are the series' chapters in
 * order; with no usable progress the first chapter is the [ContinueTarget.isStart] target.
 */
fun seriesStartTarget(rows: List<ChapterRow>, latestInSeries: ProgressEntity?, seriesTitle: String): ContinueTarget? {
    val first = rows.firstOrNull()?.chapter ?: return null
    val index = rows.indexOfFirst { it.chapter.uri == latestInSeries?.uri }
    if (latestInSeries == null || index < 0) {
        return ContinueTarget(first.uri, first.title, seriesTitle, 0, first.pageCount, isStart = true)
    }
    return continueTarget(latestInSeries, rows[index].chapter, seriesTitle, rows.getOrNull(index + 1)?.chapter)
}
