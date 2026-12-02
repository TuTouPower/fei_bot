package com.aifei.agent.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech

internal class OfflineTtsEngine(context: Context) : TtsEngine {
    private val tts = TextToSpeech(context.applicationContext) { status ->
        initialized = status == TextToSpeech.SUCCESS
    }
    private var initialized = false
    private val callbacks = mutableMapOf<String, Pair<() -> Unit, (String) -> Unit>>()

    init {
        tts.setOnUtteranceCompletedListener { utteranceId ->
            callbacks.remove(utteranceId)?.first?.invoke()
        }
    }

    override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
        if (!initialized) {
            onError("TTS 未就绪")
            return
        }
        val availability = tts.setLanguage(TtsLanguagePolicy.preferredLocale)
        if (availability == TextToSpeech.LANG_MISSING_DATA || availability == TextToSpeech.LANG_NOT_SUPPORTED) {
            onError(TtsLanguagePolicy.unavailableMessage())
            return
        }
        val utteranceId = "aifei_${System.nanoTime()}"
        callbacks[utteranceId] = onDone to onError
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) != TextToSpeech.SUCCESS) {
            callbacks.remove(utteranceId)
            onError("播报启动失败")
        }
    }

    override fun stop() {
        tts.stop()
        callbacks.values.forEach { it.second("播报已取消") }
        callbacks.clear()
    }

    override fun chineseOfflineAvailable(): Boolean =
        initialized && tts.isLanguageAvailable(TtsLanguagePolicy.preferredLocale) >= TextToSpeech.LANG_AVAILABLE

    internal fun shutdown() {
        callbacks.values.forEach { it.second("播报已释放") }
        callbacks.clear()
        tts.shutdown()
    }
}

internal class VoiceBridge(
    config: AsrConfig,
    private val feedback: VoiceFeedback,
    mute: MuteControl,
    engine: TtsEngine
) {
    private val speech = SpeechCoordinator(engine, mute, feedback)
    private val session = VoiceSession(VoiceStreamAssembler(), AsrClient(config), speech, feedback)

    fun onAudioStart() = session.start()

    fun onAudioFrame(seq: Int, payload: ByteArray): FrameAcceptance =
        session.onFrame(AudioFrame(seq, payload))

    fun onAudioEnd(): VoiceSession.Outcome = session.finish()

    fun onAudioTimeout() {
        session.discard()
        feedback.notify("录音超时，已丢弃本次语音，请重试")
    }

    fun cancelFeedback() = speech.cancel()
}
