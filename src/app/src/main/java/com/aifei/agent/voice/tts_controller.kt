package com.aifei.agent.voice

import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    private val feedback: VoiceFeedback,
    private val tailGuardMs: Long = 0L,
    private val scheduleAfter: (Long, () -> Unit) -> () -> Unit = ::defaultScheduleAfter,
) {
    private val lock = Any()
    private var muted = false
    private var active = false
    private var generation = 0L
    private var pendingTailCancel: (() -> Unit)? = null
    private var completionCallback: ((Boolean) -> Unit)? = null

    fun speak(text: String): Boolean = speak(text, null)

    fun speak(text: String, onFinished: ((Boolean) -> Unit)?): Boolean {
        if (text.isBlank()) {
            feedback.notify("识别结果为空，请重试")
            onFinished?.invoke(false)
            return false
        }
        if (!engine.chineseOfflineAvailable()) {
            feedback.notify("缺少离线中文语音包，请在系统设置中下载后重试")
            onFinished?.invoke(false)
            return false
        }
        val currentGen: Long
        var prevCallback: ((Boolean) -> Unit)? = null
        var needStopPrev = false
        synchronized(lock) {
            cancelTailLocked()
            if (active) {
                prevCallback = completionCallback
                completionCallback = null
                needStopPrev = true
            }
            // 先推进 generation，使 engine.stop() 触发的旧代际 onError 回调自动失效，避免误解静音与误报错
            generation += 1
            currentGen = generation
            active = true
            completionCallback = onFinished
            setMutedLocked(true)
        }
        if (needStopPrev) {
            runCatching { engine.stop() }
        }
        prevCallback?.invoke(false)
        try {
            engine.speak(
                text,
                onDone = { onEngineDone(currentGen) },
                onError = { message ->
                    if (completeImmediately(currentGen, ok = false)) {
                        feedback.notify("播报失败：$message，请重试")
                    }
                },
            )
        } catch (e: Exception) {
            if (completeImmediately(currentGen, ok = false)) {
                feedback.notify("播报异常，请重试：${e.message.orEmpty()}")
            }
        }
        return true
    }

    fun cancel() {
        val callback: ((Boolean) -> Unit)?
        synchronized(lock) {
            if (!active) return
            cancelTailLocked()
            generation += 1
            active = false
            callback = completionCallback
            completionCallback = null
            try {
                engine.stop()
            } finally {
                setMutedLocked(false)
            }
        }
        callback?.invoke(false)
    }

    private fun onEngineDone(expectedGen: Long) {
        if (tailGuardMs <= 0L) {
            completeImmediately(expectedGen, ok = true)
            return
        }
        synchronized(lock) {
            if (!active || generation != expectedGen) return
            cancelTailLocked()
            pendingTailCancel = scheduleAfter(tailGuardMs) {
                completeImmediately(expectedGen, ok = true)
            }
        }
    }

    private fun completeImmediately(expectedGen: Long, ok: Boolean): Boolean {
        val callback: ((Boolean) -> Unit)?
        synchronized(lock) {
            if (!active || generation != expectedGen) return false
            cancelTailLocked()
            active = false
            callback = completionCallback
            completionCallback = null
            setMutedLocked(false)
        }
        callback?.invoke(ok)
        return true
    }

    private fun cancelTailLocked() {
        pendingTailCancel?.invoke()
        pendingTailCancel = null
    }

    private fun setMutedLocked(value: Boolean) {
        if (muted == value) return
        muted = value
        mute.setMuted(value)
    }

    companion object {
        /** 魅族 20 实测 onDone 后音频排空 109–121ms + 室内余响，见 d006。 */
        const val DEFAULT_TAIL_GUARD_MS = 220L

        private val tailExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "aifei-tts-tail").apply { isDaemon = true }
        }

        private fun defaultScheduleAfter(delayMs: Long, task: () -> Unit): () -> Unit {
            val future = tailExecutor.schedule(task, delayMs, TimeUnit.MILLISECONDS)
            return { future.cancel(false) }
        }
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
