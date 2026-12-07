package com.proviewer.app.library

import com.proviewer.app.library.db.SeriesSummary
import com.proviewer.app.library.scan.NaturalOrder

/** How the library grid is ordered: the most recently read series first, or by name. Stored by name. */
enum class LibrarySort { Recent, Name }

private val byTitle: Comparator<SeriesSummary> = compareBy(NaturalOrder) { it.title }

/**
 * [all] in the order of [sort]. `Name` is the natural order of the titles. `Recent` puts the series
 * that have a reading position first, the latest first; ties, and the series never read, follow in
 * natural title order (a library with no reading at all is plain name order).
 */
fun sortSeries(all: List<SeriesSummary>, sort: LibrarySort): List<SeriesSummary> = when (sort) {
    LibrarySort.Name -> all.sortedWith(byTitle)
    LibrarySort.Recent -> all.sortedWith(
        compareByDescending<SeriesSummary, Long?>(nullsFirst(naturalOrder())) { it.lastReadAt }.then(byTitle),
    )
}

/**
 * The fill of a tile's progress bar, or null when it shows none. A series: chapters read over
 * chapters. A standalone book: `1f` once read, else its one chapter's `(page + 1) / pageCount`
 * (none at the first page or while the count is unknown).
 */
fun tileProgress(s: SeriesSummary): Float? {
    if (!s.standalone) {
        return if (s.chapterCount == 0 || s.readCount == 0) null else (s.readCount.toFloat() / s.chapterCount).coerceIn(0f, 1f)
    }
    if (s.readCount >= 1) return 1f
    val page = s.firstPage ?: return null
    val count = s.firstPageCount ?: return null
    if (page <= 0 || count <= 0) return null
    return ((page + 1).toFloat() / count).coerceIn(0f, 1f)
}
