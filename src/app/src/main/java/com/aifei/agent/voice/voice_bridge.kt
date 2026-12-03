package com.aifei.agent.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class OfflineTtsEngine(context: Context) : TtsEngine {
    private val initialized = AtomicBoolean(false)
    private val callbacks = ConcurrentHashMap<String, Pair<() -> Unit, (String) -> Unit>>()
    private val tts: TextToSpeech

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            initialized.set(status == TextToSpeech.SUCCESS)
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                utteranceId?.let { callbacks.remove(it)?.first?.invoke() }
            }

            @Deprecated("Deprecated in Android API 21")
            override fun onError(utteranceId: String?) {
                utteranceId?.let { callbacks.remove(it)?.second?.invoke("播报出错") }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                utteranceId?.let { callbacks.remove(it)?.second?.invoke("播报错误码 $errorCode") }
            }
        })
    }

    override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
        if (!initialized.get()) {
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
        val pending = callbacks.values.toList()
        callbacks.clear()
        pending.forEach { it.second("播报已取消") }
    }

    override fun chineseOfflineAvailable(): Boolean =
        initialized.get() && tts.isLanguageAvailable(TtsLanguagePolicy.preferredLocale) >= TextToSpeech.LANG_AVAILABLE

    internal fun shutdown() {
        val pending = callbacks.values.toList()
        callbacks.clear()
        pending.forEach { it.second("播报已释放") }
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
