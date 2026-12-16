package com.jarvisai.app.core.skills.impl

import android.content.Context
import com.jarvisai.app.core.action.ActionEngine
import com.jarvisai.app.core.action.AccessibilityHelper
import com.jarvisai.app.core.skills.BaseSkill
import com.jarvisai.app.core.skills.ErrorType
import com.jarvisai.app.core.skills.SkillResult

/** Exposes the already-supported ActionEngine operations to the planner. */
class SystemActionSkill(
    context: Context,
    accessibility: AccessibilityHelper,
    private val actionEngine: ActionEngine
) : BaseSkill(context, accessibility) {

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val tool = (params["tool_action"] as? String ?: currentSkillName.orEmpty()).lowercase()
        val type = ACTIONS[tool] ?: return SkillResult(false, "Unsupported system action: $tool")
        val target = params.string("target") ?: params.string("app") ?: params.string("appName")
        val content = params.string("content") ?: params.string("value") ?: params.string("query")
            ?: params.string("state")
        val triggerAtMillis = (params["triggerAtMillis"] as? Number)?.toLong()
            ?: params.string("triggerAtMillis")?.toLongOrNull()

        updateStatus("Running $tool…")
        val success = actionEngine.execute(
            ActionEngine.IntentParsed(
                type = type,
                target = target,
                content = content,
                timeOrDate = params.string("time") ?: params.string("date"),
                triggerAtMillis = triggerAtMillis,
                sessionId = params.string("sessionId"),
                x = params.number("x"),
                y = params.number("y"),
                x2 = params.number("x2"),
                y2 = params.number("y2"),
            )
        )
        return if (success) {
            SkillResult(true, "$tool completed", data = mapOf("action" to tool, "verified" to true))
        } else {
            SkillResult(false, "$tool failed", errorType = ErrorType.UNKNOWN)
        }
    }

    override fun getDefinition(): String =
        "system_action(tool_action, target?, content?, value?, query?, state?, triggerAtMillis?, time?, date?, x?, y?, x2?, y2?): Runs supported phone actions with policy checks."

    override suspend fun verifyState(): Boolean = true

    private fun Map<String, Any>.string(key: String): String? = this[key]?.toString()?.takeIf { it.isNotBlank() }
    private fun Map<String, Any>.number(key: String): Float? = when (val value = this[key]) {
        is Number -> value.toFloat()
        else -> value?.toString()?.toFloatOrNull()
    }

    companion object {
        private val ACTIONS = mapOf(
            "set_reminder" to ActionEngine.ActionType.SET_REMINDER,
            "search_web" to ActionEngine.ActionType.SEARCH_WEB,
            "set_brightness" to ActionEngine.ActionType.SET_BRIGHTNESS,
            "control_wifi" to ActionEngine.ActionType.CONTROL_WIFI,
            "control_bluetooth" to ActionEngine.ActionType.CONTROL_BLUETOOTH,
            "set_volume" to ActionEngine.ActionType.SET_VOLUME,
            "enable_dnd" to ActionEngine.ActionType.ENABLE_DND,
            "set_alarm" to ActionEngine.ActionType.SET_ALARM,
            "navigate" to ActionEngine.ActionType.NAVIGATE,
            "share_file" to ActionEngine.ActionType.SHARE_FILE,
            "visual_search" to ActionEngine.ActionType.VISUAL_SEARCH,
            "routine" to ActionEngine.ActionType.ROUTINE,
            "tap_at" to ActionEngine.ActionType.TAP_AT,
            "swipe_at" to ActionEngine.ActionType.SWIPE_AT,
            "type_at" to ActionEngine.ActionType.TYPE_AT,
            "scroll" to ActionEngine.ActionType.SCROLL,
            "press_back" to ActionEngine.ActionType.PRESS_BACK,
            "press_home" to ActionEngine.ActionType.PRESS_HOME,
        )
    }
}
