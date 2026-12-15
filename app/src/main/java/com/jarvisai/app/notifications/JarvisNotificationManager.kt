package com.jarvisai.app.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.jarvisai.app.R
import com.jarvisai.app.core.security.ActionApproval
import com.jarvisai.app.receiver.ApprovalActionReceiver
import com.jarvisai.app.ui.activities.MainActivity

object JarvisNotificationManager {
    private const val TAG = "JarvisNotifications"

    const val CHANNEL_SERVICES = "jarvis_services"
    const val CHANNEL_REMINDERS = "jarvis_reminders"
    const val CHANNEL_STATUS = "jarvis_status"
    const val CHANNEL_APPROVALS = "jarvis_approvals"

    const val APPROVAL_NOTIFICATION_ID = 9001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channels = listOf(
            NotificationChannel(
                CHANNEL_SERVICES,
                "Jarvis Services",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Foreground notifications for Jarvis background features."
            },
            NotificationChannel(
                CHANNEL_REMINDERS,
                "Jarvis Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Smart reminders, task alerts, and follow-ups from Jarvis."
                enableVibration(true)
            },
            NotificationChannel(
                CHANNEL_STATUS,
                "Jarvis Status",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "General progress and task-completion updates from Jarvis."
            },
            NotificationChannel(
                CHANNEL_APPROVALS,
                "Jarvis Approvals",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "One-time approvals for messages, calls, payments, and other sensitive actions."
                enableVibration(true)
                setShowBadge(true)
            }
        )
        manager.createNotificationChannels(channels)
    }

    /** False when the user blocked notifications, so callers fail closed. */
    fun canPostNotifications(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * Stricter check for approvals: the notification channel itself must not
     * be blocked, otherwise the card would silently never appear.
     */
    fun canPostApprovalNotifications(context: Context): Boolean {
        if (!canPostNotifications(context)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(CHANNEL_APPROVALS) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun buildServiceNotification(
        context: Context,
        title: String,
        text: String,
        channelId: String = CHANNEL_SERVICES,
        iconRes: Int = R.drawable.ic_notification
    ) = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(iconRes)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(mainActivityPendingIntent(context))
        .build()

    fun showReminderNotification(
        context: Context,
        notificationId: Int,
        title: String,
        message: String
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(mainActivityPendingIntent(context))
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // Permission was revoked between the check and notify.
            Log.w(TAG, "Reminder notification blocked: ${e.message}")
        }
    }

    fun showStatusNotification(
        context: Context,
        notificationId: Int,
        title: String,
        message: String
    ) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(mainActivityPendingIntent(context))
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Status notification blocked: ${e.message}")
        }
    }

    /**
     * Fallback when the overlay approval card cannot be shown. The actions
     * resolve the same one-time gate; nothing is auto-approved.
     */
    fun showApprovalNotification(context: Context, approval: ActionApproval): Boolean {
        if (!canPostApprovalNotifications(context)) return false
        ensureChannels(context)

        val builder = NotificationCompat.Builder(context, CHANNEL_APPROVALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(approval.title)
            .setContentText(approval.details)
            .setStyle(NotificationCompat.BigTextStyle().bigText(approval.details))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(false)
            .setOngoing(true)
            .setContentIntent(mainActivityPendingIntent(context))

        if (approval.canEdit) {
            val remoteInput = RemoteInput.Builder(ApprovalActionReceiver.EXTRA_EDIT_TEXT)
                .setLabel("Edit and approve")
                .setAllowFreeFormInput(true)
                .build()
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_send,
                    "Edit",
                    approvalPendingIntent(context, ApprovalActionReceiver.ACTION_EDIT, 3)
                ).addRemoteInput(remoteInput).build()
            )
        }

        builder.addAction(
            R.drawable.ic_check,
            "Approve",
            approvalPendingIntent(context, ApprovalActionReceiver.ACTION_APPROVE, 1)
        )
        builder.addAction(
            R.drawable.ic_arrow_back,
            "Cancel",
            approvalPendingIntent(context, ApprovalActionReceiver.ACTION_CANCEL, 2)
        )

        return try {
            NotificationManagerCompat.from(context).notify(APPROVAL_NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun cancelApprovalNotification(context: Context) {
        NotificationManagerCompat.from(context).cancel(APPROVAL_NOTIFICATION_ID)
    }

    private fun approvalPendingIntent(
        context: Context,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, ApprovalActionReceiver::class.java).apply {
            this.action = action
            setPackage(context.packageName)
        }
        // RemoteInput needs a mutable PendingIntent so the system can attach
        // the edited text. Approve/Cancel stay immutable.
        val mutable = action == ApprovalActionReceiver.ACTION_EDIT &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun mainActivityPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
