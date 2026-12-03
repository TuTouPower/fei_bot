---
tid: "t041"
slug: "app_standalone_ondemand_capture"
title: "Android App 独立助手待命、按需取屏省电与执行桥总装"
status: "done"
branch: "t041_app_standalone_ondemand_capture"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "e8e8a93f93f8823d4de4cbf55cf92686960966fc"
spec_source_sha: "e8e8a93f93f8823d4de4cbf55cf92686960966fc"
depends_on: "t039,t040,t044"
conflicts_with: ""
note: "端侧生产总装：免电脑配对待命、闭眼休眠按需取屏与外设执行/急停接线"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-03T07:58:00+08:00 完成 `UNVERIFIED-SPIKE` 魅族 20 无障碍连续截图冷却间隔实测并沉淀发现 [`docs/findings/d005_meizu_a11y_screenshot_cooldown_interval.md`](../../findings/d005_meizu_a11y_screenshot_cooldown_interval.md)：`gap=0/100/250ms` 触发 `ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT (3)`，`gap>=350ms` 稳定成功（16–41ms）。回填 `task.md` 后 `preflight --require-verified` PASS。
- 2026-12-03T08:06:00+08:00 TDD 先红后绿完成端侧独立待命、按需取屏与生产入口总装：
    - `OnDemandFrameSource`（`on_demand_capture.kt`）与 `AiFeiAccessibilityService.startStandaloneStandby()` 实现空闲零截图休眠、任务步按需单次截图（内置 `>=360ms` 节拍及限频码 `3` 有界退避）、`FLAG_SECURE` 识别与急停即时截断；`AccessibilityUiObserver`（`accessibility_ui_observer.kt`）实时读取多窗口前台包名、密码框、锁屏与控件摘要（含 Activity 切换过渡重试与 `rootInActiveWindow` 兜底）。
    - `StandaloneAgentHost`（`standalone_agent_host.kt`）与 `PeripheralActuator`（`peripheral_actuator.kt`）完成蓝牙执行桥、`PointerExecutor`、免键盘 `TextInputRouter`、板载唤醒词（`wake_list`/`wake_set`）与 `AgentStopHub` 全局急停接线；`AndroidKeystoreSecretStore` 惰性初始化并加密保存 `hid_token`；`AndroidManifest.xml` 补齐 Android 11+ `<queries>` 与 `HardStopReceiver`。
    - `MainActivity` 升级为免电脑配对/免 Wi-Fi 独立助手主流程（Mac 共享收折为开发调试区），`AgentSettingsActivity` 增加外设连接态、加密口令与板载唤醒词下拉切换及真实急停。
- 2026-12-03T08:13:00+08:00 魅族 20 真机脱离电脑（无配对文件、无 `screen_receiver.py`）实测 `AC-004` 通过：
    - 静置独立待命 62 秒（`08:09:36` 至 `08:10:38`）确认 `mode=STANDALONE`、`captures=0 -> 0`（零周期性截图）。
    - 蓝牙直连 ESP32 成功（`mode=ble_abs`、`wake=nihaoxiaozhi`、`words=13`），经真实 `LocalAgentRuntime` + `OnDemandFrameSource` + `AccessibilityUiObserver` + `PeripheralActuator` 完成 7 步含打开测试 App、点表单、输入中文「你好，独立助手」与滑动任务（`status=finished, steps=7, frames=15`，`uiautomator` 读回 `etName text="你好，独立助手"`），任务结束后静置确认 `captures=15 -> 15` 立即恢复零截图休眠。
    - 5 秒长按期间触发真实通知栏 `HardStopReceiver`，66ms 中止长按并下发 `reset`（`err gesture interrupted`）；`StopSharingReceiver` 正常退出待命（`mode=NONE, sharing=false`）。
