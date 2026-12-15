package com.jarvisai.app.ui.task

import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.core.skills.ExecutionTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStripStateMapperTest {

    private fun tracker(
        status: ExecutionTracker.Status = ExecutionTracker.Status.IN_PROGRESS,
        steps: List<ExecutionTracker.Step> = emptyList(),
        total: Int? = null,
        hold: ExecutionTracker.Hold? = null
    ) = ExecutionTracker.State(
        goal = "Send Priya the invoice",
        steps = steps,
        status = status,
        startTime = 1_000L,
        totalSteps = total,
        hold = hold
    )

    private fun step(tool: String, description: String = "Tapping Priya") =
        ExecutionTracker.Step(description = description, skillName = tool)

    @Test
    fun `no tracker hides the strip`() {
        val ui = TaskStripStateMapper.map(null, TaskControl.State.IDLE, null)
        assertEquals(TaskPhase.HIDDEN, ui.phase)
        assertFalse(ui.isVisible)
    }

    @Test
    fun `planning appears before the first step`() {
        val ui = TaskStripStateMapper.map(
            tracker(),
            TaskControl.State.RUNNING,
            null
        )
        assertEquals(TaskPhase.PLAN, ui.phase)
        assertEquals("", ui.now)
        assertEquals("JARVIS", ui.appLabel)
        assertEquals(0, ui.stepNumber)
        assertTrue(ui.canStop)
        assertFalse(ui.canPause)
    }

    @Test
    fun `a step with a running task is live`() {
        val ui = TaskStripStateMapper.map(
            tracker(steps = listOf(step("send_whatsapp"))),
            TaskControl.State.RUNNING,
            null
        )
        assertEquals(TaskPhase.LIVE, ui.phase)
        assertEquals("Tapping Priya", ui.now)
        assertEquals("WHATSAPP", ui.appLabel)
        assertEquals(1, ui.stepNumber)
        assertEquals("Pause", ui.pauseLabel)
        assertTrue(ui.canPause)
        assertTrue(ui.canStop)
    }

    @Test
    fun `a user pause shows the reason and offers resume`() {
        val ui = TaskStripStateMapper.map(
            tracker(steps = listOf(step("open_settings"))),
            TaskControl.State.PAUSED,
            "You switched apps"
        )
        assertEquals(TaskPhase.PAUSED, ui.phase)
        assertEquals("You switched apps", ui.now)
        assertEquals("Resume", ui.pauseLabel)
        assertEquals("SETTINGS", ui.appLabel)
        assertTrue(ui.canPause)
        assertTrue(ui.canStop)
    }

    @Test
    fun `a hold wins over a pause and hides resume`() {
        val ui = TaskStripStateMapper.map(
            tracker(
                steps = listOf(step("send_whatsapp")),
                hold = ExecutionTracker.Hold(
                    ExecutionTracker.HoldKind.APPROVAL,
                    "Send a WhatsApp message to Priya"
                )
            ),
            TaskControl.State.PAUSED,
            "Paused by you"
        )
        assertEquals(TaskPhase.HELD, ui.phase)
        assertEquals("Send a WhatsApp message to Priya", ui.now)
        assertEquals("Send a WhatsApp message to Priya", ui.holdText)
        assertFalse(ui.canPause)
        assertTrue(ui.canStop)
        assertTrue(ui.isVisible)
    }

    @Test
    fun `a requested stop is stated instead of pretending the task is live`() {
        val ui = TaskStripStateMapper.map(
            tracker(steps = listOf(step("send_whatsapp"))),
            TaskControl.State.IDLE,
            null,
            stopRequested = true
        )
        assertEquals(TaskPhase.STOPPING, ui.phase)
        assertFalse(ui.canPause)
        assertFalse(ui.canStop)
        assertTrue(ui.isActive)
        assertTrue(ui.isVisible)
    }

    @Test
    fun `a completed task hides the strip so the receipt can end the thread`() {
        val ui = TaskStripStateMapper.map(
            tracker(status = ExecutionTracker.Status.COMPLETED, steps = listOf(step("send_email"))),
            TaskControl.State.IDLE,
            null
        )
        assertEquals(TaskPhase.DONE, ui.phase)
        assertFalse(ui.isVisible)
    }

    @Test
    fun `a failed task hides the strip`() {
        val ui = TaskStripStateMapper.map(
            tracker(status = ExecutionTracker.Status.FAILED, steps = listOf(step("send_email"))),
            TaskControl.State.IDLE,
            null
        )
        assertEquals(TaskPhase.FAILED, ui.phase)
        assertFalse(ui.isVisible)
    }

    @Test
    fun `the strip never invents a step total`() {
        val ui = TaskStripStateMapper.map(
            tracker(steps = listOf(step("send_whatsapp"))),
            TaskControl.State.RUNNING,
            null
        )
        assertNull(ui.totalSteps)
    }

    @Test
    fun `a known total is passed through`() {
        val ui = TaskStripStateMapper.map(
            tracker(steps = listOf(step("send_whatsapp")), total = 5),
            TaskControl.State.RUNNING,
            null
        )
        assertEquals(5, ui.totalSteps)
    }

    @Test
    fun `app tags cover the shipped skills and fall back safely`() {
        assertEquals("WHATSAPP", TaskStripStateMapper.appLabel("send_whatsapp"))
        assertEquals("EMAIL", TaskStripStateMapper.appLabel("compose_email"))
        assertEquals("SPOTIFY", TaskStripStateMapper.appLabel("spotify_play"))
        assertEquals("SETTINGS", TaskStripStateMapper.appLabel("open_settings"))
        assertEquals("JARVIS", TaskStripStateMapper.appLabel(null))
        assertEquals("JARVIS", TaskStripStateMapper.appLabel("unknown"))
        assertEquals("TAP", TaskStripStateMapper.appLabel("tap"))
    }

    @Test
    fun `a blank goal is titled Task rather than empty`() {
        val ui = TaskStripStateMapper.map(
            ExecutionTracker.State(
                goal = "   ",
                status = ExecutionTracker.Status.IN_PROGRESS
            ),
            TaskControl.State.RUNNING,
            null
        )
        assertEquals("Task", ui.title)
    }
}
