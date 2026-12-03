# Task review t054（reviewer_focus: 通用）

- task：`t054_app_readiness_checkup_and_quick_fix`
- spec：`docs/tasks/t054_app_readiness_checkup_and_quick_fix/task.md`
- diff_anchor：`d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- target：`git diff d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- round：1
- reviewed_at：2026-12-04T01:21:26+08:00
    reviewed_scope: 96272e054851d26f

## Findings

### t054_gen_f001 - `MainActivity.onDestroy()` 释放 `ttsProbe` 后异步回调触发 `render()` 会重建并泄漏 `OfflineTtsEngine` / `TextToSpeech`

- 严重度：important
- 锚点：行为缺陷——Activity 销毁后仍在主线程回调执行 `render()` -> `evaluateCurrentReport()`，在 `ttsProbe == null` 时新建并永久泄漏 `TextToSpeech` 实例
- 位置：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:245-249`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:357-373`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:423`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:527-534`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:39-61`, `src/app/src/main/java/com/aifei/agent/voice/offline_tts_engine.kt:89-94`
- 问题：
    1. 用户点击「试播离线语音」（`MainActivity.kt:527-534`）后，若在系统 TTS 播报完成前退出或旋转页面进入 `MainActivity.onDestroy()`（`MainActivity.kt:245-249`），`ttsProbe?.shutdown()` 会调用 `OfflineTtsEngine.shutdown()`（`offline_tts_engine.kt:89-94`），后者遍历 `pending` 回调同步触发 `onError("播报已释放")`。`AndroidTtsHealthProbe.speakTestPhrase`（`readiness_actions.kt:56`）通过 `mainHandler.post { onError(err) }` 将 `MainActivity` 中的 `showMessage("离线语音试播失败：$err")` 投递到主线程队列，而 `onDestroy()` 已将 `ttsProbe = null`。
    2. 同理，`OfflineTtsEngine` 初始化回调（`readiness_actions.kt:44-46`）或 `StandaloneAgentHost.startGoal`（`MainActivity.kt:358-359`，运行在宿主协程作用域而非 `lifecycleScope`）在 `onDestroy()` 之后通过 `runOnUiThread { showMessage(...) }` 投递到主线程时，同样会在已销毁 `Activity` 上执行 `showMessage` -> `render()` -> `evaluateCurrentReport()`。
    3. `evaluateCurrentReport()` 第 423 行 `val probe = ttsProbe ?: AndroidTtsHealthProbe(this) {}.also { ttsProbe = it }` 发现 `ttsProbe == null`，便绕过 `ttsProbeFactory` 直接构造一个新的 `AndroidTtsHealthProbe`（内部创建新的 `OfflineTtsEngine` 与 `TextToSpeech`）；由于 `onDestroy()` 不会再执行，该 `TextToSpeech` 服务连接永久泄漏。同时 `AndroidTtsHealthProbe.shutdown()` 未置位关闭标志也未 `mainHandler.removeCallbacksAndMessages(null)`，`OfflineTtsEngine.shutdown()` 也未将 `initialized` 复位为 `false`。
- 建议：
    1. 在 `MainActivity` 增加销毁守卫（`onDestroy` 置位并在 `render()` / `showMessage()` 入口短路返回），移除 `evaluateCurrentReport()` 在 `ttsProbe == null` 时新建 `AndroidTtsHealthProbe` 的兜底逻辑（或使用只读/已释放空探针）。
    2. 在 `AndroidTtsHealthProbe.shutdown()` 中置位 `AtomicBoolean` 关闭标志并调用 `mainHandler.removeCallbacksAndMessages(null)`，拦截销毁后的回调派发；在 `OfflineTtsEngine.shutdown()` 中补充 `initialized.set(false)`。

### t054_gen_f002 - 通知或蓝牙权限被永久拒绝后，一键修复按钮仍反复拉起无弹窗权限请求且不跳转设置页

- 严重度：important
- 锚点：AC-003——「点击任一异常项的修复入口可直达对应权限请求、外设重连、离线语音试播或设置页面」
- 位置：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:63-103`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:499-521`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:84-89`, `src/app/src/main/java/com/aifei/agent/ui/readiness_checkup.kt:266-286`, `src/app/src/main/java/com/aifei/agent/ui/readiness_checkup.kt:302-312`
- 问题：
    在 Android 12+（`BLUETOOTH_CONNECT`）或 Android 13+（`POST_NOTIFICATIONS`）上，当用户两次拒绝授权或系统标记为不再询问后，`ReadinessCollector.collect`（`readiness_actions.kt:84-89`）仅检查 `checkSelfPermission`，`ReadinessDiagnostics` 仍持续产出 `QuickFixAction.REQUEST_NOTIFICATION_PERMISSION`（`readiness_checkup.kt:267-276`）和 `QuickFixAction.REQUEST_BLUETOOTH_PERMISSION`（`readiness_checkup.kt:302-312`），`OPEN_NOTIFICATION_SETTINGS` 在未获 `POST_NOTIFICATIONS` 时不可达。用户点击修复按钮后，`MainActivity.kt:499-502, 514-517` 仍每次调用 `launch(...)`，系统不弹窗并立即回调 `granted = false`；回调（`MainActivity.kt:63-103`）未检查 `!shouldShowRequestPermissionRationale(...)`，也未回退到 `ReadinessNavigator.buildNotificationSettingsIntents(packageName)` 或 `ReadinessNavigator.appDetailsIntent(packageName)`（尽管第 76 行文案本身提示用户「请在系统设置中授权」），导致点击一键修复陷入无响应死循环。