- 2026-12-03T08:21:00+08:00 全量门禁与确定性黑盒回归全绿：`py_compile` 通过；`pytest tests/unit -q` 455/455 通过；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped；魅族 20 `tests/e2e/test_testapp.py` 11/11 通过。同步更新 `docs/specs/standalone_voice_assistant.md`、`docs/blueprint/{architecture,domain,testing}.md` 与 `docs/handoff.md`。
- 2026-12-03T08:47:00+08:00 Round 1 双轴复审 FAIL（代码 9 条 / 测试 4 条）后撤回全部 AC 打勾，完成 13 条发现全量修复与重验：
    - 修复 `LocalAgentRuntime` 空帧复查 `RiskGuard`（`FLAG_SECURE` 稳定走 `STATUS_BLOCKED_RISK` + 通知）、`AgentSettingsActivity` 与 `MainActivity` Android 12+ `BLUETOOTH_CONNECT` 运行时权限申请及 `StandaloneAgentHost.connectPeripheral` 区分透出 `SecurityException`/`HidLinkException`、急停/停待命外设复位离主线程执行与 `BroadcastReceiver.goAsync()`、`StandaloneAgentHost.startGoal` 结果与异常状态回写 + `AgentConfig` URL 协议校验、`MainActivity.btnShare` 按 `StandbyMode.MAC_SHARE` 判态、`MutableStateFlow.update` 原子更新 + `BleBridgeSession.close()` 阻断旧会话自动重连、`isLaunchTargetAllowed` 白名单与 `aifei://` 方案围栏、`AgentSettingsActivity` 未连接态回退已保存唤醒词、以及 `OnDemandFrameSource.sleepInterruptibly` 50ms 切片急停唤醒。
    - 补齐真实生产接线与接口单测：`StandaloneAgentHost` 绑定真实 `AgentStopHub`/`wake_set`/失败上报/`isLaunchTargetAllowed`、设置页外设状态同步与 `btnApplyWakeWord` 联动、真实 `AccessibilityUiObserver`/`AiFeiAccessibilityService.captureOnDemandShot()` 与 `LocalAgentRuntime` 任务期按需取帧/结束零截图闭环、无 Wi-Fi 显式模拟与通知栏动作核验、安全帧后恢复正常态验证。
    - 修复后全量门禁与魅族 20 真机重验全绿：`py_compile` 通过；`pytest tests/unit -q` 455/455；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped；魅族 20 真机 `exec:standalone_standby` 静置 `captures=0->0`、`exec:standalone_demo` `status=finished, steps=7, frames=15`、`uiautomator` 确认 `etName="你好，独立助手"`、结束后静置 `captures=15->15`、`HardStopReceiver` 67ms 急停释放（`err gesture interrupted`）；`tests/e2e/test_testapp.py` 11/11 通过。重新勾选全部 AC。
- 2026-12-03T09:04:37+08:00 Round 2 复审测试轴 PASS / 代码轴 FAIL（代码 1 important + 1 minor、测试 2 minor）后撤回 AC 打勾并全量修复 4 条发现：
    - `BleGattTransport.connect()` 捕获 `InterruptedException` 并释放 `BluetoothGatt`；`BleBridgeSession.autoReconnect()` 捕获 `InterruptedException`/`Exception` 并在 `client.connect()` 后复查 `closed`；`StandaloneAgentHost.handleLinkTransition(origin, state)` 校验 `session === origin` 防止旧会话覆写，清理未用导出并补充蓝牙异常日志与 `target.trim()`；`HardStopReceiver`/`StopSharingReceiver` 先同步触发 `AgentStopHub.controller().trigger()` 再异步下发 `reset`；`LocalAgentRuntime.run()` 在空帧分支优先判定 `stop.isStopped()` 返回 `STATUS_STOPPED`；`AgentSettingsActivity` 未连接态文案同步显示已保存唤醒词。
    - 测试补齐 `CopyOnWriteArrayList` 线程安全收集、设置页唤醒词 UI 刷新与断开提示断言、`sleepSlices.isNotEmpty()`、真实 `AccessibilityNodeInfo` 节点树与密码脱敏断言、`BleBridgeSession.close()` 安全中断单测及取帧期急停返回 `STATUS_STOPPED` 单测。
    - 修复后全量门禁与真机复测全绿：`py_compile` 通过；`pytest tests/unit -q` 455/455；Gradle `:app:testDebugUnitTest`（176 tests）/`:testapp:testDebugUnitTest`/`:testapp:processReleaseMainManifest`/`assembleDebug`/`lintDebug` 全部通过；模板契约 393 passed / 1 skipped；魅族 20 真机重装 APK 实测 `captures=0->0`、`standalone-demo status=finished, steps=7, frames=15, etName="你好，独立助手"`、`HardStopReceiver 42ms`、`captures=15->15`。重新勾选全部 AC。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T08:47:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t041_code_f001|important|已修|`LocalAgentRuntime.run()` 在 `latest()`/`waitNewerThan()` 返回空时复查 `observer.snapshot()` 与 `RiskGuard.reason`，命中 `FLAG_SECURE` 立即通知用户并返回 `STATUS_BLOCKED_RISK`|`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:86-93,153-160`|
