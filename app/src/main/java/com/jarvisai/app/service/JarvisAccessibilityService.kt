package com.jarvisai.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.jarvisai.app.api.context.ContextEngine
import com.jarvisai.app.api.vision.LocalVisionEngine
import com.jarvisai.app.api.context.ScreenStateEngine
import com.jarvisai.app.core.security.ScreenSignal
import com.jarvisai.app.core.security.SensitiveScreenDetector
import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.core.skills.SkillManager
import com.jarvisai.app.ui.activities.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import java.util.concurrent.Executor
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * JarvisAccessibilityService: The "Eyes and Hands" of the AI.
 * Enables screen context awareness and automated UI interactions.
 */
@AndroidEntryPoint
class JarvisAccessibilityService : AccessibilityService(), com.jarvisai.app.core.action.AccessibilityHelper {

    @Inject
    lateinit var contextEngine: ContextEngine

    @Inject
    lateinit var localVisionEngine: LocalVisionEngine

    @Inject
    lateinit var skillManager: SkillManager

    @Inject
    lateinit var screenStateEngine: ScreenStateEngine

    @Inject
    lateinit var sensitiveScreenDetector: SensitiveScreenDetector

    @Inject
    lateinit var taskControl: TaskControl

    @Inject
    lateinit var habitRepository: com.jarvisai.app.data.repository.HabitRepository

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var mainExecutor: Executor

