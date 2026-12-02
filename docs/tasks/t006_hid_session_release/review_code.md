# Task review t006（reviewer_focus: 代码）

- task：`t006_hid_session_release`
- spec：`docs/tasks/t006_hid_session_release/task.md`
- diff_anchor：`7b592a4c001754b3d009a7cfa264b6dca245abd9`
- target：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`
- round：2
- reviewed_at：2026-12-02T14:06:07+08:00

## Round 2 (2026-12-02T14:06:07+08:00)

本轮按用户要求以 Round 2 报告覆盖本文件；第 1 轮报告的 finding 复验结论见下方「结论」，AC 判定以本轮重新列出的内容为准。

reviewed_scope: 0a79d8451f12eb68

## Findings

本轮无新增结构化 finding。第 1 轮 `t006_code_f001`（minor：USB 挂起时释放待处理项无主动唤醒）已修复，关闭结论见「结论」。

## 结论

- 前轮 finding 复核（Round 2）：
    - `t006_code_f001`：已消除。`src/firmware/hid_bridge/hid_bridge.ino:318-331` 的 `flushSessionRelease()` 在 `tud_hid_n_ready(0)` 为 false 且 `tud_suspended()` 为 true 时调用 `tud_remote_wakeup()`，随后保留 `releasePending`，由 `loop()` 顶部（`hid_bridge.ino:452`）下一轮重试；`disconnectClient()`（`hid_bridge.ino:333-340`）自身即调用该函数，断开瞬间就请求唤醒，不再依赖 `authenticated` 为真才运行的 1 秒 status 路径（`hid_bridge.ino:487-490` → `usbReady()` `:79-85`）。原 finding 描述的「释放项永久 pending、合法重连被无限期拒绝」路径已不存在。
    - 修复真实性独立验证：在 `.scratch` 副本删除 `hid_bridge.ino:322` 一行后重新编译，当前 `usb_suspended` 用例在 `tests/unit/hid_session/session_cases.cpp:55` 的 `usb_wakeups == 1` 断言处失败（挂起/恢复各再进入一次 `loop()` 时断言 `== 2`，`:56-57`）；恢复原实现后 `pytest tests/unit -q` 56 项通过（固件会话 9 场景 × 绝对/相对两模式 = 18 项）。用例同时覆盖挂起期 `err usb release pending` 拒绝交接（`:58-60`）、恢复后完成释放（`:61-65`）并接受新会话且确认时无残留输入（`:66-68`），闭环了原 finding 的恢复路径。
    - 未发现修复引入新问题：唤醒只在 `releasePending` 且挂起时触发；USB 就绪时 `releaseAll()` 的三类报告经 Arduino `USBHID::SendReport()` 同步等待传输完成（`libraries/USB/src/USBHID.cpp:332-370`，其 `ready()` 即 `tud_hid_n_ready(0)`），随后 `releasePending = !tud_hid_n_ready(0)`（`hid_bridge.ino:330`）能正常清零，不存在「刚发送即判 busy 导致永久 pending」；`tud_remote_wakeup()` 与 `tud_suspended()` 在 ESP32 core 4.0.0 的 TinyUSB 库中均有导出符号（`libarduino_tinyusb.a`），离线编译路径成立。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 491 行（实现源码阈值 400，本 task 净增约 60 行）；Arduino 主 `.ino` sketch 受单文件构建约束，未进表。
    - 圈复杂度：`serviceCandidate()` 约 CC 11、`loop()` 约 CC 14（≥10 提示，\<15 出表阈值）；未因此产生可观测分支遗漏。
    - 唤醒未节流：`releasePending` 为真且挂起期间，`loop()` 每轮（约 20–50 ms）调用一次 `tud_remote_wakeup()`；若宿主未授予 remote wakeup 会持续重试。该调用幂等、与既有 `usbReady()`（`hid_bridge.ino:79-85`）约定一致，离线无证据表明有害，未进表。
    - 边界：`tud_mounted()` 为 false（USB 完全未连接）时既不唤醒也不释放，`releasePending` 长期为真并持续拒绝新会话；README 已声明 "defers release until USB is ready"，且该形态下 HID 本就不可用，属已知设计边界。
    - 范围外观察：`runCommand` 的 `reset` 分支（`hid_bridge.ino:185-188`，本 diff 未改）在 USB 挂起时仍会调用 `releaseAll()` 并返回 `ok`，报告被丢弃且不置 `releasePending`；下一次输入报告会用库内已清零的按键状态自然纠正，未形成持续性粘键，故仅在结论提示。
    - 审查期间交付变动：14:03 前后 `tests/unit/hid_session/session_cases.cpp`、`tests/unit/test_hid_session_firmware.py` 被并发修改（新增 `reset_while_suspended`、唤醒断言改为精确计数），生产固件未变。本报告已按修改后内容重新复验，并绑定当前指纹；并发改测属流程观察，不据此出 finding。
- 总体判断：第 1 轮唯一 minor 已由真实修复关闭并有变异敏感测试支撑，本轮未发现新的 critical / important，AC-001、AC-002 打勾成立，可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`disconnectClient()`（`hid_bridge.ino:333-340`）在 TCP 断开（`:470`）与 Wi-Fi 掉线（`:459-467`）统一置 `releasePending` 并立即 `releaseAll()`，覆盖鼠标、键盘、Consumer Control，并清 `holdUntil`；`flushSessionRelease()`（`:318-331`）在 USB 不可用时请求唤醒并保留待处理项，`loop()` 每轮重试（`:452`）。我重跑 `pytest tests/unit -q` 得 56 passed，其中绝对/相对两模式各跑 `tcp_close`、`wifi_drop`、`wifi_and_tcp_drop`、`usb_suspended`（`session_cases.cpp:39-68`），断言三类 HID 释放态、挂起期保持待处理并拒绝交接、恢复后释放并接受新会话；删除唤醒行后 `usb_suspended` 在 `usb_wakeups == 1` 失败，证明修复被真实断言覆盖。
- AC-002：TICK-VALID，re_verified。候选连接使用独立 `candidate`/`helloLine` 与 3 秒超时（`hid_bridge.ino:347-361`），只有合法 hello 且 `authenticated` 旧会话先经 `disconnectClient()`（清 `inputLine`、`holdUntil` 并完成释放，`:333-340`、`:376`）后才移交并回 `ok hello`；释放未完成时以 `err usb release pending` 拒绝（`:377-381`）。`pending_auth`/`rejected_auth`/`auth_timeout`/`verified_handover` 用例通过（`session_cases.cpp:78-111`）；我独立做两次变异：删除 `:376` 的 `if (authenticated) disconnectClient();` 后 `verified_handover` 在 `!next->hello_ack_with_input`（`:106`）失败，删除 `disconnectClient()` 中的 `inputLine = ""` 后同一用例在 `next->replied("2 ok")`（`:111`）失败，说明「接管前释放」与「清除旧缓冲」均被真实断言锁定。

coverage = 2 / 2

verdict: PASS
