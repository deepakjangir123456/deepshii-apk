package com.deepshii.assistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Gives Deepshii control over other apps (e.g., auto-pressing Send on WhatsApp
 * right after opening a pre-filled chat, or tapping buttons on screen).
 */
class DeepshiiAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var autoTapWhatsAppSend = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !autoTapWhatsAppSend) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.contains("whatsapp")) {
            val root = rootInActiveWindow ?: return
            val sendNodes = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")
            val target = sendNodes.firstOrNull()
                ?: root.findAccessibilityNodeInfosByText("Send").firstOrNull()
            if (target != null && target.isClickable) {
                target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                autoTapWhatsAppSend = false
            }
        }
    }

    override fun onInterrupt() {}
}
