package com.jarvisai.app.notifications

import android.content.Context
import com.jarvisai.app.core.security.ActionApproval
import com.jarvisai.app.core.security.ApprovalGate

/**
 * Fallback presenter used only when the overlay card cannot be shown. It
 * posts a high-priority notification with the same Approve / Edit / Cancel
 * choices. If notifications are blocked, [canPresent] is false and the
 * planner stops instead of waiting forever.
 */
class NotificationApprovalPresenter(
    private val context: Context,
    private val gate: ApprovalGate
) : ApprovalGate.Presenter {

    fun canPresent(): Boolean = JarvisNotificationManager.canPostApprovalNotifications(context)

    override fun showApproval(request: ActionApproval) {
        if (!JarvisNotificationManager.showApprovalNotification(context, request)) {
            // Notifications were blocked between the check and the post. Fail
            // closed instead of leaving the task waiting on a card that is not
            // on screen.
            gate.cancelPending()
        }
    }

    override fun showPrivacyPause(reason: String) {
        // Privacy pauses never fall back to a notification: without a visible
        // card the safe answer is to stop, which the gate already does when no
        // presenter is registered.
    }

    override fun dismissIntervention() {
        JarvisNotificationManager.cancelApprovalNotification(context)
    }
}
