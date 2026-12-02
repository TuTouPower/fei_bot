# Task review t038（reviewer_focus: 代码）

- task：`t038_app_local_agent_orchestrator`
- spec：`docs/tasks/t038_app_local_agent_orchestrator/task.md`
- diff_anchor：`98fa73eb4309792990ea0bf183ec3424708aa734`
- target：`git diff 98fa73eb4309792990ea0bf183ec3424708aa734`
- round：1
- reviewed_at：2026-12-02T23:15:48+08:00

reviewed_scope: 19d45b353843650d

## Findings

### t038_code_f001 - 模型标记高风险时编排器静默停止，未按 AC 语音提示用户本人操作

- 严重度：important
- 锚点：AC-003
- 位置：`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:129`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:122-123`
- 问题：`SYSTEM_PROMPT`（`vlm_protocol.kt:49`）明确要求模型在检测到支付/转账/密码/删除或受保护界面时只输出 `risk=true` 且不给 action。`ActionParser.parse` 据此返回 `Decision(risk=true, action=null)`（`vlm_protocol.kt:129`）。但 `LocalAgentRuntime.run` 从未消费 `decision.risk`（全仓 main 源码仅 `vlm_protocol.kt:129` 赋值，无读取），走到 `val action = decision.action ?: return RunResult(STATUS_BLOCKED_DECISION, blockedReason="模型未给出动作")` 直接返回，**没有任何 `feedback.notify`**。结果：模型已识别高风险并拒绝给动作时，编排器既不播报「检测到高风险，已暂停，请本人操作」，也不返回 `blocked_risk`，用户听不到任何提示，与 AC-003「语音提示用户本人操作」直接冲突。两处 `STATUS_BLOCKED_RISK` 通知（`local_agent_runtime.kt:83`、`:132`）只来自 `RiskGuard` 对 `UiSnapshot`/动作文本的检查，覆盖不到模型风险标记这条路径。
- 建议：在 `local_agent_runtime.kt:117` 之后、`action` 解构之前加 `if (decision.risk) { feedback.notify("检测到高风险，已暂停，请本人操作"); return RunResult(STATUS_BLOCKED_RISK, ...) }`；或在解析器把 `risk=true` 归一为 `ask_user` 语义，二者取其一。

### t038_code_f002 - 第 0 层直达绕过锁屏/FLAG_SECURE/密码框与风险护栏，直接下发执行

- 严重度：important
- 锚点：AC-003（并违反 AC-002「状态检查 →（可选第 0 层直达）」的顺序）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:72-73`、`:165-175`
- 问题：`run()` 在调用任何 `observer.snapshot()`、`RiskGuard.reason()` 之前就执行 `IntentFastPath.resolve(goal)` 并 `return runFastPath(...)`（`local_agent_runtime.kt:72-73`）；`runFastPath` 直接 `actuator.execute(action)`（`:172`），全程无 `UiSnapshot` 检查、无 `RiskGuard`、无暂停通知。设备处于锁屏、`FLAG_SECURE` 黑屏或密码输入节点时，语音「打开设置」「返回桌面」仍会下发 `Launch`/`Home`/`Back`。AC-003 要求「当检测到锁屏、全黑受保护帧、密码输入节点时立即挂起停止任何点击与按键」，快车道完全绕过该门禁。
- 建议：把状态检查前移到 `run()` 入口，或在 `runFastPath` 的 `actuator.execute` 前对 `observer.snapshot()` 跑一次 `RiskGuard.reason`，命中则 `feedback.notify` 并返回 `STATUS_BLOCKED_RISK`。

### t038_code_f003 - 意图直达用宽泛子串匹配劫持非确定性任务，使闭环被跳过

