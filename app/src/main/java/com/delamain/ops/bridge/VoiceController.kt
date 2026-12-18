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
    private val onVoiceError: (String) -> Unit,
    /** Called when listening ended without hearing words (silence, timeout, or a dropped recognizer). */
    private val onNothingHeard: () -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    /** Use Google's on-device speech recogniser (Brain → Voice → Listening engine). */
    @Volatile var preferOnDevice = false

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
                    mainHandler.post { onUtteranceFinished() }
                }

                @Deprecated("Deprecated in Android API")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        if (utteranceId == pendingSynthId) pendingSynthId = null
                        onUtteranceFinished()
                    }
                }
            })
            ttsReady = true
        }
    }

    /**
     * @param quiet background listening for the wake word: don't stop Del's speech or flag the UI as "listening".
     */
    fun startListening(quiet: Boolean = false) {
        mainHandler.post {
            try {
                quietListening = quiet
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
        if (quietListening) return // background wake-word listening shouldn't animate Del's mouth
        this.onRmsChanged.invoke(if (level.isNaN()) 0f else level)
    }

    @Volatile private var quietListening = false

    private fun startListeningOnMain() {
        run {
            if (!quietListening) stopSpeaking()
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
            // Google's on-device recogniser (no network, fast) when chosen and available.
            speechRecognizer = (if (preferOnDevice && android.os.Build.VERSION.SDK_INT >= 31 &&
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                ) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!quietListening) onListeningStateChanged(true)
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
                        listeningNow = false
                        onListeningStateChanged(false)
                        emitLevel(0f)
                        val message = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_CLIENT,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> {
                                onNothingHeard()
                                null
                            }
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Del needs microphone access. Open Brain → step 1."
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice input needs an internet connection."
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The mic is busy. Try again in a second."
                            else -> "Voice input hiccup (code $error). Try again."
                        }
                        message?.let { onVoiceError(it) }
                    }

                    override fun onResults(results: Bundle?) {
                        lastResultQuiet = quietListening
                        listeningNow = false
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
                if (preferOnDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            listeningNow = true
            speechRecognizer?.startListening(intent)
        }
    }

    fun stopListening() {
        mainHandler.post {
            listeningNow = false
            runCatching { speechRecognizer?.stopListening() }
            onListeningStateChanged(false)
            onRmsChanged(0f)
        }
    }

    // ---- Speaking ----

    @Volatile private var pendingSynthId: String? = null
    @Volatile private var robotPlayer: RobotVoicePlayer? = null
    private val synthFile by lazy { java.io.File(context.cacheDir, "del_voice.wav") }

    /** Lines waiting to be spoken, so Del can narrate step by step without cutting itself off. */
    private val sayQueue = ArrayDeque<Pair<String, com.delamain.ops.data.DelEmotion>>()

    /** Speaks right away, replacing anything Del is saying or about to say. */
    fun speak(text: String, emotion: com.delamain.ops.data.DelEmotion = com.delamain.ops.data.DelEmotion.NEUTRAL) {
        mainHandler.post {
            stopSpeaking()
            say(text, emotion)
        }
    }

    /**
     * Adds a line to what Del is saying. If Del is quiet it starts now; otherwise it follows on.
     * Safe to call from any thread. Actions keep running while Del talks.
     */
    /**
     * Suspends until Del has finished saying everything queued (or [timeoutMs] passes), so he can
     * speak a step's line first and only then do it.
     */
    suspend fun awaitQuiet(timeoutMs: Long = 8000L) {
        kotlinx.coroutines.delay(150) // let a just-queued line start
        val until = System.currentTimeMillis() + timeoutMs
        while ((speakingNow || pendingSays.get() > 0) && System.currentTimeMillis() < until) {
            kotlinx.coroutines.delay(80)
        }
    }

    /** Lines handed to say() that haven't started playing yet (thread-safe, unlike the queue itself). */
    private val pendingSays = java.util.concurrent.atomic.AtomicInteger(0)

    fun say(text: String, emotion: com.delamain.ops.data.DelEmotion = com.delamain.ops.data.DelEmotion.NEUTRAL) {
        if (text.isBlank()) return
        pendingSays.incrementAndGet()
        mainHandler.post {
            pendingSays.decrementAndGet()
            if (!ttsReady) return@post
            sayQueue.addLast(text to emotion)
            if (!speakingNow) speakNext()
        }
    }

    private fun speakNext() {
        val next = sayQueue.removeFirstOrNull()
        if (next == null) {
            if (speakingNow) {
                speakingNow = false
                onSpeakingStateChanged(false)
                onRmsChanged(0f)
            }
            return
        }
        speakNow(next.first, next.second)
    }

    /** Called on the main thread when one line finishes; moves on to the next queued line. */
    private fun onUtteranceFinished() {
        if (sayQueue.isNotEmpty()) speakNext() else {
            speakingNow = false
            onSpeakingStateChanged(false)
            onRmsChanged(0f)
        }
    }

    /** What Del said most recently, so the mic can tell his own voice (echo) from yours. */
    val recentSpoken: List<String> get() = synchronized(spokenLog) { spokenLog.toList() }
    private val spokenLog = ArrayDeque<String>()

    val isQuietListening: Boolean get() = listeningNow && quietListening

    /** Whether the latest final transcript came from background (quiet) listening. */
    @Volatile private var lastResultQuiet = false
    val isQuietListeningResult: Boolean get() = lastResultQuiet

    private fun speakNow(text: String, emotion: com.delamain.ops.data.DelEmotion) {
        val clean = speechText(text)
        if (clean.isBlank()) {
            speakNext()
            return
        }
        synchronized(spokenLog) {
            spokenLog.addLast(clean)
            while (spokenLog.size > 4) spokenLog.removeFirst()
        }
        currentEmotion = emotion

        val style = voiceStyle()
        currentStyle = style
        if (style == "natural") {
            useDefaultVoice()
            tts?.setPitch(1.0f)
            tts?.setSpeechRate(1.04f)
            speakingNow = true
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            return
        }

        // Emotion nudges pitch and pace: brighter and quicker when happy, softer and slower when sorry.
        val (pitchShift, rateShift) = when (emotion) {
            com.delamain.ops.data.DelEmotion.EXCITED -> 0.15f to 0.08f
            com.delamain.ops.data.DelEmotion.HAPPY -> 0.08f to 0.04f
            com.delamain.ops.data.DelEmotion.LOVE -> 0.06f to -0.04f
            com.delamain.ops.data.DelEmotion.SURPRISED -> 0.18f to 0.05f
            com.delamain.ops.data.DelEmotion.CURIOUS -> 0.05f to 0f
            com.delamain.ops.data.DelEmotion.SAD -> -0.15f to -0.1f
            com.delamain.ops.data.DelEmotion.NEUTRAL -> 0f to 0f
        }
        if (style == "boy") {
            // Robot boy: a male voice lifted into a young, bright register, a little quick and bouncy.
            useBoyVoice()
            tts?.setPitch(1.55f + pitchShift)
            tts?.setSpeechRate(1.1f + rateShift)
        } else {
            // Chibi: very high and quick.
            useDefaultVoice()
            tts?.setPitch(1.75f + pitchShift)
            tts?.setSpeechRate(1.12f + rateShift)
        }
        val id = SYNTH_PREFIX + UUID.randomUUID()
        pendingSynthId = id
        speakingNow = true
        mainHandler.post { onSpeakingStateChanged(true) }
        val result = tts?.synthesizeToFile(clean, Bundle(), synthFile, id)
        if (result != TextToSpeech.SUCCESS) {
            pendingSynthId = null
            mainHandler.post { onUtteranceFinished() }
        }
    }

    @Volatile private var currentStyle = "boy"
    @Volatile private var currentEmotion = com.delamain.ops.data.DelEmotion.NEUTRAL

    /**
     * What Del actually says out loud: no links, markdown, emoji, bullets or app notes.
     * Links become a short "there's a link below".
     */
    private fun speechText(text: String): String {
        var t = text
        val urlRegex = Regex("(https?://|www\\.)\\S+|\\b[a-z0-9-]+\\.(com|ca|org|net|io|ai|app|dev)(/\\S*)?\\b", RegexOption.IGNORE_CASE)
        val hadLink = urlRegex.containsMatchIn(t)
        t = t.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1") // [label](url) → label
        t = t.replace(urlRegex, "")
        t = t.replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
        t = t.replace(Regex("[*_`#>|~]"), "")
        t = t.replace(Regex("[\\p{So}\\p{Cn}\\p{Cs}]"), "")
        t = t.replace(Regex("\\s+([.,!?])"), "$1").replace(Regex("[ \\t]{2,}"), " ").trim()
        if (hadLink) t = "$t There's a link below."
        return t.take(900)
    }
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
        lateinit var player: RobotVoicePlayer
        player = RobotVoicePlayer(
            style = if (currentStyle == "chibi") RobotVoicePlayer.Style.CHIBI else RobotVoicePlayer.Style.BOY,
            emotion = currentEmotion,
            onLevel = { level -> mainHandler.post { onRmsChanged(level) } },
            onFinished = {
                mainHandler.post {
                    // Ignore players that were stopped and replaced.
                    if (robotPlayer === player) {
                        robotPlayer = null
                        onUtteranceFinished()
                    }
                }
            }
        )
        robotPlayer = player
        player.play(synthFile)
    }

    fun stopSpeaking() {
        val wasSpeaking = speakingNow
        speakingNow = false
        sayQueue.clear()
        pendingSynthId = null
        tts?.stop()
        val player = robotPlayer
        robotPlayer = null
        player?.stop()
        // Only report a change if Del was actually talking, so callers don't react to no-op stops.
        if (wasSpeaking) {
            onSpeakingStateChanged(false)
            onRmsChanged(0f)
        }
    }

    @Volatile var speakingNow = false
        private set
    @Volatile var listeningNow = false
        private set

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
