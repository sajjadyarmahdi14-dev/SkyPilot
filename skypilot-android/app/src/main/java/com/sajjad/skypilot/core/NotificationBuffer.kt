package com.sajjad.skypilot.core

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val packageName: String,
    val title: String,
    val text: String,
    val timestampMs: Long
)

class NotificationBuffer : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName.orEmpty()
        if (pkg == packageName) return

        val extras = notification.extras ?: return
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (rawTitle.isBlank() && rawText.isBlank()) return

        val entry = CapturedNotification(
            packageName = pkg,
            title = SafetyGuard.redact(rawTitle).take(80),
            text = SafetyGuard.redact(rawText).take(220),
            timestampMs = sbn.postTime
        )
        addEntry(entry)
    }

    companion object {
        private const val MAX_BUFFER_SIZE = 20
        private val buffer = CopyOnWriteArrayList<CapturedNotification>()

        fun addEntry(entry: CapturedNotification) {
            buffer.add(0, entry)
            while (buffer.size > MAX_BUFFER_SIZE) {
                buffer.removeAt(buffer.lastIndex)
            }
        }

        fun recent(limit: Int = 5): List<CapturedNotification> {
            return buffer.take(limit)
        }

        fun formatForPrompt(limit: Int = 4): String {
            return recent(limit).joinToString("\n") { note ->
                val sender = note.title.ifBlank { note.packageName }
                "- [$sender] ${note.text}"
            }
        }

        fun clear() {
            buffer.clear()
        }
    }
}