- 严重度：important
- 锚点：AC-002
- 位置：`src/app/src/main/java/com/aifei/agent/agent/system_intent.kt:36`、`:40`；`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:72-73`
- 问题：`IntentFastPath.resolve` 用 `value.contains("设置")`、`value.contains("返回")`/`contains("后退")` 等子串判断（`system_intent.kt:36`、`:40`），一旦命中即由 `run()` 走 `runFastPath` 直接返回，不再进入 VLM 闭环。普通任务如「设置一个倒计时」「返回并删除那条记录」分别被误判为「打开系统设置」「执行 Back」，造成启动错应用/漏执行后续步骤，且因 f002 不经过任何风险复核。AC-002 限定第 0 层只用于「确定性系统意图」，宽泛子串匹配把大量非确定性任务错误导流，违背「收到语音或文本任务指令后…完整闭环运行」。
- 建议：改为锚定整句或限定触发词白名单（如仅 `^打开设置$`/`^回桌面$`），并在 `resolve` 前排除包含「并」「然后」「删」等复合指令；无法确定性判定时返回 `null` 交由 VLM 闭环。

### t038_code_f004 - 设置界面硬急停按钮向用户宣称「已释放全部按键」，实际走 NoOp HID

- 严重度：minor
- 锚点：AC-003（接缝真实 `HidControl` 安装已按上下文转 `p037`，本条仅针对新增 UI 的失真成功提示）
- 位置：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:60-62`、`src/app/src/main/java/com/aifei/agent/agent/hard_stop.kt:50`、`:61-62`
- 问题：`btnHardStop` 点击调用 `AgentStopHub.hardStop()` 后无条件写「已下发硬急停并释放全部按键。」。但 main 源码中 `AgentStopHub.installHid()` 零调用，`hid` 恒为 `NoOpHidControl.releaseAll() = Unit`（`hard_stop.kt:50`、`:61-62`），按钮不释放任何 HID；同时生产代码 nowhere 实例化 `LocalAgentController`，没有在途 VLM 请求可被 `controller.trigger()` 取消。`HardStopController.trigger()` 的取消/释放动作本身是同步的（1 秒预算内），但用户在此按钮上看到的是未落地行为。真实 `HidControl` 安装与释放验证已在 `p037` 声明，故不判 blocking，仅提示 UI 文案与实现不一致。
- 建议：在 `t036` 未安装真实 `HidControl` 前，把按钮文案改为「硬急停已下发（HID 接缝待 t036 集成）」或按 `AgentStopHub` 是否装有真实 HID 动态显示；避免误导性成功提示。

### t038_code_f005 - 新引入的死代码：MemoryEntry、nextRequestId

- 严重度：minor
- 锚点：代码质量（死代码）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:55`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt:70`
- 问题：`MemoryEntry` 数据类全仓（含测试）零引用；`LocalAgentController.nextRequestId()` 同样零引用，且 `sequence`/`AtomicLong` 只为其存在。二者均属本 diff 新增的投机代码，增加无谓状态面。
- 建议：删除 `MemoryEntry` 与 `nextRequestId()` 及对应的 `sequence` 字段，或在实际请求 ID 生成处接入。

## 结论

- 本轮新发现：5 条（3 important、2 minor）。
- 未进表的提示：
    - 文件过大：无（本 diff 最大实现文件 `local_agent_runtime.kt` 197 行、`vlm_protocol.kt` 178 行，均低于 400 行阈值）。
    - 圈复杂度：`LocalAgentRuntime.run`（`local_agent_runtime.kt:69-154`）新建即约 CC 20（≥15），仅作拆分提示，不进表；其分支漏处理已由 f001/f002/f003 锚定为具体缺陷。
    - 范围外观察：`LocalAgentController` 在生产代码未被实例化、语音/通知栏硬急停入口未接编排器、真实 `HidControl` 未安装——按 task 上下文「只做离线部分、接缝转 p037/p036」属已批准决策，不出 finding。`FrameSource.waitNewerThan` 无取消钩子，硬急停后协程最多再滞留 5 秒，但期间不会再执行动作，故不计入 1 秒门禁。
    - AC-004 改写契约区：对应「用户授权移除 t036 硬依赖」（`task.md` 依赖与约束、`progress.md` 实施笔记），属经确认的需求变更；改写后的打勾仅确认离线准备就绪，真机部分已登记 `p037`，不按未确认 drift 处理。
- 总体判断：AC-002/AC-003 存在未解决的 important 实现缺陷（高风险静默停止、快车道绕过护栏、意图误判劫持），FAIL。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`AndroidKeystoreSecretStore`（`secret_store.kt:20-61`）用 AES-GCM + Keystore，仅 Base64 密文落独立 SharedPreferences；`LocalAgentStore.loadConfig/saveConfig`（`local_agent_store.kt:24-50`）经 `secrets.read/write` 取 API Key，普通 prefs 不存密钥且无明文日志；`HistoryPruner.prune`（`agent_config.kt:59-70`）按天数/条数裁剪、`ScreenshotCleanup.expired`（`local_agent_store.kt:98-108`）按天数清理；设置页在 `MainActivity.kt:68-70` 已接线，config/memory 落 prefs 可跨重启保持。
- AC-002：TICK-VOID，re_verified。闭环、`finish`/`ask_user`/步数/无变化收敛与 `waitNewerThan` 新帧回读已实现，但 `IntentFastPath.resolve` 的宽泛子串匹配（`system_intent.kt:36`、`:40`）把非确定性任务导流到 `runFastPath` 并提前返回，跳过完整闭环，f003 使「完整闭环运行」不成立。
- AC-003：TICK-VOID，re_verified。`decision.risk` 在运行时零消费，模型标记高风险时无语音提示且返回 `blocked_decision`（f001）；第 0 层直达在 `observer.snapshot()`/`RiskGuard` 之前执行，锁屏/受保护帧/密码框下仍下发动作（f002）。1 秒内的请求取消与 HID 释放在 `HardStopController.trigger()` 路径上是同步的，但生产入口的 HID 为 NoOp（f004，已按 p037 声明转集成）。
- AC-004：TICK-VALID，trust_prior。按改写语义仅确认「离线准备就绪」：加密配置/历史清理、Intent 直达、VLM 闭环、新鲜度与风险护栏、硬急停等实现文件齐备，`p037` 已登记真机与 `t036` 接缝；本机无 Java 运行时，无法复跑 `:app:testDebugUnitTest` 与构建，测试/构建全绿依赖 `progress.md` 实施侧声明，真机部分明确不代表结果。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-02T23:22:50+08:00)

reviewed_scope: 5369fd4d7cd45aef

### 前轮 finding 复核

- t038_code_f001：已消除。`local_agent_runtime.kt:112-115` 在帧序号校验后消费 `decision.risk`，`feedback.notify("检测到高风险，已暂停，请本人操作")` 并返回 `STATUS_BLOCKED_RISK`；新增用例 `model risk flag stops the loop and speaks a prompt` 断言该分支。
- t038_code_f002：已消除。`local_agent_runtime.kt:170-174` 在 `runFastPath` 的 `actuator.execute`（`:181`）之前先取 `observer.snapshot().copy(suspiciousText = goal)` 跑 `RiskGuard`，命中即播报并返回 `STATUS_BLOCKED_RISK`；新增用例 `fast path is blocked on a locked device` 覆盖。
- t038_code_f003：已消除。`system_intent.kt:29-45` 改为 `Regex.matches` 整句锚定，并以 `COMPOUND`（`:34`）排除含「并/然后/接着/再/删除/支付/转账/密码」的复合指令；非确定性任务返回 `null` 交回 VLM 闭环（`local_agent_runtime.kt:72-73`）。
- t038_code_f004：已消除。`AgentSettingsActivity.kt:60-62` 文案改为「已下发急停；HID 按键释放待 t036 集成后生效。」，不再宣称已释放。
- t038_code_f005：已消除。main 源码中 `MemoryEntry` / `nextRequestId` / `AtomicLong` / `sequence` 全零引用。

### 本轮新发现

### t038_code_f006 - AesGcmCodec.decrypt 泛 catch 静默吞错，解密失败不再留痕

- 严重度：minor
- 锚点：健壮性与可观测（Round 2 新引入的 `AesGcmCodec` 重构）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/secret_store.kt:38-46`、`:55-63`
- 问题：`AesGcmCodec.decrypt` 用 `catch (_: Exception) { null }` 吞掉所有解密异常（`secret_store.kt:44-46`），GCM tag 校验失败或密钥失配时直接返回 `null`。调用方 `AndroidKeystoreSecretStore.read()`（`:55-63`）只对 Base64 解码/Keystore 异常记 `Log.w`，无法区分「无值」与「解密失败」。Round 1 的 `read()` 会在解密失败时记录日志；本轮重构后该可观测性回退，表现为 API Key 被静默读成空串而设置页无错误提示。不丢数据、不越权，故定 minor。
- 建议：让 `decrypt` 抛出或返回带失败原因的结果，由 `read()` 对解密失败单独 `Log.w("解密失败：...")`，保留「无值」与「失败」的区分。

