# Task review t041（reviewer_focus: 测试）

- task：`t041_app_standalone_ondemand_capture`
- spec：`docs/tasks/t041_app_standalone_ondemand_capture/task.md`
- diff_anchor：`e8e8a93f93f8823d4de4cbf55cf92686960966fc`
- target：`git diff e8e8a93f93f8823d4de4cbf55cf92686960966fc`
- round：1
- reviewed_at：2026-12-03T08:26:53+08:00
    reviewed_scope: 19c8308dec8a8bcf

## Findings

### t041_test_f001 - 生产总装入口 `StandaloneAgentHost` 零测试覆盖，且急停测试预装假 `HidControl` 绕过了生产接线

- 严重度：critical
- 锚点：AC-003（「端侧控制器在生产入口与真实蓝牙执行器、免实体键盘文字输入路由器及全局急停完成绑定……点击设置页或通知栏急停时取消在途请求并向已连接外设下发释放复位指令」）及危险模式（mock/fake 替代被测生产逻辑）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:150-167`、`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:153-194`（对照生产实现 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:61-71,130-199,268-274`）
- 问题：全仓测试没有任何一处引用 `StandaloneAgentHost` 或 `LocalAgentController`，导致生产总装接线完全未被测试触达，且急停测试用本地 fake 主动绕过了生产绑定：(1) `StandaloneRuntimeWiringTest.kt:155-159` 在测试中手写匿名 `HidControl` 调用 `client.emergencyStop()` 后断言 `AgentStopHub.hardStop()` 写出 `reset`，实际测的是测试自带的 3 行 lambda（与既有 `HardStopTest.kt:35-43` 重叠），而非 `StandaloneAgentHost.ensureInitialized()` 与 `releasePeripheral()`；(2) `StandaloneStandbyUiTest.kt:157-159` 与 `171-173` 在触发 `HardStopReceiver` 或启动 `AgentSettingsActivity` 前手工调用 `AgentStopHub.installHid(fake)`，导致 `AgentSettingsActivity.onCreate()` 调 `StandaloneAgentHost.ensureInitialized()` 时 `AgentStopHub.isDefaultHid()` 返回 `false`（`standalone_agent_host.kt:63`），直接跳过生产 `HidControl` 安装；即便删除 `StandaloneAgentHost.ensureInitialized()`、`releasePeripheral()` 或破坏 `startGoal()` 的装配，全套单测仍全部绿灯；(3) `StandaloneStandbyUiTest.kt:153-194` 未注册在途取消回调验证「取消在途请求」，且两处测试类均未在 `@After` 将 `AgentStopHub.installHid(NoOpHidControl)` 复位，造成单例全局状态跨用例污染。
- 建议：为 `StandaloneAgentHost` 提供最小 `internal` 测试接缝（允许绑定基于 `HidTransport` 的测试会话并重置状态），在 `@After` 恢复 `AgentStopHub.installHid(NoOpHidControl)` 与 `StandaloneAgentHost` 状态；在不手工预装 `HidControl` 的前提下，通过 `StandaloneAgentHost.ensureInitialized()` + 已连接假 `HidTransport` + 注册在途回调，验证点击设置页 `btnHardStop` 与触发 `HardStopReceiver` 均取消在途回调并通过生产链路向传输层写出 `reset`，同时补测 `StandaloneAgentHost.startGoal()` / `LocalAgentController` 绑定 `OnDemandFrameSource`、`AccessibilityUiObserver`、`PeripheralActuator` 的装配行为。

### t041_test_f002 - 设置页外设连接态展示与板载唤醒词切换仅做「存在即通过」弱断言，未验证状态同步与 `wake_set` 交互

