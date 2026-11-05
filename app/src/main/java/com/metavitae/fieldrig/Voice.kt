package com.metavitae.fieldrig

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** The phone's own voice in the phone's language (as in Handloft's self-test). No voice on the phone = silent, the screen still shows the words. */
class Voice(private val ctx: Context) {
    @Volatile var speaking = false; private set
    private var n = 0
    private val tts: TextToSpeech = TextToSpeech(ctx) { st ->
        if (st == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts().language = if (TestPlan.es()) Locale("es", "MX") else Locale.US
            tts().setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { speaking = false }
                @Deprecated("old API") override fun onError(id: String?) { speaking = false }
                override fun onError(id: String?, code: Int) { speaking = false }
            })
        }
    }
    @Volatile private var ttsReady = false
    private fun tts() = tts

    fun say(text: String) {
        if (!ttsReady) return
        speaking = true
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u${++n}")
    }

    fun buzz(ms: Long = 120) {
        try { ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    fun close() { tts.stop(); tts.shutdown() }
}
