package com.aifei.agent.voice

import java.util.Locale

internal interface MuteControl {
    fun setMuted(muted: Boolean)
}

internal interface TtsEngine {
    fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit)
    fun stop()
    fun chineseOfflineAvailable(): Boolean
}

internal interface VoiceFeedback {
    fun notify(message: String)
}

internal class SpeechCoordinator(
    private val engine: TtsEngine,
    private val mute: MuteControl,
    private val feedback: VoiceFeedback
) {
    private var muted = false
    private var active = false

    fun speak(text: String): Boolean {
        if (text.isBlank()) {
            feedback.notify("识别结果为空，请重试")
            return false
        }
        if (!engine.chineseOfflineAvailable()) {
            feedback.notify("缺少离线中文语音包，请在系统设置中下载后重试")
            return false
        }
        if (active) engine.stop()
        active = true
        setMuted(true)
        try {
            engine.speak(
                text,
                onDone = { finish() },
                onError = { message ->
                    finish()
                    feedback.notify("播报失败：$message，请重试")
                }
            )
        } catch (e: Exception) {
            finish()
            feedback.notify("播报异常，请重试：${e.message.orEmpty()}")
        }
        return true
    }

    fun cancel() {
        if (!active) return
        try {
            engine.stop()
        } finally {
            finish()
        }
    }

    private fun finish() {
        if (!active) return
        active = false
        setMuted(false)
    }

    private fun setMuted(value: Boolean) {
        if (muted == value) return
        muted = value
        mute.setMuted(value)
    }
}

internal object TtsLanguagePolicy {
    val preferredLocale: Locale = Locale.CHINESE

    fun unavailableMessage(locale: Locale = preferredLocale): String =
        "系统缺少${locale.displayLanguage}离线语音包，请在系统设置中下载"
}

internal class VoiceSession(
    private val assembler: VoiceStreamAssembler,
    private val asr: AsrClient,
    private val speech: SpeechCoordinator,
    private val feedback: VoiceFeedback
) {
    enum class Outcome { DISCARDED, SPOKEN, FAILED }

    fun start() = assembler.start()

    fun onFrame(frame: AudioFrame): FrameAcceptance = assembler.onFrame(frame)

    fun discard() = assembler.discard()

    fun finish(): Outcome {
        val capture = assembler.finish() ?: return Outcome.DISCARDED
        return when (val result = asr.transcribe(WavEncoder.encode(capture))) {
            is AsrResult.Success -> {
                if (speech.speak(result.text)) Outcome.SPOKEN else Outcome.FAILED
            }
            is AsrResult.Failure -> {
                feedback.notify("语音识别失败（${result.error}），请重试")
                Outcome.FAILED
            }
        }
    }
}
