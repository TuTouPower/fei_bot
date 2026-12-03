# Task review t041（reviewer_focus: 代码）

- task：`t041_app_standalone_ondemand_capture`
- spec：`docs/tasks/t041_app_standalone_ondemand_capture/task.md`
- diff_anchor：`e8e8a93f93f8823d4de4cbf55cf92686960966fc`
- target：`git diff e8e8a93f93f8823d4de4cbf55cf92686960966fc`
- round：1
- reviewed_at：2026-12-03T08:28:08+08:00

reviewed_scope: 19c8308dec8a8bcf

## Findings

### t041_code_f001 - `FLAG_SECURE` 防截屏受保护状态在 `LocalAgentRuntime` 主循环中永不可达，误报为 `blocked_stale` 且无风险提示

- 严重度：important
- 锚点：AC-002（spec 范围要求窗口观察器读取当前活动窗口的防截屏受保护状态并在受保护窗口暂停通知用户）；行为缺陷：前台处于 `FLAG_SECURE` 受保护界面时，任务静默以 `blocked_stale`（"无可用屏幕帧"）退出，不会触发 `RiskGuard` 的 `STATUS_BLOCKED_RISK` 与用户暂停提示
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:158-169`、`src/app/src/main/java/com/aifei/agent/service/on_demand_capture.kt:79-82`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:81-87,147-148`
- 问题：`StandaloneAgentHost.startGoal()` 为每次任务新建 `OnDemandFrameSource`（初始 `lastFrameSecure = false`），并将 `secureFrameProvider = { frameSource.lastFrameSecure }` 注入 `AccessibilityUiObserver`。但在 `LocalAgentRuntime.run()` 中，每步先调用 `observer.snapshot()`（此时尚未截图，`lastFrameSecure` 必为 `false`），随后才调用 `frames.latest()`；当 `captureOnDemandShot()` 收到 `ERROR_TAKE_SCREENSHOT_SECURE_WINDOW (6)` 返回 `CaptureShotResult.SecureBlocked` 时，`OnDemandFrameSource` 将 `lastFrameSecure = true` 并返回 `null`，`LocalAgentRuntime` 在第 87 行立即 `return RunResult(STATUS_BLOCKED_STALE, ..., blockedReason = "无可用屏幕帧")`（不调用 `feedback.notify()` 也不再调用 `observer.snapshot()`）。动作执行后切入受保护页面时第 147-148 行 `frames.waitNewerThan()` 返回 `null` 同样直接返回 `STATUS_BLOCKED_STALE`。结果 `secureFrameProvider` 在真实运行循环中永远读不到 `true`。
- 建议：在 `LocalAgentRuntime.run()` 中，当 `frames.latest()` 或 `frames.waitNewerThan()` 返回 `null` 时，先复查一次 `observer.snapshot()` 并经 `RiskGuard.reason(...)` 判定：若命中 `secureFrame`（或 `locked`），调用 `feedback.notify("检测到$it，已暂停，请本人操作")` 并返回 `STATUS_BLOCKED_RISK`；否则再返回 `STATUS_BLOCKED_STALE`。

### t041_code_f002 - Android 12+ 缺失 `BLUETOOTH_CONNECT` 运行时权限申请，且 `connectPeripheral()` 静默吞掉 `SecurityException` 与鉴权异常

- 严重度：important
- 锚点：AC-003（设置页查看外设连接态、保存鉴权配置并切换板载唤醒词）；行为缺陷：在 `targetSdk = 35` 的 Android 12+ 真机脱离电脑安装后，点击「连接外设并读取唤醒词」因未申请 `BLUETOOTH_CONNECT` 运行时权限触发 `SecurityException` 且被吞掉，永远误报「请先在系统蓝牙中配对」，填错口令时的鉴权失败也被吞成同一条误导提示
- 位置：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:130-139`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:86-105`
- 问题：`src/app/build.gradle.kts:13` 设置 `targetSdk = 35`，`AndroidManifest.xml:7` 声明了 `BLUETOOTH_CONNECT`，但整个 `src/app/src/main/` 没有任何代码在 API 31+ 检查或向用户请求 `Manifest.permission.BLUETOOTH_CONNECT` 运行时权限（此前 `BleDeviceDiscovery` / `BleGattTransport` 用 `@SuppressLint("MissingPermission")` 屏蔽了 lint 告警）。生产入口 `AgentSettingsActivity` 点击 `btnConnectPeripheral` 直接调用 `StandaloneAgentHost.connectPeripheral()` -> `BleDeviceDiscovery.bondedCandidates()` -> `BluetoothAdapter.bondedDevices`，在无 `adb pm grant` 的正常安装设备上必然抛 `SecurityException`。同时 `standalone_agent_host.kt:93` 使用 `runCatching { newSession.connect() }.getOrDefault(false)` 吞掉一切异常（含 `SecurityException` 与口令错误触发的 `HidLinkException("BLE 鉴权失败")`），无任何日志记录，并统一覆盖为误导性文案「请先在系统蓝牙中配对 AI Fei Bluetooth HID 并确保外设上电」。
- 建议：在 `AgentSettingsActivity`（及 `MainActivity` 发起任务自动连接外设前）在 `Build.VERSION.SDK_INT >= Build.VERSION_CODES.S` 时通过 `ActivityResultContracts.RequestPermission()` 申请 `Manifest.permission.BLUETOOTH_CONNECT`；在 `StandaloneAgentHost.connectPeripheral()` 中区分捕获 `SecurityException`（提示授予蓝牙/附近设备权限）与 `HidLinkException`（透出真实鉴权或链路错误并通过 `Log.w` 记录），不得用 `.getOrDefault(false)` 吞错。

