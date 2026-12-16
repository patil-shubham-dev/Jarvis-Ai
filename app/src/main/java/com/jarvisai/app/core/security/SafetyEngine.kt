package com.jarvisai.app.core.security

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Classifies a planned action before it runs.
 *
 * The old implementation blocked risky actions outright. That made the agent
 * fail on ordinary tasks like changing a setting. The product rules in
 * docs/MOBILE_CONTROL.md ask for a one-time user decision instead, so this
 * engine only decides whether an action is safe to run automatically.
 *
 * Keep this class free of Android types: it is unit-tested on the JVM.
 */
@Singleton
class SafetyEngine @Inject constructor() {

    fun evaluate(
        toolName: String?,
        params: Map<String, Any?> = emptyMap(),
        foregroundPackage: String? = null
    ): SafetyDecision {
        val tool = toolName?.trim()?.lowercase().orEmpty()
        val action = params.string("tool_action")?.lowercase() ?: tool

        return when (action) {
            "send_whatsapp" -> whatsAppApproval(params)

            "communication" -> communicationDecision(params)

            "click_element", "tap_element" ->
                clickDecision(params.string("query"), foregroundPackage)

            // A coordinate tap has no label to verify. Ask instead of guessing
            // what sits under the point.
            "tap_at" -> SafetyDecision.NeedsApproval(
                ActionApproval(
                    category = ApprovalCategory.UNKNOWN,
                    title = "Tap an unverified spot?",
                    details = "Jarvis wants to tap at " +
                        "(${params["x"] ?: "?"}, ${params["y"] ?: "?"}) without a readable label. " +
                        "It cannot verify what is there."
                )
            )

            "open_app", "play_music", "see_screen", "scroll",
            "swipe_at", "type_text", "type_at",
            "planning", "meeting_memo", "generic_control", "search_web",
            "set_reminder", "set_alarm", "set_volume", "set_brightness",
            "navigate", "press_back", "press_home", "visual_search" -> SafetyDecision.Allow

            "control_wifi", "control_bluetooth", "enable_dnd", "share_file" ->
                SafetyDecision.NeedsApproval(
                    ActionApproval(
                        category = ApprovalCategory.SETTINGS,
                        title = "Approve device or file change?",
                        details = "Jarvis wants to run ${toolName ?: "this action"}. Review the target and exact value before continuing."
                    )
                )

            else -> SafetyDecision.NeedsApproval(
                ActionApproval(
                    category = ApprovalCategory.UNKNOWN,
                    title = "Run an unfamiliar action",
                    details = "Jarvis wants to run \"${toolName ?: "an unknown tool"}\". " +
                        "This action is not on the known-safe list."
                )
            )
        }
    }

    private fun whatsAppApproval(params: Map<String, Any?>): SafetyDecision {
        val contact = params.string("contact") ?: "an unknown contact"
        val message = params.string("message").orEmpty()
        return SafetyDecision.NeedsApproval(
            ActionApproval(
                category = ApprovalCategory.MESSAGE,
                title = "Send a WhatsApp message to $contact",
                details = "To: $contact\nMessage:\n$message",
                editableParamKey = "message",
                editableText = message,
                appLabel = "WhatsApp",
                target = contact,
                packageName = "com.whatsapp"
            )
        )
    }

    private fun communicationDecision(params: Map<String, Any?>): SafetyDecision {
        val type = params.string("type")?.lowercase() ?: "whatsapp"
        if (type == "post_status") return SafetyDecision.Allow

        val recipient = params.string("recipient") ?: "an unknown recipient"
        val content = params.string("content").orEmpty()

        return when (type) {
            "email" -> {
                val subject = params.string("subject") ?: "No subject"
                SafetyDecision.NeedsApproval(
                    ActionApproval(
                        category = ApprovalCategory.MESSAGE,
                        title = "Send an email to $recipient",
                        details = "To: $recipient\nSubject: $subject\nMessage:\n$content",
                        editableParamKey = "content",
                        editableText = content,
                        appLabel = "Email",
                        target = recipient
                    )
                )
            }

            "whatsapp", "sms", "message" -> SafetyDecision.NeedsApproval(
                ActionApproval(
                    category = ApprovalCategory.MESSAGE,
                    title = "Send a message to $recipient",
                    details = "To: $recipient\nMessage:\n$content",
                    editableParamKey = "content",
                    editableText = content,
                    appLabel = if (type == "whatsapp") "WhatsApp" else "Messages",
                    target = recipient
                )
            )

            else -> SafetyDecision.NeedsApproval(
                ActionApproval(
                    category = ApprovalCategory.UNKNOWN,
                    title = "Send via an unfamiliar channel",
                    details = "Jarvis wants to send content through \"$type\" to $recipient."
                )
            )
        }
    }

    private fun clickDecision(query: String?, foregroundPackage: String?): SafetyDecision {
        if (query.isNullOrBlank()) return SafetyDecision.Allow

        val normalized = query.lowercase()
        val category = classifyClick(normalized, foregroundPackage) ?: return SafetyDecision.Allow
        return SafetyDecision.NeedsApproval(
            ActionApproval(
                category = category,
                title = titleFor(category, query),
                details = detailsFor(category, query, foregroundPackage)
            )
        )
    }

