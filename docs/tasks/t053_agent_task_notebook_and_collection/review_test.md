# Task review t053（reviewer_focus: 测试）

- task：`t053_agent_task_notebook_and_collection`
- spec：`docs/tasks/t053_agent_task_notebook_and_collection/task.md`
- diff_anchor：`f370e128a3d31aebe0195910470967a556841280`
- target：`git diff f370e128a3d31aebe0195910470967a556841280`
- round：1
- reviewed_at：2026-12-04T02:38:41+08:00

reviewed_scope: 36369f8470febd8a

## Findings

### t053_test_f001 - 跨任务小账本隔离测试新建了第二个 `LocalAgentRuntime` 实例，未覆盖同一运行时或控制器连续执行多任务场景

- 严重度：minor
- 锚点：覆盖可扩展（`AC-002`：不同任务之间的小账本完全隔离；生产中 `LocalAgentRuntime.run` 每次新建 `LoopSession` 持有 `TaskNotebook`，当前实现满足要求，但单测可更防回退）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt:197-260`（`runtime injects notebook entries across steps deduplicates co-occurs with actions and isolates tasks`）
- 问题：第 197 行创建 `runtime` 执行第 1 个任务后，第 233 行重新实例化了另一个 `val isolatedRuntime = LocalAgentRuntime(...)` 来执行第 2 个任务（`查天气`），未在同一 `LocalAgentRuntime` 实例上连续调用两次 `run(...)`，也未在保留第 1 个任务加密历史记录的同一 `LocalAgentStore` 上经由 `LocalAgentController.runGoalBlocking` 连续执行第 2 个无摘录任务。若后续改动误将 `TaskNotebook` 从 `LoopSession` 提升为 `LocalAgentRuntime` 成员变量，新建 `isolatedRuntime` 的测法无法捕获该串单回归。
- 建议：在同一次 `runtime.run("比价三家店冰美式")` 之后直接在同一 `runtime` 实例上再次调用 `runtime.run("查天气")` 验证 `observation.notebook` 与结果 `notes`/`noteProgress` 均为空；并在 `LocalAgentController` 持久化用例中续跑第二条无摘录任务，验证旧历史记录仍保留而新任务输入/输出均不混入上一任务的摘录。

### t053_test_f002 - `RecordingActuator.executed` 与 `RunResult.actions` 在单测中只收集未断言，动作链同轮执行完整性缺乏直接校验

- 严重度：minor
- 锚点：覆盖可扩展（`AC-002`：纯摘录字段可与点击、滑动或完成动作同轮协同工作）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt:42-49, 213, 295-332, 352`
- 问题：`RecordingActuator` 维护了 `val executed = mutableListOf<AgentAction>()` 并被传入第 3、4、5 个用例（第 213、325、352、430 行），但全文件从未读取或断言 `actuator.executed` 或 `result.actions`。尤其在第 295–332 行的 `chainAndAskScript` 中，第 1 步同轮下发了 `[AgentAction.Tap(200, 300), AgentAction.Swipe(500, 750, 500, 300, 300)]` 与 `notes`/`progress`，测试只断言了第 2 步收敛到 `STATUS_ASK_USER` 与 `askResult.notes`，若多步动作链首轮漏执行某一项动作，当前断言仍会通过。
- 建议：在第 3 个用例与第 4 个用例中显式断言 `actuator.executed` 及 `result.actions` 与预期动作序列（含 `Swipe`、`Tap` 与 `[Tap, Swipe]` 动作链）完全一致。

### t053_test_f003 - `LocalAgentController` 集成测试未捕获第 2 轮实际发往 VLM 的 HTTP 请求体，且未断言 `truncated=true` 时请求上下文提示语

