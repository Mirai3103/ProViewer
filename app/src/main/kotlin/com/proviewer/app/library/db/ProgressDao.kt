package com.proviewer.app.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Reading progress. `updatedAt` drives "Continue reading" ([latest]); rows with `updatedAt = 0`
 * (created only by [setRead] from a list) are not positions and are ignored by [latest] and
 * [latestInSeries].
 */
@Dao
abstract class ProgressDao {

    @Upsert
    abstract suspend fun upsert(p: ProgressEntity)

    @Query("SELECT * FROM progress WHERE uri = :uri")
    abstract suspend fun get(uri: String): ProgressEntity?

    @Query("SELECT * FROM progress WHERE updatedAt > 0 ORDER BY updatedAt DESC LIMIT 1")
    abstract fun latest(): Flow<ProgressEntity?>

    @Query(
        "SELECT p.* FROM progress p JOIN chapter c ON c.uri = p.uri " +
            "WHERE c.seriesUri = :seriesUri AND p.updatedAt > 0 ORDER BY p.updatedAt DESC LIMIT 1",
    )
    abstract fun latestInSeries(seriesUri: String): Flow<ProgressEntity?>

    /**
     * Sets the read flag only; page, fraction and `updatedAt` of an existing row are untouched.
     * When no row exists one is inserted at page 0 titled after the chapter (or the uri when it
     * is not a library chapter) with `updatedAt = 0`, so marking read from a list never hijacks
     * "Continue reading".
     */
    @Transaction
    open suspend fun setRead(uri: String, read: Boolean) {
        if (updateRead(uri, read) == 0) {
            val title = chapterTitle(uri) ?: uri
            upsert(
                ProgressEntity(
                    uri = uri, title = title, page = 0, webtoonFraction = null,
                    read = read, updatedAt = 0L,
                ),
            )
        }
    }

    /**
     * Writes a reading position in one transaction: the stored read flag is kept and set when
     * [reachedEnd], so a concurrent mark-unread cannot be overwritten with a stale flag. The
     * [pageCount] lets Continue reading decide "finished" for a loose file (it has no chapter row).
     */
    @Transaction
    open suspend fun upsertKeepingRead(
        uri: String,
        title: String,
        page: Int,
        webtoonFraction: Float?,
        reachedEnd: Boolean,
        updatedAt: Long,
        pageCount: Int?,
    ) {
        val previous = get(uri)
        upsert(
            ProgressEntity(
                uri = uri, title = title, page = page, webtoonFraction = webtoonFraction,
                read = previous?.read == true || reachedEnd, updatedAt = updatedAt,
                pageCount = pageCount ?: previous?.pageCount,
            ),
        )
    }

    /** Clears the read flag and rewinds to page 0; `updatedAt` is left alone. */
    @Query("UPDATE progress SET read = 0, page = 0, webtoonFraction = NULL WHERE uri = :uri")
    abstract suspend fun markUnread(uri: String)

    @Query("UPDATE progress SET read = :read WHERE uri = :uri")
    protected abstract suspend fun updateRead(uri: String, read: Boolean): Int

    @Query("SELECT title FROM chapter WHERE uri = :uri")
    protected abstract suspend fun chapterTitle(uri: String): String?
}
