package com.delamain.ops.bridge

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.RemoteInput
import com.delamain.ops.DelamainApp
import com.delamain.ops.data.IncomingMessageEvent
import java.util.concurrent.ConcurrentHashMap

class DelamainNotificationListener : NotificationListenerService() {

    private data class ReplyActionHandle(
        val pendingIntent: PendingIntent,
        val remoteInputKey: String
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        instance = this
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || PolicyEngine.isPackageBlocked(pkg)) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isBlank() || text.isBlank()) return

        // Capture RemoteInput direct-reply handle for RCS (Google/Samsung Messages) and chat apps.
        val replyHandle = extractDirectReplyHandle(notification)
        if (replyHandle != null) {
            replyHandles[sbn.key] = replyHandle
        }

        val appLabel = pkg.substringAfterLast('.')
        val event = IncomingMessageEvent(
            sourceApp = appLabel,
            sender = title,
            message = text,
            notificationKey = sbn.key,
            canDirectReply = replyHandle != null,
            timestamp = sbn.postTime
        )

        // Watches ("tell me when ChatGPT finishes") work for any app, including ones whose text Del doesn't store.
        runCatching {
            DelamainApp.instance.routines.matchNotification(pkg, title, text).forEach { line ->
                if (!(OverlayBus.brainAlive && OverlayBus.nudges.tryEmit(line))) {
                    com.delamain.ops.data.Routines.notify(this, "Del", line)
                }
            }
        }

        runCatching {
            DelamainApp.instance.database.recordIncomingEvent(event)
            onNewEventCallback?.invoke(event)
        }
    }

    private fun extractDirectReplyHandle(notification: Notification): ReplyActionHandle? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val firstInput = inputs.firstOrNull() ?: continue
            val intent = action.actionIntent ?: continue
            return ReplyActionHandle(
                pendingIntent = intent,
                remoteInputKey = firstInput.resultKey
            )
        }
        return null
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        /** The running listener, for reading and clearing the notification shade. */
        @Volatile
        var instance: DelamainNotificationListener? = null
            private set

        @Volatile
        var onNewEventCallback: ((IncomingMessageEvent) -> Unit)? = null

        private val replyHandles = ConcurrentHashMap<String, ReplyActionHandle>()

        fun sendDirectReply(context: android.content.Context, notificationKey: String, replyText: String): Result<String> {
            val handle = replyHandles[notificationKey]
                ?: return Result.failure(
                    IllegalStateException("Direct reply handle expired or unavailable for key $notificationKey.")
                )
            return runCatching {
                val fillIn = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(handle.remoteInputKey, replyText)
                }
                val remoteInput = RemoteInput.Builder(handle.remoteInputKey).build()
                RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, bundle)
                handle.pendingIntent.send(context, 0, fillIn)
                "Direct RCS/app reply sent."
            }
        }
    }
}
