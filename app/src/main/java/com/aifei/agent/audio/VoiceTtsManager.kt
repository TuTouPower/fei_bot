package com.aifei.agent.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceTtsManager(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    @Volatile
    private var ready = false

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val engine = tts ?: return
            val res = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
            ready = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            engine.setSpeechRate(0.95f)
        }
    }

    fun speak(text: String, flush: Boolean = true) {
        val cleaned = text.trim()
        if (!ready || cleaned.isEmpty()) return
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        tts?.speak(cleaned, mode, null, "aifei-${System.nanoTime()}")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
