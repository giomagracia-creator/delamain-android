package com.delamain.ops.bridge

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns a plain text-to-speech recording into Del's cute robot voice and plays it.
 *
 * Effects, in order: a light ring modulator (the classic robot buzz), a short metallic comb
 * resonance, and a touch of bit-crush for digital sparkle. Reports a 0..1 loudness level about
 * every 20 ms so the mascot's mouth moves with the sound.
 */
class RobotVoicePlayer(
    private val style: Style = Style.BOY,
    private val emotion: com.delamain.ops.data.DelEmotion = com.delamain.ops.data.DelEmotion.NEUTRAL,
    private val onLevel: (Float) -> Unit,
    private val onFinished: () -> Unit
) {
    /** Effect settings for each voice. */
    enum class Style(
        val ringHz: Double,
        val ringMix: Double,
        val combMs: Double,
        val combFeedback: Float,
        val crushLevels: Float,
        val wobbleHz: Double,
        val wobbleDepth: Double
    ) {
        /** Cute robot boy: light buzz, bright short shimmer, a gentle sing-song wobble. */
        BOY(ringHz = 150.0, ringMix = 0.2, combMs = 2.6, combFeedback = 0.3f, crushLevels = 900f, wobbleHz = 5.5, wobbleDepth = 0.12),
        /** Chibi: stronger, lower buzz and a longer metallic ring. */
        CHIBI(ringHz = 95.0, ringMix = 0.32, combMs = 4.2, combFeedback = 0.38f, crushLevels = 640f, wobbleHz = 0.0, wobbleDepth = 0.0)
    }

    @Volatile private var stopped = false
    private var track: AudioTrack? = null

    fun play(wav: File) {
        Thread {
            try {
                val decoded = readWav(wav) ?: return@Thread
                val (samples, rate) = decoded
                val robot = robotize(samples, rate)
                stream(chirp(rate) + robot, rate)
            } catch (_: Exception) {
                // Fall through to onFinished so the UI never gets stuck in "talking".
            } finally {
                onLevel(0f)
                onFinished()
            }
        }.apply { name = "del-robot-voice" }.start()
    }

    fun stop() {
        stopped = true
        runCatching { track?.pause(); track?.flush() }
    }

    private fun stream(pcm: ShortArray, rate: Int) {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val audio = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, rate / 5 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = audio
        audio.play()

        val chunk = (rate / 50).coerceAtLeast(64) // ~20 ms
        var pos = 0
        while (pos < pcm.size && !stopped) {
            val end = minOf(pos + chunk, pcm.size)
            var sum = 0.0
            for (i in pos until end) {
                val v = pcm[i] / 32768.0
                sum += v * v
            }
            val rms = sqrt(sum / (end - pos)).toFloat()
            onLevel((rms * 4.5f).coerceIn(0f, 1f))
            audio.write(pcm, pos, end - pos) // blocking write paces the loop in real time
            pos = end
        }
        if (!stopped) {
            // Let the tail of the buffer play out.
            Thread.sleep(150)
        }
        runCatching { audio.stop() }
        audio.release()
        track = null
    }

    private fun robotize(input: FloatArray, rate: Int): ShortArray {
        val ringHz = style.ringHz
        val ringMix = style.ringMix
        val combDelay = (rate * style.combMs / 1000.0).toInt().coerceAtLeast(1) // short delay → metallic ring
        val combFeedback = style.combFeedback
        val crushLevels = style.crushLevels

        val out = FloatArray(input.size)
        var peak = 0.0001f
        for (n in input.indices) {
            val x = input[n]
            val ring = (x * sin(2.0 * PI * ringHz * n / rate)).toFloat()
            // Slow amplitude wobble gives a playful, bouncy "robot kid" lilt.
            val wobble = 1.0 - style.wobbleDepth * (0.5 + 0.5 * sin(2.0 * PI * style.wobbleHz * n / rate))
            var y = ((x * (1 - ringMix) + ring * ringMix) * wobble).toFloat()
            if (n >= combDelay) y += out[n - combDelay] * combFeedback
            y = (y * crushLevels).roundToInt() / crushLevels
            out[n] = y
            peak = maxOf(peak, abs(y))
        }
        val gain = 0.9f / peak
        return ShortArray(out.size) { i -> (out[i] * gain * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    /**
     * A tiny R2-style "beep" before Del talks, shaped by emotion: rising and bouncy when happy,
     * a falling "aww" when sad, an upward "hm?" when curious, a quick "doo-dee" otherwise.
     */
    private fun chirp(rate: Int): ShortArray {
        data class Blip(val fromHz: Double, val toHz: Double, val ms: Int)
        val blips = when (emotion) {
            com.delamain.ops.data.DelEmotion.EXCITED -> listOf(Blip(900.0, 1400.0, 55), Blip(1200.0, 1900.0, 55), Blip(1600.0, 2300.0, 70))
            com.delamain.ops.data.DelEmotion.HAPPY -> listOf(Blip(1000.0, 1500.0, 60), Blip(1300.0, 1900.0, 70))
            com.delamain.ops.data.DelEmotion.LOVE -> listOf(Blip(1100.0, 1300.0, 90), Blip(1300.0, 1100.0, 110))
            com.delamain.ops.data.DelEmotion.SURPRISED -> listOf(Blip(700.0, 2200.0, 120))
            com.delamain.ops.data.DelEmotion.CURIOUS -> listOf(Blip(800.0, 1500.0, 130))
            com.delamain.ops.data.DelEmotion.SAD -> listOf(Blip(1300.0, 700.0, 180))
            com.delamain.ops.data.DelEmotion.NEUTRAL -> listOf(Blip(1100.0, 1100.0, 45), Blip(1500.0, 1500.0, 55))
        }
        val gap = rate * 25 / 1000
        val total = blips.sumOf { rate * it.ms / 1000 + gap } + rate * 60 / 1000
        val out = ShortArray(total)
        var pos = 0
        var phase = 0.0
        blips.forEach { b ->
            val len = rate * b.ms / 1000
            for (i in 0 until len) {
                val f = b.fromHz + (b.toHz - b.fromHz) * i / len
                phase += 2 * PI * f / rate
                val env = sin(PI * i / len) // smooth fade in/out
                // Square-ish tone (sine + a little 3rd harmonic) sounds more "robot" than a pure sine.
                val v = (sin(phase) + 0.25 * sin(3 * phase)) * env * 0.28
                out[pos++] = (v * 32767).toInt().coerceIn(-32768, 32767).toShort()
            }
            pos += gap
        }
        return out
    }

    /** Reads a 16-bit PCM WAV into mono floats. Returns null for formats it doesn't understand. */
    private fun readWav(file: File): Pair<FloatArray, Int>? {
        val bytes = file.readBytes()
        if (bytes.size < 44) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
        if (tag(0) != "RIFF" || tag(8) != "WAVE") return null

        var channels = 1
        var rate = 22050
        var bits = 16
        var dataStart = -1
        var dataLen = 0
        var p = 12
        while (p + 8 <= bytes.size) {
            val id = tag(p)
            val len = buf.getInt(p + 4)
            if (id == "fmt ") {
                channels = buf.getShort(p + 10).toInt()
                rate = buf.getInt(p + 12)
                bits = buf.getShort(p + 22).toInt()
            } else if (id == "data") {
                dataStart = p + 8
                dataLen = minOf(len, bytes.size - dataStart)
                break
            }
            p += 8 + len + (len and 1)
        }
        if (dataStart < 0 || bits != 16 || channels < 1) return null

        val frames = dataLen / (2 * channels)
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var acc = 0f
            for (c in 0 until channels) acc += buf.getShort(dataStart + (f * channels + c) * 2) / 32768f
            mono[f] = acc / channels
        }
        return mono to rate
    }
}
