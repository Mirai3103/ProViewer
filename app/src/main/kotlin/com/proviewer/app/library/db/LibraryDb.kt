package com.proviewer.app.library.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.proviewer.app.library.scan.ChapterKind

/** Stores [ChapterKind] by name so reordering the enum never corrupts existing rows. */
class LibraryConverters {
    @TypeConverter
    fun chapterKindToString(kind: ChapterKind): String = kind.name

    @TypeConverter
    fun stringToChapterKind(name: String): ChapterKind = ChapterKind.valueOf(name)
}

@Database(
    entities = [RootEntity::class, SeriesEntity::class, ChapterEntity::class, ProgressEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(LibraryConverters::class)
abstract class LibraryDb : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun progressDao(): ProgressDao
}
