# Task review t013（reviewer_focus: 测试）

- task：`t013_relative_hid_move_budget`
- spec：`docs/tasks/t013_relative_hid_move_budget/task.md`
- diff_anchor：`208f30ec9e3dd3dbe58cbab072531c3741daa3f9`
- target：`git diff 208f30ec9e3dd3dbe58cbab072531c3741daa3f9`
- round：1
- reviewed_at：2026-12-02T08:57:24+08:00

reviewed_scope: 212c072bcb2999d5

## Findings

|id|严重度|标题|位置|
|---|---|---|---|
|t013_test_f001|minor|move 中断的释放分支无行为断言，`releaseAll` 被删仍全绿|`tests/unit/test_firmware_relative_move.py:115`|
|t013_test_f002|minor|相对构建的成功 flick 路径无测试|`src/firmware/hid_bridge/hid_bridge.ino:276-283`|
|t013_test_f003|minor|鼠标替身丢弃按键参数，无法区分是否释放左键|`tests/unit/firmware_stubs/USBHIDMouse.h:19-20`|
|t013_test_f004|minor|中断用例不断言 `err disconnected` 回复|`tests/unit/test_firmware_relative_move.py:120`, `:128`|

### t013_test_f001 - move 中断的释放分支无行为断言，`releaseAll` 被删仍全绿

- 严重度：minor
- 锚点：AC-002「释放已按下输入」在 move 中断路径无测试。失败场景：先下发 `press` 按住左键，再下发 `move`，移动过程中 TCP 断开，固件保留按下状态。
- 位置：`tests/unit/test_firmware_relative_move.py:115`（`test_relative_move_stops_when_session_drops_and_next_session_works`），对应分支 `src/firmware/hid_bridge/hid_bridge.ino:259-262`。
- 问题：该用例只断言 `0 < len(moves) < 20`、`assert "press" not in events` 与 `replies[-2:]`。move 本身不会 `press`，该断言对本场景恒真，不构成释放证据。独立 mutation：删除 `hid_bridge.ino` 中 `MOVE_ABORTED` 分支的 `releaseAll()` 后，`pytest tests/unit/test_firmware_relative_move.py -q` 仍 8 passed。即该路径「释放已按下输入」无测试支撑。AC-002 的释放语义由 flick 中断用例兜住，故不构成 AC 假绿，按 minor 处理。
- 建议：新增 `press`（或 `press_for`）→ `move` → 断链场景，断言出现 release 事件；把 `"press" not in events` 换成明确的释放断言。

### t013_test_f002 - 相对构建的成功 flick 路径无测试

