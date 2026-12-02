# Task review t006（reviewer_focus: 测试）

- task：`t006_hid_session_release`
- spec：`docs/tasks/t006_hid_session_release/task.md`
- diff_anchor：`7b592a4c001754b3d009a7cfa264b6dca245abd9`
- target：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`
- round：1
- reviewed_at：2026-12-02T13:50:01+08:00

reviewed_scope: 845b7f908020fc06

## Findings

### t006_test_f001 - 相对模式专用释放路径在替身下不可观测，变异删除该行仍全绿

- 严重度：minor
- 锚点：测试可信（相对模式 HID 释放分支缺少可区分证据）；不影响 AC-001/AC-002 的打勾成立性
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:321-324`、`tests/unit/hid_session/arduino_stubs.h:159-163`
- 问题：`flushSessionRelease()` 在 `!USE_ABS_MOUSE` 下额外调用 `mouse.move(0, 0)`（注释称相对库仅在本地按键状态变化时才发送释放报告）。替身 `USBHIDMouse::release()` 走 `buttons()`，值变化时已直接 `move(0,0)` 发送，因此该行与替身行为重叠、无法区分。实测：在临时副本中删除 `hid_bridge.ino:321-324` 后，`relative` 模式 8 个场景仍全部通过。即该生产分支没有测试证据，若真实库语义与替身不同，测试无法发现。
- 建议：最小修复方向二选一——(a) 让替身 `release()` 只在显式 `move()` 发送时更新可见报告状态，使相对模式的额外 `move(0,0)` 成为被测行为；(b) 若确认该行冗余，删掉它并在 README 说明相对库释放语义。二者都属测试/实现一致性整理，不阻断。

### t006_test_f002 - 「重复清理保持安全」仅在 loop 复入层验证，未直接重复触发清理函数

- 严重度：minor
- 锚点：AC-001「重复清理保持安全」的验证强度
- 位置：`tests/unit/hid_session/session_cases.cpp:39-44`
- 问题：`tcp_close` 场景连续两次 `loop()` + `checkReleased()` 证明「断开后再进入循环仍处于已释放状态且不崩」。但首次 `disconnectClient()` 后 `authenticated=false`，第二次 `loop()` 不会再调用 `disconnectClient()`/`flushSessionRelease()` 的释放分支；`usb_suspended` 在 `releasePending=true` 期间也只调用一次 `loop()`。因此清理函数本身在同一状态上被重复调用的幂等性未被直接覆盖。
- 建议：在 `usb_suspended` 挂起期间与恢复后各多调一次 `loop()`，或在 `tcp_close` 后再喂入一次「等价清理」路径，使 `flushSessionRelease()`/`releaseAll()` 的重复调用进入用例。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮。
- 改测方向复核：无。diff 未修改或删除任何既有测试，仅新增 `tests/unit/test_hid_session_firmware.py`、`tests/unit/hid_session/session_cases.cpp`、`tests/unit/hid_session/arduino_stubs.h`，不存在「让断言迁就实现」的改测。
- 本轮新发现：2 条（均 minor）。
- 未进表的提示：
    - `wifi_and_tcp_drop` 场景中 WiFi 分支在 `hid_bridge.ino:454-463` 先 `return`，TCP 断开检查 `hid_bridge.ino:465` 不会执行，该场景实际只验证 WiFi 路径，与 `wifi_drop` 基本等价；TCP 路径已由 `tcp_close` 单独覆盖，故不构成缺口。
    - `tcp_close` 未在断开前显式断言三个 HID 处于按下状态，理论上存在「press 未生效导致释放测试空转」的风险；该风险已被 `pending_auth`/`rejected_auth`/`auth_timeout`（`session_cases.cpp:68`、`77`、`84`）在同一 helper 上断言 `mouse_buttons && keyboard_pressed && consumer_pressed` 交叉排除，故不进表。
    - 替身 `USBHIDKeyboard::press`/`USBHIDConsumerControl::press`（`arduino_stubs.h:176`、`181`）在 `usb_ready=false` 时仍记录按下，与真实库 suspend 时返回失败的语义不同；当前用例不在暂停期按键，不影响本轮 AC 判定，属后续扩展用例时的替身保真度问题。
