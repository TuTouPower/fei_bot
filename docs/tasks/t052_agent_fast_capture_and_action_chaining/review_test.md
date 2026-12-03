# Task review t052（reviewer_focus: 测试）

- task：`t052_agent_fast_capture_and_action_chaining`
- spec：`docs/tasks/t052_agent_fast_capture_and_action_chaining/task.md`
- diff_anchor：`bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- target：`git diff bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- round：1
- reviewed_at：2026-12-03T20:03:53+08:00

## Findings

### t052_test_f001 - AdaptiveWaitTest 用局部字符串闭包替身绕过 AccessibilityUiObserver.contentSignature()，活动窗口内容变化检测无测试覆盖

- 严重度：important
- 锚点：AC-003（等待中途活动窗口内容已发生变化时提前结束等待）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/AdaptiveWaitTest.kt:13-33`（`adaptive wait wakes early on window content change or hard stop and runs full budget when static`）、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:177-188`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:320`
- 问题：生产总装 `StandaloneAgentHost` 将 `PeripheralActuator` 的 `uiSignatureProvider` 接至新增方法 `observer.contentSignature()`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:320`），由其通过无障碍服务读取活动窗口包名与节点摘要来判断界面是否发生变化。但 `AdaptiveWaitTest.kt:28` 注入了测试内局部可变字符串闭包 `uiSignatureProvider = { signature }`（第 25 行在虚拟时钟到 `300ms` 时改为 `"order_list_ready"`），且全仓所有单测均未调用过 `AccessibilityUiObserver.contentSignature()`。这相当于 mock 掉了本 task 新增的核心生产检测器：连续 `100ms` 轮询中 `readWindowFromRoot` 多次执行 `node.safeRecycle()` 的可用性、多窗口活动包名判定、控件文本/节点增减变化能否真正触发签名差异，以及无障碍服务短暂返回 `null` 时的回退均未验证。即便 `contentSignature()` 恒返回相同值或在重复轮询回收节点后失效，当前测试仍全部通过。
- 建议：在 Robolectric 下使用 `AiFeiAccessibilityService` + `AccessibilityWindowInfo` / `AccessibilityNodeInfo`（参考 `SuperappObserverTest` 与 `OnDemandCaptureTest` 的真实无障碍树构造方式）直接驱动 `AccessibilityUiObserver.contentSignature()` 与 `PeripheralActuator.execute(AgentAction.Wait(...))`，验证界面节点变化提前唤醒与内容静止跑满等待上限，以及首次/多次轮询期间的空服务与节点回收行为。

### t052_test_f002 - CompactScreenshotTest 用测试内算式和纯存在性断言替代 AC-001 的请求上下文尺寸透传与生产坐标映射验证

- 严重度：important
- 锚点：AC-001（请求上下文仍携带准确尺寸且 `0..1000` 归一化坐标映射到真实屏幕像素无偏移）
- 位置：`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:88-95`（`real bitmap encoding compresses on-demand shots by short side while keeping original screen size and Mac share clarity`）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:300-308`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:121-165`
- 问题：`CompactScreenshotTest.kt:88-95` 注释声明验证「归一化坐标 `0..1000` 无论经 `540px` 还是 `720px` 缩图识别，映射到真实屏幕及 HID 绝对轴均无偏移」，但实际存在三处测试可信度缺口：
    1. 第 91–92 行在测试内手写算式 `(normX / 1000.0 * defaultOnDemand.screenWidth).toInt()` 与 `(normY / 1000.0 * defaultOnDemand.screenHeight).toInt()` 自算自验，未触达任何将归一化坐标映射为屏幕像素的生产代码（如 `PointerExecutor` 在 `BLE_REL` 下依据 `screenSizeProvider` 计算像素位移的 `targetCounts` 路径，或 `AccessibilityUiObserver` 经 `boundsToNormalizedRect` 反算校验）；第 93–94 行的 `HidProtocol.axis(normX)` 也不依赖缩图或 `screenWidth`/`screenHeight`；
    2. 第 95 行仅用存在性断言 `assertTrue(Base64.encodeToString(compact540.jpeg, Base64.NO_WRAP).isNotEmpty())` 收尾，未把压缩后的 `JpegFrame`（`540x960` JPEG + `1080x1920` 原屏尺寸）经 `CaptureShotResult.Success` / `OnDemandFrameSource` 送入 `VlmRequestBuilder.build`（或 `VlmClient.decide`），无法证明最终 VLM 请求上下文实际携带 `尺寸：1080x1920` 而非缩图后的 `540x960`；
    3. `StandaloneAgentHost` 把 `config.captureMaxShortSide` 透传至 `AiFeiAccessibilityService.captureOnDemandShot(maxShortSidePx = ...)` 的配置接线亦无测试触达（`OnDemandCaptureTest` 的 `onDemandShotHook` 忽略 `maxShortSidePx`）。