- 严重度：minor
- 锚点：行为缺陷（非 AC 缺失）：`flick` 成功分支若不释放左键，新测试全绿。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:276-283`；`tests/unit/test_firmware_relative_move.py` 缺成功 flick 场景。
- 问题：本 task 重写了相对 flick 分支（press → `movePaced` → release），但只覆盖 over-budget 与中断。独立 mutation：删除成功后的 `mouse.release(MOUSE_LEFT)`，8 项新测试仍全 passed。该回归会让一次正常 flick 永久按住左键。
- 建议：新增 `rel_flick_ok` 场景（如 `flick 100 100 10`），断言 `events == ["press", "release"]` 与 move 序列。

### t013_test_f003 - 鼠标替身丢弃按键参数，无法区分是否释放左键

- 严重度：minor
- 锚点：AC-002 释放证据的保真度。
- 位置：`tests/unit/firmware_stubs/USBHIDMouse.h:19-20`。
- 问题：`press(uint8_t)` / `release(uint8_t)` 丢弃按钮编号，只记录 `"press"` / `"release"`。实现若改成 `mouse.release(MOUSE_RIGHT)` 或 `mouse.release(0)`，`events == ["press", "release"]` 依然成立，AC-002 的「释放已按下输入」无法证明释放的是被按下的键。
- 建议：记录按钮编号（如 `press:1` / `release:255`），断言释放参数覆盖左键或 0xff。

### t013_test_f004 - 中断用例不断言 `err disconnected` 回复

- 严重度：minor
- 锚点：AC-002 的可观测反馈（AC 未强制错误文案，故非 blocking）。
- 位置：`tests/unit/test_firmware_relative_move.py:120`、`tests/unit/test_firmware_relative_move.py:128`。
- 问题：两处只用 `replies[-2:] == ["ok hello", "9 ok"]` 断言重连可用，未断言中断请求本身的回复。实现若返回 `1 ok` 或 `1 err move exceeds budget`，测试仍通过（仅靠 moves 数量兜底）。
- 建议：断言 `replies[1] == "1 err disconnected"`。

## 结论

- 改测方向复核：无。既有 `tests/unit/test_firmware_sketch.py` 断言未改；`tests/unit/firmware_sketch_probe.cpp` 的 `run()` 拆分保留原有 `reply`/`typed`/`keypress`/`release_all`/`consumer`/`report` 输出（202 项全通过佐证），新增 `clock`/`move`/`event` 输出不改变旧语义。
- 本轮新发现：4 条，均 minor。
- 未进表的提示：
    - 预算边界只测 1200 ms 接受 / 1600 ms 拒绝，未覆盖 1500 ms 常量边界（1496/1504）。属可选扩展，不阻断。
    - 无负位移（dx/dy 为负）与默认 step 的超预算用例；可选扩展。
    - 编译 fixture 与 `test_firmware_sketch.py` 近乎重复，可提取 conftest 共享；测试结构清理，不影响结论。
    - `run_scenario` 未校验 `stalled=` 输出（旧套件会 raise）；本组场景未出现停滞，影响有限。
- 总体判断：实现与测试对齐，AC-001/AC-002 的核心行为均有可信、可 mutation 验证的用例；仅余 minor 覆盖/保真度问题，PASS。
- 系统性 follow-up：已有 `t006`（固件 HID 会话交接与输入释放）承接「断链/接管时释放输入」类覆盖，f001/f003 的建议可在 t006 一并补强，不新增重复 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_relative_move_budget_boundary_accepts_1200ms`（clock==1200、150 份 move 报告）与 `test_relative_move_budget_boundary_rejects_1600ms`（0 报告 + `err move exceeds budget`）区分预算两侧；`test_relative_move_over_budget_is_rejected_without_hid_output` 验证超限零移动；`test_relative_move_stops_when_reports_exceed_wall_clock_budget` 在注入 100 ms/报告后断言中途停止并返回错误。独立 mutation：预算改 5000 或移除循环内墙钟检查，对应用例判红。
- AC-002：TICK-VALID，re_verified。`test_relative_flick_releases_held_button_when_session_drops` 在假时钟断链后断言 `moves < 20`（停止发报告）、`events == ["press", "release"]`（释放）且新会话 `9 ok`；`test_relative_move_stops_when_session_drops_and_next_session_works` 验证 move 停止与后续会话可用。独立 mutation：删除 `client.connected()` 检查或 flick 中断分支的 `releaseAll()`，对应用例判红。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T09:04:53+08:00)

reviewed_scope: a1f4c942fdd42d47

### 前轮 finding 复核

- t013_test_f001：已消除。`tests/unit/test_firmware_relative_move.py:147-155` 的 move 中断用例改为断言 `events == ["release:255"]`、`release_all == 1`、`consumer_releases == 1`、`keypresses == b""`，比原先「`"press" not in events`」有实际释放证据。独立 mutation：删除 `src/firmware/hid_bridge/hid_bridge.ino:260-262` 的 `releaseAll()`，`test_relative_move_stops_when_session_drops_and_next_session_works` 与 `test_relative_flick_after_peer_close_never_presses` 均判红（`assert [] == ['release:255']`）。
- t013_test_f002：已消除。新增 `test_relative_flick_within_budget_presses_moves_and_releases`（`:110-116`），断言 `replies == ["ok hello", "1 ok"]`、`moves == [(10, 10)] * 10`、`events == ["press:1", "release:1"]`、`release_all == 0`。独立 mutation：删除成功分支 `mouse.release(MOUSE_LEFT)`，该用例判红。
- t013_test_f003：已消除。`tests/unit/firmware_stubs/USBHIDMouse.h:19-25` 改为记录 `press:<button>` / `release:<button>`；成功 flick 断言 `release:1`，中断路径断言 `release:255`（`releaseAll` 的 0xff）。独立 mutation：把成功分支改为 `mouse.release(2)`，`test_relative_flick_within_budget_presses_moves_and_releases` 判红（`['press:1', 'release:2'] != ['press:1', 'release:1']`）。
- t013_test_f004：已消除。`:155`、`:166` 两处断言完整回复序列 `["ok hello", "1 err disconnected", "ok hello", "9 ok"]`。独立 mutation：把 move 中断回复改为 `"ok"` 或反转 flick 的 ABORTED/OVER_BUDGET 三元表达式，对应用例判红。
- 结论：4 条前轮 finding 均真实闭环，无「换形式弱化」。