- 建议：
    在 `notificationPermission` 与 `bluetoothConnectPermission` 回调的 `!granted` 分支中检测 `!shouldShowRequestPermissionRationale(...)`（请求刚被拒且返回 `false` 即可确认为永久拒绝），随即通过 `launchSettingsWithFallback` 分别引导至 `ReadinessNavigator.buildNotificationSettingsIntents(packageName)` 或 `listOf(ReadinessNavigator.appDetailsIntent(packageName), Intent(Settings.ACTION_SETTINGS))`。

### t054_gen_f003 - AC-003 关键修复路径缺测、`FakeTtsProbe` 绕过真实 `AndroidTtsHealthProbe` / `OfflineTtsEngine` 且存在条件断言

- 严重度：important
- 锚点：AC-003 与测试可信及覆盖
- 位置：`src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:45-59`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:145-149`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:176-357`, `src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:326-336`
- 问题：
    1. AC-003 要求验证「点击任一异常项的修复入口可直达对应权限请求、外设重连、离线语音试播或设置页面」，但 `ReadinessCheckupTest.kt`（固定 `@Config(sdk = [32])`）完全未在 `MainActivity` 测试中覆盖 `QuickFixAction.RECONNECT_PERIPHERAL`（外设重连 `reconnectPeripheralAsync`）、`QuickFixAction.REQUEST_NOTIFICATION_PERMISSION`（SDK 33+ 通知权限请求）、`QuickFixAction.OPEN_NOTIFICATION_SETTINGS`、`QuickFixAction.REQUEST_BLUETOOTH_PERMISSION`（体检行点击）、`SELF_HEAL_ACCESSIBILITY` 重试上限回退（`MainActivity.kt:555-562`）以及 `AgentSettingsActivity` 对 `EXTRA_FOCUS_SECTION`（`AgentSettingsActivity.kt:326-336`）的实际焦点定位。
    2. `ReadinessCheckupTest.kt:181, 252, 330` 在所有 `MainActivity` 用例中均替换为 `FakeTtsProbe`，使本次修改的 `OfflineTtsEngine.isReady()` / `onInitChanged`（`offline_tts_engine.kt:12-24, 81`）与新增 `AndroidTtsHealthProbe`（`readiness_actions.kt:39-61`）在全仓单测中零执行，也未能暴露 `t054_gen_f001` 的销毁后泄漏。
    3. `ReadinessCheckupTest.kt:145-149` 使用 `assertTrue(firstReadyIndex == -1 || ...)` 搭配 `if (firstReadyIndex >= 0) { assertTrue(...) }` 的条件断言结构；虽然当前输入下 `bluetooth_permission` 就绪使 `firstReadyIndex == 7`，一旦测试夹具改为全异常，该断言将静默跳过尾部就绪校验。
