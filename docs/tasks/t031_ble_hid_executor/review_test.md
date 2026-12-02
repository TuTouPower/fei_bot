# Task review t031（reviewer_focus: 测试）

- task：`t031_ble_hid_executor`
- spec：`docs/tasks/t031_ble_hid_executor/task.md`
- diff_anchor：`d75cf2bd384e185714da44d2aa0f81e930c8bcc8`
- target：`git diff d75cf2bd384e185714da44d2aa0f81e930c8bcc8`
- round：1
- reviewed_at：2026-12-02T20:53:16+08:00

reviewed_scope: fb72adbec59f5b5b

## Findings

### t031_test_f001 - BLE 释放测试由替身直接生成预期释放状态

- 严重度：important
- 锚点：AC-004，恢复和控制权交接时先释放鼠标、键盘及 Consumer 状态，再接收新输入。
- 位置：`tests/unit/test_hid_session_firmware.py:19`、`tests/unit/hid_session/ble_hid.h:12`、`tests/unit/hid_session/session_cases.cpp:28`、`src/firmware/hid_bridge/ble_hid.h:68`
- 问题：独立重跑和 C++ 编译器 include trace 确认 BLE 会话探针编入测试目录的 `ble_hid.h`。这份替身用三个赋值直接生成 `checkReleased()` 断言的鼠标、键盘和 Consumer 释放状态，键盘本地 `clear()` 为空。即使生产 `BleHid::release()` 漏发键盘或 Consumer 中性报告，现有 BLE 会话探针仍会通过。真实会话记录验证了 BLE 离线拒绝和鼠标交接的 `DOWN, UP, DOWN, UP`，其余释放通道目前只有替身证据。
- 建议：让 host 探针编入生产 `ble_hid.h`，在 Arduino BLE 接口层模拟连接、订阅和 `notify`，检查三种中性负载及其顺序。让任一通知失败的用例证明收到完整释放前输入仍被拒绝。

## 结论

- 改测方向复核：无。两个 USB 模式原有的九种用例和断言均保留。参数化增加 BLE 分支。
- 本轮新发现：1 条。
- 未进表的提示：已核对测试可信度、AC 覆盖、异步条件、错误路径、mock 边界及危险模式。除已列替身问题外，未发现旧断言删除、弱化、跳过、独占或吞错。用户确认按普通鼠标方式交付，契约变更与确认一致。
- 总体判断：独立重跑固件会话、协议、Mac HID 客户端和编排相关测试，共 191 项通过。AC-004 的实际 BLE 释放仍缺完整验证。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，trust_prior。核对实施会话中的首次发现与配对、手机关闭再开启蓝牙，以及板子重启后无需重新配对的连接输出。留存的蓝牙配对记录、板子状态及重启后准确输入结果支持验收。
- AC-002：TICK-VALID，trust_prior。核对留存的 Android 光标截图、测试 App 鼠标点按及拖动事件，以及实施会话中列表首项变化、三段 ASCII、Ctrl+A 和 Home / Back 前台验证结果。
- AC-003：TICK-VALID，re_verified。重跑 `test_hid_gestures_relative_mode_fails_before_any_gesture`，核对编排在零次手势时拒绝。板子返回 `mode=rel` 及 `tap` 报错来自实施侧实机输出。
- AC-004：TICK-VOID，re_verified。独立执行会话探针并通过编译器 include trace 验证其使用测试替身。实施会话的离线拒绝及实机鼠标交接支持部分行为，无法取代剩余通道的生产释放验证。
- AC-005：TICK-VALID，re_verified。独立重跑 USB 相对和绝对模式的 18 个会话探针，以及现有 Mac 客户端和固件协议测试，验证鉴权、回复、会话释放和输入协议。

coverage = 3 / 5

建议合并前人工抽查 trust_prior 项。

verdict: FAIL

## Round 2 (2026-12-02T21:22:47+08:00)

- round：2
- reviewed_at：2026-12-02T21:22:47+08:00
- target：`git diff d75cf2bd384e185714da44d2aa0f81e930c8bcc8`

reviewed_scope: ff92004b58617ffb

### Findings

本轮无新 finding。

### 结论

