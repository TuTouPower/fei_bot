# Task review t055（reviewer_focus: 测试）

- task：`t055_usb_hid_touchscreen_descriptor`
- spec：`docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`
- diff_anchor：`f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- target：`git diff f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- round：1
- reviewed_at：2026-12-04T01:26:20+08:00

reviewed_scope: a9ebdc69900a59a5

## Findings

### t055_test_f001 - `suspend_release_and_wakeup` 在连接前挂起 USB 导致 `1 press` 未执行，测试丢弃响应与按下断言造成假绿

- 严重度：important
- 锚点：AC-002（「USB 挂起唤醒后全部触点与按键均可靠释放」）、AC-003，及危险模式「测试验证假行为 / 弱化断言」
- 位置：`tests/unit/firmware_usb_touch_probe.cpp:141-149`、`tests/unit/test_firmware_usb_touch.py:270-284`（并关联 `tests/unit/firmware_stubs/tusb.h:24` 与 `tests/unit/firmware_stubs/USBHID.h:27-33`）
- 问题：`firmware_usb_touch_probe.cpp:142-143` 在 `testConnect(authPrefix() + "1 press\n", 5)` 之前先将 `firmware_test::usb_suspended` 置为 `true`。首轮 `loop()` 立即将活动路径由 `kUsbAbs` 切往 `kBleRel` 并触发 `releaseAll()` 置位 `usbReleasePending = true`，随后 `serviceCandidate()`（`src/firmware/hid_bridge/hid_bridge.ino:545-549`）直接返回 `err usb release pending` 并丢弃连接。实际运行探针输出仅为 `reply=err usb release pending`、`consumer_releases=1` 与单条 `report=10:40:00000000000001`（全程零条 `tip=1` 按下报告，`1 press` 从未执行）。由于 `test_usb_touch_release_on_abort_disconnect_suspend_and_mode_switch`（`test_firmware_usb_touch.py:280-283`）用 `_` 丢弃了 `replies` 且仅断言 `reports` 非空及 `touch[-1]["tip"] == 0`，该用例在完全未按压触点、鉴权被拒的假场景下依然通过。此外，`tests/unit/firmware_stubs/USBHID.h:27-33` 的 `SendReport` 未检查 `tud_hid_n_ready(0)`（`!usb_suspended`），`tests/unit/firmware_stubs/tusb.h:24` 的 `tud_remote_wakeup()` 为空实现，也无法在桩层拦截挂起期间误发或直接验证唤醒回调。
- 建议：在 `suspend_release_and_wakeup` 中先完成 `hello` 鉴权与 `1 press` 并确认产出 `tip=1` 报告，再在按住状态下置 `usb_suspended = true` 触发断连或 `reset`（并验证挂起期间不发出 USB 报告、且新连接收到 `err usb release pending`），最后在 `usb_suspended = false` 后断言 `replies`、`[tip=1, tip=0]` 完整序列及释放报告时间戳发生在唤醒之后；同时在 `firmware_stubs/USBHID.h` 补齐 `tud_hid_n_ready(0)` 门控或在桩中记录唤醒状态。

### t055_test_f002 - 替换退役测试与释放组用例删减关键断言（丢失响应、消费者释放与精确报告约束）