- 建议：
    1. 补充覆盖 `RECONNECT_PERIPHERAL`、SDK 33 `@Config(sdk = [33])` 下的 `REQUEST_NOTIFICATION_PERMISSION` / 永久拒绝回退、`OPEN_NOTIFICATION_SETTINGS`、自愈超限回退与 `AgentSettingsActivity` `EXTRA_FOCUS_SECTION` 焦点的单测。
    2. 新增针对 `OfflineTtsEngine` / `AndroidTtsHealthProbe` 的测试，直接验证 `isReady()`、`onInitChanged` 与 `MainActivity.onDestroy()` 释放后不再触发重建泄漏。
    3. 将 `ReadinessCheckupTest.kt:145-149` 改为无条件断言 `assertTrue(firstReadyIndex > 0)` 后再校验前段全未就绪、后段全就绪。

### t054_gen_f004 - `AgentConfig.validationError()` 整体写入 `vlmValidationError`，ASR 地址非法时会连带误报「大模型接口」红灯

- 严重度：minor
- 锚点：行为缺陷——ASR 配置错误被重复归因至「大模型接口」卡片
- 位置：`src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:134`, `src/app/src/main/java/com/aifei/agent/ui/readiness_checkup.kt:197-207`, `src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:26-37`
- 问题：
    `ReadinessCollector.collect` 将包含 `asrBaseUrl`、`maxSteps`、`captureMaxShortSide` 等校验的 `config?.validationError()` 直接赋给 `ReadinessInput.vlmValidationError`；当 VLM 完整而 `asrBaseUrl` 非法时（如迁移/备份恢复的异常配置），`evaluateStorageAndModelItems` 会将 `vlm_config`（「多模态大模型接口」）同步标红并导向 `SECTION_VLM`，与 `asr_and_wake`（`readiness_checkup.kt:450-460`，导向 `SECTION_ASR`）重复且误导。
- 建议：
    拆出仅校验 VLM/执行参数的校验方法（或排除已由 `asr_and_wake` 承担的 ASR URL 错误），避免串灯误报。

### t054_gen_f005 - 防御性与状态刷新细节打磨（`applyRebind` 缺异常捕获、修复返回残留旧文案、`render` 重复重建）