### 结论

- 前轮 5 条 finding 全部以当前代码与新增用例核实为已消除，未采信处置表自述。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 文件过大：无（本轮最大实现文件 `local_agent_runtime.kt` 206 行、`vlm_protocol.kt` 178 行，均低于 400 行阈值）。
    - 圈复杂度：`LocalAgentRuntime.run`（`local_agent_runtime.kt:69-160`）因新增 risk 分支约 CC 21，仍 ≥15，仅作拆分提示；未产出新的可观测缺陷。
    - 范围外观察：生产代码仍未实例化 `LocalAgentController`、未安装真实 `HidControl`（按已批准上下文转 p037/p036）；`decision.risk` 与 `ask_user` 同时为真时，risk 分支先返回通用提示，模型具体问题不播报——安全语义可接受，记为观察不出 finding。
    - AC-004：`/usr/bin/java` 为本机占位 stub，仍无法独立复跑 JVM 单测与构建，trust_prior 不变。
- 总体判断：前轮 3 个 important 已全部修复，AC-002/AC-003 复验成立，全部 AC 为 TICK-VALID，仅余 1 条 minor，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。AES-GCM + Android Keystore、仅密文落独立 SharedPreferences 的实现保留（`secret_store.kt:50-83`，新增纯 `AesGcmCodec` 仍用 12 字节 IV + 128 位 tag）；历史/截图按天数与条数裁剪保留（`agent_config.kt:59-70`、`local_agent_store.kt:98-108`）；config/memory 落 prefs 可跨重启。
- AC-002：TICK-VALID，re_verified。`IntentFastPath.resolve` 改整句 `Regex.matches` + `COMPOUND` 排除（`system_intent.kt:29-45`），非确定性任务回 VLM，`runFastPath` 不再劫持；闭环、新帧回读与 `finish`/`ask_user`/步数/无变化收敛保持（`local_agent_runtime.kt:79-159`）。
- AC-003：TICK-VALID，re_verified。`decision.risk` 已消费并语音提示（`local_agent_runtime.kt:112-115`）；快车道执行前跑 RiskGuard（`:170-174`）；硬急停同步取消在途请求（`hard_stop.kt:29-38`），真实 HID 释放接缝按 p037 声明。
- AC-004：TICK-VALID，trust_prior。改写语义仅确认离线准备就绪：加密配置/历史清理、意图直达、VLM 闭环、新鲜度与风险护栏、硬急停实现齐备，`p037` 已登记真机与 `t036` 接缝；本机无可用 Java 运行时，测试/构建全绿依赖实施侧声明，真机部分不代表结果。

coverage = 4/4

verdict: PASS
