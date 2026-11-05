package com.metavitae.fieldrig

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Placeholder game sounds made in code (no sound files, nothing licensed). */
object SoundFx {
    private const val RATE = 44100

    /** A miss: a shot passing and striking near the target, played on the TARGET's phone. */
    fun miss() = play(0.55f) { t, n ->
        val crack = if (t < 0.012) (Random.nextFloat() * 2 - 1) * 1.0 else 0.0
        val whiz = sin(2 * PI * (2400 - 1800 * t / 0.18) * t) * exp(-t * 18) * 0.5
        val thud = (Random.nextFloat() * 2 - 1) * exp(-(t - 0.2).coerceAtLeast(0.0) * 30) * (if (t > 0.2) 0.9 else 0.0)
        (crack + whiz + thud) * n
    }
    /** The shooter's own shot. */
    fun shot() = play(0.6f) { t, n -> ((Random.nextFloat() * 2 - 1) * exp(-t * 9) + sin(2 * PI * 70 * t) * exp(-t * 14) * 0.6) * n }
    fun tick() = play(0.06f) { t, n -> sin(2 * PI * 1400 * t) * exp(-t * 60) * 0.4 * n }
    fun ready() = play(0.18f) { t, n -> sin(2 * PI * (660 + 330 * t / 0.18) * t) * exp(-t * 10) * 0.35 * n }

    private fun play(seconds: Float, f: (t: Double, n: Double) -> Double) = thread {
        try {
            val count = (RATE * seconds).toInt(); val pcm = ShortArray(count)
            for (i in 0 until count) { val t = i.toDouble() / RATE; pcm[i] = (f(t, 1.0).coerceIn(-1.0, 1.0) * Short.MAX_VALUE * 0.9).toInt().toShort() }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(count * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
            track.write(pcm, 0, count); track.play()
            Thread.sleep((seconds * 1000).toLong() + 100); track.release()
        } catch (_: Exception) {}
    }
}
