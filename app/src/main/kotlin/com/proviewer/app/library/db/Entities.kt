package com.proviewer.app.library.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.proviewer.app.library.LibrarySort
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.TapZones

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
    /** The document's page count as last reported by the reader; null for rows written before schema v2. */
    val pageCount: Int? = null,
)

/**
 * Reading-setting overrides of one series (or loose file), keyed by the series uri; a null field
 * means "follow the global default". No foreign key, like [ProgressEntity]: loose files have
 * overrides too. [LibraryDao.deleteSeries] and [LibraryDao.removeRoot] delete the rows by hand.
 */
@Entity(tableName = "reading_settings")
data class ReadingSettingsEntity(
    @PrimaryKey val key: String,
    val layout: LayoutChoice?,
    val direction: Direction?,
    val fit: FitMode?,
    val split: SplitChoice?,
    val shift: Boolean?,
)

/** The single row (id 0) of global reading defaults and display filters. */
@Entity(tableName = "global_settings")
data class GlobalSettingsEntity(
    @PrimaryKey val id: Int = 0,
    val layout: LayoutChoice,
    val direction: Direction,
    val fit: FitMode,
    val split: SplitChoice,
    val followSystemBrightness: Boolean,
    val brightness: Float,
    val warm: Boolean,
    val warmStrength: Float,
    val invert: Boolean,
    val grayscale: Boolean,
    @ColumnInfo(defaultValue = "Default") val tapZones: TapZones = TapZones.Default,
    @ColumnInfo(defaultValue = "0") val menuButton: Boolean = false,
    @ColumnInfo(defaultValue = "0") val tapHintShown: Boolean = false,
    @ColumnInfo(defaultValue = "Recent") val librarySort: LibrarySort = LibrarySort.Recent,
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
    /** The latest reading position over the series' chapters (`updatedAt > 0`); null when none, so "marked read" never counts. */
    val lastReadAt: Long? = null,
    /** The progress page of the first chapter by ordinal; null without a progress row. */
    val firstPage: Int? = null,
    /** The first chapter's page count: the chapter's own, else the one the reader reported. */
    val firstPageCount: Int? = null,
)

/** A chapter with its progress columns (all null when the chapter has no progress row). */
data class ChapterRow(
    @Embedded val chapter: ChapterEntity,
    val page: Int?,
    val read: Boolean?,
    val updatedAt: Long?,
)