|t041_code_f002|important|已修|`AgentSettingsActivity` 与 `MainActivity` 补齐 API 31+ `BLUETOOTH_CONNECT` 运行时权限申请；`connectPeripheral()` 区分捕获 `SecurityException` 与 `HidLinkException` 记录日志并透出错误|`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:80-86,162-171`; `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:52-63,115-128`; `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:99-133`|
|t041_code_f003|important|已修|`releasePeripheral()` 改派发后台单线程并去重，`StopSharingReceiver`/`HardStopReceiver` 同步取消在途并使用 `goAsync()` 异步执行外设复位与即时停止待命|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:325-338`; `src/app/src/main/java/com/aifei/agent/service/sharing_notification.kt:73-109`|
|t041_code_f004|important|已修|`startGoal()` 接收 `RunResult` 并按终态/阻断原因回写状态，补充 `catch (e: Exception)` 防止未捕获崩溃；`AgentConfig.validationError()` 校验 `http://`/`https://` 协议头|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:170-184`; `src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:20-34`|
|t041_code_f005|important|已修|`MainActivity.btnShare` 点击判定改为 `standbyMode == StandbyMode.MAC_SHARE`，与渲染逻辑一致|`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:132-138`|
|t041_code_f006|important|已修|所有 `MutableStateFlow` 增量状态更新改为原子 `.update {}`；`BleBridgeSession.close()` 安全中止重连且 `handleLinkTransition` 校验会话实例（详见 Round 2 `t041_code_f010` 闭环）|`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:134,156,336`; `src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:52-111`; `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:105-110,275-289`|
|t041_code_f007|important|已修|新增 `isLaunchTargetAllowed()` 在 `launchTarget()` 前校验 `AgentPackages.isAllowed` 与 `aifei://` 白名单方案，拒绝任意第三方包与外部 URI|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:42-53,357-369`|
|t041_code_f008|minor|已修|`AgentSettingsActivity.renderPeripheral()` 仅在已连接时优先显示外设值，未连接时回退已保存的 `store.loadConfig().wakeWord` 并同步状态文案|`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:119-139`|
|t041_code_f009|minor|已修|`OnDemandFrameSource.sleepInterruptibly()` 按 50ms 短切片循环检查 `stop.isStopped()`，急停触发后立即中止退避睡眠|`src/app/src/main/java/com/aifei/agent/service/on_demand_capture.kt:108-118`|
|t041_test_f001|critical|已修|新增 `StandaloneAgentHost.installTestPeripheral`/`resetForTest` 最小 `internal` 接缝并在 `@After` 复位单例；单测与 UI 测试直连生产 `StandaloneAgentHost.ensureInitialized()` 验证取消在途回调、`reset` 下发、唤醒词落盘及任务状态回报|`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:200-228`; `src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:139-201`; `src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:169-260`|
|t041_test_f002|important|已修|设置页测试绑定已连接传输层，断言 `tvPeripheralStatus` 反映真实连接模式与当前唤醒词，切换下拉项点击 `btnApplyWakeWord` 断言下发 `wake_set`、落盘并同步 UI，并补测未连接提示|`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:187-263`|
|t041_test_f003|important|已修|补测真实 `AccessibilityUiObserver`（空服务、过渡重试、真实节点树与密码脱敏）、真实 `AiFeiAccessibilityService.captureOnDemandShot()`（码 3/6/超时/计数）与 `LocalAgentRuntime` 按步按需取帧及结束后零截图闭环|`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:115-360`|
|t041_test_f004|minor|已修|清理未用 `seedLocalConfig()`；无 Wi-Fi 用例显式模拟无活跃网络并核验通知栏「暂停/停止待命」与「急停释放」动作；安全帧用例追加后续成功帧断言 `lastFrameSecure == false`|`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:85-135`; `src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:105-112`|

### Round 2 (2026-12-03T09:04:37+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t041_code_f010|important|已修|`BleGattTransport.connect()` 捕获 `InterruptedException` 恢复中断标志并关闭 `BluetoothGatt`；`BleBridgeSession.autoReconnect()` 捕获 `InterruptedException`/`Exception` 并在 `client.connect()` 后复查 `closed`；`StandaloneAgentHost.handleLinkTransition(origin, state)` 在锁内校验 `session === origin`，补测 `close()` 安全中断|`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:238-252`; `src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:71-106`; `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:105-110,275-289`; `src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:244-264`|
|t041_code_f011|minor|已修|`LocalAgentRuntime.run()` 在 `frames.latest()` 与 `frames.waitNewerThan()` 返回 `null` 时优先检查 `stop.isStopped()` 返回 `STATUS_STOPPED`，并补充对应单测|`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:86-93,153-160`; `src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:260-299`|
|t041_test_f005|minor|已修|将跨线程 `writes`/`statuses` 改为 `CopyOnWriteArrayList`，设置页 `btnApplyWakeWord` 轮询改为等待落盘与 `tvPeripheralStatus` UI 更新完成，并补测断开态点击失败提示|`src/app/src/test/java/com/aifei/agent/ui/StandaloneStandbyUiTest.kt:59,221-263`; `src/app/src/test/java/com/aifei/agent/agent/StandaloneRuntimeWiringTest.kt:34,185`|
|t041_test_f006|minor|已修|`OnDemandCaptureTest` 补充 `sleepSlices.isNotEmpty()` 断言，并通过 `ShadowAccessibilityService` 注入真实 `AccessibilityNodeInfo` 节点树直接验证 `AccessibilityUiObserver.readWindowFromRoot()`、`elements()` 及密码脱敏|`src/app/src/test/java/com/aifei/agent/service/OnDemandCaptureTest.kt:110-112,326-356`|

### Round 3 (2026-12-03T09:11:14+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t041_test_f007|minor|遗留|非阻断单测细化项：代码轴 0 finding、`BleBridgeSession.close()` 断连中断与关闭保护已由生产逻辑及现有单测覆盖，阻塞建连期中断边界并入 `p036` BLE 桥接专项补测|p036|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`py_compile` 通过；`pytest tests/unit -q` 455/455 通过；Gradle `:app:testDebugUnitTest`（176 tests）/`:testapp:testDebugUnitTest`（19 tests）/`:testapp:processReleaseMainManifest`/`assembleDebug`/`lintDebug` 全部通过；模板契约 393 passed / 1 skipped
- 黑盒：魅族 20 真机 `python3 tests/e2e/test_testapp.py` 11/11 通过；脱离电脑（无配对文件、无 `screen_receiver.py`）独立待命静置 62 秒及复测均保持 `captures=0 -> 0`、蓝牙连接 ESP32（`ble_abs`, 13 唤醒词）执行 7 步中文任务完成且 `etName="你好，独立助手"`、结束后恢复零截图休眠（`15 -> 15`）、`HardStopReceiver` 42ms 中止 5 秒长按并释放按键
- review：双轴独立复审 Round 3 均 PASS（`reviewed_scope: 19137c59ca317a7d`，代码轴 0 finding、测试轴 0 blocking / 1 minor 挂账 `p036`，AC-001..AC-004 全部 `TICK-VALID`）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 手机 App 默认主流程升级为脱离电脑/免 Wi-Fi 独立助手模式（原 Mac 共享收折为开发调试区），无障碍服务实现待命空闲期零截图休眠与任务步按需取屏（内置 `>=360ms` 节拍、限频码 `3` 切片可中断退避及 `FLAG_SECURE` 风险暂停），`StandaloneAgentHost` 完成蓝牙执行桥、免键盘文字输入路由器、板载唤醒词切换（`wake_list`/`wake_set`）、加密口令存储及全局非阻塞急停全链路总装；`t041_test_f007`（minor）挂账 `p036`。

### 长期文档闭环

- specs_index：已在 [`docs/specs/standalone_voice_assistant.md`](../../specs/standalone_voice_assistant.md) front matter `tasks` 清单登记 `t041`。
- blueprint：已同步更新 [`docs/blueprint/architecture.md`](../../blueprint/architecture.md)、[`docs/blueprint/domain.md`](../../blueprint/domain.md)、[`docs/blueprint/testing.md`](../../blueprint/testing.md) 及 [`docs/handoff.md`](../../handoff.md)。
- spike/finding：魅族 20 无障碍截图冷却间隔实测结论沉淀于 [`docs/findings/d005_meizu_a11y_screenshot_cooldown_interval.md`](../../findings/d005_meizu_a11y_screenshot_cooldown_interval.md)，已被 `OnDemandFrameSource` 采纳落地，无需额外后续 task。
