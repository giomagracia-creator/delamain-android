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
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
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
    private val onLevel: (Float) -> Unit = {}
) {
    private val modelDir = File(context.filesDir, "voice-models")

    @Volatile private var running = false
    private var thread: Thread? = null
    private var vad: Vad? = null
    private var recognizer: OnlineRecognizer? = null

    val isRunning: Boolean get() = running

    /** True once the speech models are on the phone. */
    fun modelsReady(): Boolean = MODEL_FILES.all { File(modelDir, it.first).let { f -> f.exists() && f.length() > 0 } }

    /**
     * Downloads the speech models (~77 MB) from this app's GitHub release. [onProgress] gets 0..1.
     * Safe to call again after a failure; finished files are skipped.
     */
    fun downloadModels(onProgress: (Float) -> Unit): Result<Unit> = runCatching {
        modelDir.mkdirs()
        val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        val total = MODEL_FILES.sumOf { it.second }.toFloat()
        var done = 0L
        MODEL_FILES.forEach { (name, size) ->
            val target = File(modelDir, name)
            if (target.exists() && target.length() > 0) {
                done += size
                onProgress(done / total)
                return@forEach
            }
            val tmp = File(modelDir, "$name.part")
            client.newCall(Request.Builder().url("$MODEL_BASE_URL/$name").build()).execute().use { resp ->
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

                // Streaming recognition.
                stream.acceptWaveform(samples, RATE)
                while (recognizer.isReady(stream)) recognizer.decode(stream)
                val text = tidy(recognizer.getResult(stream).text)
                if (text != lastText) {
                    lastText = text
                    if (text.isNotBlank()) onPartial(text)
                }

                // Barge-in: ~0.2 s of real speech plus a couple of words that aren't Del's own echo.
                if (!bargedThisTurn && isDelSpeaking() && speechFrames >= 6 &&
                    text.split(' ').count { it.isNotBlank() } >= 2 && !isEcho(text)
                ) {
                    bargedThisTurn = true
                    onBargeIn(text)
                }

                if (recognizer.isEndpoint(stream)) {
                    if (text.isNotBlank()) onFinal(text)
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
