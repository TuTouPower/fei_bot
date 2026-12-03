# Task review t053（reviewer_focus: 代码）

- task：`t053_agent_task_notebook_and_collection`
- spec：`docs/tasks/t053_agent_task_notebook_and_collection/task.md`
- diff_anchor：`f370e128a3d31aebe0195910470967a556841280`
- target：`git diff f370e128a3d31aebe0195910470967a556841280`
- round：1
- reviewed_at：2026-12-04T02:39:32+08:00

reviewed_scope: 36369f8470febd8a

## Findings

### t053_code_f001 - `AgentState.encode` 对空白 `noteProgress` 的归一化与 `LocalAgentStore.persist` 严格往返校验不对称

- 严重度：minor
- 锚点：行为缺陷（直接写入含空白 `noteProgress` 的 `TaskRecord` 时触发 `persist` 往返校验异常）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:39`、`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:90-94`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt:106-111`
- 问题：`AgentState.encode` 在序列化 `note_progress` 时使用 `record.noteProgress?.takeIf { it.isNotBlank() } ?: JSONObject.NULL` 将非空空白字符串（如 `""` 或 `"   "`）折算为 `JSONObject.NULL`，而 `AgentState.readRecords` 解码回 `null`；与此同时 `LocalAgentStore.persist` 执行 `check(AgentState.decode(encoded) == state) { "加密存储数据验证失败" }`。虽然经由 `LocalAgentController` 与 `TaskNotebook.snapshot()` 产出的记录已提前将空白归一化为 `null`，但任何直接构造 `TaskRecord(..., noteProgress = "")` 并调用 `LocalAgentStore.append` 的路径都会因 `null != ""` 抛出 `IllegalStateException`（同文件的 `pairing` 字段在第 43 行按 `pairing ?: JSONObject.NULL` 保持往返一致）。
- 建议：在 `AgentState.encode` 按 `record.noteProgress ?: JSONObject.NULL` 编码（`readRecords` 同步按非空字段原值读取），或在 `TaskRecord` 构造处统一将空白 `noteProgress` 归一化为 `null`。

### t053_code_f002 - `VlmRequestBuilder.build` 圈复杂度超阈值且本 task 继续内联分支

- 严重度：minor
- 锚点：代码质量（圈复杂度 ≥ 15 且本 task 新增条件与循环分支）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:87-157`（新增片段 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:123-136`）
- 问题：`VlmRequestBuilder.build` 原有分支已达约 11，本 task 在函数体内部直接内联小账本渲染判定与遍历（`!nb.progress.isNullOrBlank() || nb.notes.isNotEmpty() || nb.truncated`、`!nb.progress.isNullOrBlank()`、`nb.truncated` 与 `forEachIndexed`，净增 6 个分支），使函数近似 McCabe 圈复杂度升至 17（超过 15 阈值）。
- 建议：将 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:123-136` 抽离为独立的私有辅助函数（如 `appendNotebookSection(builder, observation.notebook)`）。

### t053_code_f003 - `TaskSummaryFormatter.statusLabel` 未覆盖全部 `LocalAgentRuntime` 终态常量

- 严重度：minor
- 锚点：可维护性与用户界面文案一致性（部分受阻终态展示内部英文状态标识）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/task_notebook.kt:67-76`（对照 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:383-392`）
- 问题：`LocalAgentController.runGoalBlocking` 会将所有运行终态持久化到 `TaskRecord`，但 `TaskSummaryFormatter.statusLabel` 仅映射了 7 个状态，未映射 `LocalAgentRuntime.STATUS_BLOCKED_GOAL`、`STATUS_BLOCKED_DECISION` 与 `STATUS_BLOCKED_EXECUTION`，导致这类终态在 `MainActivity` 最近任务卡片和剪贴板文本中落入 `else -> status` 而展示原始英文标识。
- 建议：在 `TaskSummaryFormatter.statusLabel` 补齐 `STATUS_BLOCKED_GOAL`、`STATUS_BLOCKED_DECISION` 与 `STATUS_BLOCKED_EXECUTION` 的中文状态映射。

### t053_code_f004 - `MainActivity.reloadLocalSettings` 在同毫秒写入多条记录时可能选中旧任务

- 严重度：minor
- 锚点：边界条件（同一毫秒内连续写入两条 `TaskRecord` 时最新卡片展示前一条旧记录）
- 位置：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:356-360`（耦合 `src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:82-90`）
- 问题：`LocalAgentStore.append` 将新记录拼接在末尾（`state.records + record`），`HistoryPruner.prune` 采用稳定排序 `sortedByDescending { it.createdAtMs }`；若两条记录在相同毫秒写入（例如快速直达或连续立即失败场景下 `createdAtMs` 相等），旧记录仍位于列表索引 0、新记录位于索引 1，而 `MainActivity.reloadLocalSettings` 调用 `maxByOrNull { it.createdAtMs }` 只返回首个最大值元素，从而展示旧记录而非最后写入的记录。
- 建议：在 `LocalAgentStore.append` 将新记录前置（`listOf(record) + state.records`）后再交由 `HistoryPruner.prune` 排序，使同毫秒下最新记录稳定处于首位。

