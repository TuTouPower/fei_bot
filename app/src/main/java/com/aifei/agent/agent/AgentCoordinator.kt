package com.aifei.agent.agent

import android.content.Context
import com.aifei.agent.audio.VoiceTtsManager
import com.aifei.agent.audio.WavAudioRecorder
import com.aifei.agent.config.AgentConfigStore
import com.aifei.agent.config.PermissionHealHelper
import com.aifei.agent.hardware.Esp32BleStub
import com.aifei.agent.hardware.InputDriver
import com.aifei.agent.model.ActionType
import com.aifei.agent.model.AgentDecision
import com.aifei.agent.model.ChatMessage
import com.aifei.agent.model.MessageRole
import com.aifei.agent.net.GroqWhisperClient
import com.aifei.agent.net.LlmVisionClient
import com.aifei.agent.service.AiFeiAccessibilityService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AgentUiState(
    val isRunning: Boolean = false,
    val isRecording: Boolean = false,
    val overlayText: String = "AI 飞待命中",
    val pendingConfirmReason: String? = null,
    val messages: List<ChatMessage> = emptyList()
)

object AgentCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val llmClient = LlmVisionClient()
    private val whisperClient = GroqWhisperClient()
    private val recorder = WavAudioRecorder()

    private val _state = MutableStateFlow(
        AgentUiState(
            messages = listOf(
                ChatMessage(
                    role = MessageRole.SYSTEM,
                    content = "您好！开启「无障碍」和「悬浮窗」后，按住下方蓝按钮说出需求（例如“打开微信看最新消息”），松手就会自动执行。"
                )
            )
        )
    )
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    private var tts: VoiceTtsManager? = null
    private var activeJob: Job? = null
    private var confirmDeferred: CompletableDeferred<Boolean>? = null

    fun ensureTts(context: Context) {
        if (tts == null) {
            tts = VoiceTtsManager(context.applicationContext)
        }
    }

    fun startVoiceCapture(context: Context) {
        ensureTts(context)
        if (_state.value.isRunning) {
            stopCurrentTask(context, "已打断上一项任务，准备听您说话")
        }
        try {
            recorder.start()
            _state.value = _state.value.copy(
                isRecording = true,
                overlayText = "正在听您说话..."
            )
        } catch (e: Throwable) {
            appendMessage(MessageRole.SYSTEM, "无法开始录音：${e.message}")
        }
    }

    fun finishVoiceCaptureAndRun(context: Context) {
        if (!_state.value.isRecording) return
        val (wavBytes, durationMs) = recorder.stopAndBuildWav()
        _state.value = _state.value.copy(
            isRecording = false,
            overlayText = "正在识别语音..."
        )

        if (durationMs < 350L || wavBytes.size < 2000) {
            _state.value = _state.value.copy(overlayText = "说话时间太短，请重说")
            appendMessage(MessageRole.SYSTEM, "说话时间太短，请按住说话超过半秒再松开。")
            return
        }

        scope.launch {
            val config = AgentConfigStore(context).load()
            try {
                val res = whisperClient.transcribeWav(wavBytes, config)
                runGoal(context, res.text)
            } catch (e: Throwable) {
                val msg = e.message ?: "语音识别失败"
                appendMessage(MessageRole.SYSTEM, msg)
                _state.value = _state.value.copy(overlayText = "语音识别失败")
                if (config.ttsEnabled) tts?.speak(msg)
            }
        }
    }

    fun runGoal(context: Context, goalText: String) {
        val goal = goalText.trim()
        if (goal.isEmpty()) return
        ensureTts(context)
        val configStore = AgentConfigStore(context)
        val config = configStore.load()

        if (config.autoHealEnabled) {
            PermissionHealHelper.trySelfHealAccessibility(context)
        }

        val driver = resolveDriver(context)
        if (driver == null) {
            val hint = "无障碍服务尚未开启，请先点击「开启无障碍」后再试。"
            appendMessage(MessageRole.SYSTEM, hint)
            if (config.ttsEnabled) tts?.speak(hint)
            return
        }

        activeJob?.cancel()
        appendMessage(MessageRole.USER, goal)
        _state.value = _state.value.copy(
            isRunning = true,
            pendingConfirmReason = null,
            overlayText = "理解中：$goal"
        )
        if (config.ttsEnabled) tts?.speak("好的，收到：$goal")

        activeJob = scope.launch {
            val historyLog = mutableListOf<String>()
            try {
                for (step in 0 until config.maxSteps) {
                    val liveDriver = resolveDriver(context)
                        ?: throw IllegalStateException("无障碍服务在执行中途被系统关闭")

                    _state.value = _state.value.copy(overlayText = "第 ${step + 1} 步：观察屏幕...")
                    val snapshot = liveDriver.captureScreen()
                        ?: throw IllegalStateException("截图失败，请确认无障碍截图权限正常")

                    _state.value = _state.value.copy(overlayText = "第 ${step + 1} 步：思考中...")
                    val decision = llmClient.decideNextStep(
                        goal = goal,
                        stepIndex = step,
                        maxSteps = config.maxSteps,
                        historyLog = historyLog,
                        snapshot = snapshot,
                        config = config
                    )

                    if (decision.action == ActionType.FINISH || decision.action == ActionType.ASK_USER) {
                        val reply = decision.reply.ifBlank { decision.thought.ifBlank { "已完成" } }
                        appendMessage(MessageRole.AI, reply)
                        _state.value = _state.value.copy(
                            isRunning = false,
                            pendingConfirmReason = null,
                            overlayText = "完成：$reply"
                        )
                        if (config.ttsEnabled) tts?.speak(reply)
                        return@launch
                    }

                    if (config.safetyGuardEnabled) {
                        val risk = SafetyGuard.evaluateRisk(decision, snapshot)
                        if (risk != null) {
                            val approved = awaitSafetyConfirm(risk, config.ttsEnabled)
                            if (!approved) {
                                val cancelMsg = "已为您取消高风险操作，任务安全停止。"
                                appendMessage(MessageRole.AI, cancelMsg)
                                _state.value = _state.value.copy(
                                    isRunning = false,
                                    pendingConfirmReason = null,
                                    overlayText = "已安全取消"
                                )
                                if (config.ttsEnabled) tts?.speak(cancelMsg)
                                return@launch
                            }
                        }
                    }

                    val stepDesc = describeDecision(step + 1, decision)
                    _state.value = _state.value.copy(overlayText = stepDesc)
                    appendMessage(MessageRole.SYSTEM, stepDesc)
                    executeDecision(liveDriver, decision)
                    historyLog.add("step${step + 1}: ${decision.action} -> ${decision.thought}")
                    delay(900L)
                }

                val limitMsg = "已达到最大执行步数（${config.maxSteps} 步），为避免死循环已暂停，请告诉我下一步。"
                appendMessage(MessageRole.AI, limitMsg)
                _state.value = _state.value.copy(isRunning = false, overlayText = "已暂停")
                if (config.ttsEnabled) tts?.speak(limitMsg)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                val errMsg = "执行出错：${e.message}"
                appendMessage(MessageRole.SYSTEM, errMsg)
                _state.value = _state.value.copy(
                    isRunning = false,
                    pendingConfirmReason = null,
                    overlayText = "出错已停止"
                )
                if (config.ttsEnabled) tts?.speak(errMsg)
            }
        }
    }

    fun resolveConfirm(approved: Boolean) {
        _state.value = _state.value.copy(pendingConfirmReason = null)
        confirmDeferred?.complete(approved)
        confirmDeferred = null
    }

    fun stopCurrentTask(context: Context, reason: String = "已手动停止任务") {
        activeJob?.cancel()
        activeJob = null
        confirmDeferred?.complete(false)
        confirmDeferred = null
        _state.value = _state.value.copy(
            isRunning = false,
            pendingConfirmReason = null,
            overlayText = reason
        )
        appendMessage(MessageRole.SYSTEM, reason)
        if (AgentConfigStore(context).load().ttsEnabled) {
            tts?.speak(reason)
        }
    }

    fun appendMessage(role: MessageRole, content: String) {
        val list = _state.value.messages.toMutableList()
        list.add(ChatMessage(role = role, content = content))
        if (list.size > 80) {
            list.removeAt(0)
        }
        _state.value = _state.value.copy(messages = list)
    }

    private suspend fun awaitSafetyConfirm(reason: String, speak: Boolean): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        confirmDeferred = deferred
        _state.value = _state.value.copy(
            overlayText = "等待确认安全操作",
            pendingConfirmReason = reason
        )
        appendMessage(MessageRole.SYSTEM, "安全提醒：$reason")
        if (speak) tts?.speak(reason)
        return deferred.await()
    }

    private suspend fun executeDecision(driver: InputDriver, d: AgentDecision) {
        when (d.action) {
            ActionType.TAP -> driver.tap(d.nx, d.ny)
            ActionType.LONG_PRESS -> driver.longPress(d.nx, d.ny)
            ActionType.SWIPE -> driver.swipe(d.nx, d.ny, d.nx2, d.ny2, d.durationMs)
            ActionType.INPUT_TEXT -> driver.inputText(d.nx, d.ny, d.text)
            ActionType.BACK -> driver.pressBack()
            ActionType.HOME -> driver.pressHome()
            ActionType.RECENTS -> driver.pressRecents()
            ActionType.OPEN_APP -> {
                if (!driver.openApp(d.appName)) {
                    throw IllegalStateException("找不到应用「${d.appName}」")
                }
                delay(1200L)
            }
            ActionType.WAIT -> delay(d.waitMs)
            ActionType.ASK_USER, ActionType.FINISH -> Unit
        }
    }

    private fun describeDecision(stepNum: Int, d: AgentDecision): String {
        val act = when (d.action) {
            ActionType.TAP -> "点击 (${d.nx},${d.ny})"
            ActionType.LONG_PRESS -> "长按 (${d.nx},${d.ny})"
            ActionType.SWIPE -> "滑动"
            ActionType.INPUT_TEXT -> "输入「${d.text}」"
            ActionType.BACK -> "返回"
            ActionType.HOME -> "回桌面"
            ActionType.RECENTS -> "最近任务"
            ActionType.OPEN_APP -> "打开 ${d.appName}"
            ActionType.WAIT -> "等待画面加载"
            ActionType.ASK_USER -> "询问用户"
            ActionType.FINISH -> "完成"
        }
        val why = d.thought.take(36)
        return "第$stepNum 步[$act] $why"
    }

    private fun resolveDriver(context: Context): InputDriver? {
        AiFeiAccessibilityService.instance?.let { return it }
        // Future Phase 2: fallback to Esp32BleStub when paired & ready
        Esp32BleStub(context)
        return null
    }
}