### 本轮新发现

无。

新断言可判红性（仓库外副本逐项 mutation，基线 10 passed）：

|mutation|预期|实测|
|---|---|---|
|删除 flick 预检 `moveWithinBudget`|按下前报错|`test_relative_flick_over_budget_never_presses` 红|
|删除 flick 成功 `release`|释放缺失|成功 flick 用例红|
|删除 move ABORTED 的 `releaseAll()`|释放缺失|move 中断 + after_peer_close 两用例红|
|flick ABORTED 分支去掉 `releaseAll()`，仅 `mouse.release(0xff)`|键盘/consumer 未释放|中断 flick 用例红（`release_all` / `consumer_releases`）|
|删除 `movePaced` 内 `client.connected()`|不停止|after_peer_close 用例红（`press:1` 出现）|
|删除墙钟 `millis() - started > REL_MOVE_BUDGET_MS`|运行中超限不拦|runtime overrun 用例红|
|`release(MOUSE_LEFT)` → `release(2)`|释放错键|成功 flick 用例红|

新断言未引入恒真断言或回复过滤弱化：`run_scenario` 仅过滤周期性 `status ` / `warn ` 行，命令回复均以 id 前缀保留；`0 < len(moves) < N` 是时序停止的区间断言，删除停止条件（上述 mutation）即判红。`assert "press" not in events`（`:137`）在 move 用例中偏弱，但 AC-001 证据是精确回复与 `moves` 区间，非唯一证据，不构成假绿。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_relative_move_budget_boundary_accepts_1200ms`（clock==1200、150 报告）、`test_relative_move_budget_boundary_rejects_1600ms`（0 报告 + `err move exceeds budget`）、`test_relative_move_over_budget_is_rejected_without_hid_output`（超限零移动）、`test_relative_move_stops_when_reports_exceed_wall_clock_budget`（注入 100 ms/报告后中途停止并报错）；mutation 改预算或删除墙钟检查均判红。本轮全量 `pytest tests/unit -q` 204 passed。
- AC-002：TICK-VALID，re_verified。`test_relative_move_stops_when_session_drops_and_next_session_works` 与 `test_relative_flick_releases_held_button_when_session_drops` 断言报告数受限、`release:255`、`release_all`/`consumer_releases`、`1 err disconnected`，并重连得到 `9 ok`；mutation 删除会话检查或 `releaseAll()` 均判红。

coverage = 2 / 2

### 结论

- 改测方向复核：无。既有 `tests/unit/test_firmware_sketch.py` 断言未改；`firmware_sketch_probe.cpp` 仅拆分 `run()` 为 `pump()` + `printReplies()` 并追加 `clock`/`move`/`event` 输出，原 `reply`/`typed`/`keypress`/`release_all`/`consumer`/`report` 输出保留，旧语义不变。
- 本轮新发现：0 条。
- 未进表的提示：
    - 预算边界用例只覆盖 1200 ms 接受 / 1600 ms 拒绝；mutation 将 `REL_MOVE_BUDGET_MS` 降为 1200 仍全绿，说明 README 的 1500 ms 未被钉住（估计值为 8 ms 倍数，1496/1504 已无法区分 1496～1500 的常量漂移，需在 1200～1496 之间取接受点才能钉住 1500）。AC-001 只要求「明确预算约束」，故仅可选扩展。
    - flick 运行中（非预检）超预算分支无独立场景，只与 ABORTED 共用分支且 ABORTED 侧已覆盖；可选扩展。
    - no-press 断言（`:137`）在 move 场景偏冗余，可删或换成 `events == []`。
- 总体判断：前轮 4 条 minor 均已真实修复，新断言可被 mutation 判红，AC-001/AC-002 证据成立；无 blocking finding，PASS。
- 系统性 follow-up：已有 `t006`（固件 HID 会话交接与输入释放），无需新增。

verdict: PASS