- 总体判断：测试直接编译并驱动生产 `loop()` 控制流（`#include "hid_bridge.ino"`），替身只落在 WiFi/USB HID/时钟边界；绝对与相对两种模式 × 8 场景 16 项全部通过，且变异验证表明 TCP 断开、Wi-Fi 断开、键盘/Consumer 释放、未认证候选不接管、确认前释放、旧缓冲与 `holdUntil` 清除均被真实断言捕获。仅余 minor，可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tcp_close`/`wifi_drop`/`wifi_and_tcp_drop` 在 relative、absolute 两模式均通过并断言三类 HID 已释放、二次 `loop()` 仍释放；变异删除 `keyboard.releaseAll()` 或 `consumer.release()` 分别被 `tcp_close`、`wifi_drop` 捕获。
- AC-002：TICK-VALID，re_verified。`pending_auth`/`rejected_auth`/`auth_timeout` 断言未认证候选不替换旧会话且三类 HID 保持按下；`verified_handover` 断言 `ok hello` 前 `hello_ack_with_input=false`、旧连接关闭、`holdUntil==0` 且新会话处理残留缓冲得 `2 ok`；变异删除交接前 `disconnectClient()` 或 `inputLine=""` 均被该场景捕获。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T14:01:40+08:00)

- round：2
- reviewed_at：2026-12-02T14:01:40+08:00
- 复核基准：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`（含未跟踪交付文件）
- 复跑：`pytest tests/unit -q` → 54 passed；固件会话 16 项（relative/absolute × 8 场景）全绿

reviewed_scope: 9c7181c0933353d8

### t006_test_f003 - USB 暂停用例第二次唤醒断言被第一次蕴含，无法证明第二次循环进入清理分支

- 严重度：minor
- 锚点：AC-001「重复清理保持安全」的证据强度；不影响 AC 打勾成立性
- 位置：`tests/unit/hid_session/session_cases.cpp:54-57`
- 问题：`usb_suspended` 连续两次 `loop()` 后各写一次 `CHECK(usb_wakeups > 0)`。实测第一次循环后计数即为 1，第二次循环后为 2；第二条断言在第一条为真时恒真，删除第二次 `loop()` 后用例仍通过。因此新增的第二次循环只贡献「不崩溃」，没有断言级证据证明第二次进入 `flushSessionRelease()` 的 pending 分支。把该断言改成 `CHECK(usb_wakeups == 2)` 后两模式仍稳定通过，说明精确断言可行。
- 建议：把第二次断言改为 `CHECK(usb_wakeups == 2)`，或改断言暂停期间三类 HID 仍保持按下、恢复后才释放，使「重复进入清理分支」成为可失败证据。仍属 minor，不阻断。

## 结论

- 前轮 finding 复核：
    - t006_test_f001：仍存在（minor），未消除。相对模式 `src/firmware/hid_bridge/hid_bridge.ino:326-329` 的 `mouse.move(0, 0)` 仍无测试证据；独立变异（临时副本删除该块）在 relative/absolute 两模式 16 项仍全绿。处置为「遗留 p002」在流程上可接受（minor 允许遗留），但理由「替身无法模拟释放期间总线掉线」与实测不符：现有 `usb_ready` 开关即可模拟总线不可用，替身也可让 `release()` 只在显式 `move()` 时上报（即 f001 建议 a），都不需要真实硬件。该偏差只影响处置说明的准确性，不改变 minor 定级。
    - t006_test_f002：已消除。`tests/unit/hid_session/session_cases.cpp:51-68` 在 USB 暂停期与恢复后各多进入一次 `loop()`：暂停期第二次进入确实再次走 `flushSessionRelease()` 的 pending 分支（实测 `usb_wakeups` 由 1 增至 2），恢复后第二次走 `releasePending == false` 的早退路径；配套实现新增 `src/firmware/hid_bridge/hid_bridge.ino:322` 唤醒。独立变异删除 `src/firmware/hid_bridge/hid_bridge.ino:319` 的 `if (!releasePending) return;` 会让 active 会话被误释放，被 `pending_auth`/`rejected_auth`/`auth_timeout` 捕获，重复清理语义已有可失败证据。残留断言弱化见 f003，不影响闭环。
