package com.deepshii.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Always-on foreground microphone service.
 * Keeps listening for "Deepshii sun" even when phone is on a table or inside another app,
 * replies "Haan sir, bolo!", then executes the spoken phone command via Gemini backend.
 */
class DeepshiiService : Service(), TextToSpeech.OnInitListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var isSpeaking = false
    private var isBusy = false
    private var awakeUntilMs = 0L

    companion object {
        private const val CHANNEL_ID = "deepshii_wake_channel"
        private const val NOTIF_ID = 7001
        private val WAKE_VARIANTS = listOf(
            "deepshii sun", "deepshi sun", "dipshi sun", "deep she sun",
            "deepshii suno", "deepshi suno", "deepshii", "deepshi",
            "दीप्शी सुन", "दीपशी सुन", "दीप्सी सुन", "दीप्शी"
        )
        @Volatile
        var latestIncomingNumber: String? = null
        @Volatile
        var latestIncomingName: String? = null

        var instance: DeepshiiService? = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("Sun rahi hoon — bolo \"Deepshii sun\""))

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "deepshii:wakelock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }

        tts = TextToSpeech(this, this)
        mainHandler.post { startListeningLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("announce")?.let { msg ->
            awakeUntilMs = System.currentTimeMillis() + 18000L
            speak(msg)
        }
        return START_STICKY
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("hi", "IN")
            tts?.setSpeechRate(1.02f)
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    isSpeaking = true
                }
                override fun onDone(id: String?) {
                    isSpeaking = false
                    mainHandler.postDelayed({ startListeningLoop() }, 250)
                }
                override fun onError(id: String?) {
                    isSpeaking = false
                    mainHandler.postDelayed({ startListeningLoop() }, 350)
                }
            })
            speak("Ji sir, ab main sun rahi hoon. Jab zaroorat ho, bas Deepshii sun bol dena.")
        }
    }

    fun speak(text: String) {
        mainHandler.post {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {}
            isSpeaking = true
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "deepshii_${System.currentTimeMillis()}")
        }
    }

    private fun startListeningLoop() {
        if (isSpeaking || isBusy) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        try {
            recognizer?.destroy()
        } catch (_: Exception) {}

        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    if (!isSpeaking && !isBusy) {
                        mainHandler.postDelayed({ startListeningLoop() }, 400)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()

                    if (text.isNotEmpty()) {
                        handleHeardSpeech(text)
                    } else if (!isSpeaking && !isBusy) {
                        mainHandler.postDelayed({ startListeningLoop() }, 300)
                    }
                }
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        try {
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            mainHandler.postDelayed({ startListeningLoop() }, 600)
        }
    }

    private fun handleHeardSpeech(raw: String) {
        val lower = raw.lowercase(Locale.getDefault())
        val matchedWake = WAKE_VARIANTS.firstOrNull { lower.contains(it) }
        val inAwakeWindow = System.currentTimeMillis() < awakeUntilMs
        val hasIncoming = latestIncomingNumber != null

        if (matchedWake != null) {
            val idx = lower.indexOf(matchedWake)
            val remainder = raw.substring(idx + matchedWake.length).trim()
            if (remainder.length < 3) {
                awakeUntilMs = System.currentTimeMillis() + 16000L
                speak("Haan sir, bolo!")
                return
            }
            sendCommandToBrain(remainder)
            return
        }

        if (inAwakeWindow || hasIncoming) {
            sendCommandToBrain(raw)
        } else {
            mainHandler.postDelayed({ startListeningLoop() }, 250)
        }
    }

    private fun sendCommandToBrain(command: String) {
        isBusy = true
        scope.launch {
            try {
                val contacts = DeepshiiActionExecutor.readContactsJson(this@DeepshiiService)
                val nowTime = SimpleDateFormat("h:mm a", Locale.US).format(Date())
                val nowDate = SimpleDateFormat("EEEE, d MMM", Locale.US).format(Date())

                val incomingJson = latestIncomingNumber?.let { num ->
                    JSONObject().apply {
                        put("contactName", latestIncomingName ?: num)
                        put("relation", "Caller")
                        put("phone", num)
                    }
                } ?: JSONObject.NULL

                val context = JSONObject().apply {
                    put("contacts", contacts)
                    put("device", JSONObject().apply {
                        put("flashlight", DeepshiiActionExecutor.torchEnabled)
                        put("wifi", true)
                        put("bluetooth", true)
                        put("silent", false)
                        put("dnd", false)
                        put("airplane", false)
                        put("brightness", 75)
                        put("volume", 70)
                        put("battery", DeepshiiActionExecutor.getBatteryPercent(this@DeepshiiService))
                        put("charging", false)
                        put("activeApp", JSONObject.NULL)
                    })
                    put("incomingCall", incomingJson)
                    put("activeCall", JSONObject.NULL)
                    put("alarms", JSONArray())
                    put("reminders", JSONArray())
                    put("notesCount", 0)
                    put("recentMessages", JSONArray())
                    put("localTime", nowTime)
                    put("localDate", nowDate)
                    put("settings", JSONObject().apply {
                        put("assistantName", "Deepshii")
                        put("wakePhrase", "Deepshii sun")
                        put("userTitle", "sir")
                        put("wakeGreeting", "Haan sir, bolo!")
                    })
                }

                val payload = JSONObject().apply {
                    put("text", command)
                    put("context", context)
                    put("history", JSONArray())
                }

                val req = Request.Builder()
                    .url("${BuildConfig.DEEPSHII_SERVER_URL}/api/assistant")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                http.newCall(req).execute().use { res ->
                    val bodyStr = res.body?.string().orEmpty()
                    val json = JSONObject(bodyStr)
                    val actions = json.optJSONArray("actions") ?: JSONArray()
                    for (i in 0 until actions.length()) {
                        val act = actions.getJSONObject(i)
                        val type = act.optString("type")
                        val args = act.optJSONObject("args") ?: JSONObject()
                        DeepshiiActionExecutor.execute(this@DeepshiiService, type, args)
                    }
                    val reply = json.optString("reply", "Haan sir, abhi karti hoon!")
                    awakeUntilMs = System.currentTimeMillis() + 14000L
                    speak(reply)
                }
            } catch (_: Exception) {
                speak("Sir, internet ya server check karo, ek baar phir bolo.")
            } finally {
                isBusy = false
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Deepshii Always-On Mic",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Deepshii Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { tts?.shutdown() } catch (_: Exception) {}
        try { wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
