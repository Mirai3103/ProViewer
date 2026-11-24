package com.proviewer.app.reader

import com.proviewer.app.library.db.ProgressEntity

/**
 * Where a reader opens: the book [page] and, for the Webtoon layout, the offset within that page
 * as a fraction of its laid-out height ([webtoonFraction], null when unknown or not Webtoon).
 */
data class StartPosition(val page: Int, val webtoonFraction: Float?) {
    companion object {
        val Start = StartPosition(0, null)
    }
}

/**
 * The start position for a chapter of [pageCount] pages given its saved progress [p] (spec 5.4).
 * No progress, or a chapter that was read and saved at its last page, starts at the beginning.
 * Otherwise the saved page, clamped into the chapter (it may have shrunk on disk); the Webtoon
 * fraction belongs to the saved page, so it is kept only when the clamp did not change the page.
 */
fun startPositionFor(p: ProgressEntity?, pageCount: Int): StartPosition {
    if (p == null) return StartPosition.Start
    if (p.read && p.page >= pageCount - 1) return StartPosition.Start
    val page = p.page.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    return StartPosition(page, if (page == p.page) p.webtoonFraction else null)
}

/** One reading-position report: the chapter [key], its position and whether its end was reached. */
data class ProgressUpdate(
    val key: String,
    val title: String,
    val page: Int,
    val pageCount: Int,
    val webtoonFraction: Float?,
    val reachedEnd: Boolean,
)

/** Receives reading positions from the reader; implementations must be main-safe and non-blocking. */
fun interface ProgressSink {
    fun record(update: ProgressUpdate)
}