- 严重度：minor
- 锚点：覆盖可扩展（`AC-001`：紧随其后的下一轮模型请求上下文准确包含已摘录条目与进度，以及容量截断后的上下文反馈）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt:142-168, 413-443`
- 问题：第 2 个用例（第 142–168 行）直接构造 `NotebookSnapshot` 调用 `VlmRequestBuilder.build` 验证提示文本拼装（且未传入 `truncated = true` 覆盖 `「已达容量上限，超出部分已截断」` 提示），第 3 个用例验证了 `LocalAgentRuntime` 传给 `Decider` 的 `observation.notebook`；但在第 5 个用例（第 413–443 行）中唯一完整串联 `LocalAgentRuntime`、`LocalAgentController`、`VlmClient` 与 `VlmRequestBuilder` 的 `fakeHttp` 拦截器只返回响应，未记录并断言第 2 轮真实 HTTP 请求 JSON 的 `messages[1].content[0].text` 已包含第 1 轮记录的 `「美团外卖 32.5元」` 与 `「进度：1/2」`。
- 建议：在 `fakeHttp` 拦截器中收集每次请求体并断言第 2 轮请求上下文确切包含第 1 轮条目与进度；同时在 `VlmRequestBuilder.build` 用例中补充 `truncated = true` 分支断言及 `TaskNotebook` 默认上限（30 条 / 160 字 / 进度 80 字）边界覆盖。

## 结论

- 改测方向复核：无（本 task 仅新增 `src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt` 与 `src/app/src/test/java/com/aifei/agent/ui/TaskNotebookUiTest.kt`，未修改任何既有测试文件或既有断言）。
- 本轮新发现：3 条（均为 minor，0 条 critical / important：`t053_test_f001`、`t053_test_f002`、`t053_test_f003`）。
- 未进表的提示：
    1. `TaskNotebookUiTest.kt:98-101` 已通过真实点击 `btnCopyLatestTask` 校验剪贴板包含汇总回复与首条摘录及 `tvStatus` 反馈，可按需补全对复制文本中任务元信息（进度 `3/3`）与第 2/3 条摘录的完整匹配断言，并在 `tearDown()` 对称调用 `StandaloneAgentHost.resetForTest()`；
    2. 本轮已独立重跑全量 App JVM 单测 `JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest --rerun --console=plain`，共 49 个测试文件、269 个单测全部通过（0 失败、0 错误、0 跳过；其中 `TaskNotebookTest` 5/5、`TaskNotebookUiTest` 1/1，既有 `VlmProtocolTest`、`LocalAgentRuntimeTest`、`EncryptedAgentStateTest`、`EncryptedAgentFileTest`、`StandaloneRuntimeWiringTest`、`StandaloneStandbyUiTest` 等均未回归）。
- 总体判断：新增单测与 UI 测试均直接驱动真实生产逻辑（`TaskNotebook`、`ActionParser`、`VlmRequestBuilder`、`LocalAgentRuntime`、`LocalAgentController`、`LocalAgentStore`、`AgentBackup`、`StandaloneAgentHost`、`MainActivity`），仅在系统边界（HTTP/Keystore/外设/无障碍）使用合理替身，未发现危险模式或假绿断言，`AC-001`..`AC-003` 全部真实覆盖，存在 3 条非阻断 minor 建议，判定 PASS。
- 系统性 follow-up：无（已核查 `task.py list` 全部在库 task，无跨 task 测试基础设施缺口）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest`（5/5 通过），验证 `TaskNotebook` 空白标准化、同任务重复去重、单条/进度长度与条数有界截断、`ActionParser.parse` 对 `note`/`notes`/`progress` 的提取与空值过滤、`LocalAgentRuntime` 多步累计并经 `observation.notebook` 注入后续 `Decider`，以及 `VlmRequestBuilder.build` 将条目与进度准确拼入模型请求上下文。
- AC-002：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest`（5/5 通过），验证 `note`/`notes`/`progress` 与 `Swipe`/`Tap`/`Finish`/`actions` 动作链及 `ask_user` 同轮协同工作，过期帧不污染小账本、`ask_user` 与 `max_steps` 均保留已记录摘录，且新任务 `ObservationView.notebook` 与返回 `notes`/`noteProgress` 保持空白隔离。
- AC-003：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest` 与 `TaskNotebookUiTest`（1/1 通过），验证 `LocalAgentController` 完结任务后 `notes`/`note_progress` 写入 `LocalAgentStore`（无明文进入 `local_agent`/`screen_receiver` 普通偏好，兼容缺字段旧版 JSON 反序列化及 `AgentBackup` 密文导出/校验/恢复），且 `MainActivity` 在 `onResume` 与 `StandaloneAgentHost.recordVersion` 刷新时正确渲染/隐藏 `cardLatestTask`、支持 `ask_user` 空摘录兜底并通过点击 `btnCopyLatestTask` 将汇总回复与摘录写入系统 `ClipboardManager`。

coverage = 3 / 3

verdict: PASS

## Round 2 (2026-12-04T02:56:45+08:00)

- reviewed_at：2026-12-04T02:56:45+08:00
- target：`git diff f370e128a3d31aebe0195910470967a556841280`

reviewed_scope: 830d2d872bffe3a4

### Findings

本轮复核无新增 finding（0 条）。

### 结论

