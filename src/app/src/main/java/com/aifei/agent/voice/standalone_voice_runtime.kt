package com.aifei.agent.voice

import android.content.Context
import android.util.Log
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.RunResult
import com.aifei.agent.bridge.BleGattTransport
import com.aifei.agent.bridge.BleVoiceGatt
import okhttp3.OkHttpClient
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
        val transport = transportProvider()
        if (transport == null || !transport.hasVoiceControl()) {
            cmd != BleVoiceGatt.CMD_LISTEN
        } else {
            transport.writeVoiceControl(cmd)
        }
    },
    private val asrHttpClient: OkHttpClient = AsrClient.defaultHttpClient(),
    tailGuardMs: Long = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
) {
    private val bleControlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "aifei-voice-ble").apply { isDaemon = true }
    }

    private val ownedTts: OfflineTtsEngine? = if (ttsEngine == null) OfflineTtsEngine(context.applicationContext) else null
    private val engine: TtsEngine = ttsEngine ?: ownedTts!!

    val voiceControl: PeripheralVoiceControl = object : PeripheralVoiceControl {
        override fun setMuted(muted: Boolean): Boolean {
            val cmd = if (muted) BleVoiceGatt.CMD_MUTE else BleVoiceGatt.CMD_UNMUTE
            return submitVoiceControl(cmd)
        }

        override fun releaseMuteAsync() {
            if (bleControlExecutor.isShutdown) return
            runCatching {
                bleControlExecutor.execute {
                    runCatching { writeVoiceControl(BleVoiceGatt.CMD_UNMUTE) }
                        .onFailure { Log.w(TAG, "writeVoiceControl(unmute) failed: ${it.message}") }
                }
            }
        }

        override fun openFollowUpListen(): Boolean = submitVoiceControl(BleVoiceGatt.CMD_LISTEN)
    }

    private fun submitVoiceControl(cmd: Byte): Boolean = runCatching {
        // 与静音、解除静音、续听共用单线程队列，保证严格 FIFO 顺序且调用方收到写入确认
        bleControlExecutor.submit<Boolean> {
            writeVoiceControl(cmd)
        }.get(VOICE_CTRL_WAIT_MS, TimeUnit.MILLISECONDS)
    }.onFailure {
        Log.w(TAG, "writeVoiceControl($cmd) failed: ${it.message}")
    }.getOrDefault(false)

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
        transcribeWav = { wav, asrStop ->
            val cfg = configProvider()
            AsrClient(
                config = AsrConfig(cfg.asrBaseUrl, cfg.asrApiKey, cfg.asrModel),
                client = asrHttpClient,
                stop = asrStop,
            ).transcribe(wav)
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