- 严重度：minor
- 锚点：健壮性与可维护性优化
- 位置：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:168-172`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:296`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:368-392`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:563`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:79,110`
- 问题：
    1. `selfHealAccessibility()`（`MainActivity.kt:563`）直接调用 `AccessibilitySelfHeal.applyRebind(this, component)` 未做 `runCatching`；若部分定制 ROM 拒绝写入 `ENABLED_ACCESSIBILITY_SERVICES` 或 `WRITE_SECURE_SETTINGS` 中途被收回，将直接抛 `SecurityException` 而非回退至无障碍设置页。
    2. 从 `AgentSettingsActivity` 修复配置返回 `MainActivity.onResume()` 或 `handleRunGoalClick()` 放行任务时，旧的 `message`（如「任务受阻…」）与 `highlightedCheckupId` 未在目标项就绪后清除，导致 `tvStatus` 仍展示过期提示。
    3. `ReadinessCollector.collect` 每次 `render()` 先后两次创建 `SharingNotification(context)`（在 `AccessibilitySelfHeal.snapshot` 与第 110 行各一次）重复调用 `createNotificationChannel`，且 `ReadinessRenderer.renderCheckupItems` 在 `cardCheckupList` 隐藏态（如 `MAC_SHARE` 逐帧状态更新）仍每次全量重建 8 张卡片视图。
- 建议：
    为 `applyRebind` 增加 `runCatching` 失败跳转无障碍设置兜底；当原高亮/受阻项已转绿或启动任务放行时清理过期 `message` / `highlightedCheckupId`；合并通知开关检查并在 `cardCheckupList` 不可见或报告未变时跳过视图重建。

## 结论

- 本轮新发现：5 条（important 3 条，minor 2 条；7 视角全量审视：安全、契约/Breaking、文档一致性未见新增风险，正确性/资源、健壮性、测试覆盖存在上述 findings）
- 未进表的提示：`MainActivity.kt` 已达 601 行，同时承载唤醒路由、待命控制、画面共享与体检渲染，建议后续保持或继续抽离独立控制器；已独立重跑 `:app:testDebugUnitTest --rerun-tasks`（47 个测试文件共 255 条用例 0 失败 0 跳过）、`:app:lintDebug`（0 errors，53 warnings，含 `readiness_actions.kt:254` 新增 `SetTextI18n` 与 `activity_main.xml` 新增 `HardcodedText`）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped，原因为模板配置项目策略显式跳过默认命令检查）。另外 `ReadinessCheckupTest` 仅验证了状态从待处理转绿，可顺带补一条无障碍/外设断开转红的实时回落用例。
- 总体判断：存在 3 条未解决 `important` blocking findings（`t054_gen_f001` 销毁后 TTS 泄漏、`t054_gen_f002` 永久拒绝权限无设置直达、`t054_gen_f003` AC-003 关键修复路径及真实 TTS 探针缺测与条件断言）且 AC-003 判定为 `TICK-VOID`，阻断 PASS，判定 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查 `activity_main.xml` 四灯卡片与 `MainActivity.kt` 状态流/生命周期收集渲染逻辑，并独立重跑 `ReadinessCheckupTest`（`main activity updates four lights live when accessibility storage and peripheral change`）确认四项指示灯随无障碍绑定、配置保存与外设授权连接即时同步更新。
- AC-002：TICK-VALID，re_verified。已核查 `readiness_checkup.kt` `ReadinessDiagnostics.evaluate` 的异常置顶排序、原因/修复动作映射与 `t050` 配对窗文案，并独立重跑 `ReadinessCheckupTest` 两条 `evaluate*` 用例全部通过。
- AC-003：TICK-VOID，re_verified。权限永久拒绝后一键修复陷入无弹窗静默回调且不跳转设置页（`t054_gen_f002`），`RECONNECT_PERIPHERAL`、SDK 33+ 通知权限请求、`AgentSettingsActivity` 焦点定位及真实 `AndroidTtsHealthProbe` / `OfflineTtsEngine` 均缺乏测试验证（`t054_gen_f003`），且未覆盖试播期间 `onDestroy()` 引发的 `TextToSpeech` 重建泄漏（`t054_gen_f001`）。

coverage = 3 / 3

verdict: FAIL

## Round 2 (2026-12-04T01:56:13+08:00)

- task：`t054_app_readiness_checkup_and_quick_fix`
- spec：`docs/tasks/t054_app_readiness_checkup_and_quick_fix/task.md`
- diff_anchor：`d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- target：`git diff d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- round：2
- reviewed_at：2026-12-04T01:56:13+08:00
    reviewed_scope: cf5b2bc00bbc746c

## Findings

### t054_gen_f006 - `RECONNECT_PERIPHERAL` 单元测试使用点击前已成立的 `isNotBlank()` 弱断言，构成 AC-003 假绿

- 严重度：important
- 锚点：AC-003 与测试可信及覆盖——「点击任一异常项的修复入口可直达对应权限请求、外设重连、离线语音试播或设置页面」，且命中危险模式「弱化断言（等价 `toBeTruthy`）假绿」
- 位置：`src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:420-481`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:451, 562, 640-655`, `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:51`
- 问题：
    在 `bonded peripheral offers reconnect fix and disconnect drops peripheral light to pending` 用例中：
    1. 用例第 433 行连接无障碍服务后，`AiFeiAccessibilityService.state.value.message` 默认为 `"未待命"`（`AiFeiAccessibilityService.kt:51`），`MainActivity.render()`（`MainActivity.kt:451`）在点击「立即重连外设」之前即已将 `tvStatus.text` 设为 `"未待命"`（`isNotBlank()` 为真）。
    2. 第 476-479 行点击 `reconnectBtn` 后仅断言 `assertTrue(activity.findViewById<TextView>(R.id.tvStatus).text.toString().isNotBlank())`，未校验状态文案变为 `"正在连接外设并核对配对状态…"` 或重连结果文案，也未校验 `StandaloneAgentHost.connectPeripheral` 是否被触发。即便 `MainActivity.kt:562` 的 `QuickFixAction.RECONNECT_PERIPHERAL` 分支为空实现，该断言依然恒通过。
    3. 同时 `MainActivity.kt:651` 在 `Dispatchers.IO` 调用真实 `StandaloneAgentHost.connectPeripheral` 触发 12 秒 `BleControlGatt.CONNECT_TIMEOUT_MS`（`ble_gatt_transport.kt:32`）阻塞持有宿主 `lock`，导致用例实际在 `@After` `resetForTest()`（`ReadinessCheckupTest.kt:109`）空等 12.2 秒超时收尾，既未观测异步返回也拖慢单测。
