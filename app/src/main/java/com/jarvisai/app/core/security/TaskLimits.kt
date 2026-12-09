package com.jarvisai.app.core.security

/**
 * Bounded execution rules for one autonomous task.
 *
 * The limits come from docs/MOBILE_CONTROL.md: hand the task back after 15
 * steps, after 2 retries of the same action, or after 2 minutes without
 * progress. This is pure logic (no Android classes) so it can be unit-tested.
 */
class TaskLimits(
    private val maxSteps: Int = 15,
    private val maxRetriesPerStep: Int = 2,
    private val noProgressTimeoutMs: Long = 120_000L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {

    enum class StopReason { STEP_LIMIT, RETRIES_EXHAUSTED, NO_PROGRESS }

    private var stepsTaken = 0
    private val failuresBySignature = mutableMapOf<String, Int>()
    private var lastProgressAt = clock()

    fun startTask() {
        stepsTaken = 0
        failuresBySignature.clear()
        lastProgressAt = clock()
    }

    /** Counts any meaningful change as progress, including a user resume. */
    fun noteProgress() {
        lastProgressAt = clock()
    }

    fun canStartStep(): StopReason? =
        if (stepsTaken >= maxSteps) StopReason.STEP_LIMIT else null

    /**
     * Records one attempt. Failing the same action more than
     * [maxRetriesPerStep] times hands the task back; a success clears the
     * failure streak and counts as progress.
     */
    fun recordStep(signature: String, succeeded: Boolean): StopReason? {
        stepsTaken++
        if (succeeded) {
            failuresBySignature.clear()
            noteProgress()
            return null
        }
        val failures = (failuresBySignature[signature] ?: 0) + 1
        failuresBySignature[signature] = failures
        return if (failures > maxRetriesPerStep) StopReason.RETRIES_EXHAUSTED else null
    }

    fun checkTimeout(): StopReason? =
        if (clock() - lastProgressAt >= noProgressTimeoutMs) StopReason.NO_PROGRESS else null

    val stepCount: Int get() = stepsTaken

    fun attemptsFor(signature: String): Int = failuresBySignature[signature] ?: 0
}
