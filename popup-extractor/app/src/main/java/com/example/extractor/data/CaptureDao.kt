package com.example.extractor.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CaptureDao {
    @Query("SELECT * FROM captures ORDER BY timestampMs DESC")
    fun getAllCaptures(): Flow<List<CaptureEntity>>

    @Query("SELECT * FROM captures ORDER BY timestampMs DESC")
    suspend fun getAllCapturesOnce(): List<CaptureEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCapture(entity: CaptureEntity)

    @Query("DELETE FROM captures WHERE captureId = :captureId")
    suspend fun deleteById(captureId: String)

    @Query("DELETE FROM captures")
    suspend fun clearAll()
}