- 建议：
    为 `MainActivity.reconnectPeripheralAsync()` 提供可注入测试的轻量外设重连回调钩子（类似 `ttsProbeFactory` / `accessibilityRebindRunner`），在 `ReadinessCheckupTest.kt:476-480` 中断言点击前 `tvStatus` 为 `"未待命"`、点击后确切触发重连回调并传入正确 `hidToken` 且 `tvStatus` 更新为明确的「正在连接外设…」及重连回执/错误文案。

### t054_gen_f007 - `AndroidTtsHealthProbe.speakTestPhrase` 与 `shutdown()` 回调抑制仍缺直接单测覆盖

- 严重度：minor
- 锚点：测试覆盖深化——Round 1 `t054_gen_f003` 已补齐 `OfflineTtsEngine` 与 `MainActivity.onDestroy()` 测试，但对 `AndroidTtsHealthProbe` 包装层仍未直接校验
- 位置：`src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:39-73`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:658-711`
- 问题：
    `ReadinessCheckupTest.kt:658-711` 直接实例化了 `OfflineTtsEngine` 验证 `isReady()` / `onInitChanged` / `shutdown()`，并在 `MainActivity` 销毁测试中使用匿名 `object : TtsHealthProbe` 验证不重建探针；新增生产包装类 `AndroidTtsHealthProbe` 的 `speakTestPhrase()` 主线程转发及 `closed` / `mainHandler.removeCallbacksAndMessages(null)` 销毁防抖逻辑尚未在单测中直接执行断言。
- 建议：
    补充一条直接构造 `AndroidTtsHealthProbe` 的单测，验证 `speakTestPhrase` 在 `shutdown()` 后不再派发延迟 `onDone`/`onError`/`onReadyChanged` 回调。

## 结论

- 前轮 finding 复核：
    - `t054_gen_f001`：**已消除**。`MainActivity.kt:62, 276-281, 397-405, 461, 524-527` 已加入 `activityDestroyed` 守卫并将 `evaluateCurrentReport()` 兜底替换为只读 `DisabledTtsHealthProbe`（`readiness_actions.kt:75-80`）；`AndroidTtsHealthProbe`（`readiness_actions.kt:44-72`）与 `OfflineTtsEngine`（`offline_tts_engine.kt:17, 23, 91-99`）已补齐 `closed` / `released` 标志、`initialized.set(false)` 与 `mainHandler.removeCallbacksAndMessages(null)`，且 `ReadinessCheckupTest.kt:658-711` 已覆盖销毁与延迟回调路径。
    - `t054_gen_f002`：**已消除**。`MainActivity.kt:77-90, 101-116, 539-561` 已在蓝牙与通知权限 `!granted` 回调检测 `!shouldShowRequestPermissionRationale(...)` 永久拒绝并分别跳转 `ReadinessNavigator.buildBluetoothPermissionSettingsIntents`（`readiness_actions.kt:184-188`）与 `buildNotificationSettingsIntents`（`readiness_actions.kt:166-170`），`ReadinessCheckupTest.kt:483-585` 已在 SDK 33 通知与蓝牙权限永久拒绝场景实测通过。
    - `t054_gen_f003`：**修不彻底**。原条件断言已改为无条件 `assertEquals(2, firstReadyIndex)`（`ReadinessCheckupTest.kt:173-176`），并补齐 SDK 33 通知权限、`OPEN_NOTIFICATION_SETTINGS`、蓝牙权限、自愈超限回退、`AgentSettingsActivity` 焦点定位与 `OfflineTtsEngine` 单测（`ReadinessCheckupTest.kt:483-711`）；但新补的 `RECONNECT_PERIPHERAL` 验证断言 `tvStatus.isNotBlank()` 属于点击前即成立的假绿断言（转本轮 `t054_gen_f006`），且 `AndroidTtsHealthProbe` 试播/销毁拦截缺直接单测（转本轮 `t054_gen_f007`）。
    - `t054_gen_f004`：**已消除**。`agent_config.kt:27-33` 拆出 `vlmValidationError()` 并在 `readiness_actions.kt:153` 接入，`ReadinessCheckupTest.kt:396-418` 已验证非法 `asrBaseUrl` 仅标红 `asr_and_wake` 而不误报 `MODEL_API`。
    - `t054_gen_f005`：**已消除**。`MainActivity.kt:620-632` 已对 `applyRebind` 增加 `runCatching` 与无障碍设置兜底（`ReadinessCheckupTest.kt:625-632` 已测）；`MainActivity.kt:196-206` 在 `onResume()` 按高亮项就绪/整机就绪清理陈旧提示（`ReadinessCheckupTest.kt:604-608` 已测）；`readiness_actions.kt:98, 129` 消除重复构造 `SharingNotification`，`MainActivity.kt:414-429` 在隐藏态跳过 `renderCheckupItems` 视图重建。
- 本轮新发现：2 条（important 1 条，minor 1 条；7 视角复审均已扫过，安全、正确性、契约/Breaking、性能/资源、架构/可维护性、健壮性及文档一致性未见新增 blocking 缺陷，问题集中于 `RECONNECT_PERIPHERAL` 测试断言假绿）。
- 未进表的提示：独立实跑 `:app:testDebugUnitTest --tests "com.aifei.agent.ui.ReadinessCheckupTest"` 13 tests 全部通过（0 failed / 0 skipped），其中 `bonded peripheral offers reconnect fix...` 单条耗时 `12.212s`（因等待 `BleControlGatt.CONNECT_TIMEOUT_MS = 12_000L`）；全量 `:app:testDebugUnitTest --rerun-tasks` 47 个测试文件共 262 tests 全部通过（0 failed / 0 skipped）；`:app:lintDebug` 0 errors / 52 warnings（含 `activity_main.xml` 硬编码中文文案 `HardcodedText`）。`MainActivity.kt` 当前 671 行，后续可考虑拆分体检编排器。
- 总体判断：Round 1 核心实现与防御性缺陷均已修复到位，但新补的 `RECONNECT_PERIPHERAL` 用例存在 `isNotBlank()` 假绿断言（`t054_gen_f006`，`important`）致 AC-003 判 `TICK-VOID`，判定 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查 `MainActivity.kt` 生命周期状态流收集、`onResume()` 刷新、`renderFourLights` 绑定与 `activity_main.xml` 四灯卡片，并重跑 `ReadinessCheckupTest`（含无障碍绑定、配置保存、外设授权连接与断连回落）确认四项状态灯即时同步更新。
- AC-002：TICK-VALID，re_verified。已核查 `readiness_checkup.kt` 异常置顶排序、原因/修复动作映射与 `t050` 配对窗提示，且 `agent_config.kt` 已隔离 `vlmValidationError()` 避免 ASR 串灯误报，重跑 `ReadinessCheckupTest` 全部诊断排序及整机可用用例通过。
- AC-003：TICK-VOID，re_verified。通知/蓝牙永久拒绝、自愈超限/受限回退、试播与设置焦点定位及 `OfflineTtsEngine` 销毁防抖均已修复并实测通过，但 `RECONNECT_PERIPHERAL` 修复入口验证仅断言点击前即成立的 `tvStatus.isNotBlank()`（`t054_gen_f006`），无法证明点击触发外设重连，构成 AC-003 测试假绿。

coverage = 3 / 3

verdict: FAIL

## Round 3 (2026-12-04T02:15:11+08:00)

- task：`t054_app_readiness_checkup_and_quick_fix`
- spec：`docs/tasks/t054_app_readiness_checkup_and_quick_fix/task.md`
- diff_anchor：`d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- target：`git diff d2114f26f61f03b4ec16ccecb0045cc713fcb6b2`
- round：3
- reviewed_at：2026-12-04T02:15:11+08:00

