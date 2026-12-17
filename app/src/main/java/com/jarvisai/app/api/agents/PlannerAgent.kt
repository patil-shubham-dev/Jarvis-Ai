package com.jarvisai.app.api.agents

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.jarvisai.app.api.LlmClient
import com.jarvisai.app.api.context.ScreenStateEngine
import com.jarvisai.app.core.action.ActionEngine
import com.jarvisai.app.core.skills.ExecutionTracker
import com.jarvisai.app.core.skills.SkillManager
import com.jarvisai.app.core.security.ActionApproval
import com.jarvisai.app.core.security.ApprovalCategory
import com.jarvisai.app.core.security.ApprovalGate
import com.jarvisai.app.core.security.SafetyDecision
import com.jarvisai.app.core.security.SafetyEngine
import com.jarvisai.app.core.security.ScreenSignal
import com.jarvisai.app.core.security.SensitiveScreenDetector
import com.jarvisai.app.core.security.TaskControl
import com.jarvisai.app.core.security.TaskLimits
import com.jarvisai.app.data.models.TaskHistoryEntity
import com.jarvisai.app.data.repository.TaskHistoryRepository
import com.jarvisai.app.utils.SecurePrefs
import com.jarvisai.app.service.JarvisOverlayService
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sentinel V4.1 Recursive Planner.
 * Continuously loops: Observe -> Think -> Act -> Verify.
 * Improvements: Dynamic Skills, Failure Diagnosis, Thought Stream.
 */