- 建议：将 `encodeBitmapForOnDemand(..., 540)` 产物封装经 `OnDemandFrameSource` 与 `VlmRequestBuilder.build`（或 `VlmClient.decide`）断言请求体文本包含原屏 `尺寸：1080x1920` 且内嵌 Base64 JPEG 解码为 `540x960`；使用真实生产路径（如 `PointerExecutor` `BLE_REL` 模式搭配 `screenSizeProvider = { compact540.screenWidth to compact540.screenHeight }` 与 `BLE_ABS` `HidProtocol.axis`）验证缩图前后同一归一化坐标落点一致；并增加 `captureMaxShortSide` 经由宿主/服务按需截图入口生效的接线断言。

### t052_test_f003 - CompactScreenshotTest 对 540px 与 720px JPEG 体积使用 `<=` 比较，未严格证明字节缩减

- 严重度：minor
- 锚点：行为缺陷（测试策略要求验证字节缩减，但 `<=` 允许 540px 与 720px 体积相等时仍通过）
- 位置：`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:69`
- 问题：断言提示明确写为 `"540px 紧凑模式体积应小于 720px 模式"`，但条件使用 `compact540.jpeg.size <= defaultOnDemand.jpeg.size` 而非严格 `<`。虽然前序第 65 行已校验 `decoded540.width == 540`，但该条体积断言自身允许相等体积通过，弱化了体积缩减回归信号。
- 建议：在包含线条与几何图形的测试位图上改为严格断言 `compact540.jpeg.size < defaultOnDemand.jpeg.size`。

### t052_test_f004 - 动作连发与协议解析缺少中段可恢复门禁、截断、显式锁屏与 `finish_not_last` 等边界用例

- 严重度：minor
- 锚点：覆盖可扩展（`AC-002` 主路径已覆盖，但 `local_agent_runtime.kt` 与 `vlm_protocol.kt` 仍有未覆盖分支）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/ActionChainingTest.kt:202-233`、`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:197-232`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:184-186, 243-249, 270-278`
- 问题：`ActionChainingTest` 与 `VlmProtocolTest` 已通过真实 `ActionParser`、`LocalAgentRuntime`、`ActionChaining` 与 `ActionGuardrailState` 覆盖了单动作/`actions` 数组解析、`>4` 步拒绝、3 步 `Tap -> Type -> Tap(提交)` 连发及失焦 `Type`/切前台/密码框风险/急停/失败中止，但以下新增分支尚未有直接用例：
    1. `LocalAgentRuntime.handleGuardResolution` 在 `stepIndex > 0` 触发 `BlockRecoverable` 走 `AbortAndReadback`（如 `Tap -> Type（未上屏）-> Tap(提交)` 中第 3 步被 `t051` 防呆拦截中止剩余步骤）；
    2. `ActionChainingTest.kt:202` 注释提及锁屏但用例仅设 `passwordField = true`，未显式构造 `locked = true` 或中段 `Type` 高风险关键词用例；
    3. `LocalAgentRuntime` 对超过 4 步 `Decision.actions` 的运行时截断分支（`truncatedTo`）、连发末尾带 `AgentAction.Finish`、`ActionParser` 的 `finish_not_last` / 空 `actions: []` / 刚好 4 步边界，以及 `ActionParser` JSON 解析直连 `LocalAgentRuntime` 的串联测试。
- 建议：补充上述边界用例，使 `handleGuardResolution` 的连发中段拦截分支、运行时截断分支与解析器边界均获回归保护。

## 结论