- 前轮 finding 复核：`t031_test_f001` **已消除**。`tests/unit/hid_session/ble_hid.h` 已删除；`tests/unit/test_hid_session_firmware.py:22-26` 将生产 `src/firmware/hid_bridge/ble_hid.h` 复制进编译目录，经编译器 `c++ -std=c++20 -DUSE_BLE_HID=1 -H -E` include trace 与 `cmp` 校验确认编入生产 `src/firmware/hid_bridge/ble_hid.h` 及 Arduino BLE 边界替身 `tests/unit/hid_session/BLE.h`。`BLECharacteristic::notify`（`tests/unit/hid_session/BLE.h:65-72`）按 Report ID 与真实报告长度（Keyboard 8B、Mouse 5B、Consumer 2B）更新按键状态，配合 `tests/unit/hid_session/session_cases.cpp:129-195` 的 `ble_reconnect`、`ble_unavailable_at_auth`、`ble_partial_subscription`、`ble_notify_failure`、`ble_owner_and_timeout` 验证三通道中性释放、部分订阅或通知失败阻塞就绪与重试释放、以及未完成释放前拒绝新输入。
- 改测方向复核：无。两个 USB 模式原有的 18 项会话用例与断言均完整保留，新增 BLE 分支与外部 BLE SDK 边界替身未见「迁就实现」的改测。
- 本轮新发现：0 条。
- 未进表的提示：1）`tests/unit/hid_session/session_cases.cpp:165-176` 的 `ble_notify_failure` 在 `1 err phone ble release pending` 后直接推进 20 ms 恢复，未在期间额外插一条输入验证 `err phone ble unavailable`（该拒绝语义已由 `ble_reconnect` 与 `ble_unavailable_at_auth` 覆盖）；2）宿主机 BLE 用例未单独请求 `status` / `tap` / 重连后键盘输入（`status.mode=rel` 与 `tap` 拒收与 `USE_ABS_MOUSE=0` 共用 `#if USE_ABS_MOUSE` 分支且有真机实测记录）。以上属可选扩展，不阻断。
- 总体判断：前轮 blocker `t031_test_f001` 已彻底消除，独立重跑 `tests/unit/test_hid_session_firmware.py`、`tests/unit/test_hid_client.py`、`tests/unit/test_e2e_agent.py`、`tests/unit/test_firmware_scroll.py` 共 130 项，以及补充 USB 固件回归 `tests/unit/test_firmware_protocol.py`、`tests/unit/test_firmware_sketch.py`、`tests/unit/test_firmware_relative_move.py`、`tests/unit/test_firmware_swipe.py` 共 112 项（合计 242 项）全部通过，未发现新缺陷或危险模式。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，trust_prior。依赖实施阶段真机验证记录（独立供电下魅族 20 首次发现配对、蓝牙开关重连及板子重启无需重新配对并恢复输入），并由宿主机 `ble_owner_and_timeout` 复验首配主设备持久化与非主设备拒绝。
- AC-002：TICK-VALID，trust_prior。依赖实施阶段真机光标、点击、按住拖动、滚动、ASCII 与组合键及 Home / Back 前台变化实测记录（符合可测试性声明）。
- AC-003：TICK-VALID，re_verified。独立重跑 `tests/unit/test_e2e_agent.py` 的 `test_hid_gestures_relative_mode_fails_before_any_gesture` 验证相对模式下编排在零次手势时拒绝；重跑 `tests/unit/test_hid_session_firmware.py` 的 BLE `ble_reconnect` 验证相对移动与按键命令，结合 `#if USE_ABS_MOUSE` 共享编译分支及真机 `status.mode=rel` / `tap` 拒收结果成立。
- AC-004：TICK-VALID，re_verified。独立运行 `tests/unit/test_hid_session_firmware.py` 全部 12 项 BLE 会话探针并通过 `-H -E` include trace 确认编入生产 `src/firmware/hid_bridge/ble_hid.h`，验证 BLE 未就绪拒绝不堆积、BLE/Wi-Fi/TCP 断开及认证交接清除按住状态、部分订阅或 `notify` 失败阻塞就绪及 20 ms 重试发送三通道中性报告后再接收新输入。
- AC-005：TICK-VALID，re_verified。独立重跑 `tests/unit/test_hid_session_firmware.py` 的 18 项 USB 相对/绝对会话探针、`tests/unit/test_hid_client.py`、`tests/unit/test_firmware_scroll.py`、`tests/unit/test_firmware_protocol.py`、`tests/unit/test_firmware_sketch.py`、`tests/unit/test_firmware_relative_move.py` 和 `tests/unit/test_firmware_swipe.py`，全部通过。

coverage = 3 / 5

建议合并前人工抽查 trust_prior 项。

verdict: PASS
