package com.jarvisai.app.core.skills

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks the current state of autonomous execution.
 * Allows JARVIS to know "What was I doing?" and "What went wrong?".
 *
 * The state is exposed as a [StateFlow] so the chat strip and the overlay can
 * describe the same task without copying progress into chat messages. All
 * mutations happen under [lock]: the planner writes from a background
 * coroutine while the UI reads.
 */
@Singleton
class ExecutionTracker @Inject constructor() {

    enum class HoldKind { APPROVAL, PRIVACY }

    /** A task waiting on the user, not an ending. It resumes at the same step. */
    data class Hold(
        val kind: HoldKind,
        val label: String
    )

    data class State(
        val goal: String,
        val steps: List<Step> = emptyList(),
        val status: Status = Status.IDLE,
        val startTime: Long = System.currentTimeMillis(),
        /** Null when the planner has not committed to a fixed step count. */
        val totalSteps: Int? = null,
        val hold: Hold? = null
    )

    data class Step(
        val description: String?,
        val skillName: String?,
        val result: SkillResult? = null,
        val timestamp: Long = System.currentTimeMillis()
    )

    enum class Status {
        IDLE, IN_PROGRESS, COMPLETED, FAILED
    }

    private val lock = Any()
    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    fun startGoal(goal: String, totalSteps: Int? = null) {
        synchronized(lock) {
            _state.value = State(
                goal = goal,
                status = Status.IN_PROGRESS,
                totalSteps = totalSteps
            )
        }
        Log.d("ExecutionTracker", "New Goal: $goal")
    }

    fun addStep(description: String?, skillName: String?) {
        synchronized(lock) {
            val current = _state.value ?: return
            _state.value = current.copy(
                steps = current.steps + Step(
                    description = description ?: "Action",
                    skillName = skillName ?: "unknown"
                )
            )
        }
    }

    fun updateLastStep(result: SkillResult) {
        synchronized(lock) {
            val current = _state.value ?: return
            val last = current.steps.lastOrNull() ?: return
            _state.value = current.copy(
                steps = current.steps.dropLast(1) + last.copy(result = result)
            )
            if (!result.success) {
                Log.e("ExecutionTracker", "Step Failed: ${result.message}")
            }
        }
    }

    /** Marks a user-facing hold without ending the task. */
    fun markHeld(kind: HoldKind, label: String) {
        synchronized(lock) {
            val current = _state.value ?: return
            _state.value = current.copy(hold = Hold(kind, label))
        }
    }

    fun clearHold() {
        synchronized(lock) {
            val current = _state.value ?: return
            if (current.hold == null) return
            _state.value = current.copy(hold = null)
        }
    }

    fun completeGoal() {
        val goal = synchronized(lock) {
            val current = _state.value ?: return
            _state.value = current.copy(status = Status.COMPLETED, hold = null)
            current.goal
        }
        Log.d("ExecutionTracker", "Goal Completed: $goal")
    }

    fun failGoal(reason: String) {
        val goal = synchronized(lock) {
            val current = _state.value ?: return
            _state.value = current.copy(status = Status.FAILED, hold = null)
            current.goal
        }
        Log.e("ExecutionTracker", "Goal Failed: $goal | Reason: $reason")
    }

    fun getCurrentState(): State? = _state.value

    fun getHistorySummary(): String {
        val state = _state.value ?: return "No active goal."
        return buildString {
            append("Current Goal: ${state.goal}\n")
            append("Status: ${state.status}\n")
            append("Steps:\n")
            state.steps.forEachIndexed { i, step ->
                append("${i + 1}. ${step.description} -> ${step.result?.message ?: "Pending"}\n")
            }
        }
    }
}