- 改测方向复核：无（已有测试文件 `LocalAgentConfigTest.kt`、`VlmProtocolTest.kt`、`VoiceScopeSettingsUiTest.kt` 均仅在原断言基础上追加新配置/协议用例，未删改或迁就既有断言）。
- 本轮新发现：4 条（important 2 条：`t052_test_f001`、`t052_test_f002`；minor 2 条：`t052_test_f003`、`t052_test_f004`）。
- 未进表的提示：`LocalAgentConfigTest.kt:21-23` 与 `VoiceScopeSettingsUiTest.kt:92-125` 已覆盖默认值 `720`、有效值 `540` 保存/回显与越界 `300` 校验，可按需补充 `480`/`1080`/`1081` 边界值、非法输入在 UI 上的报错保持以及 `AgentState.decode` 读取旧版无 `capture_short_side` 字段快照的兼容性测试；`CompactScreenshotTest` 可补充横屏真实 `Bitmap` 编码与 `ScreenshotScalePolicy.sha256Hex` 校验。此外本轮全量跑过 `JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks --console=plain`，共 235 个单测全绿通过（0 失败、0 跳过）。
- 总体判断：存在 2 条阻断级测试缺陷（`AC-001` 请求上下文尺寸与生产坐标映射未闭环测试且含测试内平行算式，`AC-003` 核心窗口签名实现 `AccessibilityUiObserver.contentSignature()` 被局部闭包替代导致零覆盖），当前判定 FAIL。
- 系统性 follow-up：无（已有 task 清单无对应缺口条目；建议在当前 `t052` 内补齐上述测试即可）。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。已核查 `CompactScreenshotTest`（通过 `:app:testDebugUnitTest --rerun-tasks` 复跑 2 个用例通过）及 `LocalAgentConfigTest`/`VoiceScopeSettingsUiTest`，短边压缩与配置保存可信，但 `CompactScreenshotTest.kt:88-95` 用测试内自算式与 `Base64.isNotEmpty()` 替代了 `VlmRequestBuilder` 请求上下文原屏尺寸检查与 `PointerExecutor` 生产坐标映射，且宿主到 `captureOnDemandShot(maxShortSidePx)` 的接线无测试覆盖。
- AC-002：TICK-VALID，re_verified。已核查并复跑 `VlmProtocolTest`（9 个用例全过）与 `ActionChainingTest`（2 个用例全过），真实 `ActionParser`、`LocalAgentRuntime`、`ActionChaining` 与 `ActionGuardrailState` 已验证单/多动作解析、`>4` 步拒绝、3 步连发及失焦 `Type`/前台切包/风险/急停/失败即时中止。
- AC-003：TICK-VOID，re_verified。已核查并复跑 `AdaptiveWaitTest`（1 个用例通过），`PeripheralActuator.waitAdaptively` 的 100ms 虚拟时钟分片唤醒与急停逻辑有效，但 `AdaptiveWaitTest.kt:28` 用局部字符串变量闭包代替了生产 `AccessibilityUiObserver.contentSignature()`，全仓单测对 `contentSignature()` 的覆盖率为零。

coverage = 3 / 3

reviewed_scope: 44422e12e59a454f
verdict: FAIL

## Round 2 (2026-12-03T20:16:05+08:00)

