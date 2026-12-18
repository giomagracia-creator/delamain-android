package com.delamain.ops.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Del's conversation ears: one continuous microphone stream (with the phone's echo canceller), Silero voice
 * activity detection for instant barge-in, and streaming on-device speech recognition (sherpa-onnx, Apache-2.0).
 *
 * Unlike Android's SpeechRecognizer it never stops and restarts (no beeps), keeps listening while Del talks,
 * and notices you starting to speak within ~0.1 s so Del can stop mid-word.
 */
class ConversationEngine(
    private val context: Context,
    /** Live words as you speak. */
    private val onPartial: (String) -> Unit,
    /** Your finished sentence (after a short pause). */
    private val onFinal: (String) -> Unit,
    /** You started talking (real speech, not Del's echo) while Del was speaking. */
    private val onBargeIn: (String) -> Unit,
    /** Is Del talking right now? */
    private val isDelSpeaking: () -> Boolean,
    /** Does this text look like Del's own voice coming back through the mic? */
    private val isEcho: (String) -> Boolean,
    /** Mic loudness 0..1 for the listening animation. */
    private val onLevel: (Float) -> Unit = {},
    /** Speech that wasn't you (a video, someone else) and was ignored. */
    private val onIgnored: (String) -> Unit = {},
    /** Is this a complete direct command ("go back", "scroll down")? Those fire without waiting for a pause. */
    private val isInstant: (String) -> Boolean = { false }
) {
    private val modelDir = File(context.filesDir, "voice-models")

    @Volatile private var running = false
    private var thread: Thread? = null
    private var vad: Vad? = null
    private var recognizer: OnlineRecognizer? = null
    /** Second pass: NVIDIA Parakeet (much more accurate) re-reads each finished sentence when downloaded. */
    @Volatile private var accurate: OfflineRecognizer? = null
    private val secondPass = java.util.concurrent.Executors.newSingleThreadExecutor()

    val isRunning: Boolean get() = running

    /** True once the speech models are on the phone. */
    fun modelsReady(): Boolean = MODEL_FILES.all { File(modelDir, it.first).let { f -> f.exists() && f.length() > 0 } }

    /** True once the high-accuracy model is on the phone. */
    fun accurateReady(): Boolean = ACCURATE_FILES.all { File(modelDir, it.first).let { f -> f.exists() && f.length() > 0 } }

    /** Downloads the high-accuracy model (~660 MB, once). */
    fun downloadAccurate(onProgress: (Float) -> Unit): Result<Unit> =
        download(ACCURATE_FILES, ACCURATE_BASE_URL, onProgress).onSuccess { runCatching { loadAccurate() } }

    /** Loads the high-accuracy model (a few seconds); safe to call more than once. */
    fun loadAccurate() {
        if (accurate != null || !accurateReady()) return
        accurate = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = File(modelDir, "acc-encoder.int8.onnx").absolutePath,
                        decoder = File(modelDir, "acc-decoder.int8.onnx").absolutePath,
                        joiner = File(modelDir, "acc-joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(modelDir, "acc-tokens.txt").absolutePath,
                    numThreads = 4,
                    modelType = "nemo_transducer"
                )
            )
        )
    }

    /** Re-reads a finished sentence with the accurate model; falls back to the live text. */
    private fun accurateText(samples: FloatArray, fallback: String): String {
        val rec = accurate ?: return fallback
        return runCatching {
            val st = rec.createStream()
            try {
                st.acceptWaveform(samples, RATE)
                rec.decode(st)
                rec.getResult(st).text.trim()
            } finally {
                st.release()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
    }

    /**
     * Downloads the speech models (~77 MB) from this app's GitHub release. [onProgress] gets 0..1.
     * Safe to call again after a failure; finished files are skipped.
     */
    fun downloadModels(onProgress: (Float) -> Unit): Result<Unit> = download(MODEL_FILES, MODEL_BASE_URL, onProgress)

    private fun download(files: List<Pair<String, Long>>, baseUrl: String, onProgress: (Float) -> Unit): Result<Unit> = runCatching {
        modelDir.mkdirs()
        val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val total = files.sumOf { it.second }.toFloat()
        var done = 0L
        files.forEach { (name, size) ->
            val target = File(modelDir, name)
            if (target.exists() && target.length() > 0) {
                done += size
                onProgress(done / total)
                return@forEach
            }
            val tmp = File(modelDir, "$name.part")
            client.newCall(Request.Builder().url("$baseUrl/$name").build()).execute().use { resp ->
                check(resp.isSuccessful) { "Download of $name failed (${resp.code})." }
                val body = resp.body ?: error("Empty download for $name.")
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var fileDone = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            fileDone += n
                            onProgress(((done + fileDone).coerceAtMost(done + size)) / total)
                        }
                    }
                }
            }
            check(tmp.renameTo(target)) { "Couldn't save $name." }
            done += size
            onProgress(done / total)
        }
    }

    private fun loadModels() {
        runCatching { loadAccurate() }
        runCatching { loadSpeaker() }
        if (vad != null && recognizer != null) return
        vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = File(modelDir, "silero_vad.onnx").absolutePath,
                    threshold = 0.5f,
                    minSilenceDuration = 0.25f,
                    minSpeechDuration = 0.2f,
                    windowSize = FRAME
                ),
                sampleRate = RATE,
                numThreads = 1
            )
        )
        recognizer = OnlineRecognizer(
            config = OnlineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(modelDir, "asr-encoder.int8.onnx").absolutePath,
                        decoder = File(modelDir, "asr-decoder.int8.onnx").absolutePath,
                        joiner = File(modelDir, "asr-joiner.int8.onnx").absolutePath
                    ),
                    tokens = File(modelDir, "asr-tokens.txt").absolutePath,
                    numThreads = 2,
                    modelType = "zipformer2"
                ),
                // Your turn ends after ~0.8 s of silence once you've said something.
                endpointConfig = EndpointConfig(
                    rule1 = EndpointRule(false, 2.4f, 0.0f),
                    rule2 = EndpointRule(true, 0.8f, 0.0f),
                    rule3 = EndpointRule(false, 0.0f, 20.0f)
                ),
                enableEndpoint = true
            )
        )
    }

    /** Starts listening continuously. Returns false if the models aren't downloaded or the mic is unavailable. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        if (!modelsReady()) return false
        return runCatching {
            loadModels()
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            // VOICE_COMMUNICATION turns on the phone's echo cancellation path, which removes Del's own voice.
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME * 2 * 8)
            )
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable." }
            val session = rec.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session)?.enabled = true
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session)?.enabled = true
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session)?.enabled = true

            running = true
            thread = Thread({ loop(rec) }, "del-ears").apply { start() }
            true
        }.getOrElse { false }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun loop(rec: AudioRecord) {
        val vad = vad ?: return
        val recognizer = recognizer ?: return
        var stream: OnlineStream = recognizer.createStream()
        val pcm = ShortArray(FRAME)
        val frame = FloatArray(FRAME)
        var lastText = ""
        var speechFrames = 0
        var bargedThisTurn = false
        var delWasTalking = false
        var stableFrames = 0
        // Audio of the sentence in progress, for the accurate second pass (capped at 30 s).
        val utterance = ArrayList<FloatArray>()
        var utteranceLen = 0
        try {
            vad.reset()
            rec.startRecording()
            while (running) {
                val n = rec.read(pcm, 0, FRAME)
                if (n <= 0) continue
                var sumSq = 0.0
                for (i in 0 until n) {
                    val v = pcm[i] / 32768f
                    frame[i] = v
                    sumSq += v * v
                }
                onLevel((Math.sqrt(sumSq / n).toFloat() * 6f).coerceIn(0f, 1f))
                val samples = if (n == FRAME) frame else frame.copyOf(n)

                // Voice activity (Silero): is a person talking right now?
                vad.acceptWaveform(samples)
                val speaking = vad.isSpeechDetected()
                while (!vad.empty()) vad.pop()
                speechFrames = if (speaking) speechFrames + 1 else 0

                // When Del finishes talking (and you didn't cut in), start a clean segment so your reply isn't
                // thrown away together with the tail of his own voice.
                val delNow = isDelSpeaking()
                if (delWasTalking && !delNow && !bargedThisTurn) {
                    recognizer.reset(stream)
                    utterance.clear(); utteranceLen = 0
                    lastText = ""
                    wasDelSpeaking = false
                }
                delWasTalking = delNow
                if (delNow && speechFrames > 0) wasDelSpeaking = true
                if ((accurate != null || voiceprint != null || enrolling != null) && utteranceLen < RATE * 30) {
                    utterance.add(samples.copyOf())
                    utteranceLen += samples.size
                }

                // Streaming recognition.
                stream.acceptWaveform(samples, RATE)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                val text = tidy(recognizer.getResult(stream).text)
                if (text != lastText) {
                    lastText = text
                    stableFrames = 0
                    if (text.isNotBlank()) onPartial(text)
                } else stableFrames++

                // A complete direct command that hasn't changed for ~0.3 s runs now, without waiting for the pause.
                if (text.isNotBlank() && stableFrames == 10 && !isDelSpeaking() && enrolling == null && isInstant(text)) {
                    val audio = if (utteranceLen > 0) joined(utterance, utteranceLen) else null
                    if (voiceprint != null && audio != null && audio.size >= RATE / 2 && !isOwner(audio)) onIgnored(text)
                    else onFinal(text)
                    recognizer.reset(stream)
                    utterance.clear(); utteranceLen = 0
                    lastText = ""; bargedThisTurn = false; wasDelSpeaking = false
                    continue
                }

                // How loud Del's own voice is when it leaks back into the mic (only measured while he talks).
                val rms = Math.sqrt(sumSq / n).toFloat()
                recentRms = recentRms * 0.7f + rms * 0.3f
                if (isDelSpeaking() && !speaking) echoFloor = echoFloor * 0.95f + rms * 0.05f

                // Barge-in: real speech, louder than Del's echo, a couple of words that aren't his own, and (once
                // Del knows your voice) actually you — not a video or someone else in the room.
                if (!bargedThisTurn && isDelSpeaking() && speechFrames >= 6 &&
                    text.split(' ').count { it.isNotBlank() } >= 2 && !isEcho(text) &&
                    recentRms > maxOf(0.02f, echoFloor * 2.2f) &&
                    (voiceprint == null || (utteranceLen >= RATE * 8 / 10 && isOwner(joined(utterance, utteranceLen))))
                ) {
                    bargedThisTurn = true
                    onBargeIn(text)
                }

                if (recognizer.isEndpoint(stream)) {
                    val audio = if (utteranceLen > 0) joined(utterance, utteranceLen) else null
                    when {
                        text.isBlank() -> Unit
                        // Heard while Del was talking and you didn't cut in: that's his own voice, not yours.
                        wasDelSpeaking && !bargedThisTurn -> Unit
                        enrolling != null && audio != null -> enrollWith(audio)
                        // Not your voice (a video, the TV, someone else): ignore it.
                        voiceprint != null && audio != null && audio.size >= RATE / 2 && !isOwner(audio) -> onIgnored(text)
                        // Short commands are already right from the live pass; the second pass would only add delay.
                        accurate != null && audio != null && text.split(' ').size > 3 && !isInstant(text) -> {
                            val live = text
                            secondPass.execute { onFinal(accurateText(audio, live)) }
                        }
                        else -> onFinal(text)
                    }
                    wasDelSpeaking = false
                    utterance.clear()
                    utteranceLen = 0
                    recognizer.reset(stream)
                    lastText = ""
                    bargedThisTurn = false
                }
            }
        } catch (_: Exception) {
            // The mic was taken by another app or the engine stopped; just end quietly.
        } finally {
            running = false
            runCatching { rec.stop() }
            rec.release()
            runCatching { stream.release() }
            onLevel(0f)
        }
    }

    // ---------------- Your voice only (speaker check) ----------------

    @Volatile private var speaker: SpeakerEmbeddingExtractor? = null
    @Volatile private var voiceprint: FloatArray? = null
    @Volatile private var echoFloor = 0f
    @Volatile private var recentRms = 0f
    @Volatile private var wasDelSpeaking = false
    /** While teaching Del your voice: the samples so far, and a progress callback (count, done). */
    @Volatile private var enrolling: MutableList<FloatArray>? = null
    @Volatile private var enrollProgress: ((Int, Boolean) -> Unit)? = null

    fun speakerModelReady(): Boolean = File(modelDir, SPEAKER_FILE).let { it.exists() && it.length() > 0 }
    fun hasVoiceprint(): Boolean = File(modelDir, "voiceprint.bin").exists()

    /** Downloads the voice-recognition model (~26 MB, once). */
    fun downloadSpeaker(onProgress: (Float) -> Unit): Result<Unit> =
        download(listOf(SPEAKER_FILE to 26_530_589L), SPEAKER_BASE_URL, onProgress).onSuccess { runCatching { loadSpeaker() } }

    private fun loadSpeaker() {
        if (speaker == null && speakerModelReady()) {
            speaker = SpeakerEmbeddingExtractor(config = SpeakerEmbeddingExtractorConfig(model = File(modelDir, SPEAKER_FILE).absolutePath, numThreads = 2))
        }
        val f = File(modelDir, "voiceprint.bin")
        if (voiceprint == null && f.exists()) {
            val b = java.nio.ByteBuffer.wrap(f.readBytes())
            voiceprint = FloatArray(b.capacity() / 4) { b.getFloat() }
        }
    }

    /** Starts teaching Del your voice: say 3 sentences. [onProgress] gets (sentences recorded, finished). */
    fun startEnrollment(onProgress: (Int, Boolean) -> Unit) {
        runCatching { loadSpeaker() }
        enrollProgress = onProgress
        enrolling = mutableListOf()
    }

    fun forgetVoice() {
        voiceprint = null
        File(modelDir, "voiceprint.bin").delete()
    }

    private fun enrollWith(audio: FloatArray) {
        val list = enrolling ?: return
        if (audio.size < RATE) return // need at least a second of speech
        embed(audio)?.let { list.add(it) }
        val done = list.size >= 3
        if (done) {
            val dim = list[0].size
            val avg = FloatArray(dim) { i -> list.sumOf { it[i].toDouble() }.toFloat() / list.size }
            voiceprint = avg
            val buf = java.nio.ByteBuffer.allocate(dim * 4).apply { avg.forEach { putFloat(it) } }
            File(modelDir, "voiceprint.bin").writeBytes(buf.array())
            enrolling = null
        }
        enrollProgress?.invoke(list.size, done)
        if (done) enrollProgress = null
    }

    private fun embed(audio: FloatArray): FloatArray? {
        val ex = speaker ?: return null
        return runCatching {
            val st = ex.createStream()
            try {
                st.acceptWaveform(audio, RATE)
                st.inputFinished()
                if (ex.isReady(st)) ex.compute(st) else null
            } finally {
                st.release()
            }
        }.getOrNull()
    }

    /** True if this audio sounds like the enrolled owner (or Del can't tell yet). */
    private fun isOwner(audio: FloatArray): Boolean {
        val vp = voiceprint ?: return true
        val e = embed(audio) ?: return true
        var dot = 0.0; var a = 0.0; var b = 0.0
        for (i in vp.indices) { dot += vp[i] * e[i]; a += vp[i] * vp[i]; b += e[i] * e[i] }
        val sim = dot / (Math.sqrt(a) * Math.sqrt(b) + 1e-9)
        return sim >= OWNER_THRESHOLD
    }

    private fun joined(chunks: List<FloatArray>, len: Int): FloatArray {
        val out = FloatArray(len)
        var o = 0
        chunks.forEach { c -> val m = minOf(c.size, len - o); if (m > 0) { c.copyInto(out, o, 0, m); o += m } }
        return out
    }

    /** Model output is UPPERCASE without punctuation; make it read naturally. */
    private fun tidy(raw: String): String {
        val t = raw.trim().lowercase()
        if (t.isEmpty()) return t
        return t.replaceFirstChar { it.uppercase() }.replace(Regex("\\bi\\b"), "I")
    }

    companion object {
        private const val RATE = 16000
        private const val FRAME = 512 // 32 ms at 16 kHz (Silero's window)

        /** Prepared once by this repo's GitHub workflow from sherpa-onnx's published models. */
        private const val MODEL_BASE_URL =
            "https://github.com/giomagracia-creator/delamain-android/releases/download/voice-models-v1"

        private const val SPEAKER_FILE = "wespeaker_en_voxceleb_resnet34_LM.onnx"
        /** WeSpeaker ResNet34 (English, Apache-2.0), published by sherpa-onnx. */
        private const val SPEAKER_BASE_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models"
        /** How close a voice must be to yours (cosine similarity). */
        private const val OWNER_THRESHOLD = 0.35

        private const val ACCURATE_BASE_URL =
            "https://github.com/giomagracia-creator/delamain-android/releases/download/voice-models-accurate-v1"

        /** NVIDIA Parakeet TDT 0.6B v2 (English, CC-BY-4.0), via sherpa-onnx. */
        private val ACCURATE_FILES = listOf(
            "acc-encoder.int8.onnx" to 652_282_309L,
            "acc-decoder.int8.onnx" to 7_257_753L,
            "acc-joiner.int8.onnx" to 1_739_080L,
            "acc-tokens.txt" to 9_384L
        )

        /** File name to approximate size in bytes (for the progress bar). */
        private val MODEL_FILES = listOf(
            "silero_vad.onnx" to 643_854L,
            "asr-encoder.int8.onnx" to 70_108_816L,
            "asr-decoder.int8.onnx" to 540_688L,
            "asr-joiner.int8.onnx" to 259_416L,
            "asr-tokens.txt" to 5_048L
        )
    }
}
