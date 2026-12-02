# Task review t033（reviewer_focus: 测试）

- task：`t033_esp32_dual_hid_gatt_control`
- spec：`docs/tasks/t033_esp32_dual_hid_gatt_control/task.md`
- diff_anchor：`31548127dcfd2430ad09f47ca2334630c1ba4e78`
- target：`git diff 31548127dcfd2430ad09f47ca2334630c1ba4e78`
- round：1
- reviewed_at：2026-12-02T22:31:32+08:00

reviewed_scope: 8312deaa2368f3d0

## Findings

本轮无 finding。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 改测方向复核：`tests/unit/test_hid_session_firmware.py` 仅把 `routing.h`、`control_session.h` 加入 fixture 拷贝清单，原因是 `hid_bridge.ino` 新增无条件 include 这两个头；断言未改、未弱化，属必要测试基础设施维护，不是迁就实现的改测。其余无改测。
- 本轮新发现：0 条。
- 未进表的提示：
    - AC-004 相对 anchor 由「真机实测通过」改写为「离线准备就绪 + 真机转 `p033`」。`task.md` 已如实声明真机不验、`p033` 登记与「打勾不代表真机结果」；spec 上下文区、`docs/pending/p033_t033_dual_mode_device_verify.md`（status `todo`）与该表述一致，按已批准决策处理，不出 finding。
    - 危险模式扫描：新增测试无 `assert True` 恒真断言、无删/反转/注释断言、无 `.skip`/`.only`、无 `xfail`、无 `type: ignore`、无 mock 掉被测逻辑。`tests/unit/dual_mode_probe.cpp` 是对生产头 `routing.h` / `control_session.h` / `protocol.h` 的薄 CLI 包装，断言打在被试生产决策函数上，不是平行实现。
    - 审阅期间 `src/firmware/hid_bridge/hid_bridge.ino`、`src/firmware/hid_bridge/gatt_control.h`、`docs/tasks/t033_esp32_dual_hid_gatt_control/progress.md`、`docs/pending/p033_t033_dual_mode_device_verify.md` 被并行修改（GATT 队列改 portMUX 临界区、+1 帧缓冲使超长帧可被子状态机拒绝、p033 增补并发压测项）。派审时注入的 scope 值因这些改动已过期；本报告 `reviewed_scope` 为写作时刻重算值，`review-status` 确认 test 报告 scope 已对齐，但 code 报告仍写派审旧值导致 `review_scope=stale`。合并前须让两份报告 scope 同时对齐最终内容。
    - 跨核 SPSC 队列与 GATT 写回调临界区属硬件耦合边界，host probe 无法覆盖；p033 已列并发压测项，属可选覆盖扩展，非 AC 缺口。
- 总体判断：AC-002 / AC-003 由 host probe 直接调用生产头逐条复验通过，AC-001 的既有单测与离线双模编译、AC-004 的离线准备与 p033 声明均有实证。`pytest tests/unit -q` → 383 passed。无未解决 critical / important，AC 复验全部 TICK-VALID。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。复跑 `pytest tests/unit -q` → 383 passed，其中新增双模两文件 61 passed，既有协议边界单测通过（fixture 补拷两个新头后旧测试仍绿）；`src/firmware/hid_bridge/build/esp32.esp32.esp32s3/build.options.json` 显示 `compiler.cpp.extra_flags=-DDUAL_MODE=1 -DUSE_BLE_HID=0 -DUSE_ABS_MOUSE=1`，同目录存在编译产物 `hid_bridge.ino.bin`，证明单镜像含 USB 绝对 HID、BLE 相对 HID 与 GATT 控制并通过 esp32 core 4.0.0 离线编译。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_firmware_dual_mode.py::test_active_path_prefers_mounted_usb` 四组 usb/ble 组合断言 `pathName(choosePath(...))` 为 `usb_abs` / `ble_rel`；`::test_absolute_commands_allowed_only_on_usb_path` 断言 `abs`/`tap`/`hold`/`swipe` 仅 USB 通路放行、BLE 通路拒绝；`::test_relative_and_utility_commands_allowed_on_ble_path` 断言 14 条相对与工具指令在 BLE 通路放行；`::test_malformed_command_is_not_considered_allowed` 断言畸形绝对指令不被放行。断言经 `tests/unit/dual_mode_probe.cpp` 调用生产 `routing.h` / `protocol.h`，实跑通过。
- AC-003：TICK-VALID，re_verified。`tests/unit/test_firmware_dual_mode.py` 八项会话测试覆盖：未鉴权输入被拒且 `cmd=unknown`（无 Command，故无 HID 报告）、错 token 后正确 `hello` 鉴权、超 512 字节帧被拒且会话保持、坏 request id 与坏参数被拒、超时释放并去鉴权、无新帧时超时可检测（60100/60101 边界）、重新 `hello` 接管释放、断链单发释放并去鉴权。均经 probe 调用生产 `control_session.h`，实跑通过。
- AC-004：TICK-VALID，re_verified。打勾范围按 AC 文本仅为离线准备就绪：离线编译由 build 产物 `DUAL_MODE=1` flags 与 `.bin` 复验；真机部分该 AC 明确声明本 task 不验，登记 `docs/pending/p033_t033_dual_mode_device_verify.md`（status `todo`），`task.md` 与 spec 上下文区的声明一致。

coverage = 4 / 4

verdict: PASS
