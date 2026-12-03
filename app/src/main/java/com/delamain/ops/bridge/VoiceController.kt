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
    /** "boy" (cute robot boy, default), "chibi" or "natural". Read each time Del speaks. */
    private val voiceStyle: () -> String = { "boy" },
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
            try {
                startListeningOnMain()
            } catch (e: Exception) {
                runCatching { speechRecognizer?.destroy() }
                speechRecognizer = null
                onListeningStateChanged(false)
                onRmsChanged(0f)
                onVoiceError("Couldn't start the mic: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    /**
     * Forwards a 0..1 loudness level to the UI. Inside RecognitionListener, a bare call to
     * onRmsChanged(...) resolves to the listener's own method of the same name, so the
     * constructor callback must be reached through this helper.
     */
    private fun emitLevel(level: Float) {
        this.onRmsChanged.invoke(if (level.isNaN()) 0f else level)
    }

    private fun startListeningOnMain() {
        run {
            stopSpeaking()
            if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                onVoiceError("Del needs microphone access. Open Brain → step 1 and allow the microphone.")
                return
            }
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onVoiceError("Speech recognition service is unavailable on this device.")
                return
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
                        emitLevel(normalized)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        onListeningStateChanged(false)
                        emitLevel(0f)
                    }

                    override fun onError(error: Int) {
                        onListeningStateChanged(false)
                        emitLevel(0f)
                        val message = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_CLIENT,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Del needs microphone access. Open Brain → step 1."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice input needs an internet connection."
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The mic is busy. Try again in a second."
                            else -> "Voice input hiccup (code $error). Try again."
                        }
                        message?.let { onVoiceError(it) }
                    }

                    override fun onResults(results: Bundle?) {
                        onListeningStateChanged(false)
                        emitLevel(0f)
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
            runCatching { speechRecognizer?.stopListening() }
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

        val style = voiceStyle()
        currentStyle = style
        if (style == "natural") {
            useDefaultVoice()
            tts?.setPitch(1.0f)
            tts?.setSpeechRate(1.04f)
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            return
        }

        if (style == "boy") {
            // Robot boy: a male voice lifted into a young, bright register, a little quick and bouncy.
            useBoyVoice()
            tts?.setPitch(1.55f)
            tts?.setSpeechRate(1.1f)
        } else {
            // Chibi: very high and quick.
            useDefaultVoice()
            tts?.setPitch(1.75f)
            tts?.setSpeechRate(1.12f)
        }
        val id = SYNTH_PREFIX + UUID.randomUUID()
        pendingSynthId = id
        mainHandler.post { onSpeakingStateChanged(true) }
        val result = tts?.synthesizeToFile(clean, Bundle(), synthFile, id)
        if (result != TextToSpeech.SUCCESS) {
            pendingSynthId = null
            mainHandler.post { onSpeakingStateChanged(false) }
        }
    }

    @Volatile private var currentStyle = "boy"
    private var defaultVoice: android.speech.tts.Voice? = null

    private fun useDefaultVoice() {
        defaultVoice?.let { v -> runCatching { tts?.voice = v } }
    }

    /**
     * Picks a male English voice if the phone has one (Google and Samsung engines name theirs
     * predictably); otherwise keeps the default voice and relies on pitch.
     */
    private fun useBoyVoice() {
        val engine = tts ?: return
        if (defaultVoice == null) defaultVoice = runCatching { engine.voice }.getOrNull()
        val voices = runCatching { engine.voices?.toList() }.getOrNull().orEmpty()
            .filter { it.locale.language == "en" && !it.isNetworkConnectionRequired }
        val preferred = listOf(
            "en-us-x-iom", "en-us-x-iol", "en-us-x-tpd", "en-gb-x-rjs", "en-gb-x-gbd", "en-au-x-aud"
        )
        val pick = preferred.firstNotNullOfOrNull { name -> voices.firstOrNull { it.name.startsWith(name) } }
            ?: voices.firstOrNull { Regex("SMTm\\d", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
            ?: voices.firstOrNull { it.name.contains("male", ignoreCase = true) && !it.name.contains("female", ignoreCase = true) }
        pick?.let { v -> runCatching { engine.voice = v } }
    }

    private fun playRobotFile() {
        pendingSynthId = null
        val player = RobotVoicePlayer(
            style = if (currentStyle == "chibi") RobotVoicePlayer.Style.CHIBI else RobotVoicePlayer.Style.BOY,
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
