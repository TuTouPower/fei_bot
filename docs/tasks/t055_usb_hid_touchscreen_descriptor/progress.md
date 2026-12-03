---
tid: "t055"
slug: "usb_hid_touchscreen_descriptor"
title: "修复有线 USB 绝对指针 HID 描述符（升级为标准 Digitizer 触控屏）"
status: "done"
branch: "t055_usb_hid_touchscreen_descriptor"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "f439669513f6539dd8b0da788b9cf1ffc68cbcbf"
spec_source_sha: "f439669513f6539dd8b0da788b9cf1ffc68cbcbf"
depends_on: ""
conflicts_with: ""
note: "魅族 20 真机实测 USB AbsMouse 被 EventHub 误判为 ROTARY_ENCODER 导致点击/滑动丢失"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- TDD 闭环：先新增 `tests/unit/firmware_usb_touch_probe.cpp` 与 `tests/unit/test_firmware_usb_touch.py` 复现旧 6 字节 `Generic Desktop / Mouse` 描述符缺乏 Digitizer 触控语义的失败用例（15 项全红），随后完成实现与联调验证；Round 1 测试评审后补齐在途 `hold`/`swipe` 断连与 GATT `reset` 中断、`kGattSessionTimeoutMs` 超时释放、先按后挂起唤醒释放及 `AbsMouse::move`/斜向与垂直轨迹边界测试，同时清理 `firmware_sketch_probe.cpp` 残留的死 `swipe_*` 分支并将 `t055_code_f001` 挂入 `p042`（固件源码相对已真机实测版本零改动）。
- 固件重构：`src/firmware/hid_bridge/abs_mouse.h` 改为标准 USB HID Digitizers 多点触控屏（`0x0D/0x04`，`REPORT_ID_TOUCH = 10` 7 字节 `TouchReport` 上报 `Tip Switch`/`Contact Identifier`/`X`/`Y` \[`0..32767`\]/`Contact Count`，经 `_onGetFeature` 上报 `REPORT_ID_TOUCH_MAX = 11` Feature `Contact Count Maximum = 2`），并将垂直滚轮拆分为独立的 Consumer Control 内嵌 Mouse 物理集合（`0x0C/0x01 -> 0x01/0x02`，`REPORT_ID_WHEEL = 12` 4 字节 `WheelReport`），全程不注册实体键盘描述符，补齐 `clear()` 与 `resetState()`。`src/firmware/hid_bridge/dual_hid.h` 在 `usb()` 分支直接调用 `abs_.press()`/`abs_.release()`，并在 `clearUsb()` 按 `tud_mounted()` 区分 `abs_.clear()` 与 `abs_.resetState()`。
- 测试桩与旧测试退役：扩展 `tests/unit/firmware_stubs/USBHID.h` 与 `tests/unit/hid_session/arduino_stubs.h`（支持 `_onGetFeature(...)` 及 `id=10`/`id=12` 报告检查）。旧测试中强耦合已退役 6 字节 `AbsMouse` 报文的断言按本仓 TDD 规矩整块退役并注明原因：`git rm tests/unit/test_firmware_swipe.py`，并在 `tests/unit/test_firmware_sketch.py`（3 项）及 `tests/unit/test_firmware_scroll.py`（`abs_wheels`）移除旧 6 字节断言。
- 魅族 20 真机物理 USB OTG 验证（2026-12-04）：烧录前保留 16 MiB 完整备份（`.scratch/esp32_backup_t055.bin`），刷入合一固件（`1184832` B）；macOS `ioreg` 核验 `PrimaryUsagePage = 13` / `PrimaryUsage = 4`；接入魅族 20 原生 OTG 后，`dumpsys input` 确认 `Espressif Systems ESP32S3_DEV`（`/dev/input/event9`）为 `TOUCH | TOUCH_MT | EXTERNAL`、`INPUT_PROP_DIRECT`、`ABS_MT_SLOT: min=0, max=1`、`Touch Input Mapper (mode - DIRECT)`、`DeviceType: TOUCH_SCREEN` 且无 `ROTARY_ENCODER`，独立滚轮通道 `/dev/input/event10` 为 `CURSOR | EXTERNAL`（`HaveVWheel: true`）；`dumpsys activity` 维持 `-keyb/v/h`，`MainActivity` 普通输入框 `etQuickGoal` 点击触发搜狗软键盘弹出（`mInputShown=true`、`mIsInputViewShown=true`；注：`TestFormActivity` 输入框因 `setShowSoftInputOnFocus(false)` 本身禁弹软键盘）；`TestInputProbeActivity`、`TestCanvasActivity`（斜向滑动命中 `手势：画线 / 笔画：1`）与 `TestListActivity`（`scroll -5 0` 滚至 `条目 09..28`）全部实测通过。
- 文档同步：更新 `docs/blueprint/architecture.md`、`src/firmware/hid_bridge/README.md` 与 `task.md`。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-04T01:26:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t055_code_f001|minor|遗留|Linux/Android 忽略滚轮 Physical 极值且代码已 PASS，为保持真机实测固件字节一致而挂起待后续改动一并处理|p042|
|t055_test_f001|important|已修|先 `1 press` 产出 `tip=1` 再挂起并校验 `tud_remote_wakeup()`、`err usb release pending` 及唤醒后 `tip=0`，桩补齐 `tud_hid_n_ready(0)`|`tests/unit/firmware_usb_touch_probe.cpp`|
|t055_test_f002|important|已修|拆为独立测试补全 `replies`、`consumer_releases`、`keyboard_presses` 与完整 `TouchReport` 坐标/长度断言|`tests/unit/test_firmware_usb_touch.py`|
|t055_test_f003|important|已修|补齐在途 `usb_abs` `hold`/`swipe` 断连与 GATT `reset` 中断及 `kGattSessionTimeoutMs` 超时释放 USB 触点测试|`tests/unit/hid_session/session_cases.cpp`|
|t055_test_f004|minor|已修|补 `hold`/`reset` 时长断言、斜向与 Y 轴滑动及边界钳位、描述符 Abs/Rel/范围校验，并隔离 `usb_touch_pressed` 与 `usb_wheel_buttons`|`tests/unit/hid_session/arduino_stubs.h`|

