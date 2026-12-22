package com.sajjad.skypilot.core

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class LiveVoiceEngine(
    context: Context,
    private val onTranscriptReady: (String) -> Unit,
    private val onBargeIn: () -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _voiceStatus = MutableStateFlow("Tap orb to speak")
    val voiceStatus: StateFlow<String> = _voiceStatus.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val silenceSubmitRunnable = Runnable {
        val captured = _partialTranscript.value.trim()
        if (captured.isNotEmpty() && _isListening.value) {
            stopListening()
            submitTranscript(captured)
        }
    }

    init {
        initTts()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(appContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.language = Locale.US
                }
            }
        } catch (_: Exception) {
            ttsReady = false
        }
    }

    fun startListening(languageTag: String = "en-US") {
        mainHandler.post {
            stopSpeaking()
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _voiceStatus.value = "Speech recognizer unavailable"
                return@post
            }

            destroyRecognizer()
            _partialTranscript.value = ""
            _isListening.value = true
            _voiceStatus.value = "Listening..."

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _voiceStatus.value = "Listening..."
                }

                override fun onBeginningOfSpeech() {
                    _voiceStatus.value = "Hearing you..."
                }

                override fun onRmsChanged(rmsdB: Float) {}

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _voiceStatus.value = "Processing..."
                }

                override fun onError(error: Int) {
                    mainHandler.removeCallbacks(silenceSubmitRunnable)
                    val captured = _partialTranscript.value.trim()
                    _isListening.value = false

                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            if (captured.isNotEmpty()) {
                                submitTranscript(captured)
                            } else {
                                _voiceStatus.value = "Tap orb to speak"
                            }
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            _voiceStatus.value = "Microphone permission needed"
                        }
                        else -> {
                            _voiceStatus.value = "Ready"
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    mainHandler.removeCallbacks(silenceSubmitRunnable)
                    _isListening.value = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val finalText = matches?.firstOrNull()?.trim().orEmpty()
                        .ifBlank { _partialTranscript.value.trim() }

                    if (finalText.isNotEmpty()) {
                        _partialTranscript.value = finalText
                        submitTranscript(finalText)
                    } else {
                        _voiceStatus.value = "Tap orb to speak"
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val liveText = matches?.firstOrNull()?.trim().orEmpty()
                    if (liveText.isNotEmpty()) {
                        _partialTranscript.value = liveText
                        if (isBargeInPhrase(liveText)) {
                            stopSpeaking()
                            onBargeIn()
                        }
                        mainHandler.removeCallbacks(silenceSubmitRunnable)
                        mainHandler.postDelayed(silenceSubmitRunnable, END_OF_SPEECH_SILENCE_MS)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, END_OF_SPEECH_SILENCE_MS)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, END_OF_SPEECH_SILENCE_MS)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }

            speechRecognizer = recognizer
            try {
                recognizer.startListening(intent)
            } catch (_: Exception) {
                _isListening.value = false
                _voiceStatus.value = "Ready"
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            mainHandler.removeCallbacks(silenceSubmitRunnable)
            _isListening.value = false
            try {
                speechRecognizer?.stopListening()
            } catch (_: Exception) {
            }
            _voiceStatus.value = "Ready"
        }
    }

    fun speak(text: String) {
        val clean = AgentClient.sanitizeSay(text)
        if (clean.isBlank() || !ttsReady) return
        mainHandler.post {
            try {
                _isSpeaking.value = true
                tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "skypilot_tts")
            } catch (_: Exception) {
                _isSpeaking.value = false
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            try {
                tts?.stop()
            } catch (_: Exception) {
            }
            _isSpeaking.value = false
        }
    }

    private fun submitTranscript(text: String) {
        if (isBargeInPhrase(text)) {
            stopSpeaking()
            onBargeIn()
            _voiceStatus.value = "Stopped"
            return
        }
        _voiceStatus.value = "Running..."
        onTranscriptReady(text)
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    fun release() {
        mainHandler.removeCallbacks(silenceSubmitRunnable)
        stopListening()
        stopSpeaking()
        destroyRecognizer()
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
    }

    companion object {
        const val END_OF_SPEECH_SILENCE_MS = 3000L

        private val BARGE_IN_KEYWORDS = listOf(
            "jarvis", "stop", "بایست", "صبر کن", "جارویس"
        )

        fun isBargeInPhrase(input: String): Boolean {
            val normalized = input.trim().lowercase()
            return BARGE_IN_KEYWORDS.any { kw ->
                normalized == kw || normalized.startsWith("$kw ") || normalized.endsWith(" $kw")
            }
        }
    }
}
