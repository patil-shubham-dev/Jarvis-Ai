package com.jarvisai.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.jarvisai.app.data.models.TaskHistoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskHistoryDao {

    @Insert
    suspend fun insert(entry: TaskHistoryEntity): Long

    @Query(
        """
        UPDATE task_history
        SET status = :status, finishedAt = :finishedAt, stepCount = :stepCount
        WHERE id = :id
        """
    )
    suspend fun finish(id: Long, status: String, finishedAt: Long, stepCount: Int)

    @Query("UPDATE task_history SET screenshotPath = :path WHERE id = :id")
    suspend fun attachScreenshot(id: Long, path: String)

    @Query("SELECT * FROM task_history ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<TaskHistoryEntity>>

    @Query(
        """
        SELECT * FROM task_history
        WHERE (finishedAt > 0 AND finishedAt < :cutoff)
           OR (finishedAt = 0 AND startedAt < :cutoff)
        """
    )
    suspend fun getExpired(cutoff: Long): List<TaskHistoryEntity>

    @Query(
        """
        UPDATE task_history
        SET status = :failedStatus, finishedAt = :now
        WHERE status = :runningStatus AND startedAt < :staleBefore
        """
    )
    suspend fun failStaleRunning(
        runningStatus: String,
        failedStatus: String,
        staleBefore: Long,
        now: Long
    )

    @Query("SELECT * FROM task_history")
    suspend fun getAll(): List<TaskHistoryEntity>

    @Query("DELETE FROM task_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM task_history")
    suspend fun clearAll()
}
