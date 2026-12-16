package com.jarvisai.app.core.skills.impl

import android.content.Context
import android.content.Intent
import com.jarvisai.app.core.action.AccessibilityHelper
import com.jarvisai.app.core.skills.BaseSkill
import com.jarvisai.app.core.skills.ErrorType
import com.jarvisai.app.core.skills.SkillResult
import kotlinx.coroutines.delay

/**
 * Read-only first step for Instagram enquiry triage.
 *
 * This skill deliberately does not send, react, mark-as-read, or delete. Reply
 * composition and sending remain separate actions so the approval gate can
 * inspect the exact recipient and message.
 */
class InstagramTriageSkill(
    context: Context,
    accessibility: AccessibilityHelper
) : BaseSkill(context, accessibility) {

    override suspend fun execute(params: Map<String, Any>): SkillResult {
        val mode = params["mode"] as? String ?: "read_only"
        if (mode !in setOf("read_only", "report_and_ask")) {
            return SkillResult(false, "Instagram triage only supports read-only modes")
        }

        updateStatus("Opening Instagram…")
        val intent = context.packageManager.getLaunchIntentForPackage(INSTAGRAM_PACKAGE)
            ?: return SkillResult(false, "Instagram is not installed", errorType = ErrorType.APP_NOT_FOUND)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        delay(1800)

        updateStatus("Opening Instagram messages…")
        var openedInbox = false
        for (label in listOf("Messages", "Direct", "Inbox")) {
            if (accessibility.performHybridClick(label)) {
                openedInbox = true
                break
            }
        }
        if (!openedInbox) {
            return SkillResult(false, "Could not locate the Instagram messages control", errorType = ErrorType.SELECTOR_NOT_FOUND)
        }
        delay(1200)

        val pages = mutableListOf<String>()
        var previousPage = ""
        repeat(MAX_SCAN_PAGES) { pageIndex ->
            val page = accessibility.getScreenContent().trim()
            if (page.isBlank() || page == previousPage) return@repeat
            pages += page
            previousPage = page
            if (pageIndex < MAX_SCAN_PAGES - 1) {
                accessibility.performSwipe(540f, 1500f, 540f, 650f, 450)
                delay(500)
            }
        }
        val content = pages.joinToString("\n")
        if (content.isBlank()) {
            return SkillResult(false, "Instagram messages were not readable; no result was claimed")
        }

        val relevant = content.lineSequence()
            .map(String::trim)
            .filter(String::isNotBlank)
            .filter { line -> KEYWORDS.any { line.contains(it, ignoreCase = true) } }
            .distinct()
            .take(MAX_VISIBLE_RESULTS)
            .toList()

        val message = if (relevant.isEmpty()) {
            "No visible product or company enquiry was found. I did not send or change anything."
        } else {
            "Found ${relevant.size} visible relevant Instagram item(s). Review the results before drafting replies."
        }

        return SkillResult(
            success = true,
            message = message,
            data = mapOf(
                "workflow" to "instagram_enquiry_triage",
                "mode" to mode,
                "read_only" to true,
                "visible_matches" to relevant,
                "pages_scanned" to pages.size,
                "requires_reply_approval" to true,
                "complete_inbox_scan" to (pages.size == MAX_SCAN_PAGES),
            ),
        )
    }

    override fun getDefinition(): String =
        "instagram_enquiry_triage(mode=read_only|report_and_ask): Read visible Instagram messages, classify product/company enquiries, and report them without sending or changing anything."

    override suspend fun verifyState(): Boolean = accessibility.getScreenContent().isNotBlank()

    companion object {
        private const val INSTAGRAM_PACKAGE = "com.instagram.android"
        private const val MAX_VISIBLE_RESULTS = 25
        private const val MAX_SCAN_PAGES = 4
        private val KEYWORDS = listOf(
            "price", "cost", "product", "buy", "order", "available", "catalog",
            "collab", "collaboration", "partnership", "brand", "company", "business",
            "sponsor", "wholesale", "distributor", "enquiry", "inquiry",
        )
    }
}