- 严重度：important
- 锚点：危险模式「弱化断言 / 删除 expect」与「删测试替代覆盖不丢失」，并关联 AC-002
- 位置：`tests/unit/test_firmware_usb_touch.py:270-284`、`tests/unit/test_firmware_sketch.py:11-16`（对比已移除的 `test_unauthenticated_overlong_request_is_auth_failure_and_releases_pointer_and_consumer`）
- 问题：原 `tests/unit/test_firmware_sketch.py` 中被退役的 `test_unauthenticated_overlong_request_is_auth_failure_and_releases_pointer_and_consumer` 明确断言了 `replies == ["err auth"]`、`typed == b""`、`len(reports) == 1`（全零 6 字节释放报告）、`keypresses == b""` 与 `consumer_releases == 1`。本 task 将其替换为 `test_usb_touch_release_on_abort_disconnect_suspend_and_mode_switch` 参数化项 `unauth_overflow_release` 后，仅保留 `assert reports` 与 `assert touch[-1]["tip"] == 0 and touch[-1]["contact_count"] == 1`，丢失了对 `replies == ["err auth"]`、`consumer_releases == 1`、`len(touch) == 1` 及 `(x, y) == (0, 0)` 的校验。同参数化组下的 `hold_interrupted_by_disconnect` 与 `mode_switch_releases_touch` 同样丢弃 `replies` 且未断言 `touch[0]["tip"] == 1`，若前置命令未真正按下触点，只要最终存在一条 `tip=0` 报告测试仍可通过。
- 建议：拆开或按场景补充精确断言：`unauth_overflow_release` 必须校验 `replies == ["err auth"]`、`meta["typed"] == ""`、`meta["consumer_releases"] == "1"` 且 `[(r["tip"], r["contact_id"], r["x"], r["y"], r["contact_count"]) for r in touch] == [(0, 0, 0, 0, 1)]`；断连/切模场景须校验 `replies == ["ok hello", "1 ok"]`、首条报告 `tip == 1` 且末条报告 `tip == 0`。

### t055_test_f003 - 缺失「滑动中断释放」、在途 USB `hold` 急停与 GATT 会话超时联动释放测试

- 严重度：important
- 锚点：AC-002（「急停、会话超时、模式切换与 USB 挂起唤醒后全部触点与按键均可靠释放」）、AC-003（「覆盖……长按/滑动中断释放……」）
- 位置：`tests/unit/test_firmware_usb_touch.py:270-324`、`tests/unit/firmware_usb_touch_probe.cpp:118-139`、`tests/unit/hid_session/session_cases.cpp:240-270, 449-468`
- 问题：按全仓测试代码实际覆盖核对，存在三项明确缺口：
    1. **滑动中断释放完全无测试**：`test_firmware_usb_touch.py:286-324` 全部 7 个 `swipe_*` 用例均正常执行至 `1 ok`，`session_cases.cpp:139, 303` 的 `swipe` 也均为完整通过用例；全仓没有任何测试覆盖在途 `swipe` 被断连、急停 `reset`、切模或 USB 挂起中断后 `src/firmware/hid_bridge/hid_bridge.ino:377-380` 调用 `mouse.releaseAtPosition()` / `releaseAll()` 释放触点并返回错误。
    2. **在途 USB `hold` 急停/断连覆盖错位**：`firmware_usb_touch_probe.cpp:132-139` 的 `hold_interrupted_by_disconnect` 实际发送 `1 press_for 5000`（走 `loop()` 的 `holdUntil` 路径），而非 `hold X Y [ms]`（走 `hid_bridge.ino:348-356` 的 `waitWhileControlling` + `releaseAtPosition` 路径）；`hold_release_and_reset`（`118-123`）则是先等 `hold 1234 5678 120` 正常完成后再顺序执行 `3 press` + `4 reset`；`session_cases.cpp:240-270` 的 `dual_authenticated_reset_interrupts_touch` 又将 `usb_mounted` 设为 `false` 仅测了 `ble_abs`，`usb_abs` 上仅有 GATT 断连中断 `hold`（`session_cases.cpp:449-468`），未覆盖 `usb_abs` 在途 `hold` 被 `reset` 急停中断。
    3. **GATT 会话超时联动释放 USB 触点无端到端测试**：`test_firmware_dual_mode.py` 仅对 `control_session.h` 做独立头文件单测，`session_cases.cpp` 仅测过未鉴权 TCP `auth_timeout` 与 BLE 握手 10s 超时，未在接入 `hid_bridge.ino:710-711` 时验证已鉴权 GATT 会话 10s 空闲超时触发 `consumeRelease()` -> `releaseAll()` 发出 USB `TouchReport(tip=0)`。