## 结论

- 本轮新发现：4 条（0 critical、0 important、4 minor）
- 未进表的提示：
    - 文件过大提示（≥ 400 行 `minor` 阈值且本 task 净增行数，按规范不进 finding 表）：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt` 当前 720 行（净增 45 行）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 当前 497 行（净增 4 行）、`src/app/src/main/res/layout/activity_main.xml` 当前 474 行（净增 70 行，属单 Activity 布局文件）。
    - 圈复杂度 ≥ 10（< 15）提示：`ActionParser.parse`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:163-210`，含安全判空与分支 CC ≈ 11），建议后续保持拆分。
    - 性能/资源提示：`MainActivity.reloadLocalSettings`（`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:344-361`）在主线程先后调用 `agentStore.loadConfig()`、`loadPairing()` 与 `loadRecords()`，每次刷新对同一加密快照解码 3 次；后续可由 `LocalAgentStore` 提供单次读取聚合视图以减少主线程重复解密与 JSON 解析。
    - 安全与防明文落盘扫描：已核查 `src/app/src/main/` 全量 `Log.*` 与 `SharedPreferences` 调用，未新增任何小账本明文日志或未加密偏好写入；`TaskNotebook`、决策解析、加密历史/备份持久化与主界面剪贴板复制路径均符合约束。
- 总体判断：端侧任务小账本领域模型、决策协议扩展、运行时上下文注入与跨任务隔离、AES-GCM 加密历史/备份向后兼容持久化及主界面最近任务展示与复制均完整可信，无 critical 或 important 阻断缺陷，本轮 verdict 为 PASS。
- 系统性 follow-up：建议非阻断 follow-up「拆分 MainActivity 视图状态渲染与 StandaloneAgentHost 生命周期模块」（slug：`split_main_activity_and_agent_host`，非阻断）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `TaskNotebook`（`src/app/src/main/java/com/aifei/agent/agent/task_notebook.kt:16-63`）、`LocalAgentRuntime.runSingleStep`/`buildObservation`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:79-90,336`）与 `VlmRequestBuilder.build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:123-136`）实现空白折叠去重、30 条/160 字/80 字有界截断及后续请求上下文注入，并独立重跑 `:app:testDebugUnitTest --rerun-tasks` 确认 `TaskNotebookTest` 5/5 用例全部通过。
- AC-002：TICK-VALID，re_verified。核对 `ActionParser.parse`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:163-224,254-289`）支持 `note`/`notes`/`progress` 与单步 `action`、连发 `actions`、`finish` 及 `ask_user` 同轮协作，且 `LocalAgentRuntime.run`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:20,60,355-374`）每次执行均新建独立 `LoopSession` 与 `TaskNotebook` 保证任务间隔离，独立重跑 `:app:testDebugUnitTest --rerun-tasks` 全部通过。
- AC-003：TICK-VALID，re_verified。核对 `LocalAgentController.runGoalBlocking`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt:19-34`）、`AgentState.encode`/`readRecords`（`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:38-39,84-104`）、`AgentBackup` 兼容路径及 `StandaloneAgentHost.recordVersion`/`MainActivity` 卡片与剪贴板逻辑（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:44,48,307`、`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:172,195-199,356-360,476-501`），且全仓 `Log.*`/`SharedPreferences` 扫描确认无明文残留，独立重跑 `:app:testDebugUnitTest --rerun-tasks`（含 `TaskNotebookUiTest` 1/1 通过）与 `:app:lintDebug` 全部通过。

coverage = 3/3

verdict: PASS

## Round 2 (2026-12-04T02:56:58+08:00)

- target：`git diff f370e128a3d31aebe0195910470967a556841280`
- round：2
- reviewed_at：2026-12-04T02:56:58+08:00

reviewed_scope: 830d2d872bffe3a4

### Findings

无新发现（Round 2 零 finding）。

### 结论

- 前轮 finding 复核：
    - `t053_code_f001`（minor）：**已消除**。`AgentState.encode`（`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:39`）已改为按 `record.noteProgress ?: JSONObject.NULL` 无损编码，`readRecords`（`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:90-94`）按非空原值解码，与 `LocalAgentStore.persist`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt:108-113`）严格往返一致；显示层 `TaskSummaryFormatter.formatMeta`（`src/app/src/main/java/com/aifei/agent/agent/task_notebook.kt:85`）仍过滤空白进度。
    - `t053_code_f002`（minor）：**已消除**。小账本上下文拼接已抽离为独立辅助函数 `VlmRequestBuilder.appendNotebookContext`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:146-159`，CC = 7），`VlmRequestBuilder.build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:87-144`）第 123 行仅保留单次调用，不再新增函数分支且 CC < 15。
    - `t053_code_f003`（minor）：**已消除**。`TaskSummaryFormatter.statusLabel`（`src/app/src/main/java/com/aifei/agent/agent/task_notebook.kt:67-79`）已补齐 `STATUS_BLOCKED_GOAL`（`任务输入受阻`）、`STATUS_BLOCKED_DECISION`（`决策无效中止`）与 `STATUS_BLOCKED_EXECUTION`（`执行失败中止`），完整覆盖 `LocalAgentRuntime`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:383-392`）全部 10 个终态常量。
    - `t053_code_f004`（minor）：**已消除**。`LocalAgentStore.append`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt:23-31`）已改为 `listOf(record) + state.records` 置前后再交 `HistoryPruner.prune`（`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:82-90`）稳定降序排序，确保同毫秒写入的新记录稳定位于首位；同时新增 `LocalAgentStore.loadSnapshot()`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt:15`）供 `MainActivity.reloadLocalSettings`（`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:344-361`）单次解密读取，一并消除主线程重复解密。
