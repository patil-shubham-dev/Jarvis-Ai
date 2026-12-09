package com.jarvisai.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.jarvisai.app.data.local.dao.TaskHistoryDao
import com.jarvisai.app.data.models.TaskHistoryEntity
import com.jarvisai.app.utils.SecurePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local-only task history with 7-day retention.
 *
 * Screenshots are opt-in and only saved when the caller passes a bitmap the
 * accessibility layer already cleared as non-sensitive. Files live inside the
 * app's private storage and are deleted with their entry.
 */
@Singleton
class TaskHistoryRepository @Inject constructor(
    private val dao: TaskHistoryDao,
    @ApplicationContext private val context: Context
) {

    val entries: Flow<List<TaskHistoryEntity>> = flow {
        // Opening history also enforces retention and clears entries left
        // RUNNING by a crash or force-stop, without needing a new task.
        try {
            cleanupExpired()
            markStaleRunningFailed()
        } catch (e: Exception) {
            Log.w(TAG, "Could not run history maintenance", e)
        }
        emitAll(dao.observeAll())
    }

    fun isEnabled(): Boolean = SecurePrefs.isTaskHistoryEnabled(context)

    fun screenshotsEnabled(): Boolean = SecurePrefs.isTaskHistoryScreenshotsEnabled(context)

    suspend fun startTask(goal: String): Long? {
        if (!isEnabled()) return null
        return try {
            cleanupExpired()
            markStaleRunningFailed()
            dao.insert(
                TaskHistoryEntity(
                    goal = goal.take(MAX_GOAL_LENGTH),
                    status = TaskHistoryEntity.STATUS_RUNNING,
                    startedAt = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            // History must never break a task.
            Log.w(TAG, "Could not start task history entry", e)
            null
        }
    }

    suspend fun finishTask(id: Long?, status: String, stepCount: Int) {
        if (id == null || !isEnabled()) return
        try {
            dao.finish(id, status, System.currentTimeMillis(), stepCount)
        } catch (e: Exception) {
            Log.w(TAG, "Could not finish task history entry", e)
        }
    }

    /** Returns true when the screenshot was stored. */
    suspend fun attachScreenshot(id: Long?, bitmap: Bitmap?): Boolean {
        if (id == null || bitmap == null) return false
        if (!isEnabled() || !screenshotsEnabled()) return false

        return withContext(Dispatchers.IO) {
            try {
                val dir = File(context.filesDir, SCREENSHOT_DIR).apply { mkdirs() }
                val file = File(dir, "task_$id.png")
                val written = FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                if (!written) {
                    file.delete()
                    return@withContext false
                }
                dao.attachScreenshot(id, file.absolutePath)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Could not save task screenshot", e)
                false
            }
        }
    }

    suspend fun delete(entry: TaskHistoryEntity) {
        try {
            dao.deleteById(entry.id)
        } catch (e: Exception) {
            Log.w(TAG, "Could not delete task history entry", e)
            return
        }
        deleteScreenshot(entry.screenshotPath)
    }

    suspend fun clearAll() {
        val all = try {
            dao.getAll()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read task history for clear", e)
            return
        }
        try {
            dao.clearAll()
        } catch (e: Exception) {
            Log.w(TAG, "Could not clear task history", e)
            return
        }
        all.forEach { deleteScreenshot(it.screenshotPath) }
    }

    private suspend fun cleanupExpired() {
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        val expired = dao.getExpired(cutoff)
        expired.forEach { entry ->
            dao.deleteById(entry.id)
            deleteScreenshot(entry.screenshotPath)
        }
    }

    private suspend fun markStaleRunningFailed() {
        val now = System.currentTimeMillis()
        dao.failStaleRunning(
            runningStatus = TaskHistoryEntity.STATUS_RUNNING,
            failedStatus = TaskHistoryEntity.STATUS_FAILED,
            staleBefore = now - STALE_RUNNING_MS,
            now = now
        )
    }

    private suspend fun deleteScreenshot(path: String?) {
        if (path.isNullOrBlank()) return
        withContext(Dispatchers.IO) {
            try {
                val file = File(path)
                // Never delete outside the app's private storage.
                val root = context.filesDir.canonicalPath + File.separator
                if (file.canonicalPath.startsWith(root)) {
                    file.delete()
                }
                Unit
            } catch (e: Exception) {
                Log.w(TAG, "Could not delete task screenshot", e)
            }
        }
    }

    companion object {
        private const val TAG = "TaskHistory"
        private const val SCREENSHOT_DIR = "task_history"
        private const val MAX_GOAL_LENGTH = 500
        private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        private const val STALE_RUNNING_MS = 10L * 60 * 1000
    }
}
