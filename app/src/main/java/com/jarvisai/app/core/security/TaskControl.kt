package com.jarvisai.app.core.security

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's control over a running task.
 *
 * The planner checks [checkpoint] between steps, so a pause never interrupts a
 * gesture halfway. The overlay registers taps through [requestPause],
 * [resumeTask], and [requestStop]; it observes [state] to show its controls.
 *
 * A stop is sticky: once requested, every later checkpoint fails and the task
 * winds down. Starting a new task calls [beginTask], which clears it.
 */
@Singleton
class TaskControl @Inject constructor() {

    enum class State { IDLE, RUNNING, PAUSED }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _pauseReason = MutableStateFlow<String?>(null)
    val pauseReason: StateFlow<String?> = _pauseReason.asStateFlow()

    private val lock = Any()
    private var resumeSignal: CompletableDeferred<Boolean>? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var screenResetPending = false

    /**
     * True while the privacy card is waiting for the user to finish a sensitive
     * step in another app. Their taps there are expected, so they must not be
     * mistaken for a takeover and must not require a second Resume.
     */
    @Volatile
    private var privacyPauseActive = false

    /**
     * True while the approval gate is waiting for Approve / Edit / Cancel. The
     * user may pull down the notification shade to reach the fallback card, so
     * system-UI and app-switch events must not count as a takeover. The
     * post-approval package check still catches a real screen change.
     */
    @Volatile
    private var approvalWaitActive = false

    fun beginTask() {
        synchronized(lock) {
            stopRequested = false
            screenResetPending = false
            privacyPauseActive = false
            approvalWaitActive = false
            resumeSignal = null
            _pauseReason.value = null
            _state.value = State.RUNNING
            // Grace window: a window change right at task start belongs to the
            // app Jarvis is about to open, not a human takeover.
            lastAutomatedActionAt = android.os.SystemClock.elapsedRealtime()
        }
    }

    fun requestPause(reason: String) {
        synchronized(lock) {
            if (_state.value != State.RUNNING) return
            if (resumeSignal != null) return
            resumeSignal = CompletableDeferred()
            _pauseReason.value = reason
            _state.value = State.PAUSED
        }
    }

    /**
     * A pause caused by the user touching another app. Ignored during a
     * privacy pause, where touching the app underneath is the whole point.
     */
    fun requestUserPause(reason: String) {
        if (privacyPauseActive || approvalWaitActive) return
        requestPause(reason)
    }

    fun beginPrivacyPause() {
        privacyPauseActive = true
    }

    fun endPrivacyPause() {
        privacyPauseActive = false
    }

    fun beginApprovalWait() {
        approvalWaitActive = true
    }

    fun endApprovalWait() {
        approvalWaitActive = false
    }

    /**
     * Completes a pending pause (if any) and returns false. The planner also
     * watches [stopRequested] outside of pause, so Stop works at any time.
     */
    fun requestStop() {
        val signal = synchronized(lock) {
            stopRequested = true
            val pending = resumeSignal
            resumeSignal = null
            _pauseReason.value = null
            _state.value = State.IDLE
            pending
        }
        signal?.complete(false)
    }

    fun resumeTask(): Boolean {
        val signal = synchronized(lock) {
            if (_state.value != State.PAUSED) return false
            val pending = resumeSignal ?: return false
            resumeSignal = null
            _pauseReason.value = null
            _state.value = State.RUNNING
            screenResetPending = true
            pending
        }
        signal.complete(true)
        return true
    }

    /**
     * True once after a resume. The planner resets its tree snapshot so the
     * next observation is a full read instead of a delta around a stale
     * action. Consuming clears the flag.
     */
    fun consumeScreenReset(): Boolean {
        if (!screenResetPending) return false
        screenResetPending = false
        return true
    }

    /**
     * Returns true when the planner may continue. Suspends while paused and
     * returns false after a stop.
     */
    suspend fun checkpoint(): Boolean {
        val signal = synchronized(lock) {
            if (stopRequested) return false
            if (_state.value == State.PAUSED) resumeSignal else return true
        }
        return signal?.await() ?: false
    }

    /**
     * Marks a moment when Jarvis itself is changing the screen. The
     * accessibility service uses this to tell its own actions apart from a
     * human takeover.
     */
    @Volatile
    var lastAutomatedActionAt: Long = 0L
        private set

    fun noteAutomatedAction() {
        lastAutomatedActionAt = android.os.SystemClock.elapsedRealtime()
    }

    fun isStopRequested(): Boolean = stopRequested

    fun isTaskRunning(): Boolean = _state.value != State.IDLE

    fun finishTask() {
        synchronized(lock) {
            resumeSignal?.complete(false)
            resumeSignal = null
            _pauseReason.value = null
            stopRequested = false
            privacyPauseActive = false
            approvalWaitActive = false
            _state.value = State.IDLE
        }
    }
}
