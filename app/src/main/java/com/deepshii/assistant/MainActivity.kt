package com.deepshii.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * First-launch onboarding screen:
 * 1) Asks for ALL runtime phone permissions in one shot (Mic, Contacts, Phone, Call Answer, SMS, Camera, Notifications)
 * 2) Gives one-tap shortcuts to special Android system permissions (Accessibility, Overlay, Notifications, Battery)
 * 3) Starts the always-on "Deepshii sun" background service
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val runtimePermissions: Array<String>
        get() = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.READ_CALL_LOG)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            updateStatus()
            if (hasMicPermission()) {
                startDeepshiiService()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0E0F12"))
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 80, 56, 80)
        }

        val title = TextView(this).apply {
            text = "Deepshii"
            textSize = 32f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F4F2ED"))
        }

        val subtitle = TextView(this).apply {
            text = "Sab permissions de do, phir phone door rakh ke bas \"Deepshii sun\" bolo — \"Haan sir, bolo!\" bolkar har kaam karegi."
            textSize = 14f
            setTextColor(Color.parseColor("#9B9A94"))
            setPadding(0, 14, 0, 36)
        }

        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#FBBF24"))
            setPadding(0, 0, 0, 28)
        }

        container.addView(title)
        container.addView(subtitle)
        container.addView(statusText)

        container.addView(
            makeButton("1. Sab Phone Permissions Do", "#F59E0B", "#0E0F12") {
                permissionLauncher.launch(runtimePermissions)
            }
        )

        container.addView(
            makeButton("2. Accessibility On (Dusre Apps Control)", "#1D2026", "#F4F2ED") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        )

        container.addView(
            makeButton("3. Notification Access (WhatsApp Padhna)", "#1D2026", "#F4F2ED") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        )

        container.addView(
            makeButton("4. Display Over Other Apps", "#1D2026", "#F4F2ED") {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
        )

        container.addView(
            makeButton("5. Battery Unrestricted (Background Me Chalegi)", "#1D2026", "#F4F2ED") {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                }
            }
        )

        container.addView(
            makeButton("Deepshii Chalu Karo", "#22C55E", "#062218") {
                if (!hasMicPermission()) {
                    permissionLauncher.launch(runtimePermissions)
                } else {
                    startDeepshiiService()
                }
            }
        )

        container.addView(
            makeButton("Deepshii Band Karo", "#1A1D24", "#EF4444") {
                stopService(Intent(this, DeepshiiService::class.java))
                statusText.text = "Deepshii abhi band hai."
            }
        )

        root.addView(container)
        setContentView(root)
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun startDeepshiiService() {
        val intent = Intent(this, DeepshiiService::class.java)
        ContextCompat.startForegroundService(this, intent)
        statusText.text = "Deepshii chal rahi hai — ab phone door rakh ke \"Deepshii sun\" boliye."
    }

    private fun updateStatus() {
        val granted = runtimePermissions.count {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        statusText.text = "Permissions granted: $granted / ${runtimePermissions.size}"
    }

    private fun makeButton(label: String, bgHex: String, textHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(textHex))
            setBackgroundColor(Color.parseColor(bgHex))
            setPadding(24, 34, 24, 34)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = 22
            }
            setOnClickListener { onClick() }
        }
    }
}
