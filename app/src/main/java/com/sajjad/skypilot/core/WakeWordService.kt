package com.sajjad.skypilot.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.sajjad.skypilot.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Toggleable Foreground Service for hands-free "Jarvis" / "جارویس" wake-word
 * and "Jarvis close" / "جارویس ببند" dismiss detection using Android SpeechRecognizer.
 */
class WakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var awaitingCommand = false
    private var pausedForActiveVoice = false

    private val restartRunnable = Runnable {
        if (running && !pausedForActiveVoice) {
            startListenCycle()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfClean()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_LISTENING -> {
                pausedForActiveVoice = true
                destroyRecognizer()
                return START_STICKY
            }
            ACTION_RESUME_LISTENING -> {
                pausedForActiveVoice = false
                if (running) scheduleRestart(450L)
                return START_STICKY
            }
        }

        if (!running) {
            running = true
            _isActive.value = true
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            startListenCycle()
        }
        return START_STICKY
    }

    private fun startListenCycle() {
        mainHandler.post {
            if (!running || pausedForActiveVoice) return@post
            if (!SpeechRecognizer.isRecognitionAvailable(this)) return@post
            destroyRecognizer()

            try {
                val sr = SpeechRecognizer.createSpeechRecognizer(this)
                recognizer = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        val delayMs = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 350L
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                                stopSelfClean()
                                return
                            }
                            else -> 900L
                        }
                        scheduleRestart(delayMs)
                    }

                    override fun onResults(results: Bundle?) {
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            .orEmpty()
                        handleTranscripts(matches)
                        scheduleRestart(350L)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            .orEmpty()
                        if (matches.isEmpty()) return
                        val first = matches.first()
                        val parsed = WakeWordMatcher.parse(first)
                        if (parsed.type == WakeEventType.CLOSE) {
                            awaitingCommand = false
                            listener?.onCloseWord(parsed.matchedPhrase)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                }
                sr.startListening(recIntent)
            } catch (_: Exception) {
                scheduleRestart(1200L)
            }
        }
    }

    private fun handleTranscripts(matches: List<String>) {
        if (matches.isEmpty()) return
        for (candidate in matches) {
            val parsed = WakeWordMatcher.parse(candidate)
            when (parsed.type) {
                WakeEventType.CLOSE -> {
                    awaitingCommand = false
                    listener?.onCloseWord(parsed.matchedPhrase)
                    return
                }
                WakeEventType.COMMAND -> {
                    awaitingCommand = false
                    listener?.onWakeWithCommand(parsed.trailingCommand)
                    return
                }
                WakeEventType.WAKE -> {
                    awaitingCommand = true
                    listener?.onWakeWord()
                    return
                }
                WakeEventType.NONE -> {}
            }
        }

        if (awaitingCommand) {
            val cmd = matches.first().trim()
            awaitingCommand = false
            if (cmd.isNotEmpty()) {
                listener?.onWakeWithCommand(cmd)
            }
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (running && !pausedForActiveVoice) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.stopListening()
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun stopSelfClean() {
        running = false
        _isActive.value = false
        mainHandler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        _isActive.value = false
        mainHandler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Jarvis Wake Word",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Hands-free listening for \"Jarvis\" / \"جارویس\""
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, WakeWordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Jarvis · جارویس")
            .setContentText("Listening for \"Jarvis\" / \"جارویس\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(openPending)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop",
                    stopPending
                ).build()
            )
            .build()
    }

    interface WakeListener {
        fun onWakeWord()
        fun onWakeWithCommand(command: String)
        fun onCloseWord(phrase: String)
    }

    companion object {
        const val CHANNEL_ID = "jarvis_wake_word"
        const val NOTIFICATION_ID = 3042
        const val ACTION_START = "com.sajjad.skypilot.action.WAKE_START"
        const val ACTION_STOP = "com.sajjad.skypilot.action.WAKE_STOP"
        const val ACTION_PAUSE_LISTENING = "com.sajjad.skypilot.action.WAKE_PAUSE"
        const val ACTION_RESUME_LISTENING = "com.sajjad.skypilot.action.WAKE_RESUME"

        @Volatile
        private var instance: WakeWordService? = null

        @Volatile
        var listener: WakeListener? = null

        private val _isActive = MutableStateFlow(false)
        val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun pauseForActiveCommand(context: Context) {
            if (!_isActive.value) return
            context.startService(
                Intent(context, WakeWordService::class.java).apply {
                    action = ACTION_PAUSE_LISTENING
                }
            )
        }

        fun resumeAfterCommand(context: Context) {
            if (!_isActive.value) return
            context.startService(
                Intent(context, WakeWordService::class.java).apply {
                    action = ACTION_RESUME_LISTENING
                }
            )
        }
    }
}
