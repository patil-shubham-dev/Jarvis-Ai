package com.jarvisai.app.ui.activities

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jarvisai.app.R
import com.jarvisai.app.data.models.TaskHistoryEntity
import com.jarvisai.app.databinding.ItemTaskHistoryBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TaskHistoryAdapter(
    private val scope: CoroutineScope,
    private val onDelete: (TaskHistoryEntity) -> Unit
) : ListAdapter<TaskHistoryEntity, TaskHistoryAdapter.Holder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemTaskHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return Holder(binding, scope)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = getItem(position)
        holder.bind(entry, onDelete)
    }

    override fun onViewRecycled(holder: Holder) {
        holder.recycle()
        super.onViewRecycled(holder)
    }

    class Holder(
        private val binding: ItemTaskHistoryBinding,
        private val scope: CoroutineScope
    ) : RecyclerView.ViewHolder(binding.root) {

        private var thumbJob: Job? = null

        fun bind(entry: TaskHistoryEntity, onDelete: (TaskHistoryEntity) -> Unit) {
            binding.textGoal.text = entry.goal
            binding.textMeta.text = buildString {
                append(formatTime(entry.finishedAt.takeIf { it > 0 } ?: entry.startedAt))
                append(" · ")
                append("${entry.stepCount} step${if (entry.stepCount == 1) "" else "s"}")
            }

            val (label, colorRes) = when (entry.status) {
                TaskHistoryEntity.STATUS_COMPLETED -> "Done" to R.color.good
                TaskHistoryEntity.STATUS_RUNNING -> "Running" to R.color.accent
                TaskHistoryEntity.STATUS_STOPPED -> "Stopped" to R.color.warn
                else -> "Failed" to R.color.bad
            }
            val statusColor = ContextCompat.getColor(binding.root.context, colorRes)
            binding.textStatus.text = label
            binding.textStatus.setTextColor(statusColor)
            binding.statusDot.backgroundTintList = ColorStateList.valueOf(statusColor)
            binding.btnDelete.setOnClickListener { onDelete(entry) }

            thumbJob?.cancel()
            binding.imageScreenshot.isVisible = false
            binding.imageScreenshot.setImageDrawable(null)
            val path = entry.screenshotPath
            if (!path.isNullOrBlank()) {
                thumbJob = scope.launch {
                    val bitmap = ScreenshotThumbs.load(path) ?: return@launch
                    binding.imageScreenshot.setImageBitmap(bitmap)
                    binding.imageScreenshot.isVisible = true
                }
            }
        }

        fun recycle() {
            thumbJob?.cancel()
            thumbJob = null
        }

        private fun formatTime(millis: Long): String =
            SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()).format(Date(millis))
    }

    /**
     * Small thumbnail cache so scrolling does not re-decode full screenshots.
     * The cache holds eight downsampled bitmaps (roughly 5 MB worst case).
     */
    private object ScreenshotThumbs {
        private val cache = object : LruCache<String, Bitmap>(8) {
            override fun sizeOf(key: String, value: Bitmap): Int = 1
        }

        suspend fun load(path: String): Bitmap? = withContext(Dispatchers.IO) {
            cache.get(path) ?: runCatching {
                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeFile(path, options)
            }.getOrNull()?.also { cache.put(path, it) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<TaskHistoryEntity>() {
        override fun areItemsTheSame(oldItem: TaskHistoryEntity, newItem: TaskHistoryEntity) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: TaskHistoryEntity, newItem: TaskHistoryEntity) =
            oldItem == newItem
    }
}
