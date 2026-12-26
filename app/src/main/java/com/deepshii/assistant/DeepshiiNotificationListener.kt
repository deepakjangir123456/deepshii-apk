package com.deepshii.assistant

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Listens to incoming WhatsApp & SMS notifications so Deepshii can read them aloud when asked.
 */
class DeepshiiNotificationListener : NotificationListenerService() {

    companion object {
        val recentNotifications = mutableListOf<String>()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val pkg = sbn.packageName.orEmpty()
        if (pkg.contains("whatsapp") || pkg.contains("messaging") || pkg.contains("sms")) {
            val extras = sbn.notification.extras
            val title = extras.getCharSequence("android.title")?.toString().orEmpty()
            val text = extras.getCharSequence("android.text")?.toString().orEmpty()
            if (title.isNotBlank() && text.isNotBlank()) {
                synchronized(recentNotifications) {
                    recentNotifications.add(0, "$title: $text")
                    if (recentNotifications.size > 15) recentNotifications.removeLast()
                }
            }
        }
    }
}