### Round 2 (2026-12-04T01:49:58+08:00)

Round 2 零新 finding（代码 `t055_code_f001` 维持 `遗留` -> `p042`，测试 Round 1 `t055_test_f001` 至 `t055_test_f004` 全部复核已消除）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`./src/firmware/build.sh` 通过（`Sketch uses 1184620 bytes (7%)`、`Global variables use 80572 bytes (24%)`）；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 退出 0；`pytest tests/unit -q` **466 passed**；`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain` 构建成功（`:app` 46 文件 238 项、`:testapp` 3 文件 19 项全部通过）；`pytest .repo_template/tests -q -m contract` **393 passed, 1 skipped**。
- 黑盒：魅族 20 物理接入 ESP32-S3 原生 USB OTG 实测通过（固件与 App 代码相对真机实测版零字节变化）：`dumpsys input` 归类直驱 `TOUCH_SCREEN`（`TOUCH | TOUCH_MT | EXTERNAL`、`ABS_MT_SLOT 0..1`、无 `ROTARY_ENCODER`）与独立 `CURSOR` 滚轮通道（`HaveVWheel: true`）；`mGlobalConfiguration` 维持 `-keyb/v/h` 且点击 `MainActivity` `etQuickGoal` 正常弹出搜狗软键盘（`mInputShown=true`）；`TestInputProbeActivity` `tap`/`swipe`/`hold_reset` 全程 `TOUCHSCREEN/FINGER` `flags=0`（22 帧 `MOVE` 在 `350 ms` 内 `y=421.5888671875`，5s 长按 `51ms` 急停抬起），`scroll 0 3` 返回 `err scroll horizontal unsupported in absolute mode`；`TestCanvasActivity` 滑动命中 `手势：画线 / 笔画：1`；`TestListActivity` `scroll -5 0` 滚至 `条目 09..28`。
- review：Round 2 独立代码评审 PASS（`review_code.md`，0 critical / 0 important / 1 minor \[`t055_code_f001` 挂入 `p042`\]）与 Round 2 独立测试复审 PASS（`review_test.md`，Round 1 4 条已消除、0 新发现），`reviewed_scope: e35158edd3f55c48`。
- AC 判定：见 `task.md` 行内打勾（AC-001 至 AC-004 全部 `[x]`）

### 结果摘要

- 将合一固件有线 USB 绝对指针重构成标准 HID Digitizers 多点触控屏（`0x0D/0x04`，`0..32767`，Feature `Contact Count Maximum=2`）及独立 Consumer-wrapped Mouse 垂直滚轮通道，并完成宿主单测、真实 ESP32-S3 编译与魅族 20 物理 USB OTG 真机全项实测。
- 旧 6 字节 `AbsMouse` 测试按规矩整体退役（`tests/unit/test_firmware_swipe.py`、`test_firmware_sketch.py` 3 项及 `test_firmware_scroll.py` 1 项），新增 `tests/unit/test_firmware_usb_touch.py` 覆盖新契约。

### 长期文档闭环

- specs_index: not_applicable: t055 仅修复既有合一固件有线 USB 绝对指针 HID 描述符实现缺陷（见 d007），未新增或修改长期需求规格，且保持 `docs/specs/standalone_voice_assistant.md` 冻结不变。