### t041_code_f003 - 急停与停止待命入口在 Android 主线程 / `BroadcastReceiver` 同步执行阻塞 BLE GATT I/O（最长 32 秒），存在 ANR 风险

- 严重度：important
- 锚点：AC-003；行为缺陷：外设掉电、超出蓝牙距离或 GATT 链路假死时，点击通知栏「急停释放」「暂停/停止待命」或页面「急停」按钮将在主线程同步阻塞 8–32 秒触发 ANR，并阻塞 `StopSharingReceiver` 退出待命与关闭通知
- 位置：`src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:74-86`、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:179-182`、`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:90-98,109-112`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:201-206,268-274`
- 问题：`HardStopReceiver.onReceive()`、`StopSharingReceiver.onReceive()` 以及 `MainActivity` / `AgentSettingsActivity` 的按钮点击回调均运行在 Android 主线程，直接同步调用 `AgentStopHub.hardStop()` / `StandaloneAgentHost.hardStop()`。`AgentStopHub.hardStop()` 同步调用 `hid.releaseAll()` -> `StandaloneAgentHost.releasePeripheral()` -> `BleHidClient.emergencyStop()` -> `BleGattTransport.writeEmergency()` -> `exchange()`；在 `ble_gatt_transport.kt:289-297` 中 `exchange()` 最多重试 2 轮，每轮包含 `writeAck.await(8_000L)` 与 `slot.lines.poll(8_000L)`，最坏在主线程同步阻塞 32 秒（远超界面 5 秒、广播 10 秒 ANR 阈值）。且 `StopSharingReceiver` 需等 `AgentStopHub.hardStop()` 返回后才调用 `stopSharing()` 与 `hide()`。
- 建议：保持 `HardStopController.trigger()` 同步立即取消在途请求，将 `releasePeripheral()` 中的 `activeClient.emergencyStop()` 派发至独立高优先级后台线程/IO 协程执行（并防止重复排队）；在 `StopSharingReceiver` / `HardStopReceiver` 中使用 `goAsync()` 异步完成外设复位并在 `StopSharingReceiver` 立即执行 `stopSharing()` 与 `hide()`。

### t041_code_f004 - `StandaloneAgentHost.startGoal()` 丢弃 `RunResult` 且无异常捕获，任务受阻时界面永久卡在「执行中」，非法配置等运行异常将导致进程崩溃

- 严重度：important
- 锚点：行为缺陷（异常路径与失败状态不一致）：本地任务因外设未连接、无可用帧、模型未返回动作等原因失败时，界面状态永久停留「执行中：$goal」；输入非 http/https 的 `vlmBaseUrl` 等导致运行时异常时，未捕获异常从 `Dispatchers.IO` 协程逃逸导致 App 崩溃
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:153-198`、`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:20-27`
- 问题：`LocalAgentRuntime.run()` 在 `STATUS_BLOCKED_STALE`、`STATUS_BLOCKED_DECISION`、`STATUS_BLOCKED_EXECUTION`（例如外设未连接返回 `"外设未连接，无法执行指针操作"`）与 `STATUS_STOPPED` 路径上均直接返回 `RunResult` 而不调用 `feedback.notify()`（见 `local_agent_runtime.kt:87,109,119,128,143,148,157`）。而 `StandaloneAgentHost.startGoal()` 在第 183-184 行先将状态置为 `"执行中：$goal"`，第 194 行调用 `controller.runGoalBlocking(goal)` 却完全丢弃返回值，导致任务已终止但界面永远显示「执行中」，用户无从得知失败原因。此外，`AgentConfig.validationError()` 未校验 `vlmBaseUrl` 协议头，`VlmClient.kt:30` 的 OkHttp `Request.Builder().url(...)` 会对非法 URL 抛 `IllegalArgumentException`（不在 `VlmClient` 的 `catch (IOException)` 范围内），而 `startGoal()` 协程仅有 `try ... finally` 无 `catch`，异常直接冒泡至未捕获异常处理器崩溃进程。
- 建议：在 `StandaloneAgentHost.startGoal()` 中接收 `val result = controller.runGoalBlocking(goal)`，对未通过 `feedback.notify()` 汇报终态的结果（含 `blockedReason`）同步回写 `taskStatusFlow` 与 `onStatus`；同时添加 `catch (e: Exception)` 记录日志并向 UI 反馈可读错误，并在 `AgentConfig.validationError()` 中校验 `vlmBaseUrl` 须以 `http://` 或 `https://` 开头。

### t041_code_f005 - `MainActivity.btnShare` 点击逻辑检查 `state.sharing` 而非 `StandbyMode.MAC_SHARE`，独立待命下点击「开始共享画面」会错误停止待命

