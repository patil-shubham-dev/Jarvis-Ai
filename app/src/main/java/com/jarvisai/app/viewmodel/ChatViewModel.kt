package com.jarvisai.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jarvisai.app.data.models.ChatMessage
import com.jarvisai.app.data.models.MessageRole
import com.jarvisai.app.data.repository.ChatRepository
import com.jarvisai.app.utils.SecurePrefs
import com.jarvisai.app.core.voice.VoiceEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val application: Application,
    private val repository: ChatRepository,
    private val voiceEngine: VoiceEngine,
    private val skillManager: com.jarvisai.app.core.skills.SkillManager
) : ViewModel() {

    init {
        observeStatusUpdates()
    }

    private fun observeStatusUpdates() {
        viewModelScope.launch {
            skillManager.statusFlow.collect { status: String ->
                saveStatusMessage(status)
            }
        }
    }

    private suspend fun saveStatusMessage(status: String) {
        repository.saveMessage(
            ChatMessage(
                sessionId = _activeSessionId.value,
                role = MessageRole.JARVIS,
                content = status,
                isSystemUpdate = true
            )
        )
    }

    private companion object {
        const val THINKING_PLACEHOLDER = "Jarvis is thinking"
    }

    private val _activeSessionId = MutableStateFlow(UUID.randomUUID().toString())
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    val messages: StateFlow<List<ChatMessage>> = _activeSessionId.flatMapLatest { sessionId ->
        repository.getMessagesBySession(sessionId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessions = repository.getAllSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    fun analyzeScreen(base64Image: String) {
        val currentSession = _activeSessionId.value
        viewModelScope.launch {
            _isLoading.value = true
            repository.analyzeVisualContext(currentSession, base64Image)
                .collect { token ->
                    repository.updateLastMessage(currentSession, token)
                }
            _isLoading.value = false
        }
    }

    fun sendMessage(text: String) {
        val currentSession = _activeSessionId.value
        val userMsg = ChatMessage(sessionId = currentSession, role = MessageRole.USER, content = text)

        viewModelScope.launch {
            repository.saveMessage(userMsg)
            _isLoading.value = true

            val apiKey = SecurePrefs.getApiKey(application)
            if (apiKey.isEmpty()) {
                _isLoading.value = false
                repository.saveMessage(ChatMessage(sessionId = currentSession, role = MessageRole.JARVIS, content = "Please add your API key in settings"))
                return@launch
            }

            var fullResponse = ""

            try {
                repository.saveMessage(ChatMessage(
                    sessionId = currentSession,
                    role = MessageRole.JARVIS,
                    content = THINKING_PLACEHOLDER
                ))

                // AI decides inside the same reply: a leading [AGENT] tag selects
                // an agent task; everything else streams as normal chat.
                val agentMarker = "[AGENT]"
                val rawResponse = StringBuilder()
                var decisionMade = false
                var useAgent = false
                var visibleText = ""

                val collectionJob = launch {
                    repository.listenToResponse(currentSession, messages.value, text)
                        .collect { token ->
                            rawResponse.append(token)
                            if (!decisionMade) {
                                val trimmed = rawResponse.toString().trimStart()
                                if (trimmed.startsWith(agentMarker, ignoreCase = true)) {
                                    decisionMade = true
                                    useAgent = true
                                    visibleText = trimmed.substring(agentMarker.length).trimStart()
                                } else if (agentMarker.startsWith(trimmed, ignoreCase = true)) {
                                    // Still reading a possible tag; wait for more tokens.
                                    return@collect
                                } else {
                                    decisionMade = true
                                    useAgent = false
                                    visibleText = rawResponse.toString()
                                }
                            } else {
                                visibleText += token
                            }
                            if (visibleText.isNotBlank()) {
                                _isLoading.value = false
                                repository.updateLastMessage(currentSession, visibleText)
                            }
                        }
                }

                val dynamicDelay = (100..300).random().toLong()
                delay(dynamicDelay)
                collectionJob.join()

                // Fallback: if the model missed a clear action request, route it.
                if (!useAgent && repository.isActionIntent(text)) {
                    useAgent = true
                }

                if (visibleText.isBlank() && !useAgent) {
                    repository.updateLastMessage(currentSession, "I'm having a bit of trouble hearing that. Could you say it again?")
                } else {
                    if (useAgent && visibleText.isBlank()) {
                        visibleText = "On it."
                        repository.updateLastMessage(currentSession, visibleText)
                    }
                    fullResponse = visibleText

                    if (SecurePrefs.isTtsEnabled(application)) {
                        voiceEngine.speakNow(visibleText)
                    }

                    if (useAgent) {
                        ensureOverlayStarted()
                        val automationResult = repository.processResponseIntents(text)
                        if (automationResult.isNotEmpty() && automationResult != "Task finished." && automationResult != "Task finished") {
                             repository.saveMessage(ChatMessage(
                                sessionId = currentSession,
                                role = MessageRole.JARVIS,
                                content = automationResult,
                                isSystemUpdate = true
                             ))
                        }
                    }
                }

            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error in sendMessage", e)
                repository.updateLastMessage(currentSession, "Something unexpected happened. I'm working to fix it.")
            } finally {
                _isLoading.value = false
                generateSmartTitle(currentSession, text, fullResponse.take(100))
            }
        }
    }

    private fun ensureOverlayStarted() {
        if (!android.provider.Settings.canDrawOverlays(application)) return
        if (com.jarvisai.app.service.JarvisOverlayService.instance == null) {
            try {
                androidx.core.content.ContextCompat.startForegroundService(
                    application,
                    android.content.Intent(application, com.jarvisai.app.service.JarvisOverlayService::class.java)
                )
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Could not start overlay service", e)
            }
        }
    }

    private fun generateSmartTitle(sessionId: String, userText: String, aiText: String) {
        viewModelScope.launch {
            repository.generateAndSaveTitle(sessionId, userText, aiText)
        }
    }

    fun loadSession(sessionId: String) {
        _activeSessionId.value = sessionId
    }

    fun startNewChat() {
        _activeSessionId.value = UUID.randomUUID().toString()
    }

    fun startFreshChatForLaunch() {
        startNewChat()
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            repository.clearAllHistory()
        }
    }
}
