package com.sajjad.skypilot.core

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.sin

/**
 * Zero-asset pure-Android AudioTrack PCM synthesizer for SkyPilot Skydive cues.
 * All playback methods are guarded against headless JVM / missing audio hardware.
 */
class SfxEngine(
    @Volatile var isMuted: Boolean = false
) {

    fun playWake() {
        if (isMuted) return
        playBuffer(synthesizeSequencePcm(listOf(523.25 to 55, 783.99 to 75), gain = 0.22f))
    }

    fun playTick() {
        if (isMuted) return
        playBuffer(synthesizeTonePcm(freqHz = 980.0, durationMs = 35, gain = 0.16f))
    }

    fun playDone() {
        if (isMuted) return
        playBuffer(synthesizeSequencePcm(listOf(587.33 to 60, 880.0 to 95), gain = 0.22f))
    }

    fun playError() {
        if (isMuted) return
        playBuffer(synthesizeSequencePcm(listOf(330.0 to 80, 220.0 to 120), gain = 0.24f))
    }

    private fun playBuffer(pcm: ShortArray) {
        if (isMuted || pcm.isEmpty()) return
        Thread {
            try {
                val byteSize = pcm.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(byteSize)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                val sleepMs = ((pcm.size.toLong() * 1000L) / SAMPLE_RATE) + 40L
                Thread.sleep(sleepMs)
                track.stop()
                track.release()
            } catch (_: Throwable) {
                // Safe no-op on headless JVM or restricted audio environments.
            }
        }.start()
    }

    companion object {
        const val SAMPLE_RATE = 22_050

        fun synthesizeTonePcm(
            freqHz: Double,
            durationMs: Int,
            sampleRate: Int = SAMPLE_RATE,
            gain: Float = 0.2f
        ): ShortArray {
            if (durationMs <= 0 || sampleRate <= 0) return ShortArray(0)
            val count = ((sampleRate.toLong() * durationMs) / 1000L).toInt().coerceAtLeast(1)
            val out = ShortArray(count)
            val clampedGain = gain.coerceIn(0f, 1f)
            val attack = (count / 8).coerceAtLeast(1)
            val release = (count / 4).coerceAtLeast(1)

            for (i in 0 until count) {
                val env = when {
                    i < attack -> i.toFloat() / attack.toFloat()
                    i > count - release -> (count - i).toFloat() / release.toFloat()
                    else -> 1f
                }.coerceIn(0f, 1f)
                val sample = sin(2.0 * PI * freqHz * i / sampleRate) * clampedGain * env
                out[i] = (sample * Short.MAX_VALUE).toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            return out
        }

        fun synthesizeSequencePcm(
            notes: List<Pair<Double, Int>>,
            sampleRate: Int = SAMPLE_RATE,
            gain: Float = 0.2f
        ): ShortArray {
            val segments = notes.map { (freq, dur) -> synthesizeTonePcm(freq, dur, sampleRate, gain) }
            val total = segments.sumOf { it.size }
            val out = ShortArray(total)
            var offset = 0
            for (seg in segments) {
                System.arraycopy(seg, 0, out, offset, seg.size)
                offset += seg.size
            }
            return out
        }
    }
}