- 严重度：important
- 锚点：行为缺陷（状态机错位，影响 spec 非范围要求的「保留开发调试电脑共享画面开关」）：已导入电脑配对文件且当前处于 `StandbyMode.STANDALONE` 时，界面按钮显示「开始共享画面」，点击后反而执行 `stopSharing()` 停止独立待命而非开启画面共享
- 位置：`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:113-119,308-309`
- 问题：`AiFeiAccessibilityService.startStandaloneStandby()`（`AiFeiAccessibilityService.kt:110-111`）将 `sharing = true` 且 `standbyMode = StandbyMode.STANDALONE`。`MainActivity.render()` 第 309 行按 `state.standbyMode == StandbyMode.MAC_SHARE` 渲染按钮文案，因此在 `STANDALONE` 模式下 `btnShare` 可点击且文案为「开始共享画面」。但第 114 行点击监听器却写成 `if (AiFeiAccessibilityService.state.value.sharing)`，导致点击「开始共享画面」时误走 `stopSharing()` 分支，既未开启共享又停掉了独立待命。
- 建议：将 `MainActivity.kt:114` 条件改为 `if (AiFeiAccessibilityService.state.value.standbyMode == StandbyMode.MAC_SHARE)`，与第 92 行和第 309 行保持一致。

### t041_code_f006 - 并发状态覆写与旧会话自动重连泄漏：`MutableStateFlow` 非原子读改写及 `closeSessionLocked()` 未阻断旧 `BleBridgeSession.autoReconnect()`

- 严重度：important
- 锚点：行为缺陷（并发竞态与资源泄漏）：截图回调与停止待命并发时可把 `SharingState` 覆写回待命中；外设断连自动重连期间执行断开或重新连接，旧 `BleBridgeSession` 重连线程会建立泄漏的僵尸 GATT 连接并覆写当前外设状态
- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:140`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:90-92,113,123-125,208-231,305-311`
- 问题：
    1. `AiFeiAccessibilityService.captureOnDemandShot()` 的 `onSuccess` 运行在 `screenshotExecutor` 后台线程，第 140 行以非原子读改写 `status.value = status.value.copy(onDemandCaptures = count)` 更新状态；若主线程并发执行 `stopSharing()` 将状态置为 `sharing = false, standbyMode = NONE`，后台线程随后写回旧快照的 `copy(...)` 会将状态错误恢复为 `sharing = true, standbyMode = STANDALONE`。`StandaloneAgentHost` 的 `peripheralFlow.value = peripheralFlow.value.copy(...)` 同样在 BLE 回调线程与 IO 线程间存在并发覆写。
    2. `StandaloneAgentHost.closeSessionLocked()`（第 305-311 行）仅调用 `transport?.close()` 并将字段置空，既未清空 `transport.onDisconnected` 也未终止已由断连触发的旧 `BleBridgeSession.autoReconnect()` 后台线程（`ble_bridge_session.kt:44-61` 最多休眠 3 轮 × 1s 后重新调用 `transport.connect(device)`）。当用户手动断开（`disconnectPeripheral()`）或发起新连接（`connectPeripheral()`）时，旧 `autoReconnect()` 线程醒来后仍会用旧 `transport` 建连（僵尸 GATT 泄漏），并通过 `handleLinkTransition()` 将 `peripheralFlow` 改为「外设已自动重连」或「外设已断开（reconnect_failed）」，破坏新会话或已断开状态。
- 建议：
    1. `AiFeiAccessibilityService.kt:140` 与 `StandaloneAgentHost` 中的增量更新一律改用 `kotlinx.coroutines.flow.update { ... }` 原子 CAS 更新。
    2. 为 `BleBridgeSession` 增加 `close()` / `cancelled` 标志以中止 `autoReconnect()` 循环并在 `closeSessionLocked()` 中调用，同时在 `handleLinkTransition` 校验事件所属 `session === this.session` 再更新 `peripheralFlow`。

### t041_code_f007 - `StandaloneAgentHost.launchTarget()` 未校验包名白名单与 URI Scheme，允许 VLM 输出直接拉起任意第三方应用或任意 `ACTION_VIEW` URI

- 严重度：important
- 锚点：安全边界与不变量违背（输入未校验即执行，偏离当前 `AgentPackages` 放行清单与 `standalone_voice_assistant.md` 隔离约束）：受页面内容诱导的 VLM 返回任意第三方包名或 `alipays://` / `weixin://` / `https://` 等 URI 时，端侧直接 `startActivity` 拉起外部目标
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:294-303`、`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:136`
- 问题：`LocalAgentRuntime.kt:136` 在执行 `AgentAction.Launch(packageName)` 前调用 `RiskGuard.reason(after.copy(suspiciousText = textOf(action)))`，其中 `after.allowedPackage` 校验的是**当前前台包名**而非 `action.packageName`，`suspiciousText` 也仅匹配 5 个中文高风险词。随后 `StandaloneAgentHost.launchTarget()` 对任意包含 `://` 的字符串直接构造 `Intent(Intent.ACTION_VIEW, Uri.parse(target))` 并 `startActivity`，对包名直接 `getLaunchIntentForPackage(target)` 并 `startActivity`，完全未校验 `AgentPackages.isAllowed(target)` 或限制 URI 仅允许 `aifei://`（对比 `IntentFastPath` 仅放行 `aifei://\S+`、`AccessibilityUiObserver` 仍以 `AgentPackages::isAllowed` 为当前围栏，日常/测试双模式切换属于 `t042`）。
- 建议：在 `launchTarget()`（或 `LocalAgentRuntime` 执行 `AgentAction.Launch` 前）对包名校验 `AgentPackages.isAllowed(target)`，对深链仅放行预期 scheme（如 `aifei://`，并校验解析后的目标包也在允许清单内），拒绝非预期 scheme 与非允许包并返回 `false`。

