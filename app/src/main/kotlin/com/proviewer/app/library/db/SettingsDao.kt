package com.proviewer.app.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Reading defaults and per-series overrides. The global row (id 0) holds the defaults and the
 * display filters; an overrides row is keyed by the series uri (or a loose file's own uri).
 */
@Dao
abstract class SettingsDao {

    @Query("SELECT * FROM global_settings WHERE id = 0")
    abstract fun global(): Flow<GlobalSettingsEntity?>

    @Query("SELECT * FROM global_settings WHERE id = 0")
    abstract suspend fun globalOnce(): GlobalSettingsEntity?

    @Upsert
    abstract suspend fun upsertGlobal(g: GlobalSettingsEntity)

    @Query("SELECT * FROM reading_settings WHERE `key` = :key")
    abstract fun overrides(key: String): Flow<ReadingSettingsEntity?>

    @Query("SELECT * FROM reading_settings WHERE `key` = :key")
    abstract suspend fun overridesOnce(key: String): ReadingSettingsEntity?

    @Upsert
    abstract suspend fun upsertOverrides(e: ReadingSettingsEntity)

    @Query("DELETE FROM reading_settings WHERE `key` = :key")
    abstract suspend fun clearOverrides(key: String)
}
