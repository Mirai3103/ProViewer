package com.proviewer.app.library.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.proviewer.app.library.LibrarySort
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.reader.Direction
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.LayoutChoice
import com.proviewer.app.reader.SplitChoice
import com.proviewer.app.reader.TapZones

/** Stores [ChapterKind] and the reading-setting and tap-zone enums by name so reordering never corrupts existing rows. */
class LibraryConverters {
    @TypeConverter
    fun chapterKindToString(kind: ChapterKind): String = kind.name

    @TypeConverter
    fun stringToChapterKind(name: String): ChapterKind = ChapterKind.valueOf(name)

    @TypeConverter
    fun layoutToString(v: LayoutChoice?): String? = v?.name

    @TypeConverter
    fun stringToLayout(name: String?): LayoutChoice? = name?.let(LayoutChoice::valueOf)

    @TypeConverter
    fun directionToString(v: Direction?): String? = v?.name

    @TypeConverter
    fun stringToDirection(name: String?): Direction? = name?.let(Direction::valueOf)

    @TypeConverter
    fun fitToString(v: FitMode?): String? = v?.name

    @TypeConverter
    fun stringToFit(name: String?): FitMode? = name?.let(FitMode::valueOf)

    @TypeConverter
    fun splitToString(v: SplitChoice?): String? = v?.name

    @TypeConverter
    fun stringToSplit(name: String?): SplitChoice? = name?.let(SplitChoice::valueOf)

    @TypeConverter
    fun tapZonesToString(v: TapZones?): String? = v?.name

    @TypeConverter
    fun stringToTapZones(name: String?): TapZones? = name?.let(TapZones::valueOf)

    @TypeConverter
    fun librarySortToString(v: LibrarySort?): String? = v?.name

    @TypeConverter
    fun stringToLibrarySort(name: String?): LibrarySort? = name?.let(LibrarySort::valueOf)
}

@Database(
    entities = [
        RootEntity::class, SeriesEntity::class, ChapterEntity::class, ProgressEntity::class,
        ReadingSettingsEntity::class, GlobalSettingsEntity::class,
    ],
    version = 4,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
@TypeConverters(LibraryConverters::class)
abstract class LibraryDb : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun progressDao(): ProgressDao
    abstract fun settingsDao(): SettingsDao
}