- 改测方向复核：无「迁就实现」改测。本轮只新增/加强用例与断言，未放宽或反转既有断言；新增断言经独立验证真实：把 `src/firmware/hid_bridge/hid_bridge.ino` 换回 anchor 版本后双模式 7/8 场景变红，删除 `src/firmware/hid_bridge/hid_bridge.ino:322` 唤醒调用后 `usb_suspended` 变红。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - `usb_suspended` 未断言暂停期间三类 HID 仍保持按下，只断言唤醒次数；若未来在挂起期误调 `releaseAll()` 且保留 `releasePending`，当前替身（`tests/unit/hid_session/arduino_stubs.h:177`、`183` 在 `usb_ready=false` 时忽略释放）不会暴露该错误。属可选扩展，不入表。
    - 独立变异删除 `disconnectClient()` 中的 `holdUntil = 0`（`src/firmware/hid_bridge/hid_bridge.ino:338`）未被任何场景捕获，原因是 `releaseAll()` 同步清 `holdUntil`，语义仍成立；仅供后续收紧实现时参考。
    - f001 的遗留理由不准确，建议 implementer 更新处置说明（仍指 p002）。
- 总体判断：新测试真实驱动生产 `loop()`，USB 暂停/恢复与重复清理路径已进入用例，两模式 16 项全绿；anchor 回退与关键变异均能转红。仅 1 条 minor（f003），可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tcp_close`（`tests/unit/hid_session/session_cases.cpp:39-44`）与 `wifi_drop`/`wifi_and_tcp_drop`（`:45-50`）在 relative/absolute 两模式断言 `mouse_buttons==0`、`!keyboard_pressed`、`!consumer_pressed`；独立变异分别删除 `mouse.release(0xff)`、`keyboard.releaseAll()`、`consumer.release()` 均使 5 个场景转红；删除重复清理 guard 被 active 会话场景捕获；`pytest tests/unit -q` 54 passed。
- AC-002：TICK-VALID，re_verified。`pending_auth`/`rejected_auth`/`auth_timeout`（`tests/unit/hid_session/session_cases.cpp:69-89`）断言旧连接保持、三类 HID 保持按下、旧会话仍可处理 `1 ping`；`verified_handover`（`:90-102`）断言 `hello_ack_with_input==false`（确认前已释放）、旧连接关闭、旧 `inputLine` 残留不再生效（`2 ok`）、`holdUntil==0`；独立变异删除交接前 `disconnectClient()`、`inputLine=""`，或把确认提到释放前，均使该场景转红。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T14:11:19+08:00)

- round：3
- reviewed_at：2026-12-02T14:11:19+08:00
- 复核基准：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`（含 `git add -N` 的未跟踪交付文件；`git status --short` 仅余两份 review 报告，均已在 scope 排除项）
- 复跑：`pytest tests/unit -q` → 56 passed；其中固件会话 18 项（relative/absolute × 9 场景）
- 变异验证均在 `/tmp` 仓库外副本进行，未改动工作区

reviewed_scope: 0a79d8451f12eb68

### Findings

本轮无新 finding。

## 结论

- 前轮 finding 复核：
    - t006_test_f001：已消除。`tests/unit/hid_session/session_cases.cpp:69-77` 新增 `reset_while_suspended`：USB 暂停期执行 `1 reset`（`src/firmware/hid_bridge/hid_bridge.ino:185-188`，`reset` 位于 `usbReady()` 守卫之前）使相对库内部按键状态清零但释报被吞，恢复后断开时 `release(0xff)` 因状态未变不再发报，必须靠 `src/firmware/hid_bridge/hid_bridge.ino:326-329` 的 `mouse.move(0, 0)` 重新上报。独立变异（临时副本删除该 `#if !USE_ABS_MOUSE` 块）后 `relative-reset_while_suspended` 失败（`assert 1 == 0`，`mouse_buttons == 0`），`absolute` 通过，与相对/绝对模式差异一致。替身保真度已对照本机 esp32 core 4.0.0 源码核实：`USBHIDRelativeMouse::buttons()` 先改 `_buttons` 再 `move(0,0)`→`SendReport`，未就绪时不发报；`USBHID::SendReport` 以 `ready()` 决定是否发出，`tests/unit/hid_session/arduino_stubs.h:162-172` 与 `:158` 建模的正是主机可见状态，因此该分支现在有可失败证据，不再是「替身重叠」。
    - t006_test_f002：已消除（Round 2 结论保持）。本轮重验：删除 `src/firmware/hid_bridge/hid_bridge.ino:319` 的 `if (!releasePending) return;` 后 8 项失败（relative/absolute × `usb_suspended`、`pending_auth`、`rejected_auth`、`auth_timeout`），重复清理守卫具备可失败证据。
    - t006_test_f003：已消除。`tests/unit/hid_session/session_cases.cpp:55-57` 改为 `CHECK(usb_wakeups == 1)` / `CHECK(usb_wakeups == 2)`。变异验证：保留两条断言、删除第二次 `loop()` 后两模式均失败（`usb_wakeups == 2`，实测 1）；删除 `src/firmware/hid_bridge/hid_bridge.ino:322` 的 `tud_remote_wakeup()` 后两模式 `usb_suspended` 失败（`usb_wakeups == 1`，实测 0）。第二条断言不再被第一条蕴含，精确断言未引入不稳定。
