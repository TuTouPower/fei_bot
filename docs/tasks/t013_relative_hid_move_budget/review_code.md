# Task review t013（reviewer_focus: 代码）

- task：`t013_relative_hid_move_budget`
- spec：`docs/tasks/t013_relative_hid_move_budget/task.md`
- diff_anchor：`208f30ec9e3dd3dbe58cbab072531c3741daa3f9`
- target：`git diff 208f30ec9e3dd3dbe58cbab072531c3741daa3f9`
- round：1
- reviewed_at：2026-12-02T08:58:21+08:00

## Findings

|id|严重度|锚点|位置|摘要|
|---|---|---|---|---|
|t013_code_f001|minor|AC-002 边界|`src/firmware/hid_bridge/hid_bridge.ino:274-280`|flick 在首个断链检查前按下左键，会话已断时会产生一次意外点击|
|t013_code_f002|minor|行为缺陷（潜在）|`src/firmware/hid_bridge/hid_bridge.ino:85-95`|预算预检使用未 clamp 的 step，且与 `movePaced` 内部预检重复；step=0 会除零|
|t013_code_f003|minor|行为缺陷（可移植）|`src/firmware/hid_bridge/hid_bridge.ino:39`|预算常量用 `long`，与同文件时间常量类型不一致且引入 signed/unsigned 混比|
|t013_code_f004|minor|文档与实现不一致|`src/firmware/hid_bridge/README.md:71`|README 未说明运行期超预算会回 `err`、也未记录 `err disconnected`|

### t013_code_f001 - flick 按下左键早于首个断链检查

- 严重度：minor
- 锚点：行为缺陷 — 会话在命令开始前已断开时，`flick` 仍注入一次「按下→释放（0 位移）」的点击；AC-002 的「释放已按下输入」未被违反，但输入安全边界有缺口。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:274-280`（`mouse.press(MOUSE_LEFT)` 在 `movePaced()` 的首个 `client.connected()` 检查之前）
- 问题：断链由 `movePaced()` 循环首行的 `if (!client.connected()) return MOVE_ABORTED`（`hid_bridge.ino:98`）发现，而 press 已执行（`:276`）；随后 `releaseAll()` 立即释放。移动报告数为 0，Android 见到的是 press+release 的单击语义，等价于一次非请求点击。触发窗口是「读走 `flick` 命令行后、执行 press 前」Socket FIN 到达（例如 Mac 侧进程被终止前刚发出 flick）。窗口窄，但坏结果明确（误点击），且修复只差一行判断。
- 建议：在 `mouse.press()` 前加一次 `if (!client.connected()) return "err disconnected";`，或在 `movePaced` 增加「首步预检」并在 flick 中先调用；保持错误码与现有 `err disconnected` 一致。

### t013_code_f002 - 预检 step 未 clamp 且与 movePaced 内部预检重复

- 严重度：minor
- 锚点：行为缺陷（潜在）/ DRY — 当前 `move`/`flick` 的 `step` 由 parser 保证 1–40（`protocol.h:287-290`），所以线上不可达；但预检用的是**未 clamp** 的 `step`，除零与「预估口径分叉」只靠 parser 兜底，且同一预检在 `runCommand` 与 `movePaced` 各写一次。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:85-95`（`moveReports` 无 step 保护）、`:256-258`、`:274-275`
- 问题：`moveReports()` 直接 `/(step)`；`movePaced` 先 `constrain(step, kStepMin, kStepMax)` 再预检（`:94-95`），而 `runCommand` 的预检（`:257`、`:275`）发生在 clamp 之前。若后续新增调用方或放宽 parser 校验传入 `step=0`，`runCommand` 路径先除零（ESP32 上 panic），且预检与循环实际步长可能不一致。另 `move` 分支的预检与 `movePaced` 内部预检完全重复，两处口径必须同步维护。
- 建议：把 clamp 收进 `moveWithinBudget()`/一处 `clampStep()`，让 `runCommand` 用同一个 clamp 后的 step 做预检；`move` 分支直接依赖 `movePaced` 的返回值（其 `MOVE_OVER_BUDGET` 已有对应错误串），删除重复预检。

### t013_code_f003 - 预算常量类型与同文件时间常量不一致

