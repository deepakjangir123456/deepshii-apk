package com.deepshii.assistant

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Executes real native Android phone actions returned by Deepshii's AI brain.
 */
object DeepshiiActionExecutor {

    @Volatile
    var torchEnabled = false

    fun execute(context: Context, type: String, args: JSONObject) {
        when (type) {
            "make_call" -> {
                val phone = args.optString("phoneNumber").ifBlank {
                    lookupPhoneByName(context, args.optString("contactName"))
                }
                if (phone.isNotBlank()) {
                    val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$phone")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }
                }
            }

            "handle_incoming_call" -> {
                val decision = args.optString("decision")
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                when (decision) {
                    "answer" -> runCatching { tm.acceptRingingCall() }
                    "decline" -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            runCatching { tm.endCall() }
                        }
                        DeepshiiService.latestIncomingNumber = null
                    }
                    "decline_with_message" -> {
                        val targetPhone = DeepshiiService.latestIncomingNumber
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            runCatching { tm.endCall() }
                        }
                        val msg = args.optString("replyMessage", "Abhi busy hoon, baad mein call karta hoon.")
                        if (!targetPhone.isNullOrBlank()) {
                            sendSms(context, targetPhone, msg)
                        }
                        DeepshiiService.latestIncomingNumber = null
                    }
                }
            }

            "send_message" -> {
                val phone = args.optString("phoneNumber").ifBlank {
                    lookupPhoneByName(context, args.optString("contactName"))
                }
                val body = args.optString("body")
                val channel = args.optString("channel", "sms")
                if (channel == "whatsapp" && phone.isNotBlank()) {
                    val digits = phone.replace(Regex("[^0-9]"), "")
                    val url = "https://wa.me/$digits?text=${URLEncoder.encode(body, "UTF-8")}"
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    DeepshiiAccessibilityService.autoTapWhatsAppSend = true
                    runCatching { context.startActivity(intent) }
                } else if (phone.isNotBlank() && body.isNotBlank()) {
                    sendSms(context, phone, body)
                }
            }

            "set_alarm" -> {
                val time = args.optString("time", "07:00")
                val parts = time.split(":")
                val hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
                val min = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val label = args.optString("label", "Deepshii Alarm")
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, min)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
            }

            "toggle_device_setting" -> {
                val setting = args.optString("setting")
                val enabled = args.optBoolean("enabled")
                when (setting) {
                    "flashlight" -> toggleTorch(context, enabled)
                    "silent" -> {
                        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        runCatching {
                            audio.ringerMode =
                                if (enabled) AudioManager.RINGER_MODE_SILENT
                                else AudioManager.RINGER_MODE_NORMAL
                        }
                    }
                }
            }

            "set_device_level" -> {
                val control = args.optString("control")
                val value = args.optInt("value", 50).coerceIn(0, 100)
                if (control == "volume") {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * value) / 100, 0)
                }
            }

            "open_app" -> {
                val appName = args.optString("appName").lowercase()
                openInstalledApp(context, appName)
            }
        }
    }

    private fun sendSms(context: Context, phone: String, body: String) {
        runCatching {
            val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            sms.sendTextMessage(phone, null, body, null, null)
        }
    }

    private fun toggleTorch(context: Context, enable: Boolean) {
        runCatching {
            val cam = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cam.cameraIdList.firstOrNull() ?: return
            cam.setTorchMode(id, enable)
            torchEnabled = enable
        }
    }

    private fun openInstalledApp(context: Context, query: String) {
        val pm = context.packageManager
        val apps = pm.getInstalledApplications(0)
        val match = apps.firstOrNull { app ->
            pm.getApplicationLabel(app).toString().lowercase().contains(query) ||
                app.packageName.lowercase().contains(query)
        }
        if (match != null) {
            pm.getLaunchIntentForPackage(match.packageName)?.let { launch ->
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
            }
        }
    }

    fun lookupPhoneByName(context: Context, name: String): String {
        if (name.isBlank()) return ""
        val cursor = runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )
        }.getOrNull() ?: return ""

        cursor.use { c ->
            while (c.moveToNext()) {
                val display = c.getString(0)?.lowercase().orEmpty()
                val num = c.getString(1).orEmpty()
                if (display.contains(name.lowercase())) return num
            }
        }
        return ""
    }

    fun readContactsJson(context: Context): JSONArray {
        val arr = JSONArray()
        val cursor = runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )
        }.getOrNull() ?: return arr

        cursor.use { c ->
            var count = 0
            while (c.moveToNext() && count < 40) {
                arr.put(JSONObject().apply {
                    put("name", c.getString(0) ?: "Contact")
                    put("relation", "Phone Contact")
                    put("phone", c.getString(1) ?: "")
                })
                count++
            }
        }
        return arr
    }

    fun getBatteryPercent(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
    }
}
