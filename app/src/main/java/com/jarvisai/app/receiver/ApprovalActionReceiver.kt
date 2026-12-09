package com.jarvisai.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.jarvisai.app.core.security.ApprovalGate
import com.jarvisai.app.notifications.JarvisNotificationManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Resolves a one-time approval from the fallback notification. The receiver is
 * not exported, and every action maps to the same [ApprovalGate] the overlay
 * card uses, so there is no second approval path.
 */
class ApprovalActionReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ApprovalEntryPoint {
        fun approvalGate(): ApprovalGate
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val gate = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ApprovalEntryPoint::class.java
        ).approvalGate()

        when (action) {
            ACTION_APPROVE -> gate.approve()
            ACTION_CANCEL -> gate.cancel()
            ACTION_EDIT -> {
                val text = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(EXTRA_EDIT_TEXT)
                    ?.toString()
                // Keep waiting if the edit came back empty; the user can try
                // again or cancel.
                if (text.isNullOrBlank()) return
                gate.approveEdited(text)
            }
            else -> return
        }

        JarvisNotificationManager.cancelApprovalNotification(context)
    }

    companion object {
        const val ACTION_APPROVE = "com.jarvisai.app.action.APPROVE"
        const val ACTION_CANCEL = "com.jarvisai.app.action.CANCEL"
        const val ACTION_EDIT = "com.jarvisai.app.action.EDIT_AND_APPROVE"
        const val EXTRA_EDIT_TEXT = "extra_approval_edit_text"
    }
}
