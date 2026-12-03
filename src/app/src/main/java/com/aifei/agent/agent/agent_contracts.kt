package com.aifei.agent.agent

internal data class AgentFrame(
    val seq: Long,
    val jpegBase64: String,
    val digest: String,
    val capturedAtMs: Long,
    val width: Int = 1080,
    val height: Int = 2400,
)

internal interface FrameSource {
    fun latest(): AgentFrame?
    fun waitNewerThan(seq: Long, timeoutMs: Long): AgentFrame?
}

internal interface UiObserver {
    fun snapshot(): UiSnapshot
    fun elements(): List<String>
    fun contentSignature(): String? = null
}

internal interface Decider {
    fun decide(
        goal: String,
        frame: AgentFrame,
        observation: ObservationView,
        memory: List<String>,
        step: Int,
    ): Decision
}

internal data class ExecutionResult(
    val ok: Boolean,
    val reason: String = "",
    val textCommitted: Boolean = ok,
)

internal interface Actuator {
    fun execute(action: AgentAction): ExecutionResult
    fun releaseAll()
}

internal enum class FeedbackCategory {
    STEP_PROGRESS,
    FINAL_RESULT,
    RISK_PAUSE,
    ASK_USER,
    ERROR,
}

internal interface AgentFeedback {
    fun notify(message: String)
    fun notify(message: String, category: FeedbackCategory) = notify(message)
}

internal data class AgentRunConfig(
    val maxSteps: Int,
    val stuckThreshold: Int,
    val frameTimeoutMs: Long = 5_000L,
)

internal data class RunResult(
    val status: String,
    val stepsExecuted: Int = 0,
    val reply: String = "",
    val blockedReason: String = "",
    val actions: List<AgentAction> = emptyList(),
    val notes: List<String> = emptyList(),
    val noteProgress: String? = null,
)
