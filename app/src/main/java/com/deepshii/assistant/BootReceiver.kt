package com.deepshii.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Auto-starts Deepshii background service after phone restart.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val serviceIntent = Intent(context, DeepshiiService::class.java)
            ContextCompat.startForegroundService(context, serviceIntent)
        }
    }
}
