package com.aifei.agent.model

enum class MessageRole {
    USER,
    AI,
    SYSTEM
}

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val role: MessageRole,
    val content: String
)

enum class ActionType {
    TAP,
    LONG_PRESS,
    SWIPE,
    INPUT_TEXT,
    BACK,
    HOME,
    RECENTS,
    OPEN_APP,
    WAIT,
    ASK_USER,
    FINISH;

    companion object {
        fun fromWire(value: String): ActionType {
            return when (value.trim().lowercase()) {
                "tap", "click" -> TAP
                "long_press", "longpress" -> LONG_PRESS
                "swipe", "scroll" -> SWIPE
                "input_text", "input", "type" -> INPUT_TEXT
                "back" -> BACK
                "home" -> HOME
                "recents" -> RECENTS
                "open_app", "launch" -> OPEN_APP
                "wait", "sleep" -> WAIT
                "ask_user", "ask" -> ASK_USER
                "finish", "done" -> FINISH
                else -> WAIT
            }
        }
    }
}

data class AgentDecision(
    val thought: String,
    val action: ActionType,
    val nx: Int = 500,
    val ny: Int = 500,
    val nx2: Int = 500,
    val ny2: Int = 250,
    val durationMs: Long = 350L,
    val text: String = "",
    val appName: String = "",
    val waitMs: Long = 1200L,
    val reply: String = "",
    val riskWarning: String = ""
)

data class UiNodeSummary(
    val label: String,
    val nx: Int,
    val ny: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val className: String
)

data class ScreenSnapshot(
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val jpegBase64: String,
    val uiNodes: List<UiNodeSummary>,
    val screenTextCorpus: String
)
