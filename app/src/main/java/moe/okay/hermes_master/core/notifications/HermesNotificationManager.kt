package moe.okay.hermes_master.core.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import moe.okay.hermes_master.MainActivity
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.core.model.NotificationNavTarget
import moe.okay.hermes_master.core.model.PendingApproval

class HermesNotificationManager(
    private val context: Context,
) {
    private val systemManager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun ensureChannels() {
        val channels = listOf(
            NotificationChannel(
                CHANNEL_APPROVALS,
                context.getString(R.string.notify_channel_approvals_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notify_channel_approvals_desc)
            },
            NotificationChannel(
                CHANNEL_TURNS,
                context.getString(R.string.notify_channel_turns_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notify_channel_turns_desc)
            },
            NotificationChannel(
                CHANNEL_INBOX,
                context.getString(R.string.notify_channel_inbox_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notify_channel_inbox_desc)
            },
            NotificationChannel(
                CHANNEL_KEEP_ALIVE,
                context.getString(R.string.notify_channel_keepalive_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notify_channel_keepalive_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
        systemManager.createNotificationChannels(channels)
    }

    fun hasNotificationPermission(): Boolean {
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return runtimeGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun notifyApproval(approval: PendingApproval, sessionTitle: String) {
        ensureChannels()
        val label = sessionTitle.ifBlank { approval.toolName }
        val commandOrDesc = approval.command.ifBlank {
            approval.filePath ?: approval.description
        }.ifBlank { approval.toolName }
        val body = approval.description.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.notify_approval_fallback_body, commandOrDesc)

        val builder = NotificationCompat.Builder(context, CHANNEL_APPROVALS)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_approval_title, label))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$body\n$commandOrDesc"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = approvalNotificationId(approval.key),
                    tab = NotificationNavTarget.TAB_CHAT,
                    sessionId = approval.sessionId.takeIf { it.isNotBlank() },
                ),
            )
        postNotification(
            tag = TAG_APPROVAL,
            id = approvalNotificationId(approval.key),
            notification = builder.build(),
        )
    }

    fun cancelApproval(approvalKey: String) {
        NotificationManagerCompat.from(context).cancel(TAG_APPROVAL, approvalNotificationId(approvalKey))
    }

    fun notifyTurnComplete(sessionId: String, sessionTitle: String, replyPreview: String) {
        ensureChannels()
        val fallback = context.getString(R.string.notify_turn_done_fallback)
        val body = NotificationDecisionEngine.formatTurnDoneBody(replyPreview, fallback)
        val builder = NotificationCompat.Builder(context, CHANNEL_TURNS)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_turn_done_title, sessionTitle.ifBlank { "Hermes" }))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = sessionId.hashCode(),
                    tab = NotificationNavTarget.TAB_CHAT,
                    sessionId = sessionId,
                ),
            )
        postNotification(
            tag = TAG_TURN,
            id = sessionId.hashCode(),
            notification = builder.build(),
        )
    }

    fun notifyTurnError(sessionId: String, sessionTitle: String, errorMessage: String) {
        ensureChannels()
        val fallback = context.getString(R.string.notify_turn_error_fallback)
        val body = NotificationDecisionEngine.formatTurnDoneBody(errorMessage, fallback)
        val builder = NotificationCompat.Builder(context, CHANNEL_TURNS)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_turn_error_title, sessionTitle.ifBlank { "Hermes" }))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = ("err:$sessionId").hashCode(),
                    tab = NotificationNavTarget.TAB_CHAT,
                    sessionId = sessionId,
                ),
            )
        postNotification(
            tag = TAG_TURN,
            id = sessionId.hashCode(),
            notification = builder.build(),
        )
    }

    fun notifyInboxItem(item: InboxItem) {
        ensureChannels()
        val fallback = context.getString(R.string.notify_inbox_fallback)
        val body = NotificationDecisionEngine.formatTurnDoneBody(item.preview, fallback)
        val id = ("inbox:${item.sessionId}").hashCode()
        val builder = NotificationCompat.Builder(context, CHANNEL_INBOX)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_inbox_title, item.jobName.ifBlank { item.sessionId }))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = id,
                    tab = NotificationNavTarget.TAB_INBOX,
                    sessionId = item.sessionId,
                ),
            )
        postNotification(
            tag = TAG_INBOX,
            id = id,
            notification = builder.build(),
        )
    }

    fun sendTestNotification(): Boolean {
        if (!hasNotificationPermission()) return false
        ensureChannels()
        val notification = NotificationCompat.Builder(context, CHANNEL_TURNS)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_test_title))
            .setContentText(context.getString(R.string.notify_test_body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = TEST_NOTIFICATION_ID,
                    tab = NotificationNavTarget.TAB_CHAT,
                    sessionId = null,
                ),
            )
            .build()
        return postNotification(tag = TAG_TEST, id = TEST_NOTIFICATION_ID, notification = notification)
    }

    fun buildKeepAliveNotification(
        nodeName: String,
        isConnected: Boolean,
        stopPendingIntent: PendingIntent,
    ): Notification {
        ensureChannels()
        val displayNode = nodeName.ifBlank { "Hermes" }
        val statusText = context.getString(
            if (isConnected) R.string.notify_keepalive_connected else R.string.notify_keepalive_reconnecting,
            displayNode,
        )
        return NotificationCompat.Builder(context, CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_notification_hermes)
            .setContentTitle(context.getString(R.string.notify_keepalive_title))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(
                createTapPendingIntent(
                    requestCode = KEEP_ALIVE_NOTIFICATION_ID,
                    tab = NotificationNavTarget.TAB_CHAT,
                    sessionId = null,
                ),
            )
            .addAction(
                0,
                context.getString(R.string.notify_keepalive_stop_action),
                stopPendingIntent,
            )
            .build()
    }

    private fun postNotification(tag: String, id: Int, notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return false
        }
        NotificationManagerCompat.from(context).notify(tag, id, notification)
        return true
    }

    private fun createTapPendingIntent(
        requestCode: Int,
        tab: String,
        sessionId: String?,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_NAV_TARGET, tab)
            if (!sessionId.isNullOrBlank()) {
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun approvalNotificationId(approvalKey: String): Int =
        ("appr:$approvalKey").hashCode()

    companion object {
        const val CHANNEL_APPROVALS = "hermes_approvals"
        const val CHANNEL_TURNS = "hermes_turns"
        const val CHANNEL_INBOX = "hermes_inbox"
        const val CHANNEL_KEEP_ALIVE = "hermes_connection_keepalive"

        const val EXTRA_NAV_TARGET = "moe.okay.hermes_master.extra.NAV_TARGET"
        const val EXTRA_SESSION_ID = "moe.okay.hermes_master.extra.SESSION_ID"

        const val KEEP_ALIVE_NOTIFICATION_ID = 9119
        private const val TEST_NOTIFICATION_ID = 9120

        private const val TAG_APPROVAL = "hermes_approval"
        private const val TAG_TURN = "hermes_turn"
        private const val TAG_INBOX = "hermes_inbox"
        private const val TAG_TEST = "hermes_test"

        fun parseNavTarget(intent: Intent?): NotificationNavTarget? {
            val tab = intent?.getStringExtra(EXTRA_NAV_TARGET)?.takeIf { it.isNotBlank() } ?: return null
            val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)?.takeIf { it.isNotBlank() }
            return NotificationNavTarget(tab = tab, sessionId = sessionId)
        }
    }
}