    private var screenReceiverRegistered = false
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                taskControl.requestPause("The screen turned off")
            }
        }
    }

    companion object {
        private const val TAG = "JarvisAccessibility"
        private const val AUTOMATED_EVENT_WINDOW_MS = 1_500L
        private const val AUTOMATED_APP_SWITCH_WINDOW_MS = 6_000L
        private val lock = Any()
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun getInstanceSafe(): JarvisAccessibilityService? {
            return synchronized(lock) { instance }
        }
    }

    override fun onServiceConnected() {
        Log.d(TAG, "Service Connected")
        synchronized(lock) { instance = this }
        mainExecutor = androidx.core.content.ContextCompat.getMainExecutor(this)
        
        // Keep service alive with a notification (Crucial for Realme/Oppo)
        showForegroundNotification()

        val info = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPES_ALL_MASK
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 100
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or 
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
        serviceInfo = info
        
        skillManager.initialize(this)

        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not register screen-state receiver", e)
        }
    }

    private fun showForegroundNotification() {
        val channelId = "jarvis_service"
        val notification = androidx.core.app.NotificationCompat.Builder(this, channelId)
            .setContentTitle("Jarvis Sentinel Active")
            .setContentText("Vision and device control are active.")
            .setSmallIcon(com.jarvisai.app.R.drawable.ic_launcher_foreground)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
        
        // We use a high ID to avoid conflicts
        // Note: Accessibility services don't strictly require startForeground to stay alive,
        // but showing a notification makes the system treat it as "Active".
        val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(991, notification)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString().orEmpty()

        // Jarvis's own overlay windows (orb, border, approval card, timeline)
        // change the active window. While a task runs they must not be mistaken
        // for a foreground app switch, or approving a card would make the
        // planner re-read a "new" app and lose the package comparison. Real
        // Jarvis activities still update the tracked package.
        if (pkg == packageName &&
            taskControl.isTaskRunning() &&
            !event.className?.toString().orEmpty().contains("Activity")
        ) {
            return
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val previousPackage = screenStateEngine.state.value.currentPackage
                // Keyboard and transient system windows are not the app the
                // task is working in. Keep the real app package so privacy
                // checks and the post-approval package comparison stay valid.
                if (isTransientWindow(pkg)) {
                    screenStateEngine.updateState()
                } else {
                    contextEngine.updateForegroundApp(pkg)
                    screenStateEngine.updateState(packageName = pkg)
                }

                handleForegroundChange(previousPackage, pkg)

                // Track habit
                serviceScope.launch {
                    habitRepository.logAppUsage(pkg)
                    
                    // Check for proactive suggestions
                    val suggestions = habitRepository.getRoutineSuggestions()
                    if (suggestions.contains(pkg)) {
                        Log.i(TAG, "Proactive Habit Match: $pkg")
                        // In a real app, we'd show a more specific suggestion
                    }
                }
                
                checkProactiveTriggers(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, 
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                // We don't have a markDirty but updateState triggers a flow update
                screenStateEngine.updateState()
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                screenStateEngine.updateState()
                handleHumanInteraction(pkg, "You touched the screen")
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                screenStateEngine.updateState()
                handleHumanInteraction(pkg, "You scrolled the screen")
            }
        }
    }

    // ══════════════ HUMAN TAKEOVER ══════════════

    /**
     * Practical takeover detection, not perfect touch interception. Android
     * does not report every touch while another app is in front. We pause when
     * a click or scroll was not produced by Jarvis, when the user switches to a
     * different app, and when a system screen takes over.
     */
    private fun handleHumanInteraction(packageName: String, reason: String) {
        if (!taskControl.isTaskRunning()) return
        if (packageName.isBlank() || packageName == this.packageName) return
        if (packageName.contains("inputmethod") || packageName.contains("keyboard")) return
        val sinceJarvis = SystemClock.elapsedRealtime() - taskControl.lastAutomatedActionAt
        if (sinceJarvis < AUTOMATED_EVENT_WINDOW_MS) return
        taskControl.requestUserPause(reason)
    }

    private fun handleForegroundChange(previousPackage: String, currentPackage: String) {
        if (!taskControl.isTaskRunning()) return
        if (previousPackage.isBlank() || currentPackage.isBlank()) return
        if (currentPackage == previousPackage) return
        if (currentPackage == this.packageName) return
        if (currentPackage.contains("inputmethod") || currentPackage.contains("keyboard")) return

        val sinceJarvis = SystemClock.elapsedRealtime() - taskControl.lastAutomatedActionAt

        // Ignore the system window that appears while Jarvis is finishing its
        // own action (for example the shade collapsing after an approval).
        if (isSystemAttention(currentPackage)) {
            if (sinceJarvis > AUTOMATED_EVENT_WINDOW_MS) {
                taskControl.requestUserPause("A system screen took over")
            }
            return
        }

        if (sinceJarvis > AUTOMATED_APP_SWITCH_WINDOW_MS) {
            taskControl.requestUserPause("You switched apps")
        }
    }

    private fun isSystemAttention(packageName: String): Boolean =
        packageName == "com.android.systemui" ||
            packageName.startsWith("com.android.permissioncontroller") ||
            packageName.startsWith("com.google.android.permissioncontroller") ||
            packageName.contains("incallui")

    private fun isTransientWindow(packageName: String): Boolean =
        packageName.contains("inputmethod") ||
            packageName.contains("keyboard") ||
            isSystemAttention(packageName)

    // ══════════════ PRIVACY ENFORCEMENT ══════════════

    /**
     * Re-checks the live screen instead of trusting the caller. This is the
     * last line of defence: no skill, including a high-level multi-step one,
     * can capture or touch a screen that looks sensitive.
     */
    private fun isCurrentScreenSensitive(): Boolean {
        val root = rootInActiveWindow
        val nodes = mutableListOf<ScreenStateEngine.NodeSummary>()
        if (root != null) {
            traverseNodesSummary(root, nodes, 0)
        }
        val signals = nodes.map { node ->
            ScreenSignal(
                text = node.text,
                contentDescription = node.contentDescription,
                className = node.className,
                isPassword = node.isPassword
            )
        }
        val packageName = screenStateEngine.state.value.currentPackage
            .ifBlank { root?.packageName?.toString().orEmpty() }
        return sensitiveScreenDetector.detect(packageName, signals).isSensitive
    }

    private fun blockOnSensitiveScreen(action: String): Boolean {
        if (!isCurrentScreenSensitive()) return false
        Log.w(TAG, "$action blocked: sensitive screen")
        return true
    }

    // ══════════════ ACTIONS & GESTURES ══════════════

    /**
     * Hybrid Click Engine: Tries node-based click first, then falls back to OCR/Visual Tap.
     */
    override suspend fun performHybridClick(query: String): Boolean {
        taskControl.noteAutomatedAction()
        Log.d(TAG, "Hybrid Click Attempt: $query")
        
        // 1. Try standard Accessibility Node click
        val nodeClickSuccess = performActionClick(query)
        if (nodeClickSuccess) {
            Log.d(TAG, "Node-based click successful for: $query")
            return verifyActionSuccess(query)
        }

        // 2. Fallback: Visual OCR Tap (MobileNet V3 + OCR)
        Log.d(TAG, "Node-based click failed, falling back to Visual Tap for: $query")
        val visualClickSuccess = performOcrClick(query)
        if (visualClickSuccess) {
            return verifyActionSuccess(query)
        }

        return false
    }

    /**
     * Autonomous Verification Loop: Confirms UI changed after action.
     */
    private suspend fun verifyActionSuccess(query: String): Boolean {
        delay(1000) // Wait for UI transition
        
        // Simple verification: Is the button still there and clickable?
        val node = findNode(query)
        val isStillThere = node != null && node.isVisibleToUser
        
        if (isStillThere) {
            Log.w(TAG, "Verification failed: $query still visible. Retrying with raw tap.")
            // Try one last raw tap if it's still there
            val rect = Rect()
            node?.getBoundsInScreen(rect)
            return performTap(rect.centerX().toFloat(), rect.centerY().toFloat())
        }
        
        Log.d(TAG, "Action verified: $query is no longer the primary focus.")
        return true
    }

    /**
     * Proactive Contextual Awareness: Detects specific app contexts.
     */
    private fun checkProactiveTriggers(packageName: String) {
        val meetingApps = listOf("com.google.android.apps.meetings", "com.microsoft.teams", "us.zoom.videomeetings")
        if (meetingApps.contains(packageName)) {
            Log.i(TAG, "Meeting detected! Offering proactive assistance.")
            JarvisOverlayService.instance?.showMeetingPill(true)
        } else {
            // Hide if we leave the meeting app
            JarvisOverlayService.instance?.showMeetingPill(false)
        }
    }

    private suspend fun performOcrClick(text: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val bitmap = captureScreenshot() ?: return false
            val point = localVisionEngine.findTextCoordinates(bitmap, text)
            if (point != null) {
                return performTap(point.x.toFloat(), point.y.toFloat())
            }
        }
        return false
    }

    /**
     * Human-like typing with variable delays
     */
    suspend fun typeTextHumanLike(node: AccessibilityNodeInfo, text: String): Boolean {
        if (node.isPassword || blockOnSensitiveScreen("Typing")) return false
        taskControl.noteAutomatedAction()
        val arguments = Bundle()
        val currentText = StringBuilder()
        
        for (char in text) {
            currentText.append(char)
            arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, currentText.toString())
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            
            // Random delay between 40ms and 150ms
            delay((40..150).random().toLong())
        }
        return true
    }

    /**
     * Smooth scrolling by interpolating steps
     */
    suspend fun performSmoothSwipe(startX: Float, startY: Float, endX: Float, endY: Float, duration: Long = 600): Boolean {
        taskControl.noteAutomatedAction()
        val path = Path()
        path.moveTo(startX, startY)
        
        // Quad curve for more natural movement
        val midX = (startX + endX) / 2 + (0..50).random()
        val midY = (startY + endY) / 2
        path.quadTo(midX.toFloat(), midY, endX, endY)

        JarvisOverlayService.instance?.showTrail(path)

        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        
        return withContext(Dispatchers.Main) {
            dispatchGesture(gesture, null, null)
        }
    }

    /**
     * Return to Jarvis Activity
     */
    fun returnToJarvis() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        startActivity(intent)
    }

    override fun onInterrupt() {
        Log.d(TAG, "Service Interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        synchronized(lock) { instance = null }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (screenReceiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver)
            } catch (e: Exception) {
                Log.w(TAG, "Could not unregister screen-state receiver", e)
            }
            screenReceiverRegistered = false
        }
        synchronized(lock) { instance = null }
        super.onDestroy()
    }

    // ══════════════ ACCESSIBILITY HELPER IMPLEMENTATION ══════════════

    override fun findNode(query: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        // Try by text
        var nodes = root.findAccessibilityNodeInfosByText(query)
        if (nodes.isNotEmpty()) return nodes[0]
        
        // Try by View ID
        nodes = root.findAccessibilityNodeInfosByViewId(query)
        if (nodes.isNotEmpty()) return nodes[0]
        
        return null
    }

    override fun performActionClick(query: String): Boolean {
        if (blockOnSensitiveScreen("Click '$query'")) return false
        taskControl.noteAutomatedAction()
        val node = findNode(query) ?: return false
        var target = node
        while (!target.isClickable) {
            target = target.parent ?: return false
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override fun typeText(node: AccessibilityNodeInfo, text: String): Boolean {
        if (node.isPassword) {
            Log.w(TAG, "Typing blocked: password field")
            return false
        }
        if (blockOnSensitiveScreen("Typing")) return false
        taskControl.noteAutomatedAction()
        val arguments = Bundle()
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    override suspend fun captureScreenshot(): android.graphics.Bitmap? {
        if (blockOnSensitiveScreen("Screenshot")) return null

        return withTimeoutOrNull(5000) {
            suspendCancellableCoroutine { cont ->
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    try {
                        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                try {
                                    val buffer = screenshot.hardwareBuffer
                                    val bitmap = android.graphics.Bitmap.wrapHardwareBuffer(
                                        buffer,
                                        screenshot.colorSpace
                                    )
                                    // Force a software copy if needed to ensure availability across threads
                                    val result = if (bitmap != null && bitmap.config == android.graphics.Bitmap.Config.HARDWARE) {
                                        bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                    } else {
                                        bitmap
                                    }
                                    cont.resume(result)
                                } catch (e: Exception) {
                                    Log.e(TAG, "Bitmap conversion failed", e)
                                    cont.resume(null)
                                }
                            }

                            override fun onFailure(errorCode: Int) {
                                Log.e(TAG, "Screenshot capture failed: $errorCode")
                                cont.resume(null)
                            }
                        })
                    } catch (e: Exception) {
                        Log.e(TAG, "takeScreenshot exception", e)
                        cont.resume(null)
                    }
                } else {
                    cont.resume(null)
                }
            }
        }
    }

    override fun performTap(x: Float, y: Float): Boolean {
        if (blockOnSensitiveScreen("Tap")) return false
        taskControl.noteAutomatedAction()
        Log.d(TAG, "Performing tap at ($x, $y)")
        val path = Path()
        path.moveTo(x, y)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 100))
            .build()
        val result = dispatchGesture(gesture, null, null)
        Log.d(TAG, "Tap result: $result")
        return result
    }

    override fun performSwipe(startX: Float, startY: Float, endX: Float, endY: Float, duration: Long): Boolean {
        if (blockOnSensitiveScreen("Swipe")) return false
        taskControl.noteAutomatedAction()
        val path = Path()
        path.moveTo(startX, startY)
        path.lineTo(endX, endY)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    override fun getScreenContent(): String {
        val root = rootInActiveWindow ?: return "Empty Screen"
        val sb = StringBuilder()
        traverseNode(root, sb, 0)
        return sb.toString()
    }

    override fun getScreenNodes(): List<com.jarvisai.app.api.context.ScreenStateEngine.NodeSummary> {
        val root = rootInActiveWindow ?: return emptyList()
        val nodes = mutableListOf<com.jarvisai.app.api.context.ScreenStateEngine.NodeSummary>()
        traverseNodesSummary(root, nodes, 0)
        return nodes
    }

    @Suppress("DEPRECATION")
    private fun traverseNodesSummary(node: AccessibilityNodeInfo?, list: MutableList<com.jarvisai.app.api.context.ScreenStateEngine.NodeSummary>, depth: Int) {
        if (node == null || depth > 30) return

        val pkg = node.packageName?.toString() ?: ""
        if (pkg.contains("inputmethod") || pkg.contains("keyboard")) return

        val text = node.text?.toString() ?: ""
        val contentDesc = node.contentDescription?.toString()
        val resourceId = node.viewIdResourceName
        val className = node.className?.toString()
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val isClickable = node.isClickable

        if (node.isVisibleToUser && (text.isNotBlank() || contentDesc != null || resourceId != null || node.isPassword)) {
            list.add(com.jarvisai.app.api.context.ScreenStateEngine.NodeSummary(
                text = text,
                contentDescription = contentDesc,
                resourceId = resourceId,
                className = className,
                bounds = bounds,
                isClickable = isClickable,
                isPassword = node.isPassword
            ))
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNodesSummary(child, list, depth + 1)
                try { child.recycle() } catch (e: Exception) {}
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun traverseNode(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 20) return // Reduced depth cap
        
        val pkg = node.packageName?.toString() ?: ""
        // Skip keyboard nodes as they bloat the context with irrelevant data
        if (pkg.contains("inputmethod") || pkg.contains("keyboard")) return

        val className = node.className?.toString() ?: ""
        val text = if (node.isPassword) {
            "[password field]"
        } else {
            node.text?.toString() ?: node.contentDescription?.toString() ?: ""
        }
        
        if (text.isNotBlank() && node.isVisibleToUser) {
            sb.append("- [${className.substringAfterLast('.')}] $text\n")
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNode(child, sb, depth + 1)
                try { child.recycle() } catch (e: Exception) {}
            }
        }
    }
}