reviewed_scope: f0bf1e4f81e1473e

## Findings

本轮零新 finding（Round 2 修复与全量交付经 7 视角复审未发现新增缺陷，无 `t054_gen_f008` 及后续条目）。

## 结论

- 前轮 finding 复核：
    - `t054_gen_f006`：**已消除**。`MainActivity.kt:641-658, 673` 已增加可测试注入点 `peripheralReconnectRunner`（默认仍委派 `StandaloneAgentHost.connectPeripheral`），`ReadinessCheckupTest.kt:109` 在 `tearDown` 中复位该钩子；`ReadinessCheckupTest.kt:477-509` 已移除 `isNotBlank()` 弱断言，先断言断连后 `tvLightPeripheralBadge` 为 `"待处理"` 且点击前 `tvStatus` 为 `"未待命"`，再通过 `CountDownLatch`（`startGate` / `finished`）拦截异步重连并依次断言点击后立即显示 `"正在连接外设并核对配对状态…"`、回调捕获正确口令 `"hid-tok"`，以及异步收尾显示 `"模拟重连超时：未发现外设"`（单条耗时亦从 `12.212s` 降至 `0.277s`）。
    - `t054_gen_f007`：**已消除**。`ReadinessCheckupTest.kt:742-799` 新增 `android tts probe forwards speak callbacks on main thread and suppresses late callbacks after shutdown` 用例，直接构造生产 `AndroidTtsHealthProbe` 配合 `ShadowTextToSpeech` 本地中文语音，验证初始化就绪判定与 `onReadyChanged`、主线程转发 `speakTestPhrase` 的 `onDone` 回调，以及 `shutdown()` 后挂起语音和延迟 `onInit` 回调均被完全抑制（`!probe.isEngineReady()`、`lateDone == 0`、`lateErrors.isEmpty()`、`readyChangedCount == 1`）。
    - `t054_gen_f003`（历史遗留部分）：**已彻底消除**。Round 1 指出的 `RECONNECT_PERIPHERAL`、SDK 33 通知权限与永久拒绝回退、`OPEN_NOTIFICATION_SETTINGS`、`REQUEST_BLUETOOTH_PERMISSION`、`SELF_HEAL_ACCESSIBILITY` 超限及 `SecurityException` 回退、`AgentSettingsActivity` 焦点定位、真实 `OfflineTtsEngine` / `AndroidTtsHealthProbe` 链路及无条件排序断言现已全部补齐并实测通过，无残留假绿或条件跳过断言。
    - Round 1 的 `t054_gen_f001`、`t054_gen_f002`、`t054_gen_f004`、`t054_gen_f005` 经全量 `git diff d2114f26f61f03b4ec16ccecb0045cc713fcb6b2` 复核确认保持消除，无回归。
