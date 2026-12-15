package com.jarvisai.app.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyEngineTest {

    private val engine = SafetyEngine()

    private fun approvalFor(
        tool: String,
        params: Map<String, Any> = emptyMap(),
        foregroundPackage: String? = null
    ): ActionApproval {
        val decision = engine.evaluate(tool, params, foregroundPackage)
        assertTrue("Expected approval for $tool, got $decision", decision is SafetyDecision.NeedsApproval)
        return (decision as SafetyDecision.NeedsApproval).approval
    }

    @Test
    fun `status posts stay internal and run without approval`() {
        val decision = engine.evaluate(
            "communication",
            mapOf("type" to "post_status", "text" to "Analyzing...")
        )
        assertEquals(SafetyDecision.Allow, decision)
    }

    @Test
    fun `whatsapp send requires approval with an editable message`() {
        val approval = approvalFor(
            "send_whatsapp",
            mapOf("contact" to "Alex", "message" to "I'm running late")
        )

        assertEquals(ApprovalCategory.MESSAGE, approval.category)
        assertTrue(approval.title.contains("Alex"))
        assertTrue(approval.details.contains("I'm running late"))
        assertEquals("message", approval.editableParamKey)
        assertEquals("I'm running late", approval.editableText)
        assertEquals("WhatsApp", approval.appLabel)
        assertEquals("Alex", approval.target)
        assertEquals("com.whatsapp", approval.packageName)
    }

    @Test
    fun `email send requires approval and keeps the message editable`() {
        val approval = approvalFor(
            "communication",
            mapOf(
                "type" to "email",
                "recipient" to "team@example.com",
                "subject" to "Update",
                "content" to "Ship it"
            )
        )

        assertEquals(ApprovalCategory.MESSAGE, approval.category)
        assertTrue(approval.title.contains("team@example.com"))
        assertTrue(approval.details.contains("Subject: Update"))
        assertEquals("content", approval.editableParamKey)
        assertEquals("Email", approval.appLabel)
        assertEquals("team@example.com", approval.target)
        assertNull(approval.packageName)
    }

    @Test
    fun `tapping send is gated even through generic control`() {
        val approval = approvalFor(
            "generic_control",
            mapOf("tool_action" to "click_element", "query" to "Send")
        )

        assertEquals(ApprovalCategory.MESSAGE, approval.category)
        assertTrue(approval.title.contains("Send"))
    }

    @Test
    fun `deletion is gated`() {
        val approval = approvalFor("click_element", mapOf("query" to "Delete chat"))
        assertEquals(ApprovalCategory.DELETION, approval.category)
    }

    @Test
    fun `payment is gated`() {
        val approval = approvalFor("click_element", mapOf("query" to "Pay now"))
        assertEquals(ApprovalCategory.PAYMENT, approval.category)
    }

    @Test
    fun `changing a setting inside Settings is gated`() {
        val approval = approvalFor(
            "click_element",
            mapOf("query" to "Wi-Fi"),
            foregroundPackage = "com.android.settings"
        )
        assertEquals(ApprovalCategory.SETTINGS, approval.category)
    }

    @Test
    fun `settings words outside Settings need an action verb`() {
        val chatClick = engine.evaluate(
            "click_element",
            mapOf("query" to "Wi-Fi"),
            foregroundPackage = "com.whatsapp"
        )
        assertEquals(SafetyDecision.Allow, chatClick)

        val toggle = approvalFor(
            "click_element",
            mapOf("query" to "Turn off Bluetooth"),
            foregroundPackage = "com.whatsapp"
        )
        assertEquals(ApprovalCategory.SETTINGS, toggle.category)
    }

    @Test
    fun `opening apps and playing media stay automatic`() {
        assertEquals(
            SafetyDecision.Allow,
            engine.evaluate("open_app", mapOf("package_name" to "com.whatsapp"))
        )
        assertEquals(
            SafetyDecision.Allow,
            engine.evaluate("play_music", mapOf("query" to "Lo-fi beats"))
        )
        assertEquals(
            SafetyDecision.Allow,
            engine.evaluate("see_screen")
        )
    }

    @Test
    fun `unknown tools ask instead of running`() {
        val approval = approvalFor("some_future_tool", mapOf("x" to "1"))
        assertEquals(ApprovalCategory.UNKNOWN, approval.category)
    }

    @Test
    fun `blind coordinate taps ask because there is no label to verify`() {
        val approval = approvalFor("tap_at", mapOf("x" to 540, "y" to 1200))
        assertEquals(ApprovalCategory.UNKNOWN, approval.category)
        assertTrue(approval.details.contains("540"))
        assertTrue(approval.details.contains("1200"))
    }
}
