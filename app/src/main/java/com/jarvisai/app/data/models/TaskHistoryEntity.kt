package com.jarvisai.app.data.models

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local-only record of an autonomous task.
 *
 * Deliberately stores no screen content: only the user's goal, outcome,
 * timestamps, and step count. Screenshot storage is opt-in and handled by the
 * repository, which skips sensitive screens.
 */
@Entity(tableName = "task_history")
data class TaskHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goal: String,
    val status: String,
    val startedAt: Long,
    val finishedAt: Long = 0L,
    val stepCount: Int = 0,
    val screenshotPath: String? = null
) {
    companion object {
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_STOPPED = "STOPPED"
    }
}