- 本轮新发现：0 条（0 critical、0 important、0 minor）
- 未进表的提示：
    - 文件过大提示（≥ 400 行 `minor` 阈值且本 task 净增行数，按规范不进 finding 表）：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt`（720 行）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`（497 行）、`src/app/src/main/res/layout/activity_main.xml`（474 行，布局文件）。
    - 圈复杂度 ≥ 10（< 15）提示：`VlmRequestBuilder.build`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:87-144`，CC ≈ 11–12，本 task 未增分支）与 `ActionParser.parse`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:165-212`，CC ≈ 11，本 task 未增分支）。
    - 安全、契约与性能复查：7 视角正交复查未发现注入、越权、明文日志/未加密偏好残留、破坏性签名变更或新增 N+1 性能退化。
- 总体判断：Round 1 全部 4 条 minor 优化项均已在交付代码与对应测试中真实消除，未引入新缺陷，AC-001 至 AC-003 实现完整且测试与 lint 独立重跑全过，本轮 verdict 为 PASS。
- 系统性 follow-up：非阻断建议「拆分 MainActivity 视图状态渲染与 StandaloneAgentHost 生命周期模块」（slug：`split_main_activity_and_agent_host`）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `TaskNotebook`（`src/app/src/main/java/com/aifei/agent/agent/task_notebook.kt:16-63`）、`LocalAgentRuntime.runSingleStep`/`buildObservation`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:79-90,312-338`）与 `VlmRequestBuilder.appendNotebookContext`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:123,146-159`），独立重跑 `:app:testDebugUnitTest --tests "com.aifei.agent.agent.TaskNotebookTest" --rerun-tasks`（5/5 通过）与全量 `:app:testDebugUnitTest --rerun-tasks`（269/269 通过）。
- AC-002：TICK-VALID，re_verified。核对 `ActionParser.parse`/`parseNotes`/`parseChainActions`（`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:165-231,256-291`）及 `LocalAgentRuntime.run`/`LoopSession`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:17-69,355-374`）每次任务独立建本且校验失败不入账，独立重跑 `TaskNotebookTest` 与全量 `:app:testDebugUnitTest --rerun-tasks`（269/269 通过）。
- AC-003：TICK-VALID，re_verified。核对 `LocalAgentController.runGoalBlocking`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt:19-34`）、`AgentState` 往返无损编解码与旧格式兼容（`src/app/src/main/java/com/aifei/agent/agent/agent_state.kt:38-39,82-105`）、`LocalAgentStore.loadSnapshot`/`append`（`src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt:15-31,108-113`）、`StandaloneAgentHost.recordVersion`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:44,48,307`）与 `MainActivity` 卡片及剪贴板复制（`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:172,195-199,344-361,473-501`），全量搜索 `src/app/src/main/` `Log.*` 与 `SharedPreferences` 无明文泄露，独立重跑 `TaskNotebookUiTest`（1/1 通过）、全量 `:app:testDebugUnitTest --rerun-tasks`（269/269 通过）与 `:app:lintDebug --rerun-tasks` 通过。

coverage = 3/3

verdict: PASS
