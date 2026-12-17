package com.jarvisai.app.ui.activities

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvisai.app.BuildConfig
import com.jarvisai.app.R
import com.jarvisai.app.api.ModelDetector
import com.jarvisai.app.data.repository.TaskHistoryRepository
import com.jarvisai.app.databinding.ActivitySettingsBinding
import com.jarvisai.app.databinding.ItemSettingsToggleBinding
import com.jarvisai.app.utils.SecurePrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@AndroidEntryPoint
class SettingsActivity : AppCompatActivity() {

    @Inject lateinit var okHttpClient: OkHttpClient

    @Inject lateinit var taskHistory: TaskHistoryRepository

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var rowOverlay: ItemSettingsToggleBinding
    private lateinit var rowAccessibility: ItemSettingsToggleBinding
    private lateinit var rowTts: ItemSettingsToggleBinding
    private lateinit var rowBiometric: ItemSettingsToggleBinding
    private lateinit var rowTaskHistory: ItemSettingsToggleBinding
    private lateinit var rowHistoryScreenshots: ItemSettingsToggleBinding

    private var isInternalUpdate = false
    private var detectedProvider: ModelDetector.ProviderInfo? = null

    private val testClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.textSettingsVersion.text =
            getString(R.string.settings_version, BuildConfig.VERSION_NAME)

        rowOverlay = binding.rowOverlay
        rowAccessibility = binding.rowAccessibility
        rowTts = binding.rowTts
        rowBiometric = binding.rowBiometric
        rowTaskHistory = binding.rowTaskHistory
        rowHistoryScreenshots = binding.rowHistoryScreenshots