- 前轮 finding 复核：
    - `t053_test_f001`（已消除）：`src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt:270-280` 在首个任务后直接复用同一 `LocalAgentRuntime` 实例连续运行 `runtime.run("查天气")` 并断言 `seenNotebooks == listOf(NotebookSnapshot())`、`secondResult.notes.isEmpty()` 与 `secondResult.noteProgress == null`；`TaskNotebookTest.kt:495-518` 在同一 `store` 与 `fakeHttp` 下连续运行第二条无摘录任务 `"打开日历"`，验证第 3 次请求体不包含 `"美团外卖"`、第一条持久化记录保留摘录与进度而第二条记录为空。
    - `t053_test_f002`（已消除）：`TaskNotebookTest.kt:253-260` 显式断言 `actuator.executed` 与 `[Swipe(500, 720, 500, 320, 350), Tap(400, 500)]` 完全一致且 `assertEquals(actuator.executed, result.actions)`；`TaskNotebookTest.kt:352-359` 显式断言 `chainActuator.executed` 与 `[Tap(200, 300), Swipe(500, 750, 500, 300, 300)]` 完全一致且 `assertEquals(chainActuator.executed, askResult.actions)`。
    - `t053_test_f003`（已消除）：`TaskNotebookTest.kt:82-110` 补充了默认容量上限（`MAX_ENTRIES = 30`、`MAX_ENTRY_LENGTH = 160`、`MAX_PROGRESS_LENGTH = 80`）与 `truncated = true` 边界验证，并调用 `VlmRequestBuilder.build` 断言请求文本包含 `"已达容量上限，超出部分已截断"`；`TaskNotebookTest.kt:458-494` 在 `fakeHttp` 拦截器中收集每次请求体 `capturedRequestTexts`，精确断言第 1 轮不含 `"当前任务小账本"`、第 2 轮包含 `"当前任务小账本（进度：1/2）"` 与 `"1. 美团外卖 32.5元"`。
- 改测方向复核：无（仅新增 `src/app/src/test/java/com/aifei/agent/agent/TaskNotebookTest.kt` 与 `src/app/src/test/java/com/aifei/agent/ui/TaskNotebookUiTest.kt`，未修改任何既有测试文件或既有断言）。
- 本轮新发现：0 条。
- 未进表的提示：
    1. `TaskNotebookUiTest.kt:44-48, 98-102` 仍可按需补充对剪贴板复制文本中进度 `3/3` 与第 2/3 条摘录的完整匹配断言，并在 `tearDown()` 对称调用 `StandaloneAgentHost.resetForTest()`；
    2. `ActionParser.parse` 对 `"actions"` 连发数组或非空 `ask_user` 同轮携带 `"note"`/`"notes"`/`"progress"` 的原始 JSON 串可按需补一条直解析用例（当前动作链与 `ask_user` 在 `TaskNotebookTest.kt:315-331` 直接构造 `Decision` 验证，单动作与空字段 `ask_user` 已在 `114-171` 行覆盖）；
    3. 本轮独立重跑验证证据：`JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest --rerun --console=plain` 构建通过，汇总 XML 结果共 49 个测试文件、269 个单测全部通过（0 失败、0 错误、0 跳过；其中 `TaskNotebookTest` 5/5、`TaskNotebookUiTest` 1/1，含本轮新增的 `AgentState` 空白 `noteProgress` 对称编解码、blocked 状态标签与同毫秒 `LocalAgentStore.append` 顺序校验），且 `./src/gradlew -p src :app:lintDebug --console=plain` 构建通过。
- 总体判断：Round 1 的 3 条测试覆盖改进建议（`t053_test_f001`..`t053_test_f003`）均已按代码与实测证据真实消除，新增校验无危险模式或假绿断言，全量 App 单测（49 文件 / 269 用例）与 `lintDebug` 均通过，全部 AC 复验有效，判定 PASS。
- 系统性 follow-up：无（已复查 `task.py list` 全部在库 task，无跨 task 测试基础设施缺口）。

#### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest`（5/5 通过），验证 `TaskNotebook` 标准化去重与自定义/默认（30 条 / 160 字 / 进度 80 字）有界截断、`ActionParser.parse` 对 `note`/`notes`/`progress` 与空值过滤、`LocalAgentRuntime` 多步累计注入 `observation.notebook`，以及 `VlmRequestBuilder.build` 与 `LocalAgentController` 第 2 轮真实 HTTP 请求文本包含已摘录条目、进度及截断提示。
- AC-002：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest`（5/5 通过），验证 `note`/`notes`/`progress` 与 `Swipe`/`Tap`/`Finish`/`[Tap, Swipe]` 动作链及 `ask_user` 同轮协同工作并完整执行预期 `actuator.executed`/`result.actions`，过期帧不污染账本，且同一 `LocalAgentRuntime` 实例连续执行与同一 `LocalAgentStore` 续跑第二任务均保持空白隔离。
- AC-003：TICK-VALID，re_verified。已核查并独立重跑 `TaskNotebookTest`（5/5 通过）与 `TaskNotebookUiTest`（1/1 通过），验证 `LocalAgentController` 完结后将 `notes`/`note_progress` 写入加密 `LocalAgentStore`（无明文泄露至 `local_agent`/`screen_receiver` 偏好、支持空白进度对称编解码、同毫秒最新排序、缺字段旧快照反序列化与 `AgentBackup` 密文导出/校验/恢复），且 `MainActivity` 在 `onResume` 与 `StandaloneAgentHost.recordVersion` 更新时渲染/隐藏 `cardLatestTask`、支持 `ask_user` 空摘录兜底并通过点击 `btnCopyLatestTask` 写入系统 `ClipboardManager`。

coverage = 3 / 3

verdict: PASS
