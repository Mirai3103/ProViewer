package com.proviewer.app.library.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.proviewer.app.library.scan.ChapterKind

/** A folder the user granted access to (a SAF tree). */
@Entity(tableName = "root")
data class RootEntity(
    @PrimaryKey val treeUri: String,
    val name: String,
    val available: Boolean,
    val addedAt: Long,
)

/** A series discovered under a root. A standalone series is a single loose archive. */
@Entity(
    tableName = "series",
    foreignKeys = [
        ForeignKey(
            entity = RootEntity::class,
            parentColumns = ["treeUri"],
            childColumns = ["rootUri"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("rootUri")],
)
data class SeriesEntity(
    @PrimaryKey val uri: String,
    val rootUri: String,
    val title: String,
    val standalone: Boolean,
    val coverImageUri: String?,
)

/** One readable chapter (archive or image folder) of a series. */
@Entity(
    tableName = "chapter",
    foreignKeys = [
        ForeignKey(
            entity = SeriesEntity::class,
            parentColumns = ["uri"],
            childColumns = ["seriesUri"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("seriesUri")],
)
data class ChapterEntity(
    @PrimaryKey val uri: String,
    val seriesUri: String,
    val title: String,
    val ordinal: Int,
    val kind: ChapterKind,
    val size: Long,
    val lastModified: Long,
    val pageCount: Int?,
)

/**
 * Reading position for a document uri. Deliberately has no foreign key: loose files opened
 * outside the library also have progress, and a rescan must not lose it.
 */
@Entity(tableName = "progress")
data class ProgressEntity(
    @PrimaryKey val uri: String,
    val title: String,
    val page: Int,
    val webtoonFraction: Float?,
    val read: Boolean,
    val updatedAt: Long,
)

/** One library grid cell: a series with chapter / read counts, derived in a single query. */
data class SeriesSummary(
    val uri: String,
    val title: String,
    val standalone: Boolean,
    val coverImageUri: String?,
    val rootAvailable: Boolean,
    val chapterCount: Int,
    val readCount: Int,
    val firstChapterUri: String?,
)

/** A chapter with its progress columns (all null when the chapter has no progress row). */
data class ChapterRow(
    @Embedded val chapter: ChapterEntity,
    val page: Int?,
    val read: Boolean?,
    val updatedAt: Long?,
)
