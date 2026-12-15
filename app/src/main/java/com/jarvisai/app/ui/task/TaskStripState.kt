package com.jarvisai.app.ui.task

import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.core.skills.ExecutionTracker

/** The mechanism states, collapsed to what the strip can honestly show. */
enum class TaskPhase { HIDDEN, PLAN, LIVE, PAUSED, HELD, STOPPING, DONE, FAILED }

/**
 * Everything the task strip draws. Produced by [TaskStripStateMapper] from the
 * real task state; the view never invents progress or a step total.
 */
data class TaskStripUiState(
    val phase: TaskPhase = TaskPhase.HIDDEN,
    val title: String = "",
    val appLabel: String = "",
    val now: String = "",
    val holdText: String? = null,
    val stepNumber: Int = 0,
    val totalSteps: Int? = null,
    val startedAt: Long = 0L,
    val pauseLabel: String = "Pause",
    val canPause: Boolean = false,
    val canStop: Boolean = false
) {
    val isVisible: Boolean
        get() = phase != TaskPhase.HIDDEN &&
            phase != TaskPhase.DONE &&
            phase != TaskPhase.FAILED

    val isActive: Boolean
        get() = phase == TaskPhase.PLAN ||
            phase == TaskPhase.LIVE ||
            phase == TaskPhase.PAUSED ||
            phase == TaskPhase.HELD ||
            phase == TaskPhase.STOPPING
}

/**
 * Pure mapping from the execution tracker and the user's task controls to the
 * strip state. Kept free of Android types so it can be unit tested.
 */
object TaskStripStateMapper {

    fun map(
        tracker: ExecutionTracker.State?,
        control: TaskControl.State,
        pauseReason: String?,
        stopRequested: Boolean = false
    ): TaskStripUiState {
        if (tracker == null) return TaskStripUiState()

        return when (tracker.status) {
            ExecutionTracker.Status.IDLE -> TaskStripUiState()

            ExecutionTracker.Status.COMPLETED -> base(tracker).copy(phase = TaskPhase.DONE)

            ExecutionTracker.Status.FAILED -> base(tracker).copy(phase = TaskPhase.FAILED)

            ExecutionTracker.Status.IN_PROGRESS -> {
                // A stop is sticky and may take until the end of the current
                // gesture. Say so rather than pretending the task is still live.
                if (stopRequested) {
                    return base(tracker).copy(
                        phase = TaskPhase.STOPPING,
                        canPause = false,
                        canStop = false
                    )
                }
                val hold = tracker.hold
                val phase = when {
                    hold != null -> TaskPhase.HELD
                    control == TaskControl.State.PAUSED -> TaskPhase.PAUSED
                    tracker.steps.isEmpty() -> TaskPhase.PLAN
                    else -> TaskPhase.LIVE
                }
                base(tracker).copy(
                    phase = phase,
                    now = when (phase) {
                        TaskPhase.HELD -> hold?.label.orEmpty()
                        TaskPhase.PAUSED -> pauseReason.orEmpty()
                        TaskPhase.PLAN -> ""
                        else -> currentStep(tracker)
                    },
                    holdText = hold?.label,
                    pauseLabel = if (phase == TaskPhase.PAUSED) "Resume" else "Pause",
                    canPause = phase == TaskPhase.LIVE || phase == TaskPhase.PAUSED,
                    canStop = true
                )
            }
        }
    }

    private fun base(tracker: ExecutionTracker.State) = TaskStripUiState(
        title = tracker.goal.trim().ifBlank { "Task" },
        appLabel = appLabel(tracker.steps.lastOrNull()?.skillName),
        stepNumber = tracker.steps.size,
        totalSteps = tracker.totalSteps,
        startedAt = tracker.startTime
    )

    private fun currentStep(tracker: ExecutionTracker.State): String =
        tracker.steps.lastOrNull()?.description?.takeIf { it.isNotBlank() }
            ?: tracker.steps.lastOrNull()?.skillName?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
            ?: "Reading the screen"

    /**
     * Short, upper-case app tag. Values come from the tool names the planner
     * actually uses; unknown tools fall back to a trimmed version of the name.
     */
    fun appLabel(toolName: String?): String {
        val key = toolName?.lowercase().orEmpty()
        return when {
            key.contains("whatsapp") -> "WHATSAPP"
            key.contains("instagram") -> "INSTAGRAM"
            key.contains("spotify") -> "SPOTIFY"
            key.contains("email") || key.contains("gmail") -> "EMAIL"
            key.contains("calendar") -> "CALENDAR"
            key.contains("settings") -> "SETTINGS"
            key.contains("file") -> "FILES"
            key.isBlank() || key == "unknown" -> "JARVIS"
            else -> key.replace('_', ' ').uppercase().take(11)
        }
    }
}
