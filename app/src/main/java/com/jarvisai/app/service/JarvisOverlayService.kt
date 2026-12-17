package com.jarvisai.app.service

import android.animation.ValueAnimator
import android.app.Service
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.util.Log

import com.google.android.material.button.MaterialButton
import com.jarvisai.app.R
import com.jarvisai.app.core.security.ActionApproval
import com.jarvisai.app.core.security.ApprovalCategory
import com.jarvisai.app.core.security.ApprovalGate
import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.notifications.JarvisNotificationManager
import com.jarvisai.app.ui.activities.MainActivity
import kotlinx.coroutines.*

import com.jarvisai.app.core.skills.SkillManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

private const val TAG = "JarvisOverlay"

@AndroidEntryPoint
class JarvisOverlayService : Service(), ApprovalGate.Presenter {

    @Inject
    lateinit var skillManager: SkillManager

    @Inject
    lateinit var approvalGate: ApprovalGate

    @Inject
    lateinit var taskControl: TaskControl

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var borderView: View? = null
    private var visualizerView: com.jarvisai.app.ui.views.ExecutionVisualizerView? = null
    private var timelineView: View? = null
    private var meetingPillView: View? = null
    private var interventionView: View? = null
    private var isTaskRunning = false
    private var currentOrbState = OrbState.HIDDEN
    private var hasShownOrbCaption = false
    private var captionRunnable: Runnable? = null

    enum class OrbState {
        HIDDEN, IDLE, LISTENING, THINKING, ANALYZING, EXECUTING, PAUSED, SUCCESS, ERROR
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        JarvisNotificationManager.ensureChannels(this)
        
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Updated to match manifest and added required property in manifest
            startForeground(NOTIF_ID, buildNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }
        
        // Overlay is hidden by default now
        skillManager.setOverlay(this)
        approvalGate.registerPresenter(this)
        observeTaskControl()
    }

    private var hideRunnable: Runnable? = null

