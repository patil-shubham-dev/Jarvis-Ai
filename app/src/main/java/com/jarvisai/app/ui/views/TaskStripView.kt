package com.jarvisai.app.ui.views

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.jarvisai.app.R
import com.jarvisai.app.ui.task.TaskPhase
import com.jarvisai.app.ui.task.TaskStripUiState

/**
 * One task strip, rendered at chat size. The overlay and the expanded sheet
 * show the same fields from the same [TaskStripUiState]; only the layout and
 * the available actions differ.
 *
 * It deliberately shows "STEP n" instead of a total when the planner has not
 * committed to one, and an indeterminate trace instead of a fake percentage.
 */
class TaskStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var onPauseClick: (() -> Unit)? = null
    var onStopClick: (() -> Unit)? = null

    private val liveDot: View
    private val title: TextView
    private val tag: TextView
    private val elapsed: TextView
    private val nowLabel: TextView
    private val now: TextView
    private val holdRow: View
    private val holdText: TextView
    private val progress: LinearProgressIndicator
    private val counter: TextView
    private val pause: MaterialButton
    private val stop: MaterialButton

    private var state = TaskStripUiState()
    private var pulse: ObjectAnimator? = null

    private val ticker = object : Runnable {
        override fun run() {
            updateElapsed()
            if (state.isActive) postDelayed(this, 1_000L)
        }
    }

    init {
        LayoutInflater.from(context).inflate(R.layout.view_task_strip, this, true)
        orientation = VERTICAL
        setBackgroundResource(R.drawable.bg_surface_raised)
        val horizontal = resources.getDimensionPixelSize(R.dimen.space_12)
        val top = resources.getDimensionPixelSize(R.dimen.space_10)
        val bottom = resources.getDimensionPixelSize(R.dimen.space_4)
        setPadding(horizontal, top, horizontal, bottom)

        liveDot = findViewById(R.id.stripLiveDot)
        title = findViewById(R.id.stripTitle)
        tag = findViewById(R.id.stripTag)
        elapsed = findViewById(R.id.stripElapsed)
        nowLabel = findViewById(R.id.stripNowLabel)
        now = findViewById(R.id.stripNow)
        holdRow = findViewById(R.id.stripHoldRow)
        holdText = findViewById(R.id.stripHoldText)
        progress = findViewById(R.id.stripProgress)
        counter = findViewById(R.id.stripCounter)
        pause = findViewById(R.id.stripPause)
        stop = findViewById(R.id.stripStop)

        pause.setOnClickListener { onPauseClick?.invoke() }
        stop.setOnClickListener { onStopClick?.invoke() }
        isVisible = false
    }

    fun render(next: TaskStripUiState) {
        state = next
        if (!next.isVisible) {
            isVisible = false
            stopTicker()
            stopPulse()
            return
        }
        isVisible = true

        title.text = next.title
        tag.text = next.appLabel
        tag.isVisible = next.appLabel.isNotBlank()
        nowLabel.text = context.getString(R.string.task_now)
        now.text = when {
            next.phase == TaskPhase.PLAN -> context.getString(R.string.task_planning_now)
            next.phase == TaskPhase.STOPPING -> context.getString(R.string.task_stopping)
            next.phase == TaskPhase.PAUSED && next.now.isBlank() ->
                context.getString(R.string.task_paused_now)
            next.phase == TaskPhase.HELD && next.now.isBlank() ->
                context.getString(R.string.task_waiting)
            else -> next.now
        }
        holdRow.isVisible = next.phase == TaskPhase.HELD || !next.holdText.isNullOrBlank()
        holdText.text = next.holdText?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.task_waiting)
        counter.text = when {
            next.totalSteps != null && next.stepNumber > 0 ->
                context.getString(R.string.task_step_of, next.stepNumber, next.totalSteps)
            next.stepNumber > 0 -> context.getString(R.string.task_step, next.stepNumber)
            else -> context.getString(R.string.task_planning)
        }

        pause.isVisible = next.canPause
        val paused = next.phase == TaskPhase.PAUSED
        pause.setText(if (paused) R.string.task_resume else R.string.task_pause)
        pause.setIconResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        stop.isVisible = next.canStop

        tintDot(next.phase)
        renderTrace(next)
        updateElapsed()
        if (next.phase == TaskPhase.LIVE) startPulse() else stopPulse()
        startTicker()
    }

    private fun tintDot(phase: TaskPhase) {
        val color = when (phase) {
            TaskPhase.PAUSED, TaskPhase.STOPPING -> R.color.muted
            else -> R.color.accent
        }
        liveDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(context, color)
        )
    }

    private fun renderTrace(next: TaskStripUiState) {
        val total = next.totalSteps
        if (total != null && total > 0) {
            progress.isIndeterminate = false
            progress.max = total
            progress.progress = next.stepNumber.coerceIn(0, total)
        } else {
            progress.isIndeterminate =
                next.phase == TaskPhase.PLAN || next.phase == TaskPhase.LIVE
            if (!progress.isIndeterminate) progress.progress = 0
        }
    }

    private fun updateElapsed() {
        if (state.startedAt <= 0L) {
            elapsed.text = ""
            elapsed.contentDescription = null
            return
        }
        val millis = (System.currentTimeMillis() - state.startedAt).coerceAtLeast(0L)
        val text = formatElapsed(millis)
        elapsed.text = text
        elapsed.contentDescription = context.getString(R.string.task_elapsed) + " " + text
    }

    private fun formatElapsed(millis: Long): String {
        val totalSeconds = millis / 1_000L
        val seconds = totalSeconds % 60
        val minutes = (totalSeconds / 60) % 60
        val hours = totalSeconds / 3_600
        return if (hours > 0) {
            String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }

    private fun startTicker() {
        removeCallbacks(ticker)
        post(ticker)
    }

    private fun stopTicker() {
        removeCallbacks(ticker)
    }

    private fun startPulse() {
        if (pulse != null) return
        // Reduced motion: keep the dot steady rather than pulsing.
        if (!ValueAnimator.areAnimatorsEnabled()) {
            liveDot.alpha = 1f
            return
        }
        pulse = ObjectAnimator.ofFloat(liveDot, View.ALPHA, 1f, 0.35f).apply {
            duration = 900L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        liveDot.alpha = 1f
    }

    override fun onDetachedFromWindow() {
        stopTicker()
        stopPulse()
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (state.isActive) {
            startTicker()
            if (state.phase == TaskPhase.LIVE) startPulse()
        }
    }
}
