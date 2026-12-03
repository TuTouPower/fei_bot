package com.aifei.agent.agent

/** 当前任务小账本的不可变只读快照。 */
internal data class NotebookSnapshot(
    val notes: List<String> = emptyList(),
    val progress: String? = null,
    val truncated: Boolean = false,
)

/**
 * 单任务工作草稿本（随身小账本）：
 * - 按任务生命周期新建并严格隔离；
 * - 标准化空白后对完全相同条目自动去重（保持首次记录顺序）；
 * - 强制约束单条长度、进度标签长度与总条数上限，防请求上下文膨胀。
 */
internal class TaskNotebook(
    private val maxEntries: Int = MAX_ENTRIES,
    private val maxEntryLength: Int = MAX_ENTRY_LENGTH,
    private val maxProgressLength: Int = MAX_PROGRESS_LENGTH,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxEntryLength > 1) { "maxEntryLength must be > 1" }
        require(maxProgressLength > 1) { "maxProgressLength must be > 1" }
    }

    private val entries = LinkedHashSet<String>()
    private var latestProgress: String? = null
    private var overflowTruncated = false

    fun record(notes: List<String>, progress: String?) {
        normalize(progress, maxProgressLength)?.let { latestProgress = it }
        for (raw in notes) {
            val normalized = normalize(raw, maxEntryLength) ?: continue
            if (entries.contains(normalized)) continue
            if (entries.size >= maxEntries) {
                overflowTruncated = true
                continue
            }
            entries.add(normalized)
        }
    }

    fun snapshot(): NotebookSnapshot = NotebookSnapshot(
        notes = entries.toList(),
        progress = latestProgress,
        truncated = overflowTruncated,
    )

    private fun normalize(raw: String?, limit: Int): String? {
        val collapsed = raw?.trim()?.replace(WHITESPACE_REGEX, " ").orEmpty()
        if (collapsed.isEmpty()) return null
        if (collapsed.length <= limit) return collapsed
        return collapsed.take(limit - 1) + "…"
    }

    companion object {
        const val MAX_ENTRIES = 30
        const val MAX_ENTRY_LENGTH = 160
        const val MAX_PROGRESS_LENGTH = 80
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}

/** 任务结果与小账本摘录的纯文本格式化器，供界面展示与剪贴板复制共用。 */
internal object TaskSummaryFormatter {
    fun statusLabel(status: String): String = when (status) {
        LocalAgentRuntime.STATUS_FINISHED -> "已完成"
        LocalAgentRuntime.STATUS_ASK_USER -> "待确认"
        LocalAgentRuntime.STATUS_MAX_STEPS -> "已达步数上限"
        LocalAgentRuntime.STATUS_STOPPED -> "已急停"
        LocalAgentRuntime.STATUS_STOPPED_STUCK -> "无变化中止"
        LocalAgentRuntime.STATUS_BLOCKED_GOAL -> "任务输入受阻"
        LocalAgentRuntime.STATUS_BLOCKED_DECISION -> "决策无效中止"
        LocalAgentRuntime.STATUS_BLOCKED_EXECUTION -> "执行失败中止"
        LocalAgentRuntime.STATUS_BLOCKED_RISK -> "高风险暂停"
        LocalAgentRuntime.STATUS_BLOCKED_STALE -> "画面过期暂停"
        else -> status
    }

    fun formatMeta(record: TaskRecord): String = buildString {
        append("任务：").append(record.goal)
        append("（").append(statusLabel(record.status))
        append(" · ").append(record.steps).append(" 步")
        record.noteProgress?.takeIf { it.isNotBlank() }?.let { progress ->
            append(" · 进度：").append(progress)
        }
        append("）")
    }

    fun formatReply(record: TaskRecord): String = if (record.reply.isNotBlank()) {
        "汇总回复：${record.reply}"
    } else {
        "汇总回复：暂无文字回复"
    }

    fun formatNotesSection(record: TaskRecord): String {
        if (record.notes.isEmpty()) return "小账本摘录：本次任务无摘录条目"
        return buildString {
            append("小账本摘录（").append(record.notes.size).append(" 条）：\n")
            record.notes.forEachIndexed { idx, entry ->
                if (idx > 0) append('\n')
                append(idx + 1).append(". ").append(entry)
            }
        }
    }

    fun formatForCopy(record: TaskRecord): String = listOf(
        formatMeta(record),
        formatReply(record),
        formatNotesSection(record),
    ).joinToString("\n")
}