### t041_code_f008 - `AgentSettingsActivity.renderPeripheral()` 的已保存唤醒词回退逻辑为死分支，冷启动会重置并可能覆盖用户保存的唤醒词

- 严重度：minor
- 锚点：行为缺陷：未连接外设时重新进入设置页，下拉框总是回到默认第 0 项 `"nihaoxiaozhi"` 而忽略本地已保存的 `config.wakeWord`，随后点「保存设置」会将其覆盖回 `"nihaoxiaozhi"`
- 位置：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:110-114,167`、`src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt:17`
- 问题：`PeripheralStatusSnapshot.activeWakeWord` 默认值为 `DEFAULT_WAKE_WORDS.first()`（`"nihaoxiaozhi"`，永不为空白），导致 `AgentSettingsActivity.kt:110` 的 `snap.activeWakeWord.ifBlank { store.loadConfig().wakeWord }` 永远取到 `"nihaoxiaozhi"`，`store.loadConfig().wakeWord` 分支永远不会执行。用户重启 App 后在未连接外设状态下打开设置页修改模型参数并点击「保存设置」，第 167 行会把 `wakeWord` 静默覆盖为 `"nihaoxiaozhi"`。
- 建议：未连接时将 `PeripheralStatusSnapshot.activeWakeWord` 默认为空字符串 `""`，或在 `renderPeripheral()` 中改为 `val desired = if (snap.connected && snap.activeWakeWord.isNotBlank()) snap.activeWakeWord else store.loadConfig().wakeWord`。

### t041_code_f009 - `OnDemandFrameSource.sleepInterruptibly()` 未做分段或急停唤醒，限频退避期间急停无法及时中断睡眠

- 严重度：minor
- 锚点：健壮性与命名契约不一致：收到限频码 `3` 进入 400–1100ms 退避睡眠期间触发急停，工作线程仍阻塞完整个 `Thread.sleep(ms)` 周期
- 位置：`src/app/src/main/java/com/aifei/agent/service/on_demand_capture.kt:108-111`
- 问题：`sleepInterruptibly(ms: Long)` 仅在睡眠前检查一次 `stop.isStopped()`，随后直接执行 `sleeper(ms)`（默认 `Thread.sleep(ms)`），既未像 `PeripheralActuator.waitCancellably()` 那样按短片（如 50–100ms）切分轮询 `stop.isStopped()`，也未向 `HardStopController` 注册中断回调，命名与实际不可中断睡眠不符。
- 建议：按短时间片循环检查 `stop.isStopped()`（或基于 `CountDownLatch` 注册到 `HardStopController` 唤醒），确保急停时立即结束退避等待。

## 结论

- 本轮新发现：9 条（critical 0 / important 7 / minor 2）
- 未进表的提示：
    - 文件大小：本次 diff 触及的 21 个实现与资源文件均低于 400 行阈值（最大为 `AiFeiAccessibilityService.kt` 362 行、`BleHidDebugReceiver.kt` 341 行、`MainActivity.kt` 321 行、`standalone_agent_host.kt` 317 行），无文件过大命中。
    - 圈复杂度：无函数达到 ≥ 15 的 finding 阈值；以下函数近似 CC ≥ 10，建议后续简化分支：`OnDemandFrameSource.captureWithPacing()`（~14）、`MainActivity.render()`（~11）；`PeripheralActuator.dispatchAction()` 为单层动作分发 `when` 表，按规则排除。
    - 死导出与轻度冗余：`StandaloneAgentHost.taskStatus`（`standalone_agent_host.kt:47`）与 `StandaloneAgentHost.refreshWakeWords()`（`standalone_agent_host.kt:108`）在 `src/app/src/main/` 零生产调用；`AiFeiAccessibilityService.captureOnDemandShot()`（`AiFeiAccessibilityService.kt:130`）复用 `captureFromScreenshot()` 时额外计算了未使用的 32×32 `FrameFingerprint`。
    - 7 视角覆盖确认：已逐一核查安全（`f007`、Keystore 加密存储 `hidToken`、无 `canPerformGestures` 红线、`exported="false"` 广播接收器、无敏感日志）、正确性（`f001`/`f004`/`f005`/`f006`/`f008`）、契约与协议兼容（已核对固件 `wake_list`/`wake_set`/`back`/`homescreen` 协议一致）、性能与资源（`f003`/`f006`、Bitmap 释放无泄漏）、架构与可维护性（文件行数/CC/未用导出）、健壮性与可观测（`f002`/`f004`/`f009`）、文档与规格一致性（无遗留 `UNVERIFIED-*` 标记，`docs/blueprint/*` 与 `d005` 已同步）。
- 总体判断：存在 7 条未解决的 important 级实现缺陷（含 `FLAG_SECURE` 观察不可达、Android 12+ 缺蓝牙权限请求与吞错、主线程阻塞 BLE I/O、任务受阻状态卡死与未捕获崩溃、开发共享按钮状态错位、并发状态覆写与旧会话重连泄漏、未校验外部拉起目标），且 AC-002 与 AC-003 存在实现层打勾失效，判定 FAIL。
- 系统性 follow-up：无（日常/测试双模式风控策略已由现有 `t042` 覆盖，其余问题均属本 task 新增代码范围）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `MainActivity.kt:90-98,151-235`、`AiFeiAccessibilityService.kt:102-117` 与 `sharing_notification.kt:25-43,74-80`，免电脑配对文件且不依赖 Wi-Fi 即可经主界面或 NFC/USB 唤醒进入 `StandbyMode.STANDALONE`，通知栏提供一键暂停/停止待命入口。
- AC-002：TICK-VOID，re_verified。空闲零截图轮询逻辑在 `AiFeiAccessibilityService.startStandaloneStandby()` 已实现，但 `t041_code_f001` 证实 `AccessibilityUiObserver` 的 `FLAG_SECURE` 受保护状态在 `LocalAgentRuntime.run()` 主循环中因先读快照后取帧且 `null` 帧直接返回 `STATUS_BLOCKED_STALE` 而永不可达，未完整满足窗口观察快照语义。
- AC-003：TICK-VOID，re_verified。`t041_code_f002` 证实 `AgentSettingsActivity` 在 `targetSdk = 35` 下缺失 `BLUETOOTH_CONNECT` 运行时权限申请且 `StandaloneAgentHost.connectPeripheral()` 静默吞掉 `SecurityException` 与鉴权异常，脱离 `adb pm grant` 无法在设置页连接外设或切换唤醒词；且 `t041_code_f003` 证实设置页与通知栏急停在主线程同步执行最长 32s 阻塞 BLE I/O。
- AC-004：TICK-VALID，trust_prior。真机脱离电脑与单板外设端到端行为依赖 `progress.md` 魅族 20 实测记录，无法在代码审阅侧离线重跑硬件验证（注：实测经 debug 广播 `exec:standalone_demo` 绕过了 `StandaloneAgentHost.startGoal()` 与 `BLUETOOTH_CONNECT` 权限流程，修复上述阻塞项后应复测真机生产入口）。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T08:53:22+08:00)

- round：2
- reviewed_at：2026-12-03T08:53:22+08:00

reviewed_scope: 08ef6efbe4cffb87

### Findings

#### t041_code_f010 - `BleBridgeSession.close()` 中断重连线程会触发未捕获 `InterruptedException` / `HidLinkException` 导致进程崩溃与 GATT 泄漏，且旧会话仍可竞态覆写外设状态

- 严重度：important
- 锚点：行为缺陷（并发崩溃、资源泄漏与状态一致性，同时属 `t041_code_f006` 第二部分修不彻底并引入新崩溃路径）：外设短暂断连进入 `autoReconnect()` 期间，用户在设置页重新点击「连接外设」或触发断开（`connectPeripheral()` / `disconnectPeripheral()`）时，`BleBridgeSession.close()` 中断重连线程将抛出未捕获异常杀掉 App 进程并泄漏 `BluetoothGatt`；旧会话在 `client.connect()` 后仍无关闭态与会话身份校验，可覆写当前 `peripheralFlow` 状态
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:52-87`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:238-248,289-297,324`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:108-113,207-212,294-303`
- 问题：
    1. `BleBridgeSession.close()`（第 55 行）新增 `reconnectThread?.interrupt()` 与 `runCatching { client.close() }`（第 57 行），但 `autoReconnect()` 仅在 `Thread.sleep(...)`（第 66-70 行）捕获了 `InterruptedException`，未保护实际耗时最长的 `transport.connect(device)`（第 73 行，阻塞于 `ble_gatt_transport.kt:243` 的 `ready.await(12_000L)`）与 `client.connect()`（第 79 行，阻塞于 `ble_gatt_transport.kt:291,324` 的 `writeAck.await(8_000L)` / `slot.lines.poll(8_000L)`）。当 `close()` 在 `transport.connect(device)` 阻塞期间中断线程时，`InterruptedException` 直接跳过 `ble_gatt_transport.kt:246` 的 `close()` 清理（泄漏已打开的 `BluetoothGatt`）并逃逸 `autoReconnect()` 线程；当 `close()` 在 `client.connect()` 期间执行时，`reconnectThread.interrupt()` 或 `client.close()` -> `transport.close()` 会抛出未捕获的 `InterruptedException` 或 `HidLinkException("GATT 链路已断开")`（第 79 行本身也无 `try/catch`，瞬断同样直接逃逸）。在 Android ART 下，守护线程未捕获异常会触发默认未捕获异常处理器导致 App 进程崩溃。
    2. `ble_bridge_session.kt:79-80` 在耗时的 `client.connect()` 返回后未复查 `closed.get()` 即调用 `onStateChanged("reconnected")`，且 `StandaloneAgentHost` 第 111-113 行及 `handleLinkTransition(state)`（第 294-303 行）未校验回调所属会话 `newSession === this.session`；当旧会话在 `closeSessionLocked()` 并发执行期间刚越过第 24 行或第 79 行时，仍可将 `peripheralFlow` 覆写为 `"外设已自动重连"` 或 `"外设已断开（disconnected）"`。
- 建议：
    1. 在 `BleGattTransport.connect()` 中捕获 `InterruptedException`（恢复线程中断标志、调用 `close()` 释放 `BluetoothGatt` 并返回 `false`）；在 `BleBridgeSession.autoReconnect()` 中为 `transport.connect(device)` 与 `client.connect()` 添加异常处理：捕获 `InterruptedException` 时立即关闭 `transport` 并退出线程；捕获 `HidLinkException` / `SecurityException` / `Exception` 时若 `closed.get()` 则清理退出，否则继续后续重连轮次并最终按未关闭状态回调 `reconnect_failed`。
    2. 在 `ble_bridge_session.kt:80` 调用 `onStateChanged("reconnected")` 前再次检查 `if (closed.get()) { runCatching { client.close() }; return@Thread }`；并在 `StandaloneAgentHost.handleLinkTransition(origin: BleBridgeSession, state: String)` 中校验 `synchronized(lock) { if (session !== origin) return }` 后再更新 `peripheralFlow`。

#### t041_code_f011 - 截图或节拍等待期间触发急停时 `LocalAgentRuntime` 误判为 `blocked_stale` 并覆写急停状态

- 严重度：minor
- 锚点：行为缺陷（状态机终态分类与历史记录不准确）：任务在 `OnDemandFrameSource` 360ms 节拍/退避等待或截图期间触发急停时，界面与历史记录显示 `blocked_stale`（"执行后无新帧回读" / "无可用屏幕帧"）而非 `stopped`（"任务已急停中止"）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:86-92,152-158`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:185-190`
- 问题：`OnDemandFrameSource.captureWithPacing()` 在 `stop.isStopped()` 为 `true` 时立即返回 `null`，但 `LocalAgentRuntime.run()` 第 86-92 行和第 152-158 行拿到 `null` 后只复查 `RiskGuard.reason(observer.snapshot())`，未优先检查 `stop.isStopped()`，直接返回 `STATUS_BLOCKED_STALE`；随后 `StandaloneAgentHost.startGoal()` 第 188 行会将 `hardStop()` 写入的 `"已急停并释放外设"` 覆写为 `"任务中止（blocked_stale）：执行后无新帧回读"`，并在任务历史中记为 `blocked_stale`。
- 建议：在 `LocalAgentRuntime.run()` 第 86 行与第 152 行的 `?: run { ... }` 开头优先判断 `if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)`。

### 结论

- 前轮 finding 复核（Round 1 共 9 条）：
    - `t041_code_f001`：**已消除**。`local_agent_runtime.kt:86-92,152-158` 在 `frames.latest()` 与 `frames.waitNewerThan()` 返回 `null` 时复查 `RiskGuard.reason(observer.snapshot())`，命中 `FLAG_SECURE` 时触发 `feedback.notify()` 并返回 `STATUS_BLOCKED_RISK`。
    - `t041_code_f002`：**已消除**。`AgentSettingsActivity.kt:69-83,165-172` 与 `MainActivity.kt:53-62,117-124,296-298` 已在 API 31+ 申请 `BLUETOOTH_CONNECT` 运行时权限；`standalone_agent_host.kt:114-122` 已区分捕获 `SecurityException`、`HidLinkException` 与一般异常并透出真实错误文案。
    - `t041_code_f003`：**已消除**。`standalone_agent_host.kt:338-350` 在主线程执行 `releasePeripheral()` 时将 `activeClient.emergencyStop()` 派发至后台 `emergencyExecutor`；`sharing_notification.kt:79-107` 在 `StopSharingReceiver` 先立即停止待命并隐藏通知，并经 `goAsync()` + `receiverStopExecutor` 异步执行 `AgentStopHub.hardStop()`。
    - `t041_code_f004`：**已消除**。`standalone_agent_host.kt:184-196` 已消费 `RunResult` 同步回写失败/中止终态并新增 `catch (e: Exception)` 兜底；`agent_config.kt:22-23,31-34` 已校验 `vlmBaseUrl` / `asrBaseUrl` 必须为 `http://` 或 `https://`。
    - `t041_code_f005`：**已消除**。`MainActivity.kt:130-136` 已改为判断 `state.standbyMode == StandbyMode.MAC_SHARE`，独立待命状态下点击「开始共享画面」可正常切换至 `MAC_SHARE`。
    - `t041_code_f006`：**修不彻底**。第一部分（`MutableStateFlow` 原子更新）已在 `AiFeiAccessibilityService.kt:134,156,336` 与 `standalone_agent_host.kt:392-397` 改用 `.update { ... }` 消除；第二部分虽新增 `BleBridgeSession.close()`，但 `reconnectThread?.interrupt()` 引入未捕获 `InterruptedException` / `HidLinkException` 崩溃与 `BluetoothGatt` 泄漏，且 `client.connect()` 后及 `handleLinkTransition()` 仍缺关闭态与会话身份校验，合并追踪至 `t041_code_f010`。
    - `t041_code_f007`：**已消除**。`standalone_agent_host.kt:42-53,370-382` 新增 `isLaunchTargetAllowed()`，严格校验深链仅放行 `aifei://`、包名仅放行 `AgentPackages.isAllowed()` 清单。
    - `t041_code_f008`：**已消除**。`AgentSettingsActivity.kt:130-138` 在未连接外设时优先回显 `store.loadConfig().wakeWord`，不再因默认值覆写本地已保存唤醒词。
    - `t041_code_f009`：**已消除**。`on_demand_capture.kt:108-115` 已按 `50ms` 分片休眠并循环检测 `stop.isStopped()`。
- 本轮新发现：2 条（critical 0 / important 1 / minor 1），另前轮 `t041_code_f006` 第二部分修不彻底并合入 `t041_code_f010`。
- 未进表的提示：
    - 文件大小：本次 diff 触及的实现源码文件均低于 400 行阈值（最大 `standalone_agent_host.kt` 398 行、`AiFeiAccessibilityService.kt` 381 行、`MainActivity.kt` 348 行、`BleHidDebugReceiver.kt` 341 行）。
    - 圈复杂度：无函数达到 ≥ 15 阈值；`OnDemandFrameSource.captureWithPacing()`（~14）、`MainActivity.render()`（~11）建议后续简化分支。
    - 轻度细节观察：`standalone_agent_host.kt:116-122` 捕获蓝牙异常后未写 `Log.w`；`standalone_agent_host.kt:373-376` 的 `launchTarget()` 构造 `Intent` 时未复用 `target.trim()`；`sharing_notification.kt:99,105` 若在 `goAsync()` 前先同步触发 `AgentStopHub.controller().trigger()`，可避免前一次慢 BLE 复位排队拖延取消在途请求；`AiFeiAccessibilityService.kt:120` 的 `onDemandShotHook` 属于生产类测试接缝；`AgentSettingsActivity.kt:123` 未连接时状态文案仍拼接默认 `snap.activeWakeWord` 而非本地已保存唤醒词。
    - 7 视角覆盖确认：已逐一复核安全（`isLaunchTargetAllowed`、`BLUETOOTH_CONNECT` 权限、Keystore、无 `canPerformGestures`）、正确性（`t041_code_f010`/`f011`、`FLAG_SECURE` 闭环、状态机切换）、契约与协议兼容、性能与资源（`BluetoothGatt` 泄漏风险、主线程非阻塞急停）、架构与可维护性、健壮性与可观测、文档与规格一致性。
- 总体判断：Round 1 的 9 条 finding 中 8 条已彻底消除，但 `t041_code_f006` 第二部分修不彻底并在 `BleBridgeSession.close()` / `autoReconnect()` 引入 1 条新的 important 级并发崩溃、GATT 泄漏与旧会话状态覆写缺陷（`t041_code_f010`），判定 FAIL。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `MainActivity.kt:102-110,168-254`、`AiFeiAccessibilityService.kt:103-118` 与 `sharing_notification.kt:26-44,95-101`，免电脑配对文件且不依赖 Wi-Fi 即可经主界面或 NFC/USB 唤醒进入独立待命，通知栏支持即时停止与隐藏。
- AC-002：TICK-VALID，re_verified。核查 `AiFeiAccessibilityService.kt:103-182`、`on_demand_capture.kt:28-115`、`accessibility_ui_observer.kt:29-167` 与 `local_agent_runtime.kt:86-92,152-158`，独立待命空闲期零截图轮询，任务期按步实时取帧并读取窗口快照，`FLAG_SECURE` 受保护状态现已在取帧返回 `null` 后复查并触发 `STATUS_BLOCKED_RISK` 暂停通知。
- AC-003：TICK-VALID，re_verified。核查 `standalone_agent_host.kt:82-206,305-368`、`AgentSettingsActivity.kt:69-215`、`MainActivity.kt:53-62,111-129` 与 `sharing_notification.kt:79-107`，生产入口已完成真实蓝牙执行器、免键盘文字输入路由器与全局急停绑定，API 31+ 蓝牙权限申请、鉴权错误透出、唤醒词保存/切换与非阻塞急停均已实现（重连期间并发关闭的崩溃缺陷独立记为 `t041_code_f010` 阻断）。
- AC-004：TICK-VALID，trust_prior。真机脱离电脑与单板外设端到端行为依赖 `progress.md` 魅族 20 实测记录，无法在代码审阅侧离线重跑硬件验证。

coverage = 3 / 4

verdict: FAIL

## Round 3 (2026-12-03T09:09:51+08:00)

- round：3
- reviewed_at：2026-12-03T09:09:51+08:00

reviewed_scope: 19137c59ca317a7d

### Findings

无（本轮未发现新的 critical / important / minor 代码缺陷）。

### 结论

- 前轮 finding 复核（Round 2 共 2 条，及 Round 1 遗留项 `t041_code_f006` 第二部分）：
    - `t041_code_f010`（含 `t041_code_f006` 第二部分）：**已消除**。核查 `src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:238-252`，`BleGattTransport.connect()` 已捕获 `InterruptedException`（恢复中断标志、返回 `false` 并统一调用 `close()` 释放 `BluetoothGatt`）；核查 `src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:52-111`，`autoReconnect()` 已为 `transport.connect(device)` 与 `client.connect()` 包裹 `InterruptedException` 与 `Exception` 异常保护并在两个耗时边界后复查 `closed.get()` 清理退出；核查 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:102-106,277-290`，`handleLinkTransition(origin, state)` 已在 `synchronized(lock)` 内校验 `session !== origin`，彻底消除并发崩溃、GATT 泄漏与旧会话状态覆写。
    - `t041_code_f011`：**已消除**。核查 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:86-93,153-160`，`frames.latest()` 与 `frames.waitNewerThan()` 返回 `null` 时均已优先检查 `if (stop.isStopped()) return RunResult(STATUS_STOPPED, executed.size, actions = executed)`，急停终态与历史记录不再误判为 `blocked_stale`。
- 本轮新发现：0 条（critical 0 / important 0 / minor 0）。
- 未进表的提示：
    - 文件大小：本次 diff 触及的全部 20 个实现源码文件均低于 400 行阈值（最大为 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt` 386 行、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 381 行、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt` 351 行、`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt` 348 行、`src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt` 341 行）。
    - 圈复杂度：无函数达到 ≥ 15 阈值；`OnDemandFrameSource.captureWithPacing()`（~14）、`MainActivity.render()`（~11）仍可后续酌情拆分；`PeripheralActuator.dispatchAction()` 为单层分发 `when` 表，按规则排除。
    - 细节改善复核：Round 2 提示的 `standalone_agent_host.kt:109-118` 异常 `Log.w`、`standalone_agent_host.kt:357-370` `launchTarget()` 复用 `target.trim()`、`sharing_notification.kt:97,106` 先同步触发 `AgentStopHub.controller().trigger()`、`AgentSettingsActivity.kt:120-129` 未连接时展示本地已保存唤醒词，以及清理未使用的 `taskStatus` / `refreshWakeWords()` 均已到位且无副作用；`AiFeiAccessibilityService.kt:120` 的 `onDemandShotHook` 仍为单测接缝，无安全或生产行为风险。
    - 7 视角覆盖确认：已复核安全（`isLaunchTargetAllowed` 白名单、API 31+ `BLUETOOTH_CONNECT` 运行时权限、Keystore 加密存储 `hidToken`、无 `canPerformGestures` 红线、无敏感日志）、正确性（`BleBridgeSession` 并发关闭/重连、`FLAG_SECURE` 与急停终态分类、独立/调试共享状态机）、契约与协议兼容（`wake_list`/`wake_set`/`back`/`homescreen` 协议与 `<queries>` 清单）、性能与资源（非阻塞急停、GATT/Bitmap 释放无泄漏）、架构与可维护性、健壮性与可观测、文档与规格一致性（无 `UNVERIFIED-*` 标记，`docs/blueprint/*` 与 `d005` 已同步）；同时复跑 `:app:testDebugUnitTest` 验证构建与单测通过。
- 总体判断：Round 1 与 Round 2 全部 finding（含 `t041_code_f010` / `t041_code_f006` 与 `t041_code_f011`）均已彻底消除，未引入新缺陷，4 条 AC 全部为 `TICK-VALID`，判定 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:102-110,168-254`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:103-118` 与 `src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:26-44,95-102`，免电脑配对文件且不依赖 Wi-Fi 即可经主界面或 NFC/USB 物理唤醒直接进入独立待命并退回后台，通知栏支持一键停止待命与急停释放。
- AC-002：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:103-182`、`src/app/src/main/java/com/aifei/agent/service/on_demand_capture.kt:28-115`、`src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:29-167` 与 `src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:86-93,153-160`，独立待命空闲期保持零截图轮询，任务期按步实时取帧与读取窗口观察快照（含密码框与 `FLAG_SECURE` 受保护态），任务结束或急停后立即恢复休眠并准确返回 `STATUS_STOPPED`。
- AC-003：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:56-386`、`src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:10-112`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:238-252`、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:62-216`、`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:53-62,111-129` 与 `src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:79-109`，生产入口已完成真实蓝牙执行器、免键盘文字输入路由器与全局急停绑定，设置页外设状态、加密口令保存、API 31+ 蓝牙权限申请、唤醒词切换、非阻塞急停与重连并发关闭清理均完整可靠。
- AC-004：TICK-VALID，trust_prior。真机脱离电脑与单板外设静置 60 秒零截图、多步中文任务上屏及急停释放表现依赖 `docs/tasks/t041_app_standalone_ondemand_capture/progress.md` 魅族 20 实测记录，无法在代码审阅侧离线重跑硬件验证。

coverage = 3 / 4

verdict: PASS