- 本轮新发现：0 条（全量 7 视角复审：规格合规与 AC 打勾复核、实现正确性、安全、契约·类型·Breaking、性能与资源、架构与可维护性、健壮性与可观测、测试可信与覆盖、文档/配置一致性均未发现新问题）。
- 未进表的提示：`MainActivity.kt` 共 675 行，后续可在不改变对外行为的前提下将就绪编排进一步抽离至独立控制器；本轮独立重跑门禁与测试结果：`ReadinessCheckupTest`（`--rerun-tasks`）14 tests 全部通过（0 failed / 0 skipped，`10.005s`）、`:app:testDebugUnitTest --rerun-tasks` 47 个测试文件共 263 tests 全部通过（0 failed / 0 skipped）、`:app:lintDebug --rerun-tasks` 0 errors / 52 warnings、`:testapp:testDebugUnitTest --rerun-tasks` 3 个测试文件共 19 tests 全部通过（0 failed / 0 skipped）、`assembleDebug` 与 `:testapp:processReleaseMainManifest` 通过、`python3 -m py_compile` 与 `pytest tests/unit -q`（513 passed）通过、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）通过。
- 总体判断：Round 2 阻塞项 `t054_gen_f006`、`minor` 项 `t054_gen_f007` 与历史 `t054_gen_f003` 均已彻底消除，全量 diff 经独立复验无未解决 `critical` / `important` 缺陷且全部 AC 真实有效，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查 `activity_main.xml` 四灯视图、`MainActivity.kt:174-208, 474-499` 状态流/生命周期收集与渲染逻辑，并重跑 `ReadinessCheckupTest`（含无障碍绑定、配置保存、蓝牙权限授予、外设连断回落）确认四项状态灯即时同步更新。
- AC-002：TICK-VALID，re_verified。已核查 `readiness_checkup.kt:114-508` 的全量异常识别、异常置顶排序、通俗原因与 `t050` 配对窗映射、修复动作路由及 `agent_config.kt:27-33` VLM/ASR 校验隔离，重跑 `ReadinessCheckupTest` 诊断与隔离用例全部通过。
- AC-003：TICK-VALID，re_verified。已核查 `MainActivity.kt:65-129, 284-330, 532-658`、`readiness_actions.kt:39-73, 158-210` 及 `AgentSettingsActivity.kt:326-338`，并重跑 `ReadinessCheckupTest` 验证自愈及回退、SDK 33 通知与蓝牙权限永久拒绝回退、`RECONNECT_PERIPHERAL` 异步重连全链路、`AndroidTtsHealthProbe` / `OfflineTtsEngine` 试播与销毁抑制、设置焦点定位及受阻高亮引导全部通过。

coverage = 3 / 3

verdict: PASS
