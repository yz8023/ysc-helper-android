package com.ysc.helper.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScanHistoryDao {

    @Query("SELECT * FROM scan_history ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<ScanHistoryEntity>>

    @Query("SELECT * FROM scan_history ORDER BY timestamp DESC")
    suspend fun getAllSnapshotEntities(): List<ScanHistoryEntity>

    @Query("SELECT * FROM scan_history WHERE recordType = :type ORDER BY timestamp DESC LIMIT 1")
    suspend fun getLatestByType(type: String): ScanHistoryEntity?

    @Query("SELECT * FROM scan_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScanHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScanHistoryEntity): Long

    @Query("DELETE FROM scan_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM scan_history")
    suspend fun deleteAll()

    @Query("SELECT * FROM scan_history ORDER BY timestamp DESC LIMIT -1 OFFSET :keepCount")
    suspend fun getOverflowRecords(keepCount: Int = 30): List<ScanHistoryEntity>
}
