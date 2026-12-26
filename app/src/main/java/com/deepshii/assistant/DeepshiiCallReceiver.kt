package com.deepshii.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import android.telephony.TelephonyManager

/**
 * Detects real incoming calls and immediately wakes Deepshii to announce the caller aloud:
 * "Sir, Mummy ka phone aa raha hai. Uthaun ya cut karun?"
 */
class DeepshiiCallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                @Suppress("DEPRECATION")
                val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
                val name = lookupCallerName(context, incomingNumber).ifBlank { incomingNumber.ifBlank { "Kisi unknown number" } }

                DeepshiiService.latestIncomingNumber = incomingNumber
                DeepshiiService.latestIncomingName = name

                val serviceIntent = Intent(context, DeepshiiService::class.java).apply {
                    putExtra("announce", "Sir, $name ka phone aa raha hai. Uthaun ya cut karun?")
                }
                context.startForegroundService(serviceIntent)
            }

            TelephonyManager.EXTRA_STATE_IDLE,
            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                DeepshiiService.latestIncomingNumber = null
                DeepshiiService.latestIncomingName = null
            }
        }
    }

    private fun lookupCallerName(context: Context, number: String): String {
        if (number.isBlank()) return ""
        val uri = ContactsContract.PhoneLookup.CONTENT_FILTER_URI
            .buildUpon()
            .appendPath(number)
            .build()
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }
}
