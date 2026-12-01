package com.aifei.agent.net

internal enum class ConnectionPhase {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    PAUSED,
    ERROR
}

internal data class BackoffFailure(
    val attempt: Int,
    val delayMs: Long,
    val phase: ConnectionPhase,
    val errorMessage: String
)

/**
 * Exponential backoff tracker for frame upload failures; keeps retrying indefinitely so
 * recovery requires no service restart.
 */
internal class ReconnectBackoffPolicy(
    private val initialDelayMs: Long = DEFAULT_INITIAL_DELAY_MS,
    private val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    private val errorPhaseThreshold: Int = DEFAULT_ERROR_PHASE_THRESHOLD
) {
    var consecutiveFailures: Int = 0
        private set
    var lastError: String? = null
        private set

    fun onSuccess() {
        consecutiveFailures = 0
        lastError = null
    }

    fun onFailure(error: String?): BackoffFailure {
        consecutiveFailures++
        val cleanError = error?.takeIf { it.isNotBlank() } ?: "连接失败"
        lastError = cleanError
        val shift = (consecutiveFailures - 1).coerceAtMost(MAX_SHIFT)
        val delayMs = (initialDelayMs shl shift).coerceAtMost(maxDelayMs)
        val phase = if (consecutiveFailures >= errorPhaseThreshold) {
            ConnectionPhase.ERROR
        } else {
            ConnectionPhase.RECONNECTING
        }
        return BackoffFailure(
            attempt = consecutiveFailures,
            delayMs = delayMs,
            phase = phase,
            errorMessage = cleanError
        )
    }

    fun reset() {
        consecutiveFailures = 0
        lastError = null
    }

    private companion object {
        const val DEFAULT_INITIAL_DELAY_MS = 1_000L
        const val DEFAULT_MAX_DELAY_MS = 16_000L
        const val DEFAULT_ERROR_PHASE_THRESHOLD = 3
        const val MAX_SHIFT = 10
    }
}
