package com.jarvisai.app.ui.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.jarvisai.app.R
import com.jarvisai.app.service.JarvisOverlayService.OrbState
import kotlin.math.PI
import kotlin.math.sin

/**
 * The floating orb: a small paper disc with a quiet ring.
 *
 * Deliberately static at rest. Motion is reserved for states where Jarvis is
 * actually listening or working, and is skipped when the system has
 * animations disabled. The accent is the ring, never a large fill.
 */
class JarvisOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val paperColor = context.getColor(R.color.paper)
    private val lineColor = context.getColor(R.color.line)
    private val idleRingColor = context.getColor(R.color.sub)
    private val activeColor = context.getColor(R.color.accent)
    private val pausedColor = context.getColor(R.color.warn)
    private val successColor = context.getColor(R.color.good)
    private val errorColor = context.getColor(R.color.bad)

    private var currentState = OrbState.IDLE
    private var targetColor = idleRingColor
    private var currentColor = idleRingColor
    private var colorAnimator: ValueAnimator? = null
    private var pulseValue = 0f
    private var animator: ValueAnimator? = null

    fun setState(state: OrbState) {
        if (currentState == state) return
        currentState = state

        targetColor = when (state) {
            OrbState.IDLE, OrbState.HIDDEN -> idleRingColor
            OrbState.LISTENING, OrbState.THINKING,
            OrbState.ANALYZING, OrbState.EXECUTING -> activeColor
            OrbState.PAUSED -> pausedColor
            OrbState.SUCCESS -> successColor
            OrbState.ERROR -> errorColor
        }

        colorAnimator?.cancel()
        colorAnimator = null
        if (!ValueAnimator.areAnimatorsEnabled()) {
            currentColor = targetColor
            invalidate()
        } else {
            colorAnimator = ValueAnimator.ofArgb(currentColor, targetColor).apply {
                duration = 300
                addUpdateListener {
                    currentColor = it.animatedValue as Int
                    invalidate()
                }
                start()
            }
        }

        syncMotion()
    }

    private fun isWorking(state: OrbState): Boolean = when (state) {
        OrbState.LISTENING, OrbState.THINKING,
        OrbState.ANALYZING, OrbState.EXECUTING -> true
        else -> false
    }

    private fun syncMotion() {
        if (isWorking(currentState) && ValueAnimator.areAnimatorsEnabled()) {
            if (animator?.isRunning == true) return
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener {
                    pulseValue = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animator?.cancel()
            animator = null
            pulseValue = 0f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncMotion()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
        animator = null
        colorAnimator?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        val centerX = width / 2f
        val centerY = height / 2f
        val stroke = resources.displayMetrics.density
        val discRadius = width / 2f - stroke

        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = paperColor
        canvas.drawCircle(centerX, centerY, discRadius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = lineColor
        canvas.drawCircle(centerX, centerY, discRadius - stroke / 2f, paint)

        // A faint halo only while working; at rest the orb is completely still.
        if (isWorking(currentState)) {
            paint.style = Paint.Style.FILL
            paint.color = adjustAlpha(currentColor, 0.10f)
            canvas.drawCircle(centerX, centerY, discRadius * (0.9f + 0.1f * pulseValue), paint)
        }

        val ringRadius = width * (15f / 58f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke * 1.5f
        paint.color = currentColor
        canvas.drawCircle(centerX, centerY, ringRadius, paint)

        val dotRadius = width * (5.5f / 58f) * (0.92f + 0.08f * sin(pulseValue * PI).toFloat())
        paint.style = Paint.Style.FILL
        paint.color = adjustAlpha(currentColor, 0.85f)
        canvas.drawCircle(centerX, centerY, dotRadius, paint)
    }

    private fun adjustAlpha(color: Int, factor: Float): Int {
        return Color.argb(
            (Color.alpha(color) * factor).toInt(),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }
}
