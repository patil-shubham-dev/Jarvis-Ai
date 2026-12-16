package com.jarvisai.app.ui.activities

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.speech.RecognizerIntent
import android.animation.ValueAnimator
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.jarvisai.app.R
import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.core.skills.ExecutionTracker
import com.jarvisai.app.databinding.ActivityMainBinding
import com.jarvisai.app.ui.task.TaskStripStateMapper
import com.jarvisai.app.utils.SecurePrefs
import com.jarvisai.app.viewmodel.ChatViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: ChatViewModel by viewModels()

    @Inject
    lateinit var taskControl: TaskControl

    @Inject
    lateinit var executionTracker: ExecutionTracker

    private lateinit var adapter: ChatAdapter
    private lateinit var historyAdapter: HistoryAdapter
    private var messageCount = 0
    private var isLoading = false
    private var taskActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        setupUI()
        observeState()

        if (savedInstanceState == null) {
            viewModel.startFreshChatForLaunch()
        }

        requestNotificationPermissionIfNeeded()

        handleIntent(intent)

        if (SecurePrefs.isFirstLaunch(this)) {
            com.jarvisai.app.ui.onboarding.OnboardingBottomSheet().show(
                supportFragmentManager, "onboarding"
            )
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("WAKE_WORD_TRIGGERED", false) == true) {
            startVoiceInput()
        }
    }

    private fun setupUI() {
        binding.btnMenu.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
        
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        setupMemoryDashboard()

        // Adapter setup
        adapter = ChatAdapter()
        binding.recyclerMessages.apply {
            this.adapter = this@MainActivity.adapter
            layoutManager = LinearLayoutManager(this@MainActivity).apply {
                stackFromEnd = true
            }
        }

        historyAdapter = HistoryAdapter { session ->
            viewModel.loadSession(session.id)
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        }

        // Sidebar Header bindings
        val headerView = binding.navigationContainer.findViewById<android.view.View>(com.jarvisai.app.R.id.sidebarHeader)
        headerView?.findViewById<android.view.View>(com.jarvisai.app.R.id.btnSidebarNewChat)?.setOnClickListener {
            startNewChat()
        }
        binding.recyclerHistory.apply {
            adapter = historyAdapter
            layoutManager = LinearLayoutManager(this@MainActivity)
        }

        // Input setup
        binding.btnSend.setOnClickListener { sendMessage() }
        binding.btnMic.setOnClickListener { startVoiceInput() }
        binding.editMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage(); true
            } else false
        }
        binding.editMessage.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateSendEnabled()
        })
        binding.btnComposerStop.setOnClickListener { taskControl.requestStop() }
        binding.taskStrip.onStopClick = { taskControl.requestStop() }
        binding.taskStrip.onPauseClick = {
            if (taskControl.state.value == TaskControl.State.PAUSED) {
                taskControl.resumeTask()
            } else {
                taskControl.requestPause("Paused by you")
            }
        }
        setupEmptyState()
        updateSendEnabled()
    }

    private fun setupEmptyState() {
        val empty = binding.emptyState
        empty.suggestionWhatsapp.setOnClickListener {
            fillComposer(getString(R.string.chat_suggest_whatsapp_prompt))
        }
        empty.suggestionSettings.setOnClickListener {
            fillComposer(getString(R.string.chat_suggest_settings_prompt))
        }
        empty.suggestionSpotify.setOnClickListener {
            fillComposer(getString(R.string.chat_suggest_spotify_prompt))
        }
        empty.suggestionWhatsapp.contentDescription =
            getString(R.string.chat_suggest_whatsapp_title) + ". " +
                getString(R.string.chat_suggest_whatsapp_sub)
        empty.suggestionSettings.contentDescription =
            getString(R.string.chat_suggest_settings_title) + ". " +
                getString(R.string.chat_suggest_settings_sub)
        empty.suggestionSpotify.contentDescription =
            getString(R.string.chat_suggest_spotify_title) + ". " +
                getString(R.string.chat_suggest_spotify_sub)
    }

    private fun fillComposer(text: String) {
        binding.editMessage.setText(text)
        binding.editMessage.setSelection(text.length)
        binding.editMessage.requestFocus()
    }

    private fun updateSendEnabled() {
        val hasText = binding.editMessage.text?.isNotBlank() == true
        binding.btnSend.isEnabled = hasText && !isLoading
        binding.btnSend.alpha = if (binding.btnSend.isEnabled) 1f else 0.4f
    }

    private fun updateEmptyState() {
        binding.emptyState.root.isVisible = messageCount == 0 && !taskActive
    }

    private fun setupMemoryDashboard() {
        val modules = listOf(
            MemoryModuleAdapter.MemoryModule("CORE IDENTITY", "Who you are"),
            MemoryModuleAdapter.MemoryModule("SOCIAL GRAPH", "People & history"),
            MemoryModuleAdapter.MemoryModule("BEHAVIORAL INTELLIGENCE", "Patterns & habits"),
            MemoryModuleAdapter.MemoryModule("KNOWLEDGE BASE", "What you know"),
            MemoryModuleAdapter.MemoryModule("MEMORY TIMELINE", "Life history"),
            MemoryModuleAdapter.MemoryModule("PREFERENCES ENGINE", "Likes & dislikes"),
            MemoryModuleAdapter.MemoryModule("LIFE OPERATIONS", "Execution"),
            MemoryModuleAdapter.MemoryModule("COMMUNICATIONS", "Conversations"),
            MemoryModuleAdapter.MemoryModule("DIGITAL FOOTPRINT", "Online behavior"),
            MemoryModuleAdapter.MemoryModule("DECISION ENGINE", "Thinking model"),
            MemoryModuleAdapter.MemoryModule("HEALTH PROFILE", "Stats & vitals"),
            MemoryModuleAdapter.MemoryModule("FINANCIAL SYSTEM", "Budget & logic"),
            MemoryModuleAdapter.MemoryModule("SECURITY VAULT", "Encrypted assets"),
            MemoryModuleAdapter.MemoryModule("LEARNING ENGINE", "Self-improvement"),
            MemoryModuleAdapter.MemoryModule("CONTEXT ENGINE", "Real-time brain"),
            MemoryModuleAdapter.MemoryModule("SYSTEM LOGS", "Debug logs")
        )

        val memoryAdapter = MemoryModuleAdapter(modules) { module ->
            android.widget.Toast.makeText(this, "Module ${module.name} active", android.widget.Toast.LENGTH_SHORT).show()
        }

        binding.recyclerMemoryModules.apply {
            adapter = memoryAdapter
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@MainActivity)
        }

        // Click on title to show/hide dashboard
        binding.textTitle.setOnClickListener {
            toggleMemoryDashboard()
        }
    }

    private var isDashboardVisible = false
    private fun toggleMemoryDashboard() {
        isDashboardVisible = !isDashboardVisible
        val targetY = if (isDashboardVisible) 0f else binding.cardMemoryDashboard.height.toFloat() + 100f
        if (ValueAnimator.areAnimatorsEnabled()) {
            binding.cardMemoryDashboard.animate().translationY(targetY).setDuration(500).start()
        } else {
            binding.cardMemoryDashboard.translationY = targetY
        }
    }

    private fun captureAndAnalyzeScreen() {
        val bitmap = getScreenBitmap()
        if (bitmap != null) {
            val base64 = bitmapToBase64(bitmap)
            viewModel.analyzeScreen(base64)
            android.widget.Toast.makeText(this, "Screen Captured! Analyzing...", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun getScreenBitmap(): android.graphics.Bitmap? {
        val window = window ?: return null
        val view = window.decorView.rootView
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        val locationOfViewInWindow = IntArray(2)
        view.getLocationInWindow(locationOfViewInWindow)
        
        try {
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            val latch = java.util.concurrent.CountDownLatch(1)
            var success = false
            
            android.view.PixelCopy.request(
                window,
                android.graphics.Rect(
                    locationOfViewInWindow[0],
                    locationOfViewInWindow[1],
                    locationOfViewInWindow[0] + view.width,
                    locationOfViewInWindow[1] + view.height
                ),
                bitmap,
                { copyResult ->
                    success = copyResult == android.view.PixelCopy.SUCCESS
                    latch.countDown()
                },
                handler
            )
            
            latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
            return if (success) bitmap else null
        } catch (e: Exception) {
            Log.e("MainActivity", "PixelCopy failed", e)
            return null
        }
    }

    private fun bitmapToBase64(bitmap: android.graphics.Bitmap): String {
        val byteArrayOutputStream = java.io.ByteArrayOutputStream()
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, byteArrayOutputStream)
        val byteArray = byteArrayOutputStream.toByteArray()
        return android.util.Base64.encodeToString(byteArray, android.util.Base64.DEFAULT)
    }

    private fun sendMessage() {
        if (taskControl.isTaskRunning()) return
        val text = binding.editMessage.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        binding.editMessage.text?.clear()
        viewModel.sendMessage(text)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Observe Messages
                launch {
                    viewModel.messages.collect { messages ->
                        messageCount = messages.size
                        adapter.submitList(messages)
                        updateEmptyState()
                        if (messages.isNotEmpty()) {
                            binding.recyclerMessages.post {
                                binding.recyclerMessages.smoothScrollToPosition(messages.size - 1)
                            }
                        }
                    }
                }
                // Observe Loading/Streaming
                launch {
                    viewModel.isLoading.collect { loading ->
                        isLoading = loading
                        updateSendEnabled()
                    }
                }
                // One task state feeds the strip and the composer.
                launch {
                    combine(
                        taskControl.state,
                        taskControl.pauseReason,
                        executionTracker.state
                    ) { control, reason, tracker ->
                        TaskStripStateMapper.map(
                            tracker,
                            control,
                            reason,
                            taskControl.isStopRequested()
                        )
                    }.collect { state ->
                        binding.taskStrip.render(state)
                        taskActive = state.isActive
                        binding.composerWorking.isVisible = taskActive
                        binding.composerRow.isVisible = !taskActive
                        binding.btnComposerStop.isVisible = state.canStop
                        binding.textComposerWorking.setText(
                            if (state.phase == com.jarvisai.app.ui.task.TaskPhase.STOPPING) {
                                R.string.chat_stopping
                            } else {
                                R.string.chat_working
                            }
                        )
                        updateEmptyState()
                    }
                }
                // Observe History Sessions in Sidebar
                launch {
                    viewModel.sessions.collect { sessions ->
                        historyAdapter.submitList(sessions)
                    }
                }
            }
        }
    }

    private fun startNewChat() {
        viewModel.startNewChat()
        binding.drawerLayout.closeDrawer(GravityCompat.START)
        binding.editMessage.requestFocus()
    }

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Jarvis...")
        }
        speechLauncher.launch(intent)
    }

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return@registerForActivityResult
        binding.editMessage.setText(spokenText)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                android.widget.Toast.makeText(
                    this,
                    "Enable notifications so Jarvis can send reminders and task updates.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

    private fun requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onResume() {
        super.onResume()
        checkAccessibilityStatus()
        updateStatus()
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as android.view.accessibility.AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_GENERIC)
        for (service in enabledServices) {
            if (service.resolveInfo.serviceInfo.packageName == packageName &&
                service.resolveInfo.serviceInfo.name == com.jarvisai.app.service.JarvisAccessibilityService::class.java.name) {
                return true
            }
        }
        return false
    }

    private fun checkAccessibilityStatus() {
        val isEnabled = isAccessibilityServiceEnabled()
        val hasInstance = com.jarvisai.app.service.JarvisAccessibilityService.instance != null
        
        if (!isEnabled || !hasInstance) {
            val msg = if (!isEnabled) "Accessibility Service is DISABLED in settings." 
                      else "Service is enabled but not responding. Please toggle it OFF and ON."
            
            com.google.android.material.snackbar.Snackbar.make(
                binding.root,
                msg,
                com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE
            ).setAction("FIX NOW") {
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }.show()
        }
    }

    private fun updateStatus() {
        binding.textTitle.text = getString(R.string.chat_wordmark)
        val provider = SecurePrefs.getProvider(this)
        val hasProvider = provider.isNotEmpty() && provider != "UNKNOWN"
        val accessibilityReady = isAccessibilityServiceEnabled() &&
            com.jarvisai.app.service.JarvisAccessibilityService.instance != null

        val label: Int
        val dotColor: Int
        when {
            !hasProvider -> {
                label = R.string.chat_state_offline
                dotColor = R.color.warn
            }
            !accessibilityReady -> {
                label = R.string.chat_state_setup
                dotColor = R.color.warn
            }
            else -> {
                label = R.string.chat_state_ready
                dotColor = R.color.good
            }
        }
        binding.textState.setText(label)
        binding.viewStateDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, dotColor)
        )
    }
}