    private fun showOverlay() {
        if (overlayView != null) {
            overlayView?.fadeTo(1f, 300)
            resetAutoHideTimer()
            return
        }

        overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or 
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 24
            y = 200
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        overlayView?.setOnTouchListener { _, event ->
            resetAutoHideTimer()
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    com.jarvisai.app.utils.HapticUtil.vibrate(this, com.jarvisai.app.utils.HapticUtil.Pattern.LIGHT)
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val diffX = (event.rawX - initialTouchX).toInt()
                    val diffY = (event.rawY - initialTouchY).toInt()
                    if (Math.abs(diffX) < 10 && Math.abs(diffY) < 10) {
                        com.jarvisai.app.utils.HapticUtil.vibrate(this, com.jarvisai.app.utils.HapticUtil.Pattern.MEDIUM)
                        launchJarvis()
                    }
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    params.x = initialX + (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    try {
                        windowManager?.updateViewLayout(overlayView, params)
                    } catch (e: Exception) {
                        Log.w(TAG, "Overlay move failed", e)
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager?.addView(overlayView, params)
            bindOverlayControls(overlayView!!)
            showOrbCaptionOnce()
            resetAutoHideTimer()
        } catch (e: Exception) {
            overlayView = null
        }
    }

    /**
     * The orb explains itself once, then stays quiet. A permanent label over
     * someone else's app would be worse than no label.
     */
    private fun showOrbCaptionOnce() {
        if (hasShownOrbCaption) return
        hasShownOrbCaption = true
        val caption = overlayView?.findViewById<View>(R.id.orb_caption) ?: return
        captionRunnable?.let { handler.removeCallbacks(it) }
        caption.visibility = View.VISIBLE
        captionRunnable = Runnable {
            caption.fadeTo(0f, 200) {
                caption.visibility = View.GONE
                caption.alpha = 1f
            }
        }
        handler.postDelayed(captionRunnable!!, 4000)
    }

    private fun hideOrbCaption() {
        captionRunnable?.let { handler.removeCallbacks(it) }
        overlayView?.findViewById<View>(R.id.orb_caption)?.visibility = View.GONE
    }

    private fun observeTaskControl() {
        serviceScope.launch {
            taskControl.state.collect { state ->
                renderTaskState(state)
            }
        }
    }

    private fun renderTaskState(state: TaskControl.State) {
        if (state != TaskControl.State.IDLE && overlayView == null) {
            showOverlay()
        }
        val root = overlayView ?: return
        val controls = root.findViewById<View>(R.id.overlay_controls) ?: return
        val pause = root.findViewById<View>(R.id.control_pause)
        val resume = root.findViewById<View>(R.id.control_resume)
        val stop = root.findViewById<View>(R.id.control_stop)

        when (state) {
            TaskControl.State.IDLE -> {
                isTaskRunning = false
                controls.visibility = View.GONE
            }
            TaskControl.State.RUNNING -> {
                isTaskRunning = true
                hideOrbCaption()
                controls.visibility = View.VISIBLE
                pause.visibility = View.VISIBLE
                resume.visibility = View.GONE
                stop.visibility = View.VISIBLE
            }
            TaskControl.State.PAUSED -> {
                isTaskRunning = true
                hideOrbCaption()
                controls.visibility = View.VISIBLE
                pause.visibility = View.GONE
                resume.visibility = View.VISIBLE
                stop.visibility = View.VISIBLE
                setOrbState(OrbState.PAUSED)
                updateStatus(taskControl.pauseReason.value ?: getString(R.string.overlay_paused))
            }
        }
        resetAutoHideTimer()
    }

    private fun bindOverlayControls(root: View) {
        root.findViewById<View>(R.id.control_pause).setOnClickListener {
            taskControl.requestPause("Paused by you")
        }
        root.findViewById<View>(R.id.control_resume).setOnClickListener {
            if (taskControl.resumeTask()) {
                updateStatus(getString(R.string.overlay_continuing))
                setOrbState(OrbState.ANALYZING)
            }
        }
        root.findViewById<View>(R.id.control_stop).setOnClickListener {
            taskControl.requestStop()
            approvalGate.cancelPending()
            updateStatus(getString(R.string.task_stopping))
            setOrbState(OrbState.IDLE)
        }
    }

    private fun resetAutoHideTimer() {
        hideRunnable?.let { handler.removeCallbacks(it) }
        
        // Don't hide if task is running or Jarvis is talking/listening
        if (isTaskRunning || currentOrbState == OrbState.LISTENING || currentOrbState == OrbState.THINKING || currentOrbState == OrbState.ANALYZING || currentOrbState == OrbState.EXECUTING || currentOrbState == OrbState.PAUSED) return
        hideRunnable = Runnable {
            overlayView?.fadeTo(0f, 1000) {
                hideOverlay()
            }
        }
        handler.postDelayed(hideRunnable!!, 5000)
    }

    /**
     * Shows a pulsing blue border around the screen to indicate JARVIS is performing a task.
     */
    fun setExecutionMode(active: Boolean) {
        isTaskRunning = active
        handler.post {
            if (active) {
                setOrbState(OrbState.EXECUTING)
                showBorder(getColor(R.color.accent))
                overlayView?.alpha = 0.5f // Fade to be less intrusive
            } else {
                setOrbState(OrbState.IDLE)
                hideBorder()
                hideTimeline()
                overlayView?.alpha = 1.0f
            }
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    fun setOrbState(state: OrbState) {
        currentOrbState = state
        handler.post {
            val currentOverlay = overlayView
            if (state == OrbState.HIDDEN) {
                hideOverlay()
                return@post
            }
            
            if (currentOverlay == null) {
                showOverlay()
            }
            
            val orbView = overlayView?.findViewById<com.jarvisai.app.ui.views.JarvisOrbView>(R.id.jarvis_orb) ?: return@post
            orbView.setState(state)
            
            when (state) {
                OrbState.IDLE -> { }
                OrbState.LISTENING -> {
                    com.jarvisai.app.utils.HapticUtil.vibrate(this, com.jarvisai.app.utils.HapticUtil.Pattern.LIGHT)
                }
                OrbState.THINKING -> {
                    showBorder(getColor(R.color.accent))
                }
                OrbState.ANALYZING -> {
                    showBorder(getColor(R.color.accent))
                }
                OrbState.EXECUTING -> {
                    showBorder(getColor(R.color.accent))
                }
                OrbState.PAUSED -> {
                    showBorder(getColor(R.color.warn))
                    overlayView?.alpha = 1.0f
                }
                OrbState.SUCCESS -> {
                    com.jarvisai.app.utils.HapticUtil.vibrate(this, com.jarvisai.app.utils.HapticUtil.Pattern.SUCCESS)
                    handler.postDelayed({ hideOverlay() }, 2000)
                }
                OrbState.ERROR -> {
                    com.jarvisai.app.utils.HapticUtil.vibrate(this, com.jarvisai.app.utils.HapticUtil.Pattern.ERROR)
                }
                OrbState.HIDDEN -> {
                    hideOverlay()
                }
            }
            resetAutoHideTimer()
        }
    }

    private fun hideOverlay() {
        overlayView?.fadeTo(0f, 500) {
            try {
                windowManager?.removeView(overlayView)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove overlay", e)
            }
            overlayView = null
        }
        hideBorder()
        hideTimeline()
    }

    private fun showBorder(color: Int = getColor(R.color.accent)) {
        if (borderView != null) {
            borderView?.backgroundTintList = ColorStateList.valueOf(color)
            return
        }
        
        val container = android.widget.FrameLayout(this)
        
        borderView = View(this).apply {
            setBackgroundResource(R.drawable.bg_execution_border)
            backgroundTintList = ColorStateList.valueOf(color)
        }
        
        visualizerView = com.jarvisai.app.ui.views.ExecutionVisualizerView(this)
        
        container.addView(borderView)
        container.addView(visualizerView)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )

        try {
            windowManager?.addView(container, params)
            borderContainer = container
        } catch (e: Exception) {
            borderView = null
            visualizerView = null
        }
    }

    private var borderContainer: View? = null

    private fun hideBorder() {
        borderContainer?.let {
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove border", e)
            }
        }
        borderContainer = null
        borderView = null
        visualizerView = null
    }

    fun showTap(x: Float, y: Float) {
        visualizerView?.addTap(x, y)
    }

    fun showTrail(path: android.graphics.Path) {
        visualizerView?.addTrail(path)
    }

    /**
     * Proactive Meeting Intelligence: Shows a pill when a meeting is detected.
     */
    fun showMeetingPill(active: Boolean) {
        handler.post {
            if (active) {
                if (meetingPillView != null) return@post
                
                meetingPillView = LayoutInflater.from(this).inflate(R.layout.layout_proactive_pill, null)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = 60
                }
                
                meetingPillView?.findViewById<TextView>(R.id.pill_text)?.text = "Start Meeting Memo?"
                meetingPillView?.setOnClickListener {
                    startMeetingMemo()
                }
                
                try {
                    windowManager?.addView(meetingPillView, params)
                    meetingPillView?.alpha = 0f
                    meetingPillView?.fadeTo(1f, 500)
                } catch (e: Exception) {
                    meetingPillView = null
                }
            } else {
                meetingPillView?.fadeTo(0f, 500) {
                    try {
                        windowManager?.removeView(meetingPillView)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to remove meeting pill", e)
                    }
                    meetingPillView = null
                }
            }
        }
    }

    private fun startMeetingMemo() {
        showMeetingPill(false)
        updateStatus("Initializing Meeting Memo...")
        // Call Skill via SkillManager
        serviceScope.launch {
            skillManager.runSkill("meeting_memo", emptyMap())
        }
    }
    private var typingRunnable: Runnable? = null

    fun updateStatus(message: String) {
        handler.post {
            val currentOverlay = overlayView ?: return@post
            val bubble = currentOverlay.findViewById<View>(R.id.status_bubble) ?: return@post
            val textView = currentOverlay.findViewById<TextView>(R.id.status_text) ?: return@post

            if (message.isBlank()) {
                bubble.fadeTo(0f, 200) {
                    bubble.visibility = View.GONE
                }
                return@post
            }

            // Status appears immediately. Typing it out delays the one thing
            // the user needs to read during a running task.
            bubble.visibility = View.VISIBLE
            bubble.alpha = 1f
            textView.text = message
        }
    }

    private fun launchJarvis() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("WAKE_WORD_TRIGGERED", true)
        }
        startActivity(intent)
    }

    data class TimelineStep(val title: String, var status: StepStatus)
    enum class StepStatus { PENDING, RUNNING, COMPLETED, FAILED }

    fun updateTimeline(steps: List<TimelineStep>) {
        if (timelineView == null) showTimeline()
        
        val container = timelineView?.findViewById<android.widget.LinearLayout>(R.id.timeline_container) ?: return
        
        // Clear existing dynamic items (keep header)
        while (container.childCount > 1) {
            container.removeViewAt(1)
        }

        for (step in steps) {
            val itemView = LayoutInflater.from(this).inflate(R.layout.item_timeline_step, null)
            val dot = itemView.findViewById<View>(R.id.stepDot)
            val titleView = itemView.findViewById<TextView>(R.id.stepTitle)
            val stateView = itemView.findViewById<TextView>(R.id.stepState)

            val (stateLabel, colorRes) = when (step.status) {
                StepStatus.PENDING -> "NEXT" to R.color.line_strong
                StepStatus.RUNNING -> "NOW" to R.color.accent
                StepStatus.COMPLETED -> "DONE" to R.color.good
                StepStatus.FAILED -> "FAILED" to R.color.bad
            }

            dot.backgroundTintList = ColorStateList.valueOf(getColor(colorRes))
            titleView.text = step.title
            titleView.setTextColor(
                getColor(if (step.status == StepStatus.PENDING) R.color.muted else R.color.ink)
            )
            stateView.text = stateLabel
            stateView.setTextColor(getColor(colorRes))

            container.addView(itemView)
        }
    }

    private fun showTimeline() {
        if (timelineView != null) return
        
        timelineView = LayoutInflater.from(this).inflate(R.layout.execution_timeline, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 100
        }
        
        try {
            windowManager?.addView(timelineView, params)
        } catch (e: Exception) {
            timelineView = null
        }
    }

    private fun hideTimeline() {
        timelineView?.let {
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove timeline", e)
            }
        }
        timelineView = null
    }

    // ══════════════ APPROVAL / PRIVACY CARD ══════════════

    override fun showApproval(request: ActionApproval) {
        handler.post {
            setOrbState(OrbState.PAUSED)
            updateStatus(getString(R.string.overlay_waiting_approval))
            showIntervention(
                header = getString(R.string.intervention_header_approval),
                tag = getString(R.string.intervention_once),
                title = request.title,
                details = request.details,
                editableText = if (request.canEdit) request.editableText.orEmpty() else null,
                approveLabel = getString(
                    if (request.category == ApprovalCategory.MESSAGE) {
                        R.string.intervention_approve_send
                    } else {
                        R.string.intervention_approve
                    }
                ),
                cancelLabel = getString(R.string.intervention_cancel),
                privacy = false,
                appLabel = request.appLabel,
                target = request.target,
                packageName = request.packageName
            )
        }
    }

    override fun showPrivacyPause(reason: String) {
        handler.post {
            setOrbState(OrbState.PAUSED)
            updateStatus(getString(R.string.overlay_paused_privacy))
            showIntervention(
                header = getString(R.string.intervention_privacy_header),
                tag = getString(R.string.intervention_privacy_tag),
                title = getString(R.string.intervention_privacy_title),
                details = getString(R.string.intervention_privacy_details, reason),
                editableText = null,
                approveLabel = getString(R.string.intervention_resume),
                cancelLabel = getString(R.string.intervention_stop_task),
                privacy = true,
                approveIcon = R.drawable.ic_play
            )
        }
    }

    override fun dismissIntervention() {
        handler.post { hideIntervention() }
    }

    @Suppress("DEPRECATION") // Overlay resize has no non-deprecated equivalent on minSdk 26.
    private fun showIntervention(
        header: String,
        tag: String,
        title: String,
        details: String,
        editableText: String?,
        approveLabel: String,
        cancelLabel: String,
        privacy: Boolean,
        appLabel: String? = null,
        target: String? = null,
        packageName: String? = null,
        approveIcon: Int? = null
    ) {
        hideIntervention()

        val wm = windowManager
        if (wm == null) {
            Log.e(TAG, "No window manager for intervention card")
            approvalGate.cancelPending()
            return
        }

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_intervention, null)
        val input = view.findViewById<EditText>(R.id.intervention_input)
        val inputGroup = view.findViewById<View>(R.id.intervention_input_group)
        val editButton = view.findViewById<Button>(R.id.intervention_edit)
        val cancelButton = view.findViewById<Button>(R.id.intervention_cancel)
        val approveButton = view.findViewById<MaterialButton>(R.id.intervention_approve)
        val targetRow = view.findViewById<View>(R.id.intervention_target)

        view.findViewById<TextView>(R.id.intervention_header).text = header
        view.findViewById<TextView>(R.id.intervention_tag).text = tag
        view.findViewById<TextView>(R.id.intervention_title).text = title
        view.findViewById<TextView>(R.id.intervention_details).text = details
        approveButton.text = approveLabel
        cancelButton.text = cancelLabel
        approveIcon?.let { approveButton.setIconResource(it) }

        // The target chip only appears when the planner named an app or a
        // recipient. An empty chip would be decoration, not information.
        val hasTarget = !appLabel.isNullOrBlank() || !target.isNullOrBlank()
        targetRow.visibility = if (hasTarget) View.VISIBLE else View.GONE
        view.findViewById<TextView>(R.id.intervention_app).text = appLabel.orEmpty()
        view.findViewById<TextView>(R.id.intervention_target_name).text = target.orEmpty()
        view.findViewById<TextView>(R.id.intervention_package).apply {
            text = packageName.orEmpty()
            visibility = if (packageName.isNullOrBlank()) View.GONE else View.VISIBLE
        }

        view.findViewById<View>(R.id.intervention_scope).visibility =
            if (privacy) View.GONE else View.VISIBLE
        view.findViewById<View>(R.id.intervention_step).visibility =
            if (privacy) View.VISIBLE else View.GONE
        view.findViewById<View>(R.id.intervention_capture).visibility =
            if (privacy) View.VISIBLE else View.GONE

        if (editableText != null) {
            inputGroup.visibility = View.VISIBLE
            input.setText(editableText)
            editButton.visibility = View.VISIBLE
            editButton.setOnClickListener {
                input.requestFocus()
                input.setSelection(0, input.text.length)
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        } else {
            inputGroup.visibility = View.GONE
            editButton.visibility = View.GONE
        }

        cancelButton.setOnClickListener {
            if (privacy) approvalGate.privacyStop() else approvalGate.cancel()
        }

        approveButton.setOnClickListener {
            if (privacy) {
                approvalGate.privacyResume()
                return@setOnClickListener
            }

            if (editableText != null) {
                val edited = input.text.toString()
                if (edited.isBlank()) {
                    input.error = getString(R.string.intervention_message_required)
                    return@setOnClickListener
                }
                approvalGate.approveEdited(edited)
            } else {
                approvalGate.approve()
            }
        }

        // The privacy card must not steal focus: the user needs to finish the
        // step in the app underneath. The approval card may need the keyboard
        // to edit a message, so only that one is focusable.
        val windowFlags = if (privacy) {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            windowFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // 72dp, not 72px: clear the status bar on every density bucket.
            y = (72 * resources.displayMetrics.density).toInt()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        try {
            wm.addView(view, params)
            interventionView = view
            view.alpha = 0f
            view.fadeTo(1f, 200)

            // A long target or a typed message can make the card taller than
            // the screen. Cap the window, then let the card scroll so the
            // decision row is never clipped off-window.
            view.post {
                val cap = (resources.displayMetrics.heightPixels * 0.72f).toInt()
                if (view.height > cap) {
                    params.height = cap
                    try {
                        wm.updateViewLayout(view, params)
                    } catch (e: Exception) {
                        Log.w(TAG, "Failed to cap intervention height", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show intervention card", e)
            approvalGate.cancelPending()
        }
    }

    private fun hideIntervention() {
        val view = interventionView ?: return
        interventionView = null
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        try {
            imm.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to hide keyboard for intervention card", e)
        }
        try {
            windowManager?.removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove intervention card", e)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        approvalGate.unregisterPresenter(this)
        hideIntervention()
        overlayView?.let { 
            try {
                windowManager?.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove overlay in onDestroy", e)
            }
        }
        hideBorder()
        hideTimeline()
        instance = null
        super.onDestroy()
    }

    private fun buildNotification() = JarvisNotificationManager.buildServiceNotification(
        context = this,
        title = "Jarvis Active",
        text = "Ready to assist you on-device."
    )

    /** Fade respecting the system animator scale; jumps straight to the end state. */
    private fun View.fadeTo(targetAlpha: Float, duration: Long, onEnd: (() -> Unit)? = null) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            alpha = targetAlpha
            onEnd?.invoke()
            return
        }
        animate().alpha(targetAlpha).setDuration(duration).apply {
            if (onEnd != null) withEndAction(onEnd)
        }.start()
    }

    companion object {
        private const val NOTIF_ID = 1001
        @Volatile
        var instance: JarvisOverlayService? = null
    }
}