- 建议：在 `test_firmware_usb_touch.py` / `firmware_usb_touch_probe.cpp` 与 `session_cases.cpp` 补充：(a) 在途 `usb_abs` `swipe` 被断连及 GATT `reset` 中断释放（验证 `tip=1` 序列、`err disconnected` / `err gesture interrupted` 与末帧 `tip=0`）；(b) 将 `hold_interrupted_by_disconnect` 改为或补齐真实 `hold X Y 5000` 中途断连，并增加 `usb_abs` 在途 `hold` 被 GATT `reset` 急停中断测试；(c) 在 `session_cases.cpp` 增加持握 USB 触点期间推进 `clock_ms` 超过 `kGattSessionTimeoutMs` 后 `loop()` 自动释放并校验 `TouchReport` `tip=0` 的用例。

### t055_test_f004 - 触控报告与描述符断言维度及 `hid_session` 桩隔离度可继续加固

- 严重度：minor
- 锚点：AC-001 / AC-002 / AC-003 边界覆盖与测试桩隔离度
- 位置：`tests/unit/test_firmware_usb_touch.py:153-206, 244-254, 286-324`、`tests/unit/hid_session/arduino_stubs.h:201-208`
- 问题：
    1. `test_usb_touch_hold_and_reset_releases_active_contact`（`test_firmware_usb_touch.py:244-254`）未校验 `hold 1234 5678 120` 的实际驻留时长（`touch[1]["at_ms"] - touch[0]["at_ms"] >= 120`）以及 `4 reset` 的零延迟立即释放（`touch[3]["at_ms"] == touch[2]["at_ms"]`）。
    2. `test_usb_touch_swipe_duration_and_trajectory`（`test_firmware_usb_touch.py:286-324`）全部 7 个场景均保持 `y` 不变（仅 X 轴移动），未测 Y 轴或斜向双轴插值；亦未在 `usb_abs` 下测试 `move`（`AbsMouse::move` `MOVE_SCALE=50`）及 `AbsMouse::moveTo` 越界钳位。
    3. `inspect_hid_collections`（`test_firmware_usb_touch.py:153-206`）未断言 Input `flags`（Touch X/Y 为绝对量 `0x02`、Wheel 为相对量 `0x06`）与 Wheel 逻辑范围（`-127..127`）；`tests/unit/firmware_stubs/USBHID.h:25` 的 `addDevice` 亦未校验传入描述符长度与 `_onGetDescriptor` 一致。
    4. `tests/unit/hid_session/arduino_stubs.h:201-208` 将 `id == 10`（`TouchReport` `flags`）与 `id == 12`（`WheelReport.buttons`）同时写入同一全局 `mouse_buttons` 变量；若在触点按下期间触发 `scroll`，`id=12` 的 `buttons=0` 会覆盖 `mouse_buttons` 为 `0`，在 `hid_session` 桩层掩盖触点未释放状态。
- 建议：补充 `hold` 时长/即时 `reset` 耗时断言、斜向/Y 轴 `swipe` 与 `AbsMouse::move`/`moveTo` 边界用例、描述符 `Abs`/`Rel` flags 与 Wheel 范围检查，并在 `hid_session/arduino_stubs.h` 中将 `touch_pressed`（`id == 10`）与 `mouse_buttons`（`id == 12`）分离记录。

## 结论

