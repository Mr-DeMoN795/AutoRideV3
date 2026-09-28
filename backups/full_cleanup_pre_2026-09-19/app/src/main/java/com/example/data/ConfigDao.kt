package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ConfigDao {
    @Query("SELECT * FROM click_configs ORDER BY id DESC")
    fun getAllConfigs(): Flow<List<ClickConfig>>

    @Query("SELECT * FROM click_configs WHERE id = :id")
    suspend fun getConfigById(id: Int): ClickConfig?

    @Query("SELECT * FROM click_configs WHERE isActive = 1 LIMIT 1")
    fun getActiveConfigFlow(): Flow<ClickConfig?>

    @Query("SELECT * FROM click_configs WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveConfig(): ClickConfig?

    @Query("SELECT * FROM click_targets WHERE configId = :configId ORDER BY orderIndex ASC")
    fun getTargetsForConfigFlow(configId: Int): Flow<List<ClickTarget>>

    @Query("SELECT * FROM click_targets WHERE configId = :configId ORDER BY orderIndex ASC")
    suspend fun getTargetsForConfig(configId: Int): List<ClickTarget>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConfig(config: ClickConfig): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTarget(target: ClickTarget): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTargets(targets: List<ClickTarget>)

    @Delete
    suspend fun deleteConfig(config: ClickConfig)

    @Query("DELETE FROM click_targets WHERE configId = :configId")
    suspend fun clearTargetsForConfig(configId: Int)

    @Query("UPDATE click_configs SET isActive = 0")
    suspend fun deactivateAll()

    @Query("UPDATE click_configs SET isActive = 1 WHERE id = :configId")
    suspend fun activateConfig(configId: Int)

    @Transaction
    suspend fun selectActiveConfig(configId: Int) {
        deactivateAll()
        activateConfig(configId)
    }
}