        setupToolbar()
        setupRowLabels()
        setupApiKeyAutoDetect()
        setupConfigActions()
        setupToggles()
        setupHistoryActions()
        loadSavedValues()
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
    }

    private fun setupRowLabels() {
        rowOverlay.apply {
            imgIcon.setImageResource(R.drawable.ic_overlay)
            textLabel.text = getString(R.string.settings_overlay_label)
            textSublabel.text = getString(R.string.settings_overlay_desc)
            textSublabel.visibility = View.VISIBLE
        }
        rowAccessibility.apply {
            imgIcon.setImageResource(R.drawable.ic_accessibility)
            textLabel.text = getString(R.string.settings_accessibility_label)
            textSublabel.text = getString(R.string.settings_accessibility_desc)
            textSublabel.visibility = View.VISIBLE
            textBadge.text = if (isAccessibilityEnabled()) "ACTIVE" else "OFF"
            textBadge.setTextColor(getColor(
                if (isAccessibilityEnabled()) R.color.good else R.color.muted
            ))
        }
        rowTts.apply {
            imgIcon.setImageResource(R.drawable.ic_speaker)
            textLabel.text = getString(R.string.settings_voice_label)
            textSublabel.text = getString(R.string.settings_voice_desc)
            textSublabel.visibility = View.VISIBLE
        }
        rowBiometric.apply {
            imgIcon.setImageResource(R.drawable.ic_fingerprint)
            textLabel.text = getString(R.string.settings_biometric_label)
            textSublabel.text = getString(R.string.settings_biometric_desc)
            textSublabel.visibility = View.VISIBLE
        }
        rowTaskHistory.apply {
            imgIcon.setImageResource(R.drawable.ic_history)
            textLabel.text = getString(R.string.settings_history_label)
            textSublabel.text = getString(R.string.settings_history_desc)
            textSublabel.visibility = View.VISIBLE
        }
        rowHistoryScreenshots.apply {
            imgIcon.setImageResource(R.drawable.ic_chat_bubble)
            textLabel.text = getString(R.string.settings_screenshots_label)
            textSublabel.text = getString(R.string.settings_screenshots_desc)
            textSublabel.visibility = View.VISIBLE
        }
    }

    private fun setupApiKeyAutoDetect() {
        binding.editApiKey.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val key = s?.toString()?.trim().orEmpty()
                if (key.isNotBlank()) {
                    detectedProvider = ModelDetector.detect(key)
                    updateProviderBadge()
                } else {
                    detectedProvider = null
                    binding.providerBadge.visibility = View.GONE
                    binding.testStatus.visibility = View.GONE
                }
            }
        })
    }

    private fun updateProviderBadge() {
        val provider = detectedProvider ?: return
        binding.providerBadge.visibility = View.VISIBLE

        binding.providerIcon.visibility = View.GONE
        binding.providerInitials.visibility = View.VISIBLE
        binding.providerInitials.text = provider.displayName.take(2).uppercase()
        // Provider identity is carried by the name, not by white text on a
        // brand fill: white fails 4.5:1 on most of those colors.
        binding.providerInitials.setTextColor(getColor(R.color.ink))
        binding.providerName.text = provider.displayName
    }

    private fun setupConfigActions() {
        binding.btnFetchModels.setOnClickListener { fetchModels() }
        binding.btnTestConnection.setOnClickListener { testConnection() }
        binding.btnSaveConfig.setOnClickListener {
            saveAllConfig()
            showToast(getString(R.string.settings_configuration_saved))
        }
        binding.btnViewLogs.setOnClickListener {
            showToast(getString(R.string.settings_debug_coming_soon))
        }
    }

    private fun fetchModels() {
        val apiKey = binding.editApiKey.text.toString().trim()
        if (apiKey.isBlank()) {
            binding.editApiKey.error = "Enter your API key first"
            return
        }

        val providerInfo = ModelDetector.detect(apiKey)
        val baseUrl = providerInfo.effectiveBaseUrl

        binding.btnFetchModels.isEnabled = false
        binding.btnFetchModels.text = "Loading models..."

        lifecycleScope.launch {
            val fetchedModels = withContext(Dispatchers.IO) {
                try {
                    val url = if (baseUrl.endsWith("/")) "${baseUrl}models" else "$baseUrl/models"
                    val request = Request.Builder()
                        .url(url)
                        .header(providerInfo.authHeaderName, providerInfo.authHeaderValue(apiKey))
                        .apply { providerInfo.extraHeaders.forEach { (k, v) -> header(k, v) } }
                        .build()

                    val response = testClient.newCall(request).execute()
                    val body = response.body?.string() ?: ""
                    if (!response.isSuccessful) return@withContext emptyList<String>()

                    val json = JSONObject(body)
                    val data = json.getJSONArray("data")
                    val list = mutableListOf<String>()
                    for (i in 0 until data.length()) {
                        list.add(data.getJSONObject(i).getString("id"))
                    }
                    list.sorted()
                } catch (e: Exception) {
                    emptyList<String>()
                }
            }

            binding.btnFetchModels.isEnabled = true
            binding.btnFetchModels.text = "Fetch Models"

            val chatModels = if (fetchedModels.isNotEmpty()) {
                fetchedModels.filter { ModelDetector.isReasoningModel(it) }.sorted()
            } else {
                providerInfo.models.filter { ModelDetector.isReasoningModel(it.id) }.map { it.id }.sorted()
            }
            // If every fetched model is a vision/media model, still let the user pick one.
            val modelsToDisplay = chatModels.ifEmpty { fetchedModels.sorted() }

            if (modelsToDisplay.isNotEmpty()) {
                val adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_dropdown_item_1line, modelsToDisplay)
                binding.spinnerModel.setAdapter(adapter)

                // Keep a previously saved model if the provider still offers it.
                val current = binding.spinnerModel.text?.toString()?.trim().orEmpty()
                val preferredPatterns = listOf(
                    "gpt-4o", "claude-3", "deepseek-chat", "nemotron-3.5-lightning",
                    "nemotron", "llama-3", "qwen", "kimi", "gemma", "glm", "mistral"
                )
                val bestModel = when {
                    current in modelsToDisplay -> current
                    else -> preferredPatterns.firstNotNullOfOrNull { pattern ->
                        modelsToDisplay.firstOrNull { it.contains(pattern, ignoreCase = true) }
                    } ?: modelsToDisplay.firstOrNull()
                }

                if (bestModel != null) {
                    binding.spinnerModel.setText(bestModel, false)
                }

                showToast("${providerInfo.displayName}: ${modelsToDisplay.size} models loaded")
            } else {
                showToast("No models found for this provider")
            }
        }
    }

    private fun testConnection() {
        val apiKey = binding.editApiKey.text.toString().trim()
        if (apiKey.isBlank()) {
            binding.editApiKey.error = "Enter your API key first"
            return
        }

        val providerInfo = ModelDetector.detect(apiKey)
        val baseUrl = providerInfo.effectiveBaseUrl.trimEnd('/')
        val model = binding.spinnerModel.text.toString().trim().ifEmpty { providerInfo.models.firstOrNull()?.id ?: "gpt-4o-mini" }

        binding.btnTestConnection.isEnabled = false
        binding.btnTestConnection.text = "Testing..."
        binding.testStatus.visibility = View.GONE

        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val url = if (providerInfo.provider == ModelDetector.Provider.ANTHROPIC) {
                        "$baseUrl/messages"
                    } else {
                        "$baseUrl/chat/completions"
                    }

                    val bodyJson = if (providerInfo.provider == ModelDetector.Provider.ANTHROPIC) {
                        JSONObject().apply {
                            put("model", model)
                            put("max_tokens", 10)
                            put("messages", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("role", "user")
                                    put("content", "Say 'ok'")
                                })
                            })
                        }
                    } else {
                        JSONObject().apply {
                            put("model", model)
                            put("max_tokens", 10)
                            put("messages", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("role", "user")
                                    put("content", "Say 'ok'")
                                })
                            })
                        }
                    }

                    val request = Request.Builder()
                        .url(url)
                        .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
                        .header(providerInfo.authHeaderName, providerInfo.authHeaderValue(apiKey))
                        .apply { providerInfo.extraHeaders.forEach { (k, v) -> header(k, v) } }
                        .build()

                    val response = testClient.newCall(request).execute()
                    val body = response.body?.string() ?: ""
                    Pair(response.isSuccessful, body.take(100))
                } catch (e: Exception) {
                    Pair(false, e.message ?: "Connection failed")
                }
            }

            binding.btnTestConnection.isEnabled = true
            binding.btnTestConnection.text = "Test Connection"
            binding.testStatus.visibility = View.VISIBLE

            if (result.first) {
                binding.testStatus.text = "Connected: ${providerInfo.displayName} ($model)"
                binding.testStatus.setTextColor(getColor(R.color.status_success))
                SecurePrefs.saveLastVerified(this@SettingsActivity, System.currentTimeMillis())
            } else {
                binding.testStatus.text = "Failed: ${result.second}"
                binding.testStatus.setTextColor(getColor(R.color.status_error))
            }
        }
    }

    private fun saveAllConfig() {
        val apiKey = binding.editApiKey.text.toString().trim()
        if (apiKey.isBlank()) {
            binding.editApiKey.error = "API key is required"
            showToast("Please enter your API key first")
            return
        }

        val providerInfo = ModelDetector.detect(apiKey)
        val baseUrl = providerInfo.effectiveBaseUrl
        val selectedModel = binding.spinnerModel.text.toString().trim()

        SecurePrefs.saveApiKey(this, apiKey)
        SecurePrefs.saveBaseUrl(this, baseUrl)
        SecurePrefs.saveProvider(this, providerInfo.provider.name)
        SecurePrefs.saveSelectedModel(this, selectedModel.ifBlank { ModelDetector.resolveModel(apiKey, null).id })

        showToast("Ready: ${providerInfo.displayName} $selectedModel")
    }

    private fun loadSavedValues() {
        val savedKey = SecurePrefs.getApiKey(this)
        binding.editApiKey.setText(savedKey)

        if (savedKey.isNotBlank()) {
            detectedProvider = ModelDetector.detect(savedKey)
            updateProviderBadge()
        }

        val savedModel = SecurePrefs.getSelectedModel(this)
        val fallbackModel = if (savedKey.isNotBlank()) {
            ModelDetector.resolveModel(savedKey, null).id
        } else {
            "gpt-4o-mini"
        }
        binding.spinnerModel.setText(savedModel?.ifBlank { fallbackModel } ?: fallbackModel, false)

        val lastVerified = SecurePrefs.getLastVerified(this)
        if (lastVerified > 0) {
            val minutes = (System.currentTimeMillis() - lastVerified) / 60000
            if (minutes < 60) {
                binding.testStatus.visibility = View.VISIBLE
                binding.testStatus.text = "Last verified ${minutes}m ago"
                binding.testStatus.setTextColor(getColor(R.color.status_success))
            }
        }

        isInternalUpdate = true
        rowTts.switchToggle.isChecked = SecurePrefs.isTtsEnabled(this)
        rowBiometric.switchToggle.isChecked = SecurePrefs.isBiometricEnabled(this)
        rowOverlay.switchToggle.isChecked = SecurePrefs.isOverlayEnabled(this) && Settings.canDrawOverlays(this)
        rowAccessibility.switchToggle.isChecked = isAccessibilityEnabled()
        rowTaskHistory.switchToggle.isChecked = SecurePrefs.isTaskHistoryEnabled(this)
        rowHistoryScreenshots.switchToggle.isChecked = SecurePrefs.isTaskHistoryScreenshotsEnabled(this)
        rowHistoryScreenshots.switchToggle.isEnabled = rowTaskHistory.switchToggle.isChecked
        isInternalUpdate = false
    }

    private fun setupToggles() {
        rowOverlay.switchToggle.setOnCheckedChangeListener { _, checked ->
            if (isInternalUpdate) return@setOnCheckedChangeListener
            if (checked && !Settings.canDrawOverlays(this)) {
                rowOverlay.switchToggle.isChecked = false
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                SecurePrefs.saveOverlayEnabled(this, checked)
                val intent = Intent(this, com.jarvisai.app.service.JarvisOverlayService::class.java)
                if (checked) startForegroundService(intent) else stopService(intent)
            }
        }

        rowAccessibility.root.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        rowTts.switchToggle.setOnCheckedChangeListener { _, checked ->
            if (!isInternalUpdate) SecurePrefs.saveTtsEnabled(this, checked)
        }
        rowBiometric.switchToggle.setOnCheckedChangeListener { _, checked ->
            if (!isInternalUpdate) SecurePrefs.saveBiometricEnabled(this, checked)
        }
        rowTaskHistory.switchToggle.setOnCheckedChangeListener { _, checked ->
            if (isInternalUpdate) return@setOnCheckedChangeListener
            SecurePrefs.saveTaskHistoryEnabled(this, checked)
            rowHistoryScreenshots.switchToggle.isEnabled = checked
        }
        rowHistoryScreenshots.switchToggle.setOnCheckedChangeListener { _, checked ->
            if (!isInternalUpdate) SecurePrefs.saveTaskHistoryScreenshotsEnabled(this, checked)
        }
    }

    private fun setupHistoryActions() {
        binding.btnViewHistory.setOnClickListener {
            startActivity(Intent(this, TaskHistoryActivity::class.java))
        }
        binding.btnClearHistory.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.settings_clear_history_title))
                .setMessage(getString(R.string.settings_clear_history_message))
                .setPositiveButton(getString(R.string.settings_clear_all)) { _, _ ->
                    lifecycleScope.launch {
                        taskHistory.clearAll()
                        showToast(getString(R.string.settings_history_cleared))
                    }
                }
                .setNegativeButton(getString(R.string.settings_cancel), null)
                .show()
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val service = "$packageName/com.jarvisai.app.service.JarvisAccessibilityService"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabledServices.split(':').any { it.equals(service, ignoreCase = true) }
    }

    private fun showToast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
