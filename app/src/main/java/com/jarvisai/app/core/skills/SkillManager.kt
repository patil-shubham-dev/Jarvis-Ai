package com.jarvisai.app.core.skills

import android.content.Context
import com.jarvisai.app.core.action.AccessibilityHelper
import com.jarvisai.app.core.skills.impl.WhatsAppSkill
import com.jarvisai.app.core.skills.impl.VisionSkill
import com.jarvisai.app.core.skills.impl.GenericControlSkill
import com.jarvisai.app.core.skills.impl.SpotifySkill
import com.jarvisai.app.core.skills.impl.CommunicationSkill
import com.jarvisai.app.core.skills.impl.InstagramTriageSkill
import com.jarvisai.app.core.skills.impl.SystemActionSkill
import com.jarvisai.app.core.skills.impl.PlanningSkill
import com.jarvisai.app.service.JarvisOverlayService
import com.jarvisai.app.api.LlmClient
import com.jarvisai.app.data.repository.ChatRepository
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton
import com.jarvisai.app.core.action.ActionEngine

@Singleton
class SkillManager @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
    private val llmClient: LlmClient,
    private val localVisionEngine: com.jarvisai.app.api.vision.LocalVisionEngine,
    private val chatRepository: ChatRepository,
    private val actionEngine: ActionEngine
) {
    private val _statusFlow = kotlinx.coroutines.flow.MutableSharedFlow<String>()
    val statusFlow: kotlinx.coroutines.flow.Flow<String> = _statusFlow.asSharedFlow()

    private val skills = mutableMapOf<String, BaseSkill>()
    private var overlayService: JarvisOverlayService? = null

    suspend fun postStatus(message: String) {
        _statusFlow.emit(message)
    }
    
    // Accessibility helper (usually injected or passed from Service)
    private var accessibility: AccessibilityHelper? = null

    fun initialize(accessibilityHelper: AccessibilityHelper) {
        this.accessibility = accessibilityHelper
        registerSkills()
    }

    fun setOverlay(service: JarvisOverlayService?) {
        this.overlayService = service
        skills.values.forEach { 
            it.overlay = service 
            it.skillManager = this
        }
    }

    private fun registerSkills() {
        val acc = accessibility ?: return
        
        skills["send_whatsapp"] = WhatsAppSkill(context, acc)
        skills["play_music"] = SpotifySkill(context, acc)
        skills["see_screen"] = VisionSkill(context, acc, localVisionEngine, llmClient)
        val generic = GenericControlSkill(context, acc)
        skills["generic_control"] = generic
        skills["open_app"] = generic // Alias for easier use
        skills["click_element"] = generic
        skills["type_text"] = generic
        skills["tap_at"] = generic
        skills["swipe_at"] = generic
        skills["type_at"] = generic
        skills["communication"] = CommunicationSkill(context, acc)
        skills["instagram_enquiry_triage"] = InstagramTriageSkill(context, acc)
        skills["planning"] = PlanningSkill(context, acc)
        skills["meeting_memo"] = com.jarvisai.app.core.skills.impl.MeetingMemoSkill(context, acc, chatRepository, llmClient)

        val systemAction = SystemActionSkill(context, acc, actionEngine)
        listOf(
            "set_reminder", "search_web", "set_brightness", "control_wifi",
            "control_bluetooth", "set_volume", "enable_dnd", "set_alarm",
            "navigate", "share_file", "visual_search", "press_back", "press_home",
            "routine",
        ).forEach { skills[it] = systemAction }
        
        skills.values.forEach { it.skillManager = this }
    }

    suspend fun runSkill(name: String, params: Map<String, Any>): SkillResult {
        val skill = skills[name] ?: return SkillResult(false, "Skill '$name' not found", errorType = ErrorType.UNKNOWN)
        
        skill.currentSkillName = name
        
        val enhancedParams = params.toMutableMap()
        if (!enhancedParams.containsKey("tool_action")) {
            enhancedParams["tool_action"] = name
        }

        return try {
            skill.execute(enhancedParams)
        } catch (e: Exception) {
            SkillResult(false, "Error executing skill: ${e.message}", errorType = ErrorType.UNKNOWN)
        }
    }

    fun getAvailableSkills(): List<String> = skills.keys.toList()

    suspend fun verifySkill(name: String): Boolean =
        skills[name]?.verifyState() ?: false

    /**
     * Improvement 1: Dynamic Skill Discovery.
     * Returns a structured list of available tools for the PlannerAgent.
     */
    fun getToolDefinitions(): String {
        return buildString {
            skills.values.forEach { skill ->
                append("- ${skill.getDefinition()}\n")
            }
            // Add core system actions that aren't formal skills yet
            append("- open_app(package_name): Launch a specific Android application.\n")
            append("- click_element(query): Click a UI element based on text or description.\n")
            append("- type_text(query, text): Type text into a focused input field.\n")
            append("- scroll(direction): Scroll 'up', 'down', 'left', or 'right'.\n")
            append("- search_web(query): Search the web for a query and open the results. Use this for online research and latest information.\n")
            append("- set_alarm(time, label?), set_reminder(content, triggerAtMillis), set_brightness(value), set_volume(value), control_wifi(state), control_bluetooth(state), enable_dnd(state), navigate(app, destination), press_back(), press_home(), routine(name).\n")
        }
    }
}