- task：`t052_agent_fast_capture_and_action_chaining`
- spec：`docs/tasks/t052_agent_fast_capture_and_action_chaining/task.md`
- diff_anchor：`bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- target：`git diff bc8ecad90f75b1e95ccd54f70d80f8b2565ba0a2`
- round：2
- reviewed_at：2026-12-03T20:16:05+08:00

### Findings

无（本轮未发现新的 critical、important 或 minor 问题）。

### 结论

- 前轮 finding 复核：
    - `t052_test_f001`（important）：**已消除**。`src/app/src/test/java/com/aifei/agent/agent/AdaptiveWaitTest.kt:28-210` 已移除局部字符串闭包替身，改用 Robolectric `AiFeiAccessibilityService` + 多窗口 `AccessibilityWindowInfo`/`AccessibilityNodeInfo` 真实驱动 `AccessibilityUiObserver.contentSignature()` 与 `PeripheralActuator.execute(AgentAction.Wait(...))`：验证了空服务返回 `null`、`password` 节点内容脱敏为 `***`（不含明文密码）、仅 `TYPE_SYSTEM` 状态栏变化时不误唤醒而 `TYPE_APPLICATION` 节点在 `300ms` 变化时立即唤醒（`2000ms` 预算下耗时 `300L`）、静止场景连续多轮节点 `safeRecycle()` 轮询跑满 `500ms`、以及 `200ms` 触发急停返回 `ok=false` 且耗时 `200L`。
    - `t052_test_f002`（important）：**已消除**。`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:90-308` 已移除手写坐标算式与 `Base64.isNotEmpty()` 假断言，改为通过 `StandaloneAgentHost.runManagedGoal` → `OnDemandFrameSource` → `AiFeiAccessibilityService.captureOnDemandShot(maxShortSidePx)`（借助 `onDemandBitmapHook` 仅替换原始 `Bitmap` 边界，完整经过生产 `completeOnDemandBitmapShot` 编码链路）→ `VlmClient`（OkHttp 拦截器读取真实 HTTP 请求体）→ `ActionParser` → `LocalAgentRuntime` → `PeripheralActuator` → `PointerExecutor` 端到端实测：验证 `540px` 与 `720px` 配置真实透传至按需取屏，请求文本保留原屏 `尺寸：1080x1920` 而内嵌 JPEG 解码分别为 `540x960` 与 `720x1280`，`BLE_ABS` 发送 `in_mode ble_abs tap 16384 8192`，且 `540px` 与 `720px` 下真实 `PointerExecutor` 计算的 `BLE_REL` `move` 指令序列完全一致。
    - `t052_test_f003`（minor）：**已消除**。`src/app/src/test/java/com/aifei/agent/service/CompactScreenshotTest.kt:214` 已改为严格小于断言 `compact540.jpeg.size < defaultOnDemand.jpeg.size`，并同步补充横屏 `1920x1080 -> 960x540` 真实位图编码验证（第 225–233 行）。
    - `t052_test_f004`（minor）：**已消除**。`src/app/src/test/java/com/aifei/agent/agent/ActionChainingTest.kt:297-477` 与 `src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:220-346` 已补全显式 `locked = true`、中段敏感词 `Type("支付密码确认")`、运行时 `>4` 步截断与末尾 `Finish`、中段 `Type` 未上屏触发 `t051` 可恢复拦截走 `AbortAndReadback`、无节点画布 `[Tap, Swipe]` 拦截与 `[Tap, Wait]` 放行，以及 `ActionParser` 刚好 `4` 步、空 `actions: []`、`finish_not_last` 与 JSON 直连 `LocalAgentRuntime` 闭环测试；同时 `LocalAgentConfigTest.kt:21-26` 与 `VoiceScopeSettingsUiTest.kt:127-145` 补齐 `480/1080/479/1081` 边界、整型溢出阻止保存与清空重置 `720` 回显测试。
- 改测方向复核：无（本轮所有既有用例断言均未被削弱或迁就实现修改，新增与重写用例均直接驱动生产逻辑与真实数据边界）。
- 本轮新发现：0 条
- 未进表的提示：`AdaptiveWaitTest.kt:170-183` 注释声明覆盖「等待中途无障碍服务短暂返回 null」，实际传入常量 `uiSignatureProvider = { null }`（仅覆盖初始及全程均为 `null`），未显式构造「初始签名非空、中途某次轮询 `serviceProvider` 瞬时返回 `null`、随后恢复」的瞬态分支；此外 `AgentState.decode` 读取缺失 `capture_short_side` 字段的历史快照与 `StandaloneAgentHost` 经由 `waitAdaptively` 驱动 `Wait` 的整串集成仍为可选扩展覆盖。本轮已于工作树直接重跑 `JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks --console=plain`，共 46 个测试文件、238 个单测全部通过（0 失败、0 错误、0 跳过；其中 `CompactScreenshotTest` 3/3、`AdaptiveWaitTest` 1/1、`ActionChainingTest` 3/3、`VlmProtocolTest` 10/10、`LocalAgentConfigTest` 3/3、`VoiceScopeSettingsUiTest` 3/3）。
- 总体判断：Round 1 全部 finding（含 2 条 important 与 2 条 minor）均已在测试代码层真实消除，未扫描到危险模式或假测，`AC-001`..`AC-003` 全量覆盖且单测全绿，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查并重跑 `CompactScreenshotTest`（3 用例全过）、`LocalAgentConfigTest`（3 用例全过）与 `VoiceScopeSettingsUiTest`（3 用例全过），验证了 `720`/`540`/`480..1080` 短边压缩、小图不放大、Mac `1600px` 清晰度保持、设置页溢出/清空校验回显，以及经 `StandaloneAgentHost` → `OnDemandFrameSource` → `AiFeiAccessibilityService.captureOnDemandShot` → `VlmClient` HTTP 请求（`尺寸：1080x1920` 与 `540x960`/`720x1280` JPEG）→ `PointerExecutor`（`BLE_ABS`/`BLE_REL` 零偏移）的完整端到端闭环。
- AC-002：TICK-VALID，re_verified。已核查并重跑 `VlmProtocolTest`（10 用例全过）与 `ActionChainingTest`（3 用例全过），覆盖单/多动作解析（刚好 4 步、`>4` 步拒绝、`finish_not_last`、空 `actions`）、JSON 直连运行时、运行时超限截断、末尾 `Finish`、`t051` 中段未上屏 `AbortAndReadback`，以及前台跳变、显式锁屏、密码框/敏感词、未聚焦 `Type`、急停与执行失败即时中止剩余步骤。
- AC-003：TICK-VALID，re_verified。已核查并重跑 `AdaptiveWaitTest`（1 用例含 4 组完整子场景全过），通过 Robolectric `AiFeiAccessibilityService` 多窗口树驱动真实 `AccessibilityUiObserver.contentSignature()` 与 `PeripheralActuator.waitAdaptively`，验证了系统状态栏变动不误唤醒、应用内容变动 `300ms` 提前结束、静止状态跑满 `500ms`、急停 `200ms` 立即退出及密码节点脱敏与空服务回退。

coverage = 3 / 3

reviewed_scope: 58bb227ddca49f9b
verdict: PASS
