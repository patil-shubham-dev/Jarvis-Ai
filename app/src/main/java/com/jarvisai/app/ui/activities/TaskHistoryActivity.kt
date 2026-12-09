package com.jarvisai.app.ui.activities

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.jarvisai.app.data.models.TaskHistoryEntity
import com.jarvisai.app.data.repository.TaskHistoryRepository
import com.jarvisai.app.databinding.ActivityTaskHistoryBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class TaskHistoryActivity : AppCompatActivity() {

    @Inject
    lateinit var repository: TaskHistoryRepository

    private lateinit var binding: ActivityTaskHistoryBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTaskHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }

        val adapter = TaskHistoryAdapter(lifecycleScope) { entry -> confirmDelete(entry) }
        binding.recyclerHistory.layoutManager = LinearLayoutManager(this)
        binding.recyclerHistory.adapter = adapter

        lifecycleScope.launch {
            repository.entries.collect { entries ->
                adapter.submitList(entries)
                binding.textEmpty.isVisible = entries.isEmpty()
                binding.btnClearAll.isEnabled = entries.isNotEmpty()
            }
        }

        binding.btnClearAll.setOnClickListener { confirmClearAll() }
    }

    private fun confirmDelete(entry: TaskHistoryEntity) {
        AlertDialog.Builder(this)
            .setTitle("Delete this task?")
            .setMessage("The record and any saved screenshot are deleted from this device.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch { repository.delete(entry) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle("Clear all task history?")
            .setMessage("Every saved task and screenshot will be deleted. This cannot be undone.")
            .setPositiveButton("Clear all") { _, _ ->
                lifecycleScope.launch { repository.clearAll() }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