- 严重度：minor
- 锚点：行为缺陷（可移植）/ 风格 — `millis() - started > REL_MOVE_BUDGET_MS` 是 `uint32_t` 与 `long` 混比；32 位目标上因 usual conversions 归到无符号才正确，64 位 host（单元测试）则归到有符号。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:39`（`static const long REL_MOVE_BUDGET_MS = 1500;`）、`:99`
- 问题：同文件 `WATCHDOG_MS`、`TYPE_BUDGET_MS` 均为 `uint32_t`，`typeText` 的同类比较（`:161`）也用 `uint32_t`。新增常量改用 `long` 使 wrap-safe 语义依赖目标平台宽度，属于隐性可移植风险；现有取值 1500 不会触发，但会误导后续维护者按同样写法扩大取值。
- 建议：改为 `static const uint32_t REL_MOVE_BUDGET_MS = 1500;`，与同文件时间常量一致。

### t013_code_f004 - README 未说明运行期超预算的回复语义

- 严重度：minor
- 锚点：文档与实现不一致 — 实现里运行期超预算返回 `err move/flick exceeds budget`、断链返回 `err disconnected`，README 只说「remaining reports stop」。
- 位置：`src/firmware/hid_bridge/README.md:71`
- 问题：读者据「the remaining reports stop」会预期部分移动后回 `ok`（位移已部分生效），实际客户端收到 `err`。客户端（`scripts/hid_client.py:107-112`）把 `err` 抛成 `BridgeError`，而 `move` 非幂等，重试会造成二次位移；README 第 73 行只说「only idempotent commands should be retried」，未把这条新错误串列入相对移动失败条件。spec「Finalization 时更新的 blueprint」要求 README 写明**相对移动范围与失败条件**，此处漏两个错误串与部分位移语义。
- 建议：把该段改写为「预估超限：无任何报告，回 `err move|flick exceeds budget`；运行期超限：停止剩余报告并回同一错误，已发生的位移不可回滚；断链：停止并 `releaseAll()`，回 `err disconnected`」。

## 结论

- 本轮新发现：4 条，全部 minor；无 critical / important。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 455 行（≥ 400 实现源码阈值），本 task 净增 33 行；属固件单文件 sketch（协议、命令分发、USB/WiFi 生命周期合体），未见可直接拆分的硬边界，不在本 task 强制拆分。
    - 圈复杂度：`movePaced` 近似 CC≈4，`moveWithinBudget`/`moveReports`≈2；`runCommand` 为大 `switch` 且各臂仅一行转发，属分发函数，按规则排除。
    - 范围外观察（测试轴）：`tests/unit/firmware_stubs/WiFi.h:56-59` 让 `testPending()` 在断链时返回 0，探针的 `stalled=` 检测在断链后失效；不影响 AC 证据，留给 test reviewer。
    - 范围外观察：接受但耗时 1000–1500 ms 的 move 会顺带触发既有 `warn slow` 行（`hid_bridge.ino:369`）；`hid_client.send()` 跳过 `warn ` 前缀，行为无影响。
- 总体判断：相对构建的预算预估、运行期止损、断链止损与释放均已落地并经独立复跑验证，仅余 4 条非阻断问题；`pytest tests/unit -q` 202 passed，`./src/firmware/build.sh` 与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh` 均编译通过。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`hid_bridge.ino:85-99` 以 `ceil(max(|dx|,|dy|)/step)*8 <= 1500` 预检、循环内按墙钟止损，`runCommand` 在发报告前返回 `err move/flick exceeds budget`；独立编译固件探针复核边界：187 报告（1496 ms）回 `ok`，188 报告（1504 ms）回 `err` 且 `moves=0`；注入 100 ms/报告后 14 报告、clock=1512 时回 `err` 并停止；仓库用例 8 项通过。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:98` 每步检查 `client.connected()`，中断返回 `MOVE_ABORTED`，`move`/`flick` 均 `releaseAll()` 后回 `err disconnected`；独立探针以 `close_at=25 ms` 复核：`move` 停在 4 个报告、`flick` 事件序列为 `press,release`（无残留按下），时钟 32 ms 时 `err disconnected`，第二会话 `ok hello` + `ping ok` 可用；`tests/unit/test_firmware_relative_move.py:114-128` 覆盖同路径。

coverage = 2 / 2

reviewed_scope: 212c072bcb2999d5

verdict: PASS

## Round 2 (2026-12-02T09:05:44+08:00)

### Findings

本轮新发现：0 条。下表为前轮 finding 闭环复核（以相对 `208f30ec9e3dd3dbe58cbab072531c3741daa3f9` 的完整工作区内容为准）。

|id|前轮严重度|闭环判定|证据|
|---|---|---|---|
|t013_code_f001|minor|已消除|`src/firmware/hid_bridge/hid_bridge.ino:278` 在 `mouse.press` 前检查 `client.connected()`；探针 `rel_flick_after_peer_close` 实测事件仅 `release:255`（来自前一条 move 的中止释放），无 `press:1`，回复 `2 err disconnected`|
|t013_code_f002|minor|已消除|`hid_bridge.ino:256-258`、`:275-277` 调用方先 `constrain(step, 1, 40)` 再 `moveWithinBudget`；`movePaced` 内部保留同一 clamp 与预检作防御（`:94-95`）。同一 clamp 口径下三处不产生行为分叉，残余重复仅 DRY 轻微问题，不阻断|
|t013_code_f003|minor|已消除|`hid_bridge.ino:39` 改为 `static const uint32_t REL_MOVE_BUDGET_MS = 1500;`，`:99` 的 `millis() - started > REL_MOVE_BUDGET_MS` 两侧同为 `uint32_t`，`:90` 比较显式转 `long`|
|t013_code_f004|minor|已消除|`README.md:71` 写明预估超限（发报告前拒绝）、运行期超限（停止剩余报告并回 \`err move|
|t013_test_f001~f004|minor|已消除（非本轴判定）|测试与替身改动在 `tests/unit/test_firmware_relative_move.py`、`firmware_stubs/USBHIDMouse.h`、`firmware_sketch_probe.cpp` 中可见；本轴只确认其不改变生产代码语义|

复核方法（独立执行，不复用实施侧结论）：

- `git diff 208f30ec9e3dd3dbe58cbab072531c3741daa3f9` 全量阅读生产代码 `hid_bridge.ino`、`README.md`；`git status --short` 无 reviewer 不可见的未跟踪交付文件（仅两份 review 报告为过程文件）。
- `pytest tests/unit -q` → `204 passed`。
- `./src/firmware/build.sh` 与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh` 均编译通过（构建设物目录被 gitignore，工作区状态未变）。
- 用同一组 `-DUSE_ABS_MOUSE=0` 与替身自行编译真实 `.ino` 探针，手工复跑场景：
    - `rel_move_edge_ok`：150 报告、`clock=1200`、回 `1 ok`（附既有 `warn slow 1200`）。
    - `rel_move_edge_over` / `rel_move_over_budget`：`moves=0`、回 `1 err move exceeds budget`。
    - `rel_move_runtime_overrun`（注入 100 ms/报告）：14 报告后止损，`clock=1512`，回 `1 err move exceeds budget`。
    - `rel_move_interrupted`：4 报告后中止，`release_all=1`、`consumer_release=1`、`event=release:255`、`clock=32`，回 `1 err disconnected`；新会话 `ok hello` + `9 ok`。
    - `rel_flick_interrupted`：事件 `press:1, release:255`，回 `1 err disconnected`，无残留按下。
    - `rel_flick_after_peer_close`：无 `press:1`，回 `1 err disconnected` / `2 err disconnected`，新会话可用。
    - `rel_flick_ok`：事件恰好 `press:1`、`release:1`，`moves=10`，回 `1 ok`。
    - `rel_flick_over_budget`：`moves=0`、无按下，回 `1 err flick exceeds budget`。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 均已消除，见上表；无「修不彻底」的阻断项。f002 残余的三处预算预检重复（`hid_bridge.ino:257`、`:277`、`:95`）在当前统一 clamp 口径下不产生行为分叉，仅记为观察，不另立 finding（避免与前轮同源重复计数）。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 458 行（≥ 400 实现源码阈值），本 task 净增 41 行 / 删除 5 行；该文件是固件单 sketch（协议、命令分发、USB/WiFi 生命周期、相对移动一体），无协议或工具强制外的可拆硬边界，不在本 task 强制拆分。
    - 圈复杂度：`movePaced` 近似 CC≈5（clamp、预算预检、`while`、断链、预算止损），`moveWithinBudget`/`moveReports`≈1–2；`runCommand` 为大 `switch` 且各臂仅少量转发，按分发函数规则排除。
    - 范围外观察（测试轴，仅提示）：`tests/unit/firmware_stubs/WiFi.h` 中 `available()` 在 `open=false` 时返回 0，但 `close_at_ms` 断链时仍可读缓冲字节，与注释「Buffered bytes stay readable after the peer closes」的适用范围不完全一致；不影响生产代码与 AC 证据，留给 test reviewer。
    - 范围外观察：耗时 1000–1500 ms 的 move 仍会附带既有 `warn slow` 行（`hid_bridge.ino:386`），客户端跳过 `warn ` 前缀，无行为影响。
    - 范围外观察：`#if USE_ABS_MOUSE` 的 `move`/`flick` 分支未受预算约束，符合 spec 非范围「绝对滑动时长」。
    - 范围差异：`err disconnected` 是对端已断链后的尽力回复，物理上可能送不达（socket 已关闭）；AC-002 不要求送达，故不构成缺陷。
- 总体判断：预算预估拒绝、运行期止损、断链止损与 `releaseAll` 释放均在真实 `.ino` 探针上复现；前轮 4 条 minor 已闭环，无新增 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`hid_bridge.ino:85-99` 按 `ceil(max(|dx|,|dy|)/step)*8 <= 1500` 发报告前预检、循环内按墙钟止损，`move`/`flick` 分别返回 `err move exceeds budget` / `err flick exceeds budget`；本轮独立编译真实 `.ino` 探针复核 1200 ms 接受、1600 ms 拒绝（`moves=0`）、注入 100 ms/报告后 14 报告止损，`pytest tests/unit -q` 204 passed。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:98` 每步检查 `client.connected()`，中止返回 `MOVE_ABORTED`，调用方 `releaseAll()` 后回 `err disconnected`；本轮独立探针复核 move 停在 4 报告、flick 事件为 `press:1, release:255`、`clock=32`，第二会话 `ok hello` + `9 ok` 可用；flick 在按下前检查断链（`:278`），断链场景无 `press:1`。

coverage = 2 / 2

reviewed_scope: a1f4c942fdd42d47

verdict: PASS