- 改测方向复核：除上述 `t055_test_f002` 指出的 `unauth_overflow_release` 替换时遗漏 `err auth`/`consumer_releases == 1`/精确报文长度断言之外，其余旧 6 字节 `AbsMouse` 测试的退役处理符合 TDD 规范，未发现“就地修改旧预期迁就新实现”的行为：`tests/unit/test_firmware_swipe.py` 整体删除并在 `tests/unit/test_firmware_usb_touch.py` 中以 7 字节 `TouchReport` 重建全部 7 组时长/轨迹测试（`swipe` 断言语义等价）；`tests/unit/test_firmware_scroll.py` 移除 `test_absolute_vertical_scroll_emits_vertical_report` 并写明由 `test_usb_wheel_channel_separated_and_horizontal_rejected` 替代（`id=12` 独立通道校验）；`tests/unit/test_firmware_sketch.py` 退役 `test_tcp_in_mode_enforces_active_path_guard` 与 `test_valid_tap_emits_move_press_release` 并写明迁至 `test_firmware_usb_touch.py` 新触控契约。
- 本轮新发现：4 条（important 3 条：`t055_test_f001`、`t055_test_f002`、`t055_test_f003`；minor 1 条：`t055_test_f004`）。
- 未进表的提示：`tests/unit/firmware_sketch_probe.cpp:176-191` 仍保留了删除 `tests/unit/test_firmware_swipe.py` 后已无 Python 调用方的 `swipe_*` 分支，且 `tests/unit/test_firmware_usb_touch.py` 模块注释未交叉注明已替代退役的 `tests/unit/test_firmware_swipe.py`；此外 `tests/unit/hid_session/arduino_stubs.h:152` 的 `tud_hid_n_ready` 仅返回 `usb_ready` 而未检查 `usb_mounted`，可在后续清理测试基础设施时一并规整。
- 总体判断：虽然 Python 语法检查（`python3 -m py_compile scripts/*.py tests/e2e/*.py`）、全量单元测试（`pytest tests/unit -v` **458 passed**）、Android `:app`/`:testapp` JVM 单测与构建/lint（`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks` 及 `:testapp:processReleaseMainManifest assembleDebug lintDebug` 全部通过）、模板契约测试（`pytest .repo_template/tests -q -m contract` **393 passed, 1 skipped**）及真实 ESP32-S3 合一固件编译（`./src/firmware/build.sh` 通过，`1184620` B）均已独立复验通过，但存在 `suspend_release_and_wakeup` 假绿、退役替换断言弱化及「滑动中断释放 / 在途 USB `hold` 急停 / GATT 会话超时释放」测试缺口 3 项 important blocking finding，故本轮判定 FAIL。
- 系统性 follow-up：无（已有 `t006`、`t014`、`t033`、`t047` 等覆盖旧框架，本次缺口均直接属 `t055` 新增有线 Digitizer 触控屏回归范围，应在本 task 内补齐）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复验 `test_firmware_usb_touch.py` 对 `AbsMouse::DESCRIPTOR` 与 Feature Report ID 11 的解析校验（`0x0D/0x04`、`Tip Switch`/`Contact ID`/`X/Y 0..32767`/`Contact Count`/`Contact Count Maximum=2`、无键盘 Usage），以及 `tap`（`0` 与 `32767` 边界）、`hold`、`swipe`（按下移动抬起全序列）与 `press`+`reset` 的 7 字节 `TouchReport` 输出，并已复跑 `pytest tests/unit -v` 与 `session_cases` 全通过。
- AC-002：TICK-VOID，re_verified。独立复验确认独立滚轮通道（`id=12`）、水平滚动拒错、`type`/`key` 拒错与切模释放已有测试支撑，但 `suspend_release_and_wakeup` 实际在挂起前从未按压成功（`reply=err usb release pending`、零 `tip=1` 报告）造成假绿（`t055_test_f001`），`unauth_overflow_release` 替换时丢失 `err auth`/`consumer_releases == 1`/单条 `(0,0)` 报告断言（`t055_test_f002`），且 GATT 会话超时联动释放 USB 触点缺失接入 `hid_bridge.ino` 的验证（`t055_test_f003`）。
- AC-003：TICK-VOID，re_verified。已独立重跑并通过 `py_compile`、`pytest tests/unit -v`（458 passed）、`./src/gradlew` Android 单测/构建/lint、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）及 `./src/firmware/build.sh` 真实固件编译；但明确要求的「滑动中断释放」在全仓无任何测试覆盖、在途 `usb_abs` `hold` 急停/断连错用 `press_for`（`t055_test_f003`），且 `suspend_release_and_wakeup` 属假行为绿灯（`t055_test_f001`），不足以支撑 AC-003 完整打勾。
- AC-004：TICK-VALID，trust_prior。依赖 `task.md`「未知契约清单」与 `progress.md` 记录的 2026-12-04 魅族 20 物理接入 ESP32-S3 原生 USB OTG 真机实测证据（`EventHub`/`dumpsys input` 分类为直驱 `TOUCH_SCREEN` 且无 `ROTARY_ENCODER`、独立 `CURSOR` 滚轮 `HaveVWheel: true`、`-keyb/v/h` 下搜狗软键盘弹出、`TestInputProbeActivity` `flags=0`、`TestCanvasActivity` 画线命中与 `hold_reset` 51ms 中断释放）。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-04T01:49:58+08:00)

