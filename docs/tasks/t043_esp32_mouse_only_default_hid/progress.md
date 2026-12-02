---
tid: "t043"
slug: "esp32_mouse_only_default_hid"
title: "外设默认纯鼠标模式改造，解除对手机屏幕键盘的压制"
status: "done"
branch: "t043_esp32_mouse_only_default_hid"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "72fc0324077b71eb6f26b0c175df44361e7a9243"
spec_source_sha: "72fc0324077b71eb6f26b0c175df44361e7a9243"
depends_on: "t039"
conflicts_with: ""
note: "输入设备冲突修复：有线与蓝牙默认仅暴露鼠标与返回桌面键，保证搜狗等屏幕输入法正常弹出"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-03T04:08:00+08:00，attempt 1。先在 `.scratch/t043_spike` 完成 `UNVERIFIED-SPIKE` 真机实验：ESP32-S3 刷入仅含 Mouse + Consumer Control（`AC_HOME`/`AC_BACK`）、广播外观 `BLE_APPEARANCE_HID_MOUSE`（`0x03C2`）、无 Keyboard 描述符的实验固件并清零板端 NVS；经 ADB 操控魅族 20 蓝牙设置取消旧配对并重新配对连接，保持「输入设备」开启，实证蓝牙类刷新为 `0x000580`、`HOGP state=2`、`KeyboardType: 1`、`mGlobalConfiguration` 为 `-keyb/v/h`，系统搜索框聚焦时搜狗完整软键盘正常弹出（`mInputShown=true`、`mImeWindowVis=3`）且无「Shift + 空格」提示条（记入 `d002`）。严格 `preflight --require-verified` 通过。
- 按 TDD 先在 `tests/unit/hid_session/` 新增纯鼠标模式单测（验证红灯后实施）：确认 `ENABLE_KEYBOARD` 在默认双模构建（`DUAL_MODE=1`）为 `0`，USB 侧完全编译剔除 `USBHIDKeyboard`/`DualKeyboard`，BLE 侧移除 Keyboard 报告描述符与输入/输出报告并将外观改为 `BLE_APPEARANCE_HID_MOUSE`；`statusJson()` 显式输出 `"keyboard":false`；`runCommonCommand()` 在 HID 就绪检查之前即对 `type`/`key` 返回 `err keyboard disabled` 且零报告发送；断连与 `reset` 仅释放鼠标与功能键。保留 `ENABLE_KEYBOARD=1` 可选编译开关及原带键盘测试组 `dual_kbd`。
- 离线构建验证：`./src/firmware/build.sh`（默认 `ENABLE_KEYBOARD=0`，应用 1,180,064 B / RAM 80,012 B）与 `ENABLE_KEYBOARD=1 ./src/firmware/build.sh`（应用 1,184,172 B / RAM 80,060 B）均通过。
- 真机实测（正式 `t043` 固件刷入 ESP32-S3 + 魅族 20 蓝牙重连「输入设备」常开）：`status` 返回 `mode=ble_rel`、`ble=ok`、`keyboard=false`；`type hello` 与 `key ctrl+v` 均返回 `err keyboard disabled`；`move`、`press`+`move`+`release`、`click`、`scroll`、`wake_list`（13 词）、`back`（实测退出搜索页返回设置首页）、`homescreen`（实测回到桌面）、`reset` 全通过；系统搜索框搜狗软键盘正常弹出（`mInputShown=true`、`-keyb/v/h`）。注：当前板子经 UART 连 Mac，无物理 OTG 线直连魅族 20，且按开发测试防封号红线未触碰第三方 App；USB 侧无键盘描述符已由源码条件编译与宿主机单测（`!usb_keyboard_begun`）核验，物理 OTG 插拔与第三方输入框实测随 `p033`/`p036` 统一跟踪，不虚报已做物理 OTG 实测。
- 全量门禁：`py_compile`、`pytest tests/unit -q`（418 通过）、Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug`、模板契约（393 通过 / 1 跳过）、魅族 20 设备回归（11/11 通过）全部通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T04:34:16+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t043_code_f001|minor|已修|统一 `ble_hid.h` 与 `dual_hid.h` 的 `DUAL_MODE`/`ENABLE_KEYBOARD` 默认宏为 `(!DUAL_MODE)`，消除独立包含时的默认差异|src/firmware/hid_bridge/ble_hid.h:9-15;src/firmware/hid_bridge/dual_hid.h:8-15|
|t043_code_f002|minor|已修|在固件 `README.md` Commands 协议表中显式标注 `type`/`key` 仅 `ENABLE_KEYBOARD=1` 可用，默认构建返回 `err keyboard disabled`|src/firmware/hid_bridge/README.md:96-97|
|t043_test_f001|important|已修|已在 `docs/pending/p033_t033_dual_mode_device_verify.md` 与 `docs/pending/p036_app_ble_hid_device_verification.md` 显式补记 `t043` AC-003 蓝牙实测结果并正式承接物理 USB OTG 插拔与第三方输入框补验项（测试靶场 `TestFormActivity`/`TestAdvancedListActivity` 源码显式 `setShowSoftInputOnFocus(false)`，系统搜索框已实证 `-keyb/v/h` 与搜狗九键弹出）|docs/pending/p033_t033_dual_mode_device_verify.md:13-14;docs/pending/p036_app_ble_hid_device_verification.md:12-13|
|t043_test_f002|important|已修|在 `session_cases.cpp` 补齐默认纯鼠标 BLE 路径下按住鼠标左键（`mouse_buttons == MOUSE_LEFT`）后的 `reset` 急停释放（验证 Mouse/Consumer 释放报告且 `Keyboard` 零报告）、按住态 BLE 断连释放以及长按拖动 `press`+`move`+`release` 断言|tests/unit/hid_session/BLE.h:42-94;tests/unit/hid_session/session_cases.cpp:97-130|
|t043_test_f003|minor|已修|默认纯鼠标测试构建 `dual` 在编译期不再生成 `USBHIDKeyboard.h` 与 `keyboardLayout/KeyboardLayout.h`；补充 USB 路径（`usb_mounted=true`）`status.keyboard=false`、`type`/`key` 拒绝、`tap`/`hold`/`swipe`/`scroll`/`back`/`homescreen` 与按住 `reset` 释放测试，以及 BLE 每次操作 `ble_sdk::sent` 递增断言|tests/unit/test_hid_session_firmware.py:26-44;tests/unit/hid_session/session_cases.cpp:97-152|

### Round 2 (2026-12-03T04:52:57+08:00)

Round 2 零 finding。

### Round N (YYYY-MM-DDThh:mm:ss+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t000_code_f001|critical/important/minor|已修/遗留/撤回|一句话|文件:行 / pNNN / tid|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：AC-001、AC-002 全部通过；AC-003 蓝牙纯鼠标 + 搜狗软键盘真机实测通过（物理 OTG 插拔与第三方输入框因无 OTG 线及开发测试围栏红线由 `p033`/`p036` 承接）。
- 测试：无 Wi-Fi 离线构建默认纯鼠标（`ENABLE_KEYBOARD=0`，应用 1,180,064 B / RAM 80,012 B / 13 模型 3,783,697 B）与可选键盘构建（`ENABLE_KEYBOARD=1`，应用 1,184,172 B）均通过；Python 语法与 418 项单测通过（含新增 `dual` 默认纯鼠标无键盘描述符/外观/拒绝/断连释放用例及保留的 `dual_kbd` 用例）；Android JVM、Debug 构建、lint、release 清单合并通过；模板契约 393 通过 / 1 跳过。
- 黑盒：魅族 20 测试 App 回归 11/11 通过；ESP32-S3 刷入正式 `t043` 固件并经 ADB 在魅族 20 清除旧配对重连且保持「输入设备」开启后，实测蓝牙类 `0x000580`、`HOGP state=2`、`KeyboardType: 1`、`-keyb/v/h`、`status.keyboard=false`、`type`/`key` 返回 `err keyboard disabled`、移动/长按拖动/点击/滚轮/返回/回桌面全部实际生效且系统搜索框搜狗完整软键盘正常弹出（`d002`）。
- review：code 与 test 双路 Round 2 均 PASS（Round 1 共 5 条 finding 全部实证修复，Round 2 零新 finding，`reviewed_scope=af872d72b2952590`，3/3 AC 均为 `TICK-VALID`，AC-001/002 `re_verified`，`[deploy]` AC-003 蓝牙与系统搜索框实证 `d002`，物理 OTG 与第三方输入框挂账 `p033`/`p036` 并以 `trust_prior` 披露）。
- AC 判定：见 `task.md` 行内打勾；AC-003 蓝牙与系统搜索框实测已完成，物理 OTG 与第三方输入框按测试边界随 `p033`/`p036` 披露。

### 结果摘要

- 默认双模合一固件改为纯鼠标 + 返回/回桌面功能键（`ENABLE_KEYBOARD=0`、`BLE_APPEARANCE_HID_MOUSE`、`"keyboard":false`、`type`/`key` 返回 `err keyboard disabled`），保留 `ENABLE_KEYBOARD=1` 可选开关；魅族 20 真机实测「输入设备」常开下搜狗软键盘正常弹出（`d002`），无外接键盘提示条。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。
