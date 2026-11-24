package com.proviewer.app.library.scan

import com.proviewer.app.library.db.ChapterEntity
import com.proviewer.app.library.db.SeriesEntity

/**
 * What to write to bring a root's stored rows in line with a scan. [changedChapters] are chapters
 * that already existed but whose size or modification time changed (their covers must be redrawn).
 */
data class SyncPlan(
    val upsertSeries: List<SeriesEntity>,
    val upsertChapters: List<ChapterEntity>,
    val deleteSeries: List<String>,
    val deleteChapters: List<String>,
    val changedChapters: List<String>,
)

/**
 * Pure diff of [scanned] (everything found under [rootUri]) against the root's stored rows.
 * A chapter's `ordinal` is its index in the scanned series; its `pageCount` is carried over from
 * the stored row unless size or lastModified changed (then null). Stored series and chapters of
 * the root that were not scanned are listed for deletion; progress is never touched here.
 */
fun planSync(
    rootUri: String,
    scanned: List<ScannedSeries>,
    storedSeries: List<SeriesEntity>,
    storedChapters: List<ChapterEntity>,
): SyncPlan {
    val ownSeries = storedSeries.filter { it.rootUri == rootUri }
    val ownSeriesUris = ownSeries.mapTo(HashSet()) { it.uri }
    val ownChapters = storedChapters.filter { it.seriesUri in ownSeriesUris }
    val upserts = planUpserts(rootUri, scanned, ownChapters.associateBy { it.uri })
    val scannedSeriesUris = scanned.mapTo(HashSet()) { it.uri }
    val scannedChapterUris = scanned.flatMapTo(HashSet()) { s -> s.chapters.map { it.uri } }
    return upserts.copy(
        deleteSeries = ownSeries.filter { it.uri !in scannedSeriesUris }.map { it.uri },
        deleteChapters = ownChapters.filter { it.uri !in scannedChapterUris }.map { it.uri },
    )
}

/** The upsert half of [planSync] (empty delete lists), so a scanner can write one entry at a time. */
internal fun planUpserts(
    rootUri: String,
    scanned: List<ScannedSeries>,
    storedChapterByUri: Map<String, ChapterEntity>,
): SyncPlan {
    val series = ArrayList<SeriesEntity>(scanned.size)
    val chapters = ArrayList<ChapterEntity>()
    val changed = ArrayList<String>()
    for (s in scanned) {
        series += SeriesEntity(s.uri, rootUri, s.title, s.standalone, s.coverImageUri)
        s.chapters.forEachIndexed { index, c ->
            val stored = storedChapterByUri[c.uri]
            val unchanged = stored != null && stored.size == c.size && stored.lastModified == c.lastModified
            if (stored != null && !unchanged) changed += c.uri
            chapters += ChapterEntity(
                uri = c.uri,
                seriesUri = s.uri,
                title = c.title,
                ordinal = index,
                kind = c.kind,
                size = c.size,
                lastModified = c.lastModified,
                pageCount = if (unchanged) stored?.pageCount else null,
            )
        }
    }
    return SyncPlan(series, chapters, emptyList(), emptyList(), changed)
}