- task：`t055_usb_hid_touchscreen_descriptor`
- spec：`docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`
- diff_anchor：`f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- target：`git diff f439669513f6539dd8b0da788b9cf1ffc68cbcbf`
- round：2
- reviewed_at：2026-12-04T01:49:58+08:00

reviewed_scope: e35158edd3f55c48

## Findings

无（0 条新发现）。

## 结论

- 前轮 finding 复核：
    - `t055_test_f001`：**已消除**。`tests/unit/firmware_usb_touch_probe.cpp:190-218` 改为先完成 `hello` 鉴权并执行 `1 press` 确认产出 1 条 `tip=1` 报告（`pressed_reports=1`），再置 `usb_suspended = true` 触发挂起态 `tud_remote_wakeup()` 与在途零报告（`reports_while_suspended=1`）、验证重连收到 `err usb release pending` 且零新报告（`reports_after_reject=1`），最后在 `usb_suspended = false` 唤醒后由 `flushSessionRelease()` / `refreshActivePath()` 发出 `tip=0` 释放报告并成功重连 `3 ping`；`tests/unit/test_firmware_usb_touch.py:349-365` 精确校验各客户端 `replies`、`usb_wakeups >= 1`、`consumer_releases >= 1`、`len(touch) == 2`（`tip=1` 到 `tip=0` 且 `(x,y,contact_count)==(0,0,1)`）及释放时间戳 `>= wake_at_ms`；`tests/unit/firmware_stubs/USBHID.h:28-35` 与 `tests/unit/firmware_stubs/tusb.h:21-24` 已补齐 `usb_mounted && !usb_suspended`（`tud_hid_n_ready(0)`）门控与 `usb_wakeups` 计数，`tests/unit/firmware_stubs/WiFi.h:12-18,75-77` 与 `tests/unit/firmware_stubs/stubs.cpp:23-24,48` 支持多客户端独立回包追踪。
    - `t055_test_f002`：**已消除**。`tests/unit/test_firmware_usb_touch.py:310-377` 已将原合并参数化用例拆分为 `test_unauthenticated_overlong_request_is_auth_failure_and_releases_touch_and_consumer`、`test_usb_hold_interrupted_by_disconnect_releases_touch_early`、`test_usb_suspend_releases_contact_on_wakeup_and_guards_pending_auth` 与 `test_usb_mode_switch_releases_active_contact` 四个独立测试：其中 `unauth_overflow_release` 完整校验 `replies == ["err auth"]`、`typed == ""`、`keyboard_presses == ""`、`consumer_releases == 1`、`len(reports) == 1` 及精确 7 字节报文 `[(0, 0, 0, 0, 1)]`；断连与切模用例均校验完整 `replies`、`consumer_releases` 与 `[tip=1, ..., tip=0]` 序列及时间戳约束。
    - `t055_test_f003`：**已消除**。已补齐全部三项缺口：(1) `tests/unit/firmware_usb_touch_probe.cpp:182-188` 与 `tests/unit/test_firmware_usb_touch.py:336-346` 覆盖在途 `usb_abs` `swipe 100 200 10000 12000 2000` 断连中断（验证 `1 err disconnected`、`consumer_releases == 1`、中间 `tip=1` 轨迹点、终点前截断及 `< 500ms` 提前 `tip=0` 释放）；(2) `tests/unit/firmware_usb_touch_probe.cpp:174-180` 与 `tests/unit/test_firmware_usb_touch.py:323-333` 将 `hold_interrupted_by_disconnect` 改为真实 `1 hold 4000 5000 5000` 触发 `waitWhileControlling` + `releaseAtPosition`（验证 `1 err disconnected`、`consumer_releases == 1`、`[(1,0,4000,5000,1), (0,0,4000,5000,1), (0,0,4000,5000,1)]` 及 `< 200ms` 提前抬起），同时 `tests/unit/hid_session/session_cases.cpp:516-585` 与 `tests/unit/test_hid_session_firmware.py:112` 在 `prod` 与 `wifi_debug` 双构建下验证 `usb_abs` 在途 `hold` 与 `swipe` 被 GATT `reset` 急停立即中断（忙命令返回 `err gesture busy`、`reset` 返回 `ok`、手势返回 `err gesture interrupted` 并清零触点，且顺带验证按下触点期间发送 `scroll -3 0` 不清除 `usb_touch_pressed`）；(3) `tests/unit/hid_session/session_cases.cpp:586-611` 与 `tests/unit/test_hid_session_firmware.py:113` 在真实 `hid_bridge.ino` 主循环中推进 `clock_ms` 超过 `kGattSessionTimeoutMs`（10s），验证 BLE 链路不断开时仅会话超时即可触发 `releaseAll()` 释放 USB 触点且后续请求返回 `err auth`。
    - `t055_test_f004`：**已消除**（含 Round 1 未进表提示）：`tests/unit/test_firmware_usb_touch.py:292-293` 已补齐 `hold` 驻留 `>= 120ms` 与 `reset` 零延迟释放（`touch[3]["at_ms"] == touch[2]["at_ms"]`）断言；`tests/unit/firmware_usb_touch_probe.cpp:111-126,148-158,258-259` 与 `tests/unit/test_firmware_usb_touch.py:259-279,390-421` 已覆盖斜向 `swipe_diagonal`、纯 Y 轴 `swipe_vertical_only` 双轴插值进度以及 `AbsMouse::moveTo`/`move`（含未按下不发报、协议栈与直调 `MOVE_SCALE=50` 越界钳位）；`tests/unit/test_firmware_usb_touch.py:188,210,229-230` 与 `tests/unit/firmware_stubs/USBHID.h:22,26` 已核对 `addDevice` 长度一致、Touch `flags == 0x02`（Abs）、Wheel `flags == 0x06`（Rel）与逻辑范围 `(-127, 127)`；`tests/unit/hid_session/arduino_stubs.h:66-69,108,158,204-218` 已隔离 `usb_touch_pressed`（`id=10`）与 `usb_wheel_buttons`（`id=12`）、`SendReport` 返回 `bool` 且 `tud_hid_n_ready(0)` 检查 `usb_mounted && usb_ready`；此外 `tests/unit/firmware_sketch_probe.cpp` 已清理死 `swipe_*` 分支，`tests/unit/test_firmware_usb_touch.py:3` 已注明替代退役的 `tests/unit/test_firmware_swipe.py`。
- 改测方向复核：无「迁就实现」的改测；所有退役的旧 6 字节 `AbsMouse` 测试已在 `tests/unit/test_firmware_usb_touch.py` 以等效或更严格的 7 字节 `TouchReport` 与 4 字节 `WheelReport` 断言完整重建。
- 本轮新发现：0 条
- 未进表的提示：无
- 总体判断：Round 1 全部 4 项 finding（含 3 项 important blocking finding）及未进表清理提示均已按 diff 与代码/测试实证彻底消除，未引入新缺陷或危险断言模式，且已独立复跑通过 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -v`（**466 passed**）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（`BUILD SUCCESSFUL`）、`pytest .repo_template/tests -q -m contract`（**393 passed, 1 skipped**）与 `./src/firmware/build.sh`（真实 ESP32-S3 合一固件编译通过，`1184620` B），本轮判定 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复验 `tests/unit/test_firmware_usb_touch.py` 对 `AbsMouse::DESCRIPTOR` 与 Feature Report ID 11 的解析断言（`0x0D/0x04`、`Tip Switch`/`Contact Identifier`/`X/Y 0..32767`、`flags=0x02`、`Contact Count`/`Contact Count Maximum=2`、`addDevice` 长度校验及无键盘 Usage），以及 `tap`（`0..32767`）、`abs_mouse_direct_bounds`/`usb_abs_move_and_clamp` 钳位与 `MOVE_SCALE=50`、`hold`、含水平/垂直/斜向的 9 组 `swipe` 与 `press`+`reset` 7 字节 `TouchReport` 序列，并复跑 `pytest tests/unit -v`（466 passed）全部通过。
- AC-002：TICK-VALID，re_verified。独立复验 `test_usb_wheel_channel_separated_and_horizontal_rejected` 与 `test_firmware_scroll.py`（独立 `Consumer Control / Mouse` 滚轮 `id=12`、`flags=0x06`、`-127..127`、水平滚动拒错）、`test_usb_touch_tap_bounds_guard_and_keyboard_rejection`（`type`/`key` 显式拒绝且零键盘报文）、`test_unauthenticated_overlong_request_is_auth_failure_and_releases_touch_and_consumer`、`test_usb_suspend_releases_contact_on_wakeup_and_guards_pending_auth`（先按压后挂起唤醒释放）、`test_usb_mode_switch_releases_active_contact` 及 `session_cases.cpp`（在途 `usb_abs` `hold`/`swipe` 被 GATT `reset` 中断、按住触点滚轮不粘连及 `kGattSessionTimeoutMs` 超时释放 USB 触点）全部通过。
- AC-003：TICK-VALID，re_verified。已在工作区独立重跑通过 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -v`（**466 passed**，含 `test_firmware_usb_touch.py` 18 项与 `test_hid_session_firmware.py` `prod`/`wifi_debug` 双构架）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest --rerun-tasks :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（`BUILD SUCCESSFUL`）、`pytest .repo_template/tests -q -m contract`（**393 passed, 1 skipped**）及 `./src/firmware/build.sh`（真实 ESP32-S3 镜像 `1184620` B 编译通过），覆盖触控报告序列、坐标边界、长按/滑动中断释放、滚轮路径及无键盘不变量。
- AC-004：TICK-VALID，trust_prior。依赖 `docs/tasks/t055_usb_hid_touchscreen_descriptor/task.md`「未知契约清单」与 `progress.md` 记录的 2026-12-04 魅族 20 物理接入 ESP32-S3 原生 USB OTG 真机实测证据（且 Round 2 相对真机实测版本 `src/` 固件与 App 零改动）：`EventHub`/`dumpsys input` 归类为直驱 `TOUCH_SCREEN`（`TOUCH | TOUCH_MT | EXTERNAL`、`ABS_MT_SLOT 0..1`、无 `ROTARY_ENCODER`）与独立 `CURSOR` 滚轮通道（`HaveVWheel: true`），`-keyb/v/h` 下搜狗软键盘正常弹出，`TestInputProbeActivity` `flags=0`、`TestCanvasActivity` 精准画线与 `hold_reset` 51ms 中断抬起。

coverage = 3 / 4

verdict: PASS