- 严重度：important
- 锚点：AC-003（「设置页可查看外设连接态、保存外设鉴权配置并切换板载唤醒词」）及危险模式（恒真断言 / 存在即通过）
- 位置：`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:184-185`（对照 `src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:99-154`、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:108-128`）
- 问题：`settings activity exposes hid token, wake word selector and real hard stop` 仅用 `assertTrue(tvPeripheralStatus.text.isNotBlank())`（第 184 行）与 `assertTrue(spinnerWakeWord.adapter.count > 0)`（第 185 行）充当设置页外设状态与唤醒词切换的唯一 UI 证据。这两条断言对静态布局默认值 `"外设未连接"` 和常量列表 `PeripheralStatusSnapshot.DEFAULT_WAKE_WORDS` 恒真：即使删掉 `AgentSettingsActivity` 对 `StandaloneAgentHost.peripheralState` 的订阅或清空 `R.id.btnApplyWakeWord` 的点击逻辑，测试仍会通过；测试从未选择其他唤醒词、从未点击 `btnApplyWakeWord`、也从未验证 `StandaloneAgentHost.selectWakeWord()` 发送 `wake_set` 指令并同步更新 `LocalAgentStore` 与界面状态。
- 建议：在 `StandaloneAgentHost` 绑定已连接的 `RecordingTransport` 后启动 `AgentSettingsActivity`，断言 `tvPeripheralStatus` 反映真实连接模式与 `wake_list` 返回的当前唤醒词；切换 `spinnerWakeWord` 选项并点击 `R.id.btnApplyWakeWord`，等待异步完成后断言传输层收到 `wake_set <selected>`、`LocalAgentStore.loadConfig().wakeWord` 已落盘且界面状态更新（同时补充外设未连接时点击切换给出失败提示的用例）。

### t041_test_f003 - AC-002 仅测内部辅助纯函数与孤立帧源，未触达 `AccessibilityUiObserver`、`captureOnDemandShot` 及任务期按步取帧闭环

- 严重度：important
- 锚点：AC-002（「发起本地任务后才按步实时捕获新帧并读取当前活动窗口观察快照，任务结束或急停后立即恢复零截图休眠」）及测试可信（调用内部辅助函数替代生产接口类）
- 位置：`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:137-202`（对照 `src/app/src/main/java/com/aifei/agent/service/accessibility_ui_observer.kt:81-167`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:120-169`）
- 问题：`OnDemandCaptureTest.kt:138-202` 虽命名为 `ui observer ...` 与 `empty active window during activity transition ... until settled`，但只直接调用包内辅助纯函数 `buildUiSnapshot()` 和 `summarizeWindowElements()`，全仓无任何测试实例化或调用生产实现类 `AccessibilityUiObserver`——其活动切换期 `transitionRetries` 重试循环、`service.windows` 为空时回退 `rootInActiveWindow`、读取 `service.isDeviceLocked()` 与 `secureFrameProvider` 以及 `elements()` 节点遍历全部处于 0 覆盖；同时 `AiFeiAccessibilityService.captureOnDemandShot()`（限频码 `3 -> RateLimited`、受保护码 `6 -> SecureBlocked` 映射、超时 Bitmap 回收与 `onDemandCaptureCounter` 状态推进）以及任务运行期由 `LocalAgentRuntime` 驱动按步取帧、结束后零截图休眠的联动也均无单测。若上述生产类逻辑写错，现有测试无法检出。
- 建议：补充通过 `UiObserver` 接口调用 `AccessibilityUiObserver` 的单测（覆盖服务为空、过渡期空窗经重试后稳定、锁屏与 `secureFrameProvider` 透传、以及多窗口/`rootInActiveWindow` 控件摘要）；通过可注入截图回调或测试替身验证 `captureOnDemandShot()` 对错误码 `3`/`6`、成功编码与 `onDemandCaptures` 计数的处理；并补一条以 `LocalAgentRuntime` + `OnDemandFrameSource` + `UiObserver` 驱动的多步任务单测，断言空闲期 0 帧、任务步按需增长、任务结束或急停后静置不再产生新截图。

### t041_test_f004 - `StandaloneStandbyUiTest` 残留未用函数、未显式关闭 Wi-Fi 且 `OnDemandCaptureTest` 未验证安全帧后恢复正常态

