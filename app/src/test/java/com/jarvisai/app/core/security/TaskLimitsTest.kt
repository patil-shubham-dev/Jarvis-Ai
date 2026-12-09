package com.jarvisai.app.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class TaskLimitsTest {

    private var now = 0L
    private lateinit var limits: TaskLimits

    @Before
    fun setUp() {
        now = 1_000L
        limits = TaskLimits(
            maxSteps = 15,
            maxRetriesPerStep = 2,
            noProgressTimeoutMs = 120_000L,
            clock = { now }
        )
        limits.startTask()
    }

    @Test
    fun `allows fifteen steps and stops the sixteenth`() {
        repeat(15) { index ->
            assertNull("step ${index + 1}", limits.canStartStep())
            assertNull(limits.recordStep("step-$index", true))
        }
        assertEquals(TaskLimits.StopReason.STEP_LIMIT, limits.canStartStep())
    }

    @Test
    fun `two retries are allowed and the third failure hands back`() {
        val signature = "send_whatsapp|text=hi"
        assertNull(limits.recordStep(signature, false))
        assertNull(limits.recordStep(signature, false))
        assertEquals(
            TaskLimits.StopReason.RETRIES_EXHAUSTED,
            limits.recordStep(signature, false)
        )
    }

    @Test
    fun `a success clears the failure streak for the same action`() {
        val signature = "send_whatsapp|text=hi"
        assertNull(limits.recordStep(signature, false))
        assertNull(limits.recordStep(signature, false))
        assertNull(limits.recordStep(signature, true))

        assertNull(limits.recordStep(signature, false))
        assertNull(limits.recordStep(signature, false))
        assertEquals(
            TaskLimits.StopReason.RETRIES_EXHAUSTED,
            limits.recordStep(signature, false)
        )
    }

    @Test
    fun `different actions carry independent retry counts`() {
        assertNull(limits.recordStep("tap|label=Send", false))
        assertNull(limits.recordStep("tap|label=Send", false))
        assertNull(limits.recordStep("type|text=hello", false))
        assertNull(limits.recordStep("type|text=hello", false))
        assertEquals(2, limits.attemptsFor("tap|label=Send"))
    }

    @Test
    fun `hands back after two minutes without progress`() {
        assertNull(limits.checkTimeout())
        now += 119_999L
        assertNull(limits.checkTimeout())
        now += 1L
        assertEquals(TaskLimits.StopReason.NO_PROGRESS, limits.checkTimeout())
    }

    @Test
    fun `a successful step resets the no-progress timer`() {
        now += 100_000L
        assertNull(limits.recordStep("tap|label=Next", true))
        now += 100_000L
        assertNull(limits.checkTimeout())
        now += 20_000L
        assertEquals(TaskLimits.StopReason.NO_PROGRESS, limits.checkTimeout())
    }

    @Test
    fun `noteProgress resets the timer after a user resume`() {
        now += 119_000L
        limits.noteProgress()
        now += 119_000L
        assertNull(limits.checkTimeout())
    }
}
