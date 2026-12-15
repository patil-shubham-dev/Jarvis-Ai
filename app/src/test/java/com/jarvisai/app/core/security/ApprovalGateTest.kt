package com.jarvisai.app.core.security

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalGateTest {

    private fun request() = ActionApproval(
        category = ApprovalCategory.MESSAGE,
        title = "Send a message to Alex",
        details = "Hello",
        editableParamKey = "message",
        editableText = "Hello"
    )

    private class FakePresenter(
        val onApproval: (ActionApproval) -> Unit = {},
        val onPrivacy: (String) -> Unit = {}
    ) : ApprovalGate.Presenter {
        var dismissals = 0

        override fun showApproval(request: ActionApproval) = onApproval(request)

        override fun showPrivacyPause(reason: String) = onPrivacy(reason)

        override fun dismissIntervention() {
            dismissals++
        }
    }

    @Test
    fun `approve resolves the request and dismisses the card once`() {
        val gate = ApprovalGate()
        val presenter = FakePresenter(onApproval = { gate.approve() })
        gate.registerPresenter(presenter)

        val decision = runBlocking { gate.requestApproval(request()) }

        assertEquals(ApprovalGate.Decision.Approved, decision)
        assertEquals(1, presenter.dismissals)
        assertFalse(gate.hasPendingRequest())
    }

    @Test
    fun `edit returns the approved text`() {
        val gate = ApprovalGate()
        val presenter = FakePresenter(onApproval = { gate.approveEdited("Edited message") })
        gate.registerPresenter(presenter)

        val decision = runBlocking { gate.requestApproval(request()) }

        assertEquals(ApprovalGate.Decision.Edited("Edited message"), decision)
    }

    @Test
    fun `cancel resolves as cancelled`() {
        val gate = ApprovalGate()
        val presenter = FakePresenter(onApproval = { gate.cancel() })
        gate.registerPresenter(presenter)

        val decision = runBlocking { gate.requestApproval(request()) }

        assertEquals(ApprovalGate.Decision.Cancelled, decision)
    }

    @Test
    fun `no presenter fails closed`() {
        val gate = ApprovalGate()

        val decision = runBlocking { gate.requestApproval(request()) }
        val resume = runBlocking { gate.requestPrivacyResume("Bank app") }

        assertEquals(ApprovalGate.Decision.Unavailable, decision)
        assertFalse(resume)
    }

    @Test
    fun `privacy resume and stop are reported`() {
        val gate = ApprovalGate()
        val presenter = FakePresenter(onPrivacy = { gate.privacyResume() })
        gate.registerPresenter(presenter)

        assertTrue(runBlocking { gate.requestPrivacyResume("Bank app") })

        val stopGate = ApprovalGate()
        stopGate.registerPresenter(FakePresenter(onPrivacy = { stopGate.privacyStop() }))
        assertFalse(runBlocking { stopGate.requestPrivacyResume("Bank app") })
    }

    @Test
    fun `unregistering the presenter fails the pending request closed`() {
        val gate = ApprovalGate()
        val presenter = FakePresenter()
        gate.registerPresenter(presenter)

        val thread = Thread {
            runBlocking { gate.requestApproval(request()) }
        }
        thread.start()

        // Give the request a moment to register, then tear the presenter down.
        Thread.sleep(100)
        gate.unregisterPresenter(presenter)
        thread.join(2000)

        assertFalse(thread.isAlive)
        assertFalse(gate.hasPendingRequest())
    }
}