- 严重度：minor
- 锚点：测试代码可维护性与用例名语义一致性
- 位置：`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:54-73,83-120`、`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:105-120`
- 问题：(1) `StandaloneStandbyUiTest.kt:54-73` 定义了私有函数 `seedLocalConfig()` 但全文件从未调用；(2) 第 83 行用例名声明 `without mac pairing or wifi`，但未在 Robolectric `ConnectivityManager` 显式配置关闭 Wi-Fi/仅移动网络环境，也未核验 `startStandaloneStandby()` 前台通知包含「暂停/停止待命」与「急停释放」动作；(3) `OnDemandCaptureTest.kt:105-120` 用例名声明 `without poisoning normal state`，但在 `SecureBlocked` 后未再执行一次 `Success` 以验证 `lastFrameSecure` 恢复为 `false`。
- 建议：删除未使用的 `seedLocalConfig()`；在无 Wi-Fi 用例中显式模拟无 Wi-Fi 网络并核验独立待命通知动作；在安全帧用例中追加一次后续成功截帧，断言 `lastFrameSecure == false`。

## 结论

- 改测方向复核：无（本轮 diff 未修改或删除任何既有测试文件）
- 本轮新发现：4 条（critical 1、important 2、minor 1）
- 未进表的提示：1) `OnDemandFrameSource` 在 `RateLimited` 耗尽最大重试次数与退避期间急停中断、`PeripheralActuator` 的 `LongPress`/`Wait` 急停中断与未连接报错、`BleHidClient.wakeSet` 非法参数抛异常与 `HidProtocol.parseWakeList` 空列表边界可按需补充单测；2) `AC-004` 的 `BleHidDebugReceiver` 实测脚本以固定动作序列 `Decider` 和直接调用 `HardStopReceiver().onReceive(...)` 验证了真机硬件闭环，合并前如有条件建议顺带抽查通知栏手点急停与真实 VLM 任务入口。
- 总体判断：存在 1 条 critical 和 2 条 important blocking finding，生产总装入口 `StandaloneAgentHost`、设置页唤醒词切换交互与 `AccessibilityUiObserver`/`captureOnDemandShot` 均缺少真实测试支撑，且 AC-002 与 AC-003 判定 `TICK-VOID`，本轮 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest` 全部通过；`StandaloneStandbyUiTest` 结合既有 `WakeIntentRouterTest`/`WakeAutoStandbyTest` 验证了无 Mac 配对下主界面点击及唤醒直入 `StandbyMode.STANDALONE`、退回后台与 `StopSharingReceiver` 一键停止待命。
- AC-002：TICK-VOID，re_verified。重跑 `:app:testDebugUnitTest` 虽绿，但 `OnDemandCaptureTest` 仅测内部辅助纯函数 `buildUiSnapshot`/`summarizeWindowElements` 与孤立 `OnDemandFrameSource`，未触达 `AccessibilityUiObserver`、`AiFeiAccessibilityService.captureOnDemandShot` 及任务期按步取帧与结束后零截图恢复闭环（见 `t041_test_f003`）。
- AC-003：TICK-VOID，re_verified。全仓单测零处触达生产总装入口 `StandaloneAgentHost` 与 `LocalAgentController`，急停测试预装假 `HidControl` 反而跳过 `StandaloneAgentHost.ensureInitialized()`，且设置页外设状态与唤醒词切换仅做 `isNotBlank()`/`count > 0` 存在性断言，未验证状态同步与 `btnApplyWakeWord` 切换联动（见 `t041_test_f001`、`t041_test_f002`）。
- AC-004：TICK-VALID，trust_prior。属 `[deploy]` 真机验收项（可测试性声明列为无法纯离线复现），依赖 `progress.md` 记录的魅族 20 断电脑实测证据（62 秒空闲 `captures=0->0`、蓝牙连接 ESP32 7 步中文任务上屏 `etName="你好，独立助手"`、66ms 急停释放）及 `BleHidDebugReceiver` 验收入口。

coverage = 3/4

verdict: FAIL

## Round 2 (2026-12-03T08:51:28+08:00)

- round：2
- reviewed_at：2026-12-03T08:51:28+08:00
    reviewed_scope: 08ef6efbe4cffb87

### Findings

#### t041_test_f005 - 异步单测存在非线程安全集合读写与唤醒词落盘等待竞态

- 严重度：minor
- 锚点：测试可信（异步时序稳定性）
- 位置：`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:59,225-231`、`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:185-194`
- 问题：(1) `StandaloneStandbyUiTest.kt:226-231` 点击 `R.id.btnApplyWakeWord` 后以 `while (transport.writes.none { it.endsWith(" wake_set sophia") })` 退出轮询并立即断言 `LocalAgentStore.loadConfig().wakeWord == "sophia"`，但 `StubTransport.write()` 在 `StandaloneAgentHost.selectWakeWord()`（`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:148-152`）中先于 `store.saveConfig()`、`updatePeripheral()` 与主线程界面状态刷新执行；高负载调度下主线程可能先退出循环导致断言竞态失败；同时 `StubTransport.writes` 为非线程安全 `mutableListOf()`，在 `Dispatchers.IO`/`aifei-hard-stop` 写入的同时被测试主线程遍历；且未等待并断言设置页状态文本同步更新到 `"sophia"`。(2) `StandaloneRuntimeWiringTest.kt:185-194` 的 `statuses` 为非线程安全 `mutableListOf()`，在第一次收到「已暂停」回调时即 `countDown()` 唤醒测试线程执行 `statuses.any { ... }`，此时 `startGoal()` 在 `Dispatchers.IO` 上紧接着调用第二次 `publishTaskStatus("任务中止...")` 写入同一列表，存在 `ConcurrentModificationException` 风险。
- 建议：`StubTransport.writes` 与 `statuses` 改用 `CopyOnWriteArrayList`；`StandaloneStandbyUiTest` 改为推进主线程 Looper 直到 `tvConfigStatus`/`tvPeripheralStatus` 文本反映 `"sophia"` 后再断言落盘值与界面状态；`StandaloneRuntimeWiringTest` 等待终态中止回调或快照后再断言。

#### t041_test_f006 - `AccessibilityUiObserver` 节点遍历与分片睡眠非空边界覆盖可补强

- 严重度：minor
- 锚点：覆盖可扩展（AC-002 观察器节点遍历边界）
- 位置：`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:110,261-285`
- 问题：(1) `OnDemandCaptureTest.kt:268-284` 传入的 Robolectric `AiFeiAccessibilityService` 未填充 `windows` 或 `rootInActiveWindow`，`AccessibilityUiObserver.readWindowFromRoot()`（BFS 节点遍历、`EditText` 可编辑判定、密码节点识别与回收）、非空窗口树下的 `observer.elements()` 及 `isDeviceLocked() == true` 跳过过渡重试分支尚未被单测直接执行；(2) 第 110 行 `sleepSlices.all { it <= 50L }` 未同时断言 `sleepSlices.isNotEmpty()`，若未来退避逻辑意外跳过睡眠会产生空集合恒真。
- 建议：在 `OnDemandCaptureTest` 中补充注入含可点控件与密码框的 `AccessibilityNodeInfo` 树以覆盖 `readWindowFromRoot()` 与 `observer.elements()`，并在第 110 行补充 `assertTrue(sleepSlices.isNotEmpty())`。

### 结论

- 前轮 finding 复核：
    - `t041_test_f001`（critical）：已消除。`StandaloneAgentHost` 新增最小 `internal` 测试接缝 `installTestPeripheral()`/`resetForTest()`，两份测试类均在 `@Before`/`@After` 复位单例与 `AgentStopHub`；急停用例移除假 `HidControl` 预装，经真实 `StandaloneAgentHost.ensureInitialized()` + `hardStop()`/`HardStopReceiver`/`AgentSettingsActivity.btnHardStop` 验证取消在途回调并向传输层写出 `reset`，同时覆盖 `StandaloneAgentHost.selectWakeWord()` 与 `startGoal()` 驱动 `LocalAgentController` 链路。
    - `t041_test_f002`（important）：已消除。`StandaloneStandbyUiTest.kt:187-241` 已移除 `isNotBlank()`/`count > 0` 恒真存在性断言，改为断言 `tvPeripheralStatus` 呈现真实连接模式 `ble_abs` 与当前唤醒词 `nihaoxiaozhi`，并实际切换 `spinnerWakeWord` 点击 `btnApplyWakeWord` 验证下发 `wake_set sophia` 与 `LocalAgentStore` 落盘（异步等待竞态与界面刷新断言见 `t041_test_f005`）。
    - `t041_test_f003`（important）：已消除。`OnDemandCaptureTest.kt:115-311` 已补齐真实 `AiFeiAccessibilityService.captureOnDemandShot()`（待命零截图、错误码 `3/6/1` 分类、计数递增与超时不递增）、真实 `LocalAgentRuntime` + `OnDemandFrameSource`（任务前 `0` 帧、任务步按需 `3` 帧、结束后静置 60s 维持 `3` 帧、`FLAG_SECURE` 复查 `RiskGuard` 返回 `STATUS_BLOCKED_RISK` 与用户提示），以及真实 `AccessibilityUiObserver`（空服务、真实服务过渡空窗重试 `[10L, 10L]` 与 `secureFrameProvider` 透传，配合 `buildUiSnapshot`/`summarizeWindowElements`）。
    - `t041_test_f004`（minor）：已消除。已删除未用的 `seedLocalConfig()`，显式模拟关闭默认活跃网络并核验 `SharingNotification(app).build(standalone = true)` 含「暂停/停止待命」与「急停释放」动作，并在 `SecureBlocked` 后追加 `Success` 验证 `lastFrameSecure` 恢复为 `false`。
- 改测方向复核：无（diff 未修改或删除任何既有测试文件，仅新增 3 个测试文件）。
- 本轮新发现：2 条（minor 2，无 critical / important）。
- 未进表的提示：`progress.md` Round 1 处置表记录 `t041_test_f002` 已补测设置页未连接态点击切换唤醒词失败提示，实际 `StandaloneStandbyUiTest.kt` 尚未含该分支用例，后续可按需补一条未连接点击 `btnApplyWakeWord` 的提示验证；`MainActivity.btnShare` 仅在 `StandbyMode.MAC_SHARE` 切停与 `AgentSettingsActivity` 蓝牙权限拒绝提示亦可按需扩展 UI 单测。
- 总体判断：Round 1 全部 4 条 finding（含 1 critical、2 important）均已通过真实生产接线与接口测试消除，重跑 `:app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks` 全绿，本轮仅余 2 条非阻断 minor，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks` 全绿；`StandaloneStandbyUiTest.kt:96-166` 在清除 Mac 配对并关闭默认活跃网络下验证主界面开启与 `aifei://wake` 物理唤醒直入 `StandbyMode.STANDALONE`、退回后台、通知栏含「暂停/停止待命」「急停释放」动作及 `StopSharingReceiver` 一键停止待命。
- AC-002：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest --rerun-tasks` 全绿；`OnDemandCaptureTest.kt:37-311` 验证独立待命零截图、`OnDemandFrameSource` 节拍/限频分片退避/安全帧恢复、`AiFeiAccessibilityService.captureOnDemandShot()` 错误码与计数、`LocalAgentRuntime` 按步取帧并在任务结束后恢复零截图及 `FLAG_SECURE` 阻断，以及 `AccessibilityUiObserver` 真实服务过渡重试与窗口快照提取。
- AC-003：TICK-VALID，re_verified。重跑 `:app:testDebugUnitTest --rerun-tasks` 全绿；`StandaloneRuntimeWiringTest.kt:73-241` 与 `StandaloneStandbyUiTest.kt:169-241` 验证生产入口 `StandaloneAgentHost.ensureInitialized()` 绑定 `AgentStopHub`、设置页外设状态同步/加密保存 `hid_token`/点击 `btnApplyWakeWord` 下发 `wake_set` 并落盘、点击 `btnHardStop` 与 `HardStopReceiver` 取消在途请求并下发外设 `reset` 复位，以及 `PeripheralActuator` 免键盘中文路由与 `LocalAgentController` 接线。
- AC-004：TICK-VALID，trust_prior。属 `[deploy]` 真机验收项（可测试性声明列为无法纯离线复现），依赖 `progress.md` 记录的 Round 2 修复后魅族 20 断电脑重验结果（`exec:standalone_standby` 静置 `captures=0->0`、`exec:standalone_demo` 7 步完成 `frames=15` 且 `uiautomator` 读回 `etName="你好，独立助手"`、结束后静置 `captures=15->15`、`HardStopReceiver` 67ms 中止长按并下发 `reset` 及 `tests/e2e/test_testapp.py` 11/11 通过）与 `BleHidDebugReceiver` 验收入口。

coverage = 3/4

verdict: PASS

## Round 3 (2026-12-03T09:09:11+08:00)

- round：3
- reviewed_at：2026-12-03T09:09:11+08:00

reviewed_scope: 19137c59ca317a7d

### Findings

#### t041_test_f007 - `BleBridgeSession.close()` 回归单测等待窗口短于重连间隔且未进入阻塞建连分支

- 严重度：minor
- 锚点：覆盖可扩展（`t041_code_f010` 并发中断回归覆盖范围）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:245-266`（对照 `src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:60-108`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:36,238-252`）
- 问题：新增用例 `BleBridgeSession close stops autoReconnect cleanly without uncaught exceptions or stale callbacks` 虽验证了断连后立即 `close()` 不抛未捕获异常且关闭后 `session.connect()` 返回 `false`，但存在两处覆盖盲区：(1) `BleControlGatt.RECONNECT_DELAY_MS` 为 `1_000L`，测试仅 `Thread.sleep(150)` 即断言无脏回调，即便 `close()` 未能阻止重连循环也无法在 150ms 内观察到 `reconnect_failed`；(2) 测试环境下 `BleDeviceDiscovery.resolveLastDevice()` 返回 `null`，`autoReconnect()` 不会进入 `transport.connect(device)` 与 `client.connect()` 阻塞段，未能直接回归验证建连期间 `InterruptedException` 清理与 `client.connect()` 后 `closed` 复查分支。
- 建议：后续可为 `BleBridgeSession` 暴露可注入重连延迟与传输接口接缝，在单测中模拟阻塞中的 `connect()` 并触发 `close()`，确认中断后无异常逃逸、不触发 `reconnected`/`reconnect_failed` 脏回调且 `StandaloneAgentHost.handleLinkTransition()` 丢弃旧会话事件。

### 结论

- 前轮 finding 复核：
    - `t041_test_f005`（minor）：已消除。`StandaloneStandbyUiTest.kt:60` 的 `StubTransport.writes` 与 `StandaloneRuntimeWiringTest.kt:35,186` 的 `RecordingTransport.writes`/`statuses` 均已改用 `CopyOnWriteArrayList`；`StandaloneStandbyUiTest.kt:228-241` 已改为推进主线程 Looper 直至 `store.loadConfig().wakeWord == "sophia"` 且 `tvPeripheralStatus` 文本包含 `"sophia"` 后再断言下发 `wake_set`、落盘与 UI 同步，并在第 `252-262` 行补充外设断开后点击 `btnApplyWakeWord` 给出失败提示的验证。
    - `t041_test_f006`（minor）：已消除。`OnDemandCaptureTest.kt:115-116` 已补充 `assertTrue(..., sleepSlices.isNotEmpty())` 防止空集合恒真；第 `326-359` 行已通过 Robolectric `ShadowAccessibilityService` 注入真实 `AccessibilityNodeInfo` 树（含可点按钮与密码框），直接执行 `AccessibilityUiObserver.readWindowFromRoot()` 与 `elements()`，断言包名、放行态、密码框标记以及密码文本脱敏为 `密码框:***` 且不含明文 `secret-pwd`。
- 改测方向复核：无（相对 `diff_anchor` 未修改或删除任何既有测试文件，仅新增 3 个测试文件；全部断言均针对规格行为与生产实现，未发现危险模式命中）。
- 本轮新发现：1 条（minor 1，无 critical / important）。
- 未进表的提示：1) `StandaloneStandbyUiTest.kt:52` 的 `InMemorySecrets.values` 仍为 `mutableMapOf`，在主线程轮询 `store.loadConfig()` 与 `Dispatchers.IO` 写入并存时建议换成 `ConcurrentHashMap`；2) `OnDemandCaptureTest.kt:6` 存在未用导入 `android.view.accessibility.AccessibilityEvent`；3) `OnDemandCaptureTest.kt:265-300` 已验证 `frames.latest()` 期间急停返回 `STATUS_STOPPED`，`frames.waitNewerThan()` 期间急停分支（`local_agent_runtime.kt:154`）可按需补一条对称断言。
- 总体判断：Round 2 全部 2 条 minor finding 均已消除，独立重跑 `:app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks`（`app: 176/176`、`testapp: 19/19`，0 failure / 0 error / 0 skipped）全绿，4 条 AC 均 `TICK-VALID`，本轮仅余 1 条非阻断 minor，判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立重跑 `:app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks` 全绿（176 + 19 tests，0 skipped）；`StandaloneStandbyUiTest.kt:96-167` 在清除 Mac 配对并关闭默认活跃网络下验证主界面开启与 `aifei://wake` 物理唤醒直入 `StandbyMode.STANDALONE`、退回后台、通知栏含「暂停/停止待命」「急停释放」动作及 `StopSharingReceiver` 一键停止待命。
- AC-002：TICK-VALID，re_verified。独立重跑 `:app:testDebugUnitTest --rerun-tasks` 全绿；`OnDemandCaptureTest.kt:41-389` 验证独立待命零截图、`OnDemandFrameSource` 节拍/限频分片非空退避/安全帧恢复、真实 `AiFeiAccessibilityService.captureOnDemandShot()` 错误码 `3/6` 与超时计数、真实 `LocalAgentRuntime` 按步取帧与结束后恢复零截图及 `FLAG_SECURE` 阻断/取帧期急停返回 `STATUS_STOPPED`，以及真实 `AccessibilityUiObserver` 过渡重试、真实 `AccessibilityNodeInfo` 节点树提取与密码脱敏。
- AC-003：TICK-VALID，re_verified。独立重跑 `:app:testDebugUnitTest --rerun-tasks` 全绿；`StandaloneRuntimeWiringTest.kt:73-266` 与 `StandaloneStandbyUiTest.kt:169-264` 验证生产入口 `StandaloneAgentHost.ensureInitialized()` 绑定 `AgentStopHub`、设置页外设状态同步/加密保存 `hid_token`/点击 `btnApplyWakeWord` 下发 `wake_set` 并落盘刷新 UI/断开态提示失败、设置页 `btnHardStop` 与 `HardStopReceiver` 取消在途请求并下发外设 `reset` 复位、`PeripheralActuator` 免键盘中文路由及 `AndroidManifest.xml` 清单注册。
- AC-004：TICK-VALID，trust_prior。属 `[deploy]` 真机验收项（可测试性声明列为无法纯离线复现），依赖 `progress.md` 记录的 Round 2 修复后魅族 20 断电脑重装 APK 实测证据（待命静置 `captures=0->0`、`standalone-demo` 7 步 `frames=15` 且 `etName="你好，独立助手"`、结束后静置 `captures=15->15`、`HardStopReceiver` 42ms 中止并下发 `reset`）与 `BleHidDebugReceiver` 验收入口。

coverage = 3/4

verdict: PASS
