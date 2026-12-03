package com.delamain.ops.bridge

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

class VoiceController(
    private val context: Context,
    /** "chibi" (cute robot, default) or "natural". Read each time Del speaks. */
    private val voiceStyle: () -> String = { "chibi" },
    private val onRmsChanged: (Float) -> Unit,
    private val onListeningStateChanged: (Boolean) -> Unit,
    private val onSpeakingStateChanged: (Boolean) -> Unit,
    private val onPartialTranscript: (String) -> Unit,
    private val onFinalTranscript: (String) -> Unit,
    private val onVoiceError: (String) -> Unit
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    // Chibi speech is rendered to a file first; it "starts" when the robot audio plays.
                    if (utteranceId?.startsWith(SYNTH_PREFIX) == true) return
                    mainHandler.post { onSpeakingStateChanged(true) }
                }

                override fun onDone(utteranceId: String?) {
                    if (utteranceId?.startsWith(SYNTH_PREFIX) == true) {
                        if (utteranceId == pendingSynthId) playRobotFile()
                        return
                    }
                    mainHandler.post {
                        onSpeakingStateChanged(false)
                        onRmsChanged(0f)
                    }
                }

                @Deprecated("Deprecated in Android API")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        onSpeakingStateChanged(false)
                        onRmsChanged(0f)
                    }
                }
            })
            ttsReady = true
        }
    }

    fun startListening() {
        mainHandler.post {
            stopSpeaking()
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onVoiceError("Speech recognition service is unavailable on this device.")
                return@post
            }
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        onListeningStateChanged(true)
                    }

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        onRmsChanged(normalized)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        onListeningStateChanged(false)
                        onRmsChanged(0f)
                    }

                    override fun onError(error: Int) {
                        onListeningStateChanged(false)
                        onRmsChanged(0f)
                        if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                            error != SpeechRecognizer.ERROR_CLIENT
                        ) {
                            onVoiceError("Voice input error code $error")
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        onListeningStateChanged(false)
                        onRmsChanged(0f)
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            onFinalTranscript(text)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotBlank()) {
                            onPartialTranscript(text)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        }
    }

    fun stopListening() {
        mainHandler.post {
            speechRecognizer?.stopListening()
            onListeningStateChanged(false)
            onRmsChanged(0f)
        }
    }

    // ---- Speaking ----

    @Volatile private var pendingSynthId: String? = null
    @Volatile private var robotPlayer: RobotVoicePlayer? = null
    private val synthFile by lazy { java.io.File(context.cacheDir, "del_voice.wav") }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        stopSpeaking()
        val clean = text
            .replace(Regex("[*_`#>]"), "")
            .replace(Regex("[\\p{So}\\p{Cn}]"), "") // drop emoji so they aren't read aloud
            .take(1200)

        if (voiceStyle() == "natural") {
            tts?.setPitch(1.0f)
            tts?.setSpeechRate(1.04f)
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            return
        }

        // Chibi robot: a high, quick voice rendered to a file, then robot-filtered and played.
        tts?.setPitch(1.75f)
        tts?.setSpeechRate(1.12f)
        val id = SYNTH_PREFIX + UUID.randomUUID()
        pendingSynthId = id
        mainHandler.post { onSpeakingStateChanged(true) }
        val result = tts?.synthesizeToFile(clean, Bundle(), synthFile, id)
        if (result != TextToSpeech.SUCCESS) {
            pendingSynthId = null
            mainHandler.post { onSpeakingStateChanged(false) }
        }
    }

    private fun playRobotFile() {
        pendingSynthId = null
        val player = RobotVoicePlayer(
            onLevel = { level -> mainHandler.post { onRmsChanged(level) } },
            onFinished = {
                mainHandler.post {
                    onSpeakingStateChanged(false)
                    onRmsChanged(0f)
                }
            }
        )
        robotPlayer = player
        player.play(synthFile)
    }

    fun stopSpeaking() {
        pendingSynthId = null
        tts?.stop()
        robotPlayer?.stop()
        robotPlayer = null
        onSpeakingStateChanged(false)
        onRmsChanged(0f)
    }

    fun shutdown() {
        mainHandler.post {
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
        robotPlayer?.stop()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        private const val SYNTH_PREFIX = "del-synth-"
    }
}