    private fun classifyClick(query: String, foregroundPackage: String?): ApprovalCategory? = when {
        containsAny(query, PAYMENT_TERMS) -> ApprovalCategory.PAYMENT
        containsAny(query, DELETION_TERMS) -> ApprovalCategory.DELETION
        containsAny(query, ACCOUNT_TERMS) -> ApprovalCategory.ACCOUNT
        containsAny(query, CALL_TERMS) -> ApprovalCategory.CALL
        containsAny(query, MESSAGE_TERMS) -> ApprovalCategory.MESSAGE
        containsAny(query, INSTALL_TERMS) -> ApprovalCategory.APP_INSTALL
        isSettingsChange(query, foregroundPackage) -> ApprovalCategory.SETTINGS
        else -> null
    }

    private fun isSettingsChange(query: String, foregroundPackage: String?): Boolean {
        if (!containsAny(query, SETTINGS_TERMS)) return false

        val inSettings = foregroundPackage == "com.android.settings" ||
            foregroundPackage?.startsWith("com.android.settings.") == true
        if (inSettings) return true

        // Outside Settings, only treat the click as a setting change when the
        // label actually describes changing something. "Wi-Fi" in a chat
        // message is not a settings action.
        return containsAny(query, SETTINGS_VERBS)
    }

    private fun titleFor(category: ApprovalCategory, query: String): String = when (category) {
        ApprovalCategory.MESSAGE -> "Send or publish content?"
        ApprovalCategory.CALL -> "Place a phone call?"
        ApprovalCategory.PAYMENT -> "Approve a payment or purchase?"
        ApprovalCategory.DELETION -> "Approve a deletion?"
        ApprovalCategory.ACCOUNT -> "Approve an account or security change?"
        ApprovalCategory.APP_INSTALL -> "Approve an app install or removal?"
        ApprovalCategory.SETTINGS -> "Change a system setting?"
        ApprovalCategory.UNKNOWN -> "Allow this action?"
    } + " (\"$query\")"

    private fun detailsFor(
        category: ApprovalCategory,
        query: String,
        foregroundPackage: String?
    ): String {
        val app = foregroundPackage?.takeIf { it.isNotBlank() }?.let { " in $it" } ?: ""
        return when (category) {
            ApprovalCategory.MESSAGE ->
                "Jarvis wants to tap \"$query\"$app. This can send or publish content."
            ApprovalCategory.CALL ->
                "Jarvis wants to tap \"$query\"$app. This can start a phone or video call."
            ApprovalCategory.PAYMENT ->
                "Jarvis wants to tap \"$query\"$app. This can move money or place an order."
            ApprovalCategory.DELETION ->
                "Jarvis wants to tap \"$query\"$app. Deleted content usually cannot be recovered."
            ApprovalCategory.ACCOUNT ->
                "Jarvis wants to tap \"$query\"$app. This can change an account or its security."
            ApprovalCategory.APP_INSTALL ->
                "Jarvis wants to tap \"$query\"$app. This can install or remove an app."
            ApprovalCategory.SETTINGS ->
                "Jarvis wants to tap \"$query\"$app. This changes an important device setting."
            ApprovalCategory.UNKNOWN ->
                "Jarvis wants to tap \"$query\"$app. This action is not on the known-safe list."
        }
    }

    private fun containsAny(text: String, terms: List<String>): Boolean =
        terms.any { text.contains(it) }

    private fun Map<String, Any?>.string(key: String): String? =
        this[key]?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private companion object {
        val PAYMENT_TERMS = listOf(
            "pay", "buy", "purchase", "checkout", "place order", "transfer",
            "send money", "confirm payment", "subscribe", "donate", "add to cart"
        )
        val DELETION_TERMS = listOf(
            "delete", "remove", "wipe", "clear data", "clear chat", "erase",
            "uninstall", "trash"
        )
        val ACCOUNT_TERMS = listOf(
            "password", "passcode", "security", "two-factor", "two factor", "2fa",
            "sign out", "log out", "logout", "change email", "change phone",
            "account settings"
        )
        val CALL_TERMS = listOf("call", "dial")
        val MESSAGE_TERMS = listOf(
            "send", "post", "comment", "reply", "publish", "share", "tweet", "dm"
        )
        val INSTALL_TERMS = listOf("install", "uninstall")
        val SETTINGS_TERMS = listOf(
            "wi-fi", "wifi", "bluetooth", "mobile data", "cellular data", "location",
            "battery saver", "do not disturb", "airplane mode", "hotspot", "vpn",
            "permission", "accessibility", "developer options", "unknown sources",
            "screen lock", "nfc", "data roaming"
        )
        val SETTINGS_VERBS = listOf(
            "turn on", "turn off", "toggle", "enable", "disable", "switch on", "switch off"
        )
    }
}

enum class ApprovalCategory(val label: String) {
    MESSAGE("Message"),
    CALL("Phone call"),
    PAYMENT("Payment"),
    DELETION("Deletion"),
    ACCOUNT("Account or security"),
    APP_INSTALL("App install"),
    SETTINGS("System setting"),
    UNKNOWN("Unfamiliar action")
}

data class ActionApproval(
    val category: ApprovalCategory,
    val title: String,
    val details: String,
    val editableParamKey: String? = null,
    val editableText: String? = null,
    /** Human name of the target app, when the planner named one. */
    val appLabel: String? = null,
    /** Recipient or object the action applies to, shown as the target chip. */
    val target: String? = null,
    /** Only set when the package is known, so the card cannot misidentify an app. */
    val packageName: String? = null
) {
    val canEdit: Boolean get() = editableParamKey != null
}

sealed interface SafetyDecision {
    data object Allow : SafetyDecision
    data class NeedsApproval(val approval: ActionApproval) : SafetyDecision
}
