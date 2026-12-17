package com.jarvisai.app.data.repository

import android.content.Context
import android.util.Log
import com.jarvisai.app.api.ModelDetector
import com.jarvisai.app.api.LlmClient
import com.jarvisai.app.data.local.dao.ChatDao
import com.jarvisai.app.data.local.dao.ChatSessionDao
import com.jarvisai.app.data.models.ChatMessageEntity
import com.jarvisai.app.data.models.ChatMessage
import com.jarvisai.app.data.models.ChatSession
import com.jarvisai.app.data.models.MessageRole
import com.jarvisai.app.utils.SecurePrefs
import com.jarvisai.app.data.repository.memory.MemoryManager
import com.jarvisai.app.data.repository.memory.SemanticMemoryStore
import com.jarvisai.app.api.context.ContextEngine
import com.jarvisai.app.api.agents.MemoryAgent
import com.jarvisai.app.api.agents.CommunicationAgent
import com.jarvisai.app.api.agents.PlannerAgent
import com.jarvisai.app.core.skills.ExecutionTracker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ChatRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val memoryManager: MemoryManager,
    private val semanticMemory: SemanticMemoryStore,
    private val contextEngine: ContextEngine,
    private val chatDao: ChatDao,
    private val sessionDao: ChatSessionDao,
    private val llmClient: LlmClient,
    private val memoryAgent: MemoryAgent,
    private val communicationAgent: CommunicationAgent,
    private val plannerAgent: PlannerAgent,
    private val executionTracker: ExecutionTracker,
    private val learningEngine: com.jarvisai.app.data.repository.memory.LearningEngine
) {

    fun getMessagesBySession(sessionId: String): Flow<List<ChatMessage>> {
        return chatDao.getMessagesBySession(sessionId).map { entities ->
            entities.map { ChatMessage(it.id, it.sessionId, it.role, it.content, it.timestamp, it.isSystemUpdate) }
        }
    }

    fun getAllSessions(): Flow<List<ChatSession>> {
        return sessionDao.getAllSessions().map { entities ->
            entities.map { ChatSession(it.id, it.title, it.lastMessage, it.timestamp) }
        }
    }

    suspend fun clearAllHistory() {
        chatDao.clearChat()
        sessionDao.clearAllSessions()
    }

    suspend fun saveMessage(msg: ChatMessage) {
        chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = msg.sessionId,
                role = msg.role,
                content = msg.content,
                timestamp = msg.timestamp,
                isSystemUpdate = msg.isSystemUpdate
            )
        )
        sessionDao.updateSessionPreview(msg.sessionId, msg.content, msg.timestamp)
        
        // Trigger lightweight learning if it's an assistant message (end of turn)
        if (msg.role == MessageRole.ASSISTANT || msg.role == MessageRole.JARVIS) {
            triggerLightweightLearning(msg.sessionId)
        }
    }

    private suspend fun triggerLightweightLearning(sessionId: String) {
        withContext(Dispatchers.IO) {
            try {
                val messages = chatDao.getMessagesBySessionOnce(sessionId).takeLast(10).map { 
                    "${it.role}: ${it.content}"
                }
                learningEngine.extractLightweightMemory(sessionId, messages)
            } catch (e: Exception) {
                Log.e("ChatRepository", "Learning trigger failed", e)
            }
        }
    }

    suspend fun generateAndSaveTitle(sessionId: String, userText: String, aiText: String) {
        val existingSession = sessionDao.getSessionById(sessionId)
        if (existingSession != null && existingSession.title != "New Chat") return

        val prompt = "Generate a concise 3-5 word title for a chat starting with: '$userText'. Response: '$aiText'. Return ONLY the title text."
        val apiKey = SecurePrefs.getApiKey(context)
        if (apiKey.isEmpty()) return

        try {
            val title = llmClient.getCompletion(
                apiKey = apiKey,
                prompt = prompt,
                systemContext = "You are a chat title generator.",
                model = SecurePrefs.getSelectedModel(context)?.trim()?.ifBlank { null } ?: "gpt-4o-mini"
            ).trim().removeSurrounding("\"")
            
            sessionDao.updateSessionTitle(sessionId, title)
        } catch (e: Exception) {
            sessionDao.updateSessionTitle(sessionId, userText.take(20) + "...")
        }
    }

    suspend fun processResponseIntents(userInput: String): String {
        return plannerAgent.processIntent(userInput)
    }

    /** Fallback only: explicit phone/web action words the model missed. */
    fun isActionIntent(text: String): Boolean {
        val lowerText = text.lowercase().trim()
        val greetings = listOf("hi", "hello", "hey", "how are you", "what's up", "good morning", "good afternoon", "good evening", "jarvis")
        if (greetings.any { it == lowerText }) return false
        val actionKeywords = listOf(
            "open ", "send ", "call ", "play ", "set alarm", "set reminder", "set brightness",
            "set volume", "turn on", "turn off", "search ", "search the web", "browse ", "research ",
            "google ", "look up ", "navigate ", "screenshot", "scroll ", "tap ", "click ",
            "whatsapp", "spotify"
        )
        return actionKeywords.any { lowerText.contains(it) }
    }

    private suspend fun getUnifiedSystemPrompt(sessionId: String, prompt: String): String {
        val rows = chatDao.getMessagesBySessionOnce(sessionId)
            .filter { !it.isSystemUpdate && it.content != "Jarvis is thinking" }
            .let { list -> if (list.lastOrNull()?.content == prompt) list.dropLast(1) else list }
            .takeLast(12)
        val convo = rows.joinToString("\n") { row ->
            val who = if (row.role == MessageRole.USER) "User" else "Assistant"
            "$who: ${row.content}"
        }
        return buildString {
            append("You are Jarvis, a professional AI assistant on Android.\n")
            append("FIRST decide what the user needs.\n")
            append("If the user asks you to do something on the phone or online - open or use an app, send a message, call someone, play music, set an alarm or reminder, change phone settings, check the screen, navigate, search the web, browse or research online, or get latest/current news or live information - start your reply with the exact tag [AGENT], then one short sentence such as 'Opening WhatsApp.' or 'Searching the web for the latest AI news.' Do not do the task yourself in that reply.\n")
            append("Otherwise - normal conversation, explanations, writing help, math, general knowledge questions - do not use the tag. Answer clearly, helpfully, and concisely.\n")
            if (convo.isNotBlank()) {
                append("\nRECENT CONVERSATION:\n")
                append(convo)
                append("\n")
            }
        }
    }

    fun analyzeVisualContext(sessionId: String, base64Image: String): Flow<String> = flow {
        val apiKey = SecurePrefs.getVisionApiKey(context).ifBlank { SecurePrefs.getApiKey(context) }
        val baseUrl = SecurePrefs.getVisionBaseUrl(context).ifBlank { null }
        val prompt = "Analyze the screen state. Identify active apps, navigation context, and interactive elements."
        
        val visionModel = SecurePrefs.getVisionModel(context)
        val resolvedModel = ModelDetector.resolveModel(apiKey, visionModel, isVision = true).id
        
        emitAll(
            llmClient.getCompletionStream(
                apiKey = apiKey,
                prompt = prompt,
                systemContext = "You are the JARVIS Vision Engine.",
                model = resolvedModel,
                customBaseUrl = baseUrl,
                base64Image = base64Image
            )
        )
    }.flowOn(Dispatchers.IO)

    fun listenToResponse(
        sessionId: String,
        history: List<ChatMessage>,
        prompt: String
    ): Flow<String> = flow {
        val apiKey = SecurePrefs.getApiKey(context)
        val modelName = SecurePrefs.getSelectedModel(context).orEmpty()
        val baseUrl = SecurePrefs.getBaseUrl(context)
        
        val resolvedModel = modelName.trim().ifBlank { ModelDetector.resolveModel(apiKey, null).id }
        val systemPrompt = getUnifiedSystemPrompt(sessionId, prompt)

        try {
            emitAll(
                llmClient.getCompletionStream(
                    apiKey = apiKey,
                    prompt = prompt,
                    systemContext = systemPrompt,
                    model = resolvedModel,
                    // The planner prompt already lists the tools as text. Sending the
                    // skill description lines in the API `tools` field is not valid
                    // function-calling JSON and providers reject the request with 400.
                    toolsJson = null,
                    customBaseUrl = baseUrl
                ).catch { e ->
                    Log.e("ChatRepository", "Stream error", e)
                    emit("I'm sorry, I'm having a bit of trouble connecting right now. One moment...")
                }
            )
        } catch (e: Exception) {
            Log.e("ChatRepository", "Primary model failed", e)
            emit("I'm having a slight connection issue. One moment while I try to reconnect.")
        }
    }.flowOn(Dispatchers.IO)


    suspend fun updateLastMessage(sessionId: String, newContent: String) {
        val lastMsg = chatDao.getLastMessageForSession(sessionId)
        if (lastMsg != null) {
            chatDao.updateMessageContent(lastMsg.id, newContent)
            sessionDao.updateSessionPreview(sessionId, newContent, System.currentTimeMillis())
        }
    }
}
