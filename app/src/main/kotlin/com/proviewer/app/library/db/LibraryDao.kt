package com.proviewer.app.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Library structure: roots, series, chapters. All access is suspend / Flow (never main-thread). */
@Dao
abstract class LibraryDao {

    @Query("SELECT * FROM root ORDER BY addedAt")
    abstract fun roots(): Flow<List<RootEntity>>

    @Query("SELECT * FROM root ORDER BY addedAt")
    abstract suspend fun rootList(): List<RootEntity>

    @Upsert
    abstract suspend fun upsertRoot(root: RootEntity)

    @Query("UPDATE root SET available = :available WHERE treeUri = :treeUri")
    abstract suspend fun setRootAvailable(treeUri: String, available: Boolean)

    /** Removes the root; series and chapters go with it (cascade) and so does their progress. */
    @Transaction
    open suspend fun removeRoot(treeUri: String) {
        deleteProgressOfRoot(treeUri)
        deleteReadingSettingsOfRoot(treeUri)
        deleteRoot(treeUri)
    }

    @Query("DELETE FROM reading_settings WHERE `key` IN (SELECT uri FROM series WHERE rootUri = :treeUri)")
    protected abstract suspend fun deleteReadingSettingsOfRoot(treeUri: String)

    @Query(
        "DELETE FROM progress WHERE uri IN " +
            "(SELECT c.uri FROM chapter c JOIN series s ON c.seriesUri = s.uri WHERE s.rootUri = :treeUri)",
    )
    protected abstract suspend fun deleteProgressOfRoot(treeUri: String)

    @Query("DELETE FROM root WHERE treeUri = :treeUri")
    protected abstract suspend fun deleteRoot(treeUri: String)

    /** Unsorted: the UI sorts with its natural-order comparator. */
    @Query(SUMMARY_SELECT)
    abstract fun seriesSummaries(): Flow<List<SeriesSummary>>

    @Query("$SUMMARY_SELECT WHERE s.uri = :uri")
    abstract fun series(uri: String): Flow<SeriesSummary?>

    @Query(
        "SELECT c.*, p.page AS page, p.read AS read, p.updatedAt AS updatedAt " +
            "FROM chapter c LEFT JOIN progress p ON p.uri = c.uri " +
            "WHERE c.seriesUri = :seriesUri ORDER BY c.ordinal",
    )
    abstract fun chapterRows(seriesUri: String): Flow<List<ChapterRow>>

    @Query("SELECT * FROM chapter WHERE uri = :uri")
    abstract suspend fun chapter(uri: String): ChapterEntity?

    /** The chapter right after [ordinal] in the series, or null when it is the last one. */
    @Query("SELECT * FROM chapter WHERE seriesUri = :seriesUri AND ordinal > :ordinal ORDER BY ordinal LIMIT 1")
    abstract suspend fun nextChapter(seriesUri: String, ordinal: Int): ChapterEntity?

    /** The chapter right before [ordinal] in the series, or null when it is the first one. */
    @Query("SELECT * FROM chapter WHERE seriesUri = :seriesUri AND ordinal < :ordinal ORDER BY ordinal DESC LIMIT 1")
    abstract suspend fun previousChapter(seriesUri: String, ordinal: Int): ChapterEntity?

    @Query(
        "SELECT c.* FROM chapter c JOIN series s ON c.seriesUri = s.uri WHERE s.rootUri = :rootUri",
    )
    abstract suspend fun chaptersOfRoot(rootUri: String): List<ChapterEntity>

    @Query("SELECT * FROM series WHERE rootUri = :rootUri")
    abstract suspend fun seriesOfRoot(rootUri: String): List<SeriesEntity>

    /** Upserts series then chapters in one transaction (chapters reference their series). */
    @Transaction
    open suspend fun applyBatch(series: List<SeriesEntity>, chapters: List<ChapterEntity>) {
        upsertSeries(series)
        upsertChapters(chapters)
    }

    @Upsert
    protected abstract suspend fun upsertSeries(series: List<SeriesEntity>)

    @Upsert
    protected abstract suspend fun upsertChapters(chapters: List<ChapterEntity>)

    /** Deletes the chapter rows and their progress. */
    @Transaction
    open suspend fun deleteChapters(uris: List<String>) {
        uris.chunked(CHUNK).forEach { chunk ->
            deleteProgressByUris(chunk)
            deleteChapterRows(chunk)
        }
    }

    /**
     * Deletes the series (their chapters cascade) and the progress of those chapters. For a
     * standalone series the chapter uri is the loose archive itself, which this also covers. The
     * series' reading-setting overrides (keyed by the series uri) go too.
     */
    @Transaction
    open suspend fun deleteSeries(uris: List<String>) {
        uris.chunked(CHUNK).forEach { chunk ->
            deleteProgressOfSeries(chunk)
            deleteReadingSettings(chunk)
            deleteSeriesRows(chunk)
        }
    }

    @Query("DELETE FROM progress WHERE uri IN (:uris)")
    protected abstract suspend fun deleteProgressByUris(uris: List<String>)

    @Query("DELETE FROM chapter WHERE uri IN (:uris)")
    protected abstract suspend fun deleteChapterRows(uris: List<String>)

    @Query("DELETE FROM progress WHERE uri IN (SELECT uri FROM chapter WHERE seriesUri IN (:seriesUris))")
    protected abstract suspend fun deleteProgressOfSeries(seriesUris: List<String>)

    @Query("DELETE FROM reading_settings WHERE `key` IN (:keys)")
    protected abstract suspend fun deleteReadingSettings(keys: List<String>)

    @Query("DELETE FROM series WHERE uri IN (:uris)")
    protected abstract suspend fun deleteSeriesRows(uris: List<String>)

    @Query("UPDATE chapter SET pageCount = :count WHERE uri = :uri")
    abstract suspend fun setPageCount(uri: String, count: Int)

    private companion object {
        // minSdk 29 devices may ship SQLite < 3.32, whose bound-variable limit is 999; 500 is safe.
        const val CHUNK = 500

        const val SUMMARY_SELECT =
            "SELECT s.uri AS uri, s.title AS title, s.standalone AS standalone, " +
                "s.coverImageUri AS coverImageUri, r.available AS rootAvailable, " +
                "(SELECT COUNT(*) FROM chapter c WHERE c.seriesUri = s.uri) AS chapterCount, " +
                "(SELECT COUNT(*) FROM chapter c JOIN progress p ON p.uri = c.uri " +
                "WHERE c.seriesUri = s.uri AND p.read = 1) AS readCount, " +
                "(SELECT c.uri FROM chapter c WHERE c.seriesUri = s.uri ORDER BY c.ordinal LIMIT 1) " +
                "AS firstChapterUri, " +
                "(SELECT MAX(p.updatedAt) FROM chapter c JOIN progress p ON p.uri = c.uri " +
                "WHERE c.seriesUri = s.uri AND p.updatedAt > 0) AS lastReadAt, " +
                "(SELECT p.page FROM chapter c LEFT JOIN progress p ON p.uri = c.uri " +
                "WHERE c.seriesUri = s.uri ORDER BY c.ordinal LIMIT 1) AS firstPage, " +
                "(SELECT COALESCE(c.pageCount, p.pageCount) FROM chapter c LEFT JOIN progress p ON p.uri = c.uri " +
                "WHERE c.seriesUri = s.uri ORDER BY c.ordinal LIMIT 1) AS firstPageCount " +
                "FROM series s JOIN root r ON r.treeUri = s.rootUri"
    }
}