@Singleton
class PlannerAgent @Inject constructor(
    @ApplicationContext private val context: Context,
    private val llmClient: LlmClient,
    private val skillManager: dagger.Lazy<SkillManager>,
    private val executionTracker: ExecutionTracker,
    private val screenStateEngine: ScreenStateEngine,
    private val safetyEngine: SafetyEngine,
    private val sensitiveScreenDetector: SensitiveScreenDetector,
    private val approvalGate: ApprovalGate,
    private val actionEngine: ActionEngine,
    private val taskControl: TaskControl,
    private val taskHistory: TaskHistoryRepository,
    private val gson: Gson
) {

    private val STATIC_SYSTEM_PROMPT = """
        You are JARVIS, a universal mobile computer-use agent. Work like a careful
        computer-control operator: understand the goal, inspect the current UI,
        choose one next action, execute it, verify the result, and recover when
        the app changes. Do not depend on an app-specific skill when the generic
        accessibility or vision tools can complete the task.
        
        RULES:
        - Respond ONLY with valid JSON.
        - Analyze the screen delta to understand state changes.
        - Use accessibility nodes first. Use see_screen when the tree is empty,
          ambiguous, canvas-based, or missing the target. Vision is evidence,
          not permission to guess: verify the target before acting.
        - Prefer semantic element actions. Use coordinates only when vision or
          the screen observation identifies the target and the action is safe.
        - If verification fails twice, attempt a different approach or ABORT.
        - Never tap outside screen bounds.
        
        AVAILABLE TOOLS:
        {tools}
        - DONE: Goal reached. Provide a final summary in 'description'.
        
        OUTPUT SCHEMA:
        {
          "thought": "your reasoning",
          "description": "status update for user",
          "toolName": "tool_name",
          "params": { "key": "value" },
          "riskClass": "safe|sensitive|consequent|blocked",
          "requiresApproval": false,
          "reversible": true,
          "expectedResult": "what should change",
          "verificationMethod": "how Jarvis verifies it"
        }
    """.trimIndent()

    private var isRunning = false
    private val conversationHistory = mutableListOf<com.jarvisai.app.api.Message>()
    private val taskLimits = TaskLimits()

    suspend fun processIntent(userInput: String): String {
        if (isRunning) return "I'm already working on a task."
        isRunning = true
        executionTracker.startGoal(userInput)
        conversationHistory.clear()
        taskLimits.startTask()
        taskControl.beginTask()
        val historyId = taskHistory.startTask(userInput)
        var historyStatus = TaskHistoryEntity.STATUS_FAILED
        var historyFinished = false

        var iteration = 0

        try {
            if (com.jarvisai.app.service.JarvisAccessibilityService.instance == null) {
                return refuseStart(
                    "The Accessibility Service is not active. Please enable Jarvis in your device settings.",
                    "Accessibility service not active"
                )
            }

            // Computer use needs a visible Stop control and border. Without
            // the overlay permission we cannot guarantee either, so refuse to
            // start rather than run blind.
            if (!android.provider.Settings.canDrawOverlays(context)) {
                return refuseStart(
                    "I need the 'Display over other apps' permission to show the Stop button and border before I can control your phone.",
                    "Overlay permission missing"
                )
            }

            // Bring up the orb, border, and Stop/Pause controls for the whole
            // task, not only when an approval is needed.
            ensureInterventionPresenter()
            if (!approvalGate.hasPresenter()) {
                return refuseStart(
                    "I couldn't start the overlay, so I stopped. Please enable 'Display over other apps' for Jarvis and try again.",
                    "Overlay presenter unavailable"
                )
            }
            JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.THINKING)

            while (true) {
                iteration++
                Log.d("PlannerAgent", "Iteration $iteration")

                // 0. Checkpoint: a pause or stop is honoured between steps, so
                // a gesture is never interrupted halfway.
                if (!taskControl.checkpoint()) {
                    historyStatus = TaskHistoryEntity.STATUS_STOPPED
                    return handBack("Stopped at your request.", "Stopped by the user")
                }
                if (taskControl.consumeScreenReset()) {
                    // The user took over. Re-read the whole screen and re-plan
                    // instead of replaying the step from before the takeover.
                    screenStateEngine.resetTreeSnapshot()
                    taskLimits.noteProgress()
                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ANALYZING)
                    JarvisOverlayService.instance?.updateStatus("Re-reading the screen...")
                }
                taskLimits.canStartStep()?.let { reason ->
                    return handBack(limitMessage(reason), "Limit reached: $reason")
                }
                taskLimits.checkTimeout()?.let { reason ->
                    return handBack(limitMessage(reason), "Limit reached: $reason")
                }
                if (JarvisOverlayService.instance == null ||
                    !android.provider.Settings.canDrawOverlays(context)
                ) {
                    return handBack(
                        "I lost the on-screen controls, so I stopped to keep the Stop button available.",
                        "Overlay disappeared during the task"
                    )
                }

                // 1. Observe
                JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ANALYZING)
                val screenNodes = com.jarvisai.app.service.JarvisAccessibilityService.instance?.getScreenNodes() ?: emptyList()

                // Privacy gate: run before the screen is diffed, stored, or sent
                // to the model. Nothing from a sensitive screen leaves the phone.
                val sensitivity = sensitiveScreenDetector.detect(
                    screenStateEngine.state.value.currentPackage,
                    screenNodes.map { node ->
                        ScreenSignal(
                            text = node.text,
                            contentDescription = node.contentDescription,
                            className = node.className,
                            isPassword = node.isPassword
                        )
                    }
                )
                if (sensitivity.isSensitive) {
                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.PAUSED)
                    JarvisOverlayService.instance?.updateStatus("Paused for privacy")
                    skillManager.get().runSkill("communication", mapOf(
                        "type" to "post_status",
                        "text" to "🔒 ${sensitivity.reason}"
                    ))

                    ensureInterventionPresenter()
                    taskControl.beginPrivacyPause()
                    executionTracker.markHeld(
                        ExecutionTracker.HoldKind.PRIVACY,
                        sensitivity.reason ?: "This screen contains private information."
                    )
                    val resume = try {
                        approvalGate.requestPrivacyResume(
                            sensitivity.reason ?: "This screen contains private information."
                        )
                    } finally {
                        taskControl.endPrivacyPause()
                        executionTracker.clearHold()
                    }
                    if (!resume) {
                        historyStatus = TaskHistoryEntity.STATUS_STOPPED
                        executionTracker.failGoal("Stopped at a privacy pause")
                        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.IDLE)
                        return "Stopped at a privacy pause. I did not read, capture, or change anything on that screen."
                    }

                    // The user may have finished the sensitive step in the
                    // meantime, so read the screen fresh before planning.
                    screenStateEngine.resetTreeSnapshot()
                    taskLimits.noteProgress()
                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ANALYZING)
                    continue
                }

                val treeDiff = screenStateEngine.computeDiff(screenNodes)
                val visualObservation = if (screenNodes.isEmpty() || screenNodes.size < 2) {
                    val vision = skillManager.get().runSkill("see_screen", mapOf("cloud" to true))
                    if (vision.success) vision.message else "VISION_UNAVAILABLE: ${vision.message}"
                } else {
                    "Vision fallback not required; accessibility tree contains ${screenNodes.size} nodes."
                }
                val deviceState = screenStateEngine.getCurrentContextSummary()
                
                // 2. Think
                JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.THINKING)
                updateOverlay("Thinking...")
                
                // Post status to chat
                skillManager.get().runSkill("communication", mapOf(
                    "type" to "post_status",
                    "text" to "🤔 Analyzing screen context..."
                ))
                
                val nextStep = decideNextStep(userInput, treeDiff, deviceState, visualObservation)
                
                if (nextStep == null) {
                    updateOverlay("Task stuck")
                    return handBack(
                        "I'm stuck, so I stopped. Please give me more detail or check the connection.",
                        "The planner returned no step"
                    )
                }

                if (nextStep.toolName == "DONE") {
                    executionTracker.completeGoal()
                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.SUCCESS)
                    val finalDesc = nextStep.description ?: "Goal achieved."

                    historyStatus = TaskHistoryEntity.STATUS_COMPLETED
                    if (taskHistory.screenshotsEnabled()) {
                        val shot = com.jarvisai.app.service.JarvisAccessibilityService
                            .instance?.captureScreenshot()
                        taskHistory.attachScreenshot(historyId, shot)
                    }
                    taskHistory.finishTask(
                        historyId,
                        TaskHistoryEntity.STATUS_COMPLETED,
                        executionTracker.getCurrentState()?.steps?.size ?: 0
                    )
                    historyFinished = true

                    returnToJarvis()
                    return finalDesc
                }

                // 3. Safety check: ask before anything risky runs.
                val params = (nextStep.params ?: emptyMap()).toMutableMap()
                var decision: SafetyDecision = safetyEngine.evaluate(
                    nextStep.toolName,
                    params,
                    screenStateEngine.state.value.currentPackage
                )
                if (nextStep.requiresApproval && decision is SafetyDecision.Allow) {
                    decision = SafetyDecision.NeedsApproval(
                        ActionApproval(
                            category = ApprovalCategory.UNKNOWN,
                            title = "Approve this planned action?",
                            details = buildString {
                                append(nextStep.description ?: "Jarvis wants to continue.")
                                nextStep.expectedResult?.takeIf { it.isNotBlank() }?.let {
                                    append("\n\nExpected result: ").append(it)
                                }
                                nextStep.verificationMethod?.takeIf { it.isNotBlank() }?.let {
                                    append("\nVerification: ").append(it)
                                }
                            },
                            appLabel = screenStateEngine.state.value.currentPackage
                        )
                    )
                }
                when (decision) {
                    SafetyDecision.Allow -> Unit

                    is SafetyDecision.NeedsApproval -> {
                        val approval = decision.approval
                        val packageAtDecision = screenStateEngine.state.value.currentPackage
                        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.PAUSED)
                        JarvisOverlayService.instance?.updateStatus("Waiting for your approval...")
                        skillManager.get().runSkill("communication", mapOf(
                            "type" to "post_status",
                            "text" to "⏸ ${approval.title}"
                        ))

                        ensureInterventionPresenter()
                        val notificationPresenter = if (!approvalGate.hasPresenter()) {
                            com.jarvisai.app.notifications.NotificationApprovalPresenter(
                                context,
                                approvalGate
                            )
                                .takeIf { it.canPresent() }
                                ?.also { approvalGate.registerPresenter(it) }
                        } else {
                            null
                        }
                        if (!approvalGate.hasPresenter()) {
                            executionTracker.failGoal("No approval surface available")
                            JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ERROR)
                            return "I couldn't show the approval card or a notification, so I stopped. Nothing was sent or changed."
                        }

                        try {
                            taskControl.beginApprovalWait()
                            executionTracker.markHeld(
                                ExecutionTracker.HoldKind.APPROVAL,
                                approval.title
                            )
                            when (val answer = requestApprovalWithFallback(approval)) {
                                ApprovalGate.Decision.Approved -> Unit

                                is ApprovalGate.Decision.Edited -> {
                                    val key = approval.editableParamKey
                                    if (key == null) {
                                        executionTracker.failGoal("Approved edit could not be applied")
                                        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ERROR)
                                        return "I stopped because the approved edit could not be applied. Nothing was sent or changed."
                                    }
                                    params[key] = answer.text
                                }

                                ApprovalGate.Decision.Cancelled -> {
                                    historyStatus = TaskHistoryEntity.STATUS_STOPPED
                                    executionTracker.failGoal("Approval cancelled by the user")
                                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.IDLE)
                                    return "Stopped at your request. Nothing was sent or changed."
                                }

                                ApprovalGate.Decision.Unavailable -> {
                                    if (taskControl.isStopRequested()) {
                                        historyStatus = TaskHistoryEntity.STATUS_STOPPED
                                        executionTracker.failGoal("Stopped by the user")
                                        return "Stopped at your request. Nothing was sent or changed."
                                    }
                                    executionTracker.failGoal("Approval card unavailable")
                                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ERROR)
                                    return "I couldn't show the approval card, so I stopped. Nothing was sent or changed. Check that the overlay permission is enabled."
                                }
                            }
                        } finally {
                            taskControl.endApprovalWait()
                            executionTracker.clearHold()
                            notificationPresenter?.let { approvalGate.unregisterPresenter(it) }
                        }

                        // The approval itself and its window transition are
                        // ours; give them the same grace as an automated action
                        // before judging any later touch or app switch.
                        taskControl.noteAutomatedAction()

                        // The screen may have changed while the card was open.
                        // Never act on the stale observation: re-plan instead.
                        if (!taskControl.checkpoint()) {
                            historyStatus = TaskHistoryEntity.STATUS_STOPPED
                            return handBack("Stopped at your request.", "Stopped after approval")
                        }
                        if (taskControl.consumeScreenReset()) {
                            screenStateEngine.resetTreeSnapshot()
                            continue
                        }
                        taskLimits.noteProgress()
                        val packageNow = screenStateEngine.state.value.currentPackage
                        if (packageNow != packageAtDecision) {
                            screenStateEngine.resetTreeSnapshot()
                            skillManager.get().runSkill("communication", mapOf(
                                "type" to "post_status",
                                "text" to "↩️ The screen changed, re-checking before acting."
                            ))
                            continue
                        }
                    }
                }

                // 4. Act
                if (nextStep.toolName.isNullOrBlank()) {
                    Log.w("PlannerAgent", "Received step with missing toolName")
                    return handBack("I stopped because my next step was malformed.", "Missing tool name")
                }
                if (!taskControl.checkpoint()) {
                    historyStatus = TaskHistoryEntity.STATUS_STOPPED
                    return handBack("Stopped at your request.", "Stopped before acting")
                }

                JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.EXECUTING)
                executionTracker.addStep(nextStep.description, nextStep.toolName)
                
                // Add to chat as a status update
                skillManager.get().runSkill("communication", mapOf(
                    "type" to "post_status",
                    "text" to "• ${nextStep.description ?: "Executing ${nextStep.toolName}"}"
                ))

                val tool = nextStep.toolName
                // Anything the skill launches (app switches, dialogs) is ours,
                // not a human takeover.
                taskControl.noteAutomatedAction()
                val executionResult = skillManager.get().runSkill(tool, params)
                val result = if (executionResult.success && !skillManager.get().verifySkill(tool)) {
                    executionResult.copy(
                        success = false,
                        message = "The action ran, but Jarvis could not verify the expected result."
                    )
                } else {
                    executionResult
                }
                executionTracker.updateLastStep(result)

                val limit = taskLimits.recordStep(actionSignature(tool, params), result.success)
                if (limit != null) {
                    return handBack(limitMessage(limit), "Failure limit reached")
                }

                // Add to history for the next iteration, including any approved edit.
                conversationHistory.add(com.jarvisai.app.api.Message(
                    "assistant",
                    gson.toJson(nextStep.copy(params = params))
                ))
                conversationHistory.add(com.jarvisai.app.api.Message("user", "Result: ${result.message}. Success: ${result.success}"))

                // 5. Verify & Adapt
                if (!result.success) {
                    Log.w("PlannerAgent", "Step failed: ${result.message}. Attempting recovery...")
                    skillManager.get().runSkill("communication", mapOf(
                        "type" to "post_status",
                        "text" to "⚠️ ${result.message}. Retrying..."
                    ))
                    JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ANALYZING)
                    delay(1000)
                } else {
                    // Update the status to show success
                    skillManager.get().runSkill("communication", mapOf(
                        "type" to "post_status",
                        "text" to "✅ ${nextStep.description}"
                    ))
                }
                
                delay(800)
            }
        } catch (e: Exception) {
            executionTracker.failGoal("Execution error: ${e.message}")
            JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.ERROR)
            return "Execution Error: ${e.message}"
        } finally {
            isRunning = false
            taskControl.finishTask()
            if (!historyFinished) {
                taskHistory.finishTask(
                    historyId,
                    historyStatus,
                    executionTracker.getCurrentState()?.steps?.size ?: 0
                )
            }
        }
    }

    /** Ends a task that cannot start, so no task strip or orb stays active. */
    private fun refuseStart(message: String, logReason: String): String {
        executionTracker.failGoal(logReason)
        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.IDLE)
        return message
    }

    private fun actionSignature(tool: String, params: Map<String, Any>): String =
        tool + "|" + params.entries.sortedBy { it.key }
            .joinToString("&") { "${it.key}=${it.value}" }

    private fun limitMessage(reason: TaskLimits.StopReason): String = when (reason) {
        TaskLimits.StopReason.STEP_LIMIT ->
            "I stopped after 15 steps because the task was not finishing."
        TaskLimits.StopReason.RETRIES_EXHAUSTED ->
            "I stopped because the same action failed three times. Nothing else was changed."
        TaskLimits.StopReason.NO_PROGRESS ->
            "I stopped because the screen did not change for two minutes."
    }

    /**
     * Hands control back to the user with a reason, and makes sure the overlay
     * stops showing a running task.
     */
    private suspend fun handBack(message: String, logReason: String): String {
        executionTracker.failGoal(logReason)
        skillManager.get().runSkill("communication", mapOf(
            "type" to "post_status",
            "text" to "⏹ $message"
        ))
        JarvisOverlayService.instance?.updateStatus("Stopped")
        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.IDLE)
        return message
    }

    private fun updateOverlay(msg: String) {
        JarvisOverlayService.instance?.updateStatus(msg)
    }

    /**
     * The overlay card is always tried first. If it is registered but cannot
     * be displayed (for example the window is rejected), the gate resolves as
     * Unavailable; in that case post the high-priority notification fallback
     * once. If that is blocked too, the caller stops the task.
     */
    private suspend fun requestApprovalWithFallback(approval: ActionApproval): ApprovalGate.Decision {
        val first = approvalGate.requestApproval(approval)
        if (first != ApprovalGate.Decision.Unavailable) return first
        if (taskControl.isStopRequested()) return first

        val presenter = com.jarvisai.app.notifications.NotificationApprovalPresenter(
            context,
            approvalGate
        )
        if (!presenter.canPresent()) return first
        approvalGate.registerPresenter(presenter)
        return try {
            approvalGate.requestApproval(approval)
        } finally {
            approvalGate.unregisterPresenter(presenter)
        }
    }

    /**
     * The overlay service hosts the approval and privacy cards, but it is only
     * started from Settings today. Bring it up on demand so a task that needs
     * the user is never left waiting behind a card that cannot appear.
     */
    private suspend fun ensureInterventionPresenter() {
        if (approvalGate.hasPresenter()) return

        // The overlay service registers itself once in onCreate. If the
        // notification fallback replaced it, prefer the running overlay again
        // on the next approval; it will fall back again if it cannot display.
        JarvisOverlayService.instance?.let { approvalGate.registerPresenter(it) }
        if (approvalGate.hasPresenter()) return

        if (!android.provider.Settings.canDrawOverlays(context)) return

        try {
            androidx.core.content.ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, JarvisOverlayService::class.java)
            )
        } catch (e: Exception) {
            Log.w("PlannerAgent", "Could not start overlay service for approval", e)
            return
        }

        withTimeoutOrNull(3000) {
            while (!approvalGate.hasPresenter()) {
                delay(50)
            }
        }
    }

    private suspend fun returnToJarvis() {
        delay(1500)
        actionEngine.execute("press home")
        delay(500)
        JarvisOverlayService.instance?.setOrbState(JarvisOverlayService.OrbState.SUCCESS)
    }

    private suspend fun decideNextStep(
        goal: String, 
        treeDiff: com.jarvisai.app.api.context.ScreenStateEngine.TreeDiff, 
        deviceState: String,
        visualObservation: String
    ): TaskStep? {
        val apiKey = SecurePrefs.getApiKey(context)
        val baseUrl = SecurePrefs.getBaseUrl(context)
        val availableTools = skillManager.get().getToolDefinitions()

        val systemContext = STATIC_SYSTEM_PROMPT.replace("{tools}", availableTools)
        
        val currentObservation = """
            GOAL: $goal
            DEVICE: $deviceState
            VISUAL_OBSERVATION:
            $visualObservation
            SCREEN_DELTA:
            ${with(screenStateEngine) { treeDiff.toPromptString() }}
        """.trimIndent()

        val currentMessages = conversationHistory.toMutableList().apply {
            add(com.jarvisai.app.api.Message("user", currentObservation))
        }

        val model = SecurePrefs.getSelectedModel(context)?.trim()?.ifBlank { null }
            ?: com.jarvisai.app.api.ModelDetector.resolveModel(apiKey, null).id
        
        val response = try {
            llmClient.getChatCompletion(apiKey, currentMessages, systemContext, model, null, baseUrl)
        } catch (e: Exception) {
            Log.e("PlannerAgent", "LLM Call Failed", e)
            return null
        }
        
        return parseAgentResponse(response)
    }

    private fun parseAgentResponse(raw: String): TaskStep? {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        
        return try {
            gson.fromJson(cleaned, TaskStep::class.java)
        } catch (e: Exception) {
            // Fallback: extract first JSON object
            val jsonMatch = Regex("""\{.*\}""", RegexOption.DOT_MATCHES_ALL).find(cleaned)?.value
            try {
                gson.fromJson(jsonMatch, TaskStep::class.java)
            } catch (e2: Exception) {
                Log.e("PlannerAgent", "JSON Parse Failed: $raw", e2)
                null
            }
        }
    }

    fun getToolDefinitions(): JSONArray {
        val jsonArray = JSONArray()
        val tools = skillManager.get().getToolDefinitions().split("\n")
        tools.forEach { tool ->
            if (tool.isNotBlank()) {
                jsonArray.put(tool.removePrefix("- ").trim())
            }
        }
        return jsonArray
    }

    fun getToolDefinitionsText(): String {
        return skillManager.get().getToolDefinitions()
    }
}
