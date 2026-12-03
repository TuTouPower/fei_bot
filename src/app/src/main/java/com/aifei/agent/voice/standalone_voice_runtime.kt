package com.aifei.agent.voice

import android.content.Context
import android.util.Log
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.RunResult
import com.aifei.agent.bridge.BleGattTransport
import com.aifei.agent.bridge.BleVoiceGatt
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 生产端侧语音运行时：托管离线 TTS、外设半双工静音/续听通道与 VoiceDialogCoordinator。
 */
internal class StandaloneVoiceRuntime(
    context: Context,
    private val transportProvider: () -> BleGattTransport?,
    private val configProvider: () -> AgentConfig,
    private val runGoal: (String) -> RunResult,
    private val onHardStop: () -> Unit,
    private val onStatus: (String) -> Unit = {},
    ttsEngine: TtsEngine? = null,
    private val writeVoiceControl: (Byte) -> Boolean = { cmd ->
        transportProvider()?.writeVoiceControl(cmd) == true
    },
    tailGuardMs: Long = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
) {
    private val bleControlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "aifei-voice-ble").apply { isDaemon = true }
    }

    private val ownedTts: OfflineTtsEngine? = if (ttsEngine == null) OfflineTtsEngine(context.applicationContext) else null
    private val engine: TtsEngine = ttsEngine ?: ownedTts!!

    val voiceControl: PeripheralVoiceControl = object : PeripheralVoiceControl {
        override fun setMuted(muted: Boolean) {
            val cmd = if (muted) BleVoiceGatt.CMD_MUTE else BleVoiceGatt.CMD_UNMUTE
            bleControlExecutor.execute {
                runCatching { writeVoiceControl(cmd) }
                    .onFailure { Log.w(TAG, "writeVoiceControl($cmd) failed: ${it.message}") }
            }
        }

        override fun openFollowUpListen(): Boolean = runCatching {
            // 与 setMuted 共用单线程队列，保证严格 FIFO 顺序：先 'u' 解除静音再 'l' 开麦续听
            bleControlExecutor.submit<Boolean> {
                writeVoiceControl(BleVoiceGatt.CMD_LISTEN)
            }.get(VOICE_CTRL_WAIT_MS, TimeUnit.MILLISECONDS)
        }.onFailure {
            Log.w(TAG, "openFollowUpListen failed: ${it.message}")
        }.getOrDefault(false)
    }

    val speech: SpeechCoordinator = SpeechCoordinator(
        engine = engine,
        mute = voiceControl,
        feedback = object : VoiceFeedback {
            override fun notify(message: String) = onStatus(message)
        },
        tailGuardMs = tailGuardMs,
    )

    val coordinator: VoiceDialogCoordinator = VoiceDialogCoordinator(
        speech = speech,
        voiceControl = voiceControl,
        transcribeWav = { wav ->
            val cfg = configProvider()
            AsrClient(AsrConfig(cfg.asrBaseUrl, cfg.asrApiKey, cfg.asrModel)).transcribe(wav)
        },
        runGoal = runGoal,
        onHardStop = onHardStop,
        onStatus = onStatus,
    )

    fun onBleAudioPacket(raw: ByteArray) = coordinator.onBleAudioPacket(raw)

    fun onGoalFinished(goal: String, result: RunResult) = coordinator.onGoalFinished(goal, result)

    fun cancelAll() = coordinator.cancelAll()

    fun shutdown() {
        cancelAll()
        bleControlExecutor.shutdown()
        ownedTts?.shutdown()
    }

    private companion object {
        const val TAG = "AiFeiVoiceRuntime"
        const val VOICE_CTRL_WAIT_MS = 3_000L
    }
}