- 改测方向复核：无「迁就实现」改测。本轮仅把 `> 0` 收紧为 `== 1`/`== 2`、新增 `reset_while_suspended` 场景与对应 pytest 参数；未放宽、反转或删除既有断言，未改 `checkReleased()` 等公共断言，未改替身语义，未改生产代码以适配测试（`mouse.move(0, 0)` 在 anchor 版本即存在，Round 1 已锚定其行号）。
- 本轮新发现：0 条。
- 未进表的提示：
    - `reset_while_suspended` 只断言恢复后的终态，未断言暂停期前置状态（`mouse_buttons == 1`、`keyboard_pressed`、`consumer_pressed`）。当前区分力成立，但若将来把 `releaseAll()` 改成 `tud_hid_n_ready(0)` 为假时整体早退，该用例会退化为恒绿且上述变异不再被捕获。可选加固：`tests/unit/hid_session/session_cases.cpp:73` 之后加一行 `CHECK(mouse_buttons == 1)`。
    - `holdUntil` 有两处清理（`src/firmware/hid_bridge/hid_bridge.ino:103` 与 `:337`），单独删除任一处都不会被 `verified_handover` 捕获，只有行为级 `CHECK(holdUntil == 0)`（`tests/unit/hid_session/session_cases.cpp:109`）覆盖 AC-002「清除定时状态」；冗余属实现层，交 code reviewer，不构成测试缺口。
    - AC-002 的「缓冲」由 `1 press_for 60000\n2 pi` 残留 + 交接后 `2 ok` 断言（`tests/unit/hid_session/session_cases.cpp:100-111`）验证，删除 `disconnectClient()` 的 `inputLine = ""` 会使两模式 `verified_handover` 转红，证据成立。
    - `wifi_and_tcp_drop` 仍只验证 Wi-Fi 早退分支（`src/firmware/hid_bridge/hid_bridge.ino:459-468` 先 `return`），TCP 路径由 `tcp_close` 覆盖，沿用 Round 1 判断，非缺口。
- 总体判断：测试直接编译并以 `#include "hid_bridge.ino"` 驱动生产 `loop()`，替身仅落在 WiFi/USB HID/时钟/Secrets 编译边界；9 场景 × 2 模式全绿，f001/f002/f003 均已闭环且有独立变异证据，危险模式扫描（`skip`/`xfail`/`only`/注释断言/恒真断言/条件断言/删 expect）无命中，AC-001、AC-002 打勾真实，可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tcp_close`（`tests/unit/hid_session/session_cases.cpp:39-44`）、`wifi_drop`/`wifi_and_tcp_drop`（`:45-50`）在两模式断言 `mouse_buttons==0`、`!keyboard_pressed`、`!consumer_pressed` 并二次 `loop()` 后复验；独立变异删除 `src/firmware/hid_bridge/hid_bridge.ino:100` 的 `mouse.release(0xff)` 使 `tcp_close` 两模式失败，删除 `:101-102` 的 `keyboard.releaseAll()/consumer.release()` 使 `wifi_drop` 两模式失败，删除 `:319` 的重复清理守卫使 8 项失败；`usb_suspended`（`:51-68`）验证暂停期保留待释放、拒绝新控制端（`err usb release pending`）、恢复后释放。
- AC-002：TICK-VALID，re_verified。`pending_auth`/`rejected_auth`/`auth_timeout`（`tests/unit/hid_session/session_cases.cpp:78-98`）断言旧连接保持、三类 HID 保持按下、旧会话仍可执行 `1 ping`；`verified_handover`（`:99-111`）断言 `ok hello` 时 `hello_ack_with_input==false`（交接前已释放）、旧连接关闭、旧缓冲 `2 pi` 不再生效（新会话得 `2 ok`）、`holdUntil==0`；独立变异删除交接前 `disconnectClient()` 或删除其 `inputLine = ""`，均使两模式 `verified_handover` 转红。

coverage = 2 / 2

verdict: PASS
