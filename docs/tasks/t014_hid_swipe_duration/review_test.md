# Task review t014（reviewer_focus: 测试）

- task：`t014_hid_swipe_duration`
- spec：`docs/tasks/t014_hid_swipe_duration/task.md`
- diff_anchor：`fb01e04c6b6f81a19af659d756cc88dd220e1057`
- target：`git diff fb01e04c6b6f81a19af659d756cc88dd220e1057`
- round：1
- reviewed_at：2026-12-02T09:23:04+08:00

reviewed_scope: 76413f11b2ea47d9

## 取证与复验

- `python -m pytest tests/unit -q`：214 passed。
- `python -m pytest tests/unit/test_firmware_swipe.py -v`：10 passed。
- 直接运行探针，读取 `report_time`：`swipe_long_slow` / `swipe_zero_distance` / `swipe_min_duration` / `swipe_far_max_duration` / `swipe_short_distance_long_duration` 的按下至释放间隔分别为 2000 / 300 / 100 / 2000 / 1500 ms，最后一次按下报告坐标分别为 (1000,0) / (500,500) / (100,0) / (32767,0) / (10,0)，末条报告 buttons=0。
- 仓库外副本 mutation（只改副本，不动仓库）：
    - 恢复旧 `glideTo` 固定 8 ms 节奏 → 4 failed / 6 passed；
    - 删除最终 `mouse.release` → 10 failed；
    - 终点插值 off-by-one → 4 failed；
    - 零距离不保持时长 → 1 failed；
    - 时长减半 → 5 failed。

## Findings

### t014_test_f001 - 未约束移动报告发生在按住期间，先移动后长按仍全绿

- 严重度：minor
- 锚点：测试策略「断言报告次序」；AC-001 / AC-002 字面仍成立，故不阻断
- 位置：`tests/unit/test_firmware_swipe.py:94`、`tests/unit/test_firmware_swipe.py:112`
- 问题：两个用例只断言「首次按下到末次释放的时长」与「最后一次按下报告坐标 + 末条报告 buttons=0」，没有断言按住期间存在逐步移动报告。仓库外副本把 swipe 改成「先移动到目标（未按下）→ press → delay(duration) → release」后，10 个用例仍全部通过；该实现实际是目标点长按而非滑动，测试无法区分。当前生产实现正确，故按覆盖扩展记 minor。
- 建议：对至少一个长距离场景断言 `reports` 中存在坐标位于起终点之间的 buttons=1 报告，且其 `at_ms` 落在 press 与 release 之间；零距离场景可显式只要求 press/release。

### t014_test_f002 - release 证据断言存在冗余与弱存在性检查

- 严重度：minor
- 锚点：测试可信（断言有效性）
- 位置：`tests/unit/test_firmware_swipe.py:80`、`tests/unit/test_firmware_swipe.py:116`、`tests/unit/test_firmware_swipe.py:117`
- 问题：`assert released` 会被 swipe 开始前 `moveTo(a,b)` 产生的 buttons=0 报告满足，即使 `mouse.release` 从未执行；真正有效的释放证据是 `:116` 的 `reports[-1]["buttons"] == 0`。`:117` 的 `released[-1]["at_ms"] == reports[-1]["at_ms"]` 在 `:116` 成立后恒真，不提供额外证据。该冗余不降低现有覆盖（`:116` 仍为真实断言），故不按危险模式升级，记 minor。
- 建议：删除 `:117`；把存在性检查改为「存在 buttons=1 报告，且其后存在 buttons=0 报告」，或直接断言末条报告坐标等于目标且 buttons=0。

## 结论

- 前轮 finding 复核：Round 1，无前轮。
- 改测方向复核：无。既有测试仅新增 `report_time` 输出与 `at_ms` 字段，未修改、删除或弱化任何既有断言。
- 本轮新发现：2 条，均为 minor。
- 未进表的提示：
    - fake clock 在 `USBHID::SendReport` 中不推进，测试无法验证生产代码 `target - millis()` 对每报告耗时的漂移补偿；当前实现正确，可作为可选基础设施增强（给 stub 增加每报告耗时参数）。
    - 2000 ms 场景会触发固件 `warn slow`，测试的 `run_scenario` 过滤 `warn ` 行；不影响本 task AC。
    - 新文件未出现 `.skip`、注释断言、`# type: ignore` 或 mock 被测逻辑。
- 总体判断：AC 均有真实测试支撑且 mutation 可判红，无 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。5 个场景覆盖长/短/零距离与 100/2000 ms 上下限，实测间隔与请求值逐一相等，容差 ±2 ms；固定节奏、半时长、零距离不保持三个 mutation 均判红。
- AC-002：TICK-VALID，re_verified。逐场景断言最后一次按下报告坐标等于目标，末条报告 buttons=0；删除 release 与终点 off-by-one mutation 均判红。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T09:34:12+08:00)

reviewed_scope: 198c25065c6e1873

### 取证与复验

- `pytest tests/unit -q`：219 passed。
- `pytest tests/unit/test_firmware_swipe.py -q`：15 passed。
- 仓库外副本（`src/firmware` + `tests` + `pytest.ini` 复制到临时目录，只改副本）mutation：
    - 「先移动后长按」（未按下移动到目标 → press → delay(duration) → release）：3 failed / 12 passed，失败为 `test_movement_reports_happen_while_button_is_held` 的 long/min/far 三条 `has_interior=True` 用例；
    - 删除最终 `mouse.release`：15 failed；
    - 按下后一次跳到目标（`reports = 1`）：3 failed（long/min/far）；
    - 释放后再发一条移动报告：5 failed（movement 全量）；
    - 时长减半：5 failed（duration 全量）；
    - 终点 off-by-one：7 failed（ends_at_target 全量 + 两条 movement）；
    - 先移动后按住并补一条同点按下报告：3 failed（long/min/far）。
- 不动仓库：`git status --short` 与审查开始时一致；`task.py review-status` 重算指纹与本节指纹一致。

### Findings

#### t014_test_f003 - 释放「末条报告」断言仍是恒真断言，f002 换形式复现

- 严重度：minor
- 锚点：AC-002；该行不提供证据，但同测试 `:125` 与 `test_movement_reports_happen_while_button_is_held:149` 承载同类证据，无假绿
- 位置：`tests/unit/test_firmware_swipe.py:126`
- 问题：`released` 由 `press_and_release` 返回 `reports[release_index:]`，是同一批 dict 对象的尾部切片，因此 `assert released[-1] is reports[-1]` 只做对象身份比较，无论报告内容如何恒为真，等价于 `assert True`。第 1 轮 f002 要求删除的 `released[-1]["at_ms"] == reports[-1]["at_ms"]` 被换成这条 identity 断言，恒真性质未消除；`progress.md` 自称「移除恒真等值断言」只对了一半。该行不构成 AC-002 的证据缺口：`reports[-1]["buttons"] == 0`（`:125`）为真实断言，`release_index == len(reports) - 1`（`:149`）已独立约束「释放是末条报告」，`release_then_move` mutation 判红（5 failed）证明覆盖真实存在。按 blocking 硬阈值（无 AC 缺口、无可观测坏行为）不升级。
- 建议：删除 `:126`；若想在本用例内保留「末条报告为释放」的显式证据，让 helper 返回 `release_index` 并断言 `release_index == len(reports) - 1`。

### 结论

- 前轮 finding 复核：
    - `t014_test_f001`：已消除。新增 `test_movement_reports_happen_while_button_is_held` 要求按下区间内全部 `buttons=1`、长/中距离存在起终点之外的中间坐标、长距离按下报告数 ≥2；仓库外「先移动后长按」mutation 由 15/15 变 3 failed，无法再冒充滑动。
    - `t014_test_f002`：修不彻底。存在性检查已改为只在 `press_index` 之后找释放（`tests/unit/test_firmware_swipe.py:81-89`），初始 `moveTo` 的 `buttons=0` 不再能冒充释放，这部分闭环；但恒真断言仅换成另一条恒真断言（`:126`），残余转记 `t014_test_f003`。
- 改测方向复核：无。既有用例的断言未被改弱或反转；新增断言对准真实 `.ino` 报告（fixture 从仓库源码编译），未迁就实现输出。
- 本轮新发现：1 条，minor（`t014_test_f003`）。
- 未进表的提示：
    - `uncompensated_fixed_delay` 型 mutation（把 `target - millis()` 补偿换成固定 `delay(duration / reports)`）15 项全绿。原因：`tests/unit/firmware_stubs/USBHID.h:26` 记录 `clock_ms` 但不推进，绝对鼠标发送路径 `src/firmware/hid_bridge/abs_mouse.h:56-64` 无每报告耗时；`test_move_overhead_ms` 只作用于相对 move。真实 USB 发送耗时下该 mutation 会拉长按住时长，属测试基础设施可选增强（给 abs 发送路径注入每报告耗时并在用例中设非零）。
    - `late_movement` mutation（移动仍发生在按住期间、含中间坐标，但全部挤在时长后半段）15 项全绿；AC-001/002 未要求报告时间分布，属可选覆盖扩展。
    - 未发现 `.skip` / `.only` / 注释断言 / `# type: ignore` / mock 被测逻辑。`run_scenario` 过滤 `warn ` 行属 Round 1 已知项，不影响 AC。
- 总体判断：前轮 2 条 minor 的实质覆盖诉求已满足，AC-001/002 仍有真实测试支撑，仅剩 1 条无假绿的恒真断言，未解决 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。5 场景覆盖 100/2000 ms 上下限与长/短/零距离，按下首报告到释放首报告间隔逐一匹配（容差 ±2 ms）；时长减半 mutation 5 项判红。
- AC-002：TICK-VALID，re_verified。5 场景断言最后一个按下报告坐标等于目标、末条报告 `buttons=0`、释放后无报告；删除释放 15 项判红，终点 off-by-one 7 项判红，释放后移动 5 项判红。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T09:41:05+08:00)

reviewed_scope: efe4974d57838f15

### 取证与复验

- `pytest tests/unit -q`：221 passed。
- `pytest tests/unit/test_firmware_swipe.py -q`：17 passed（时长 6 / 终点 6 / 按住期间移动 5）。
- 直接运行探针读取 `at_ms`：`swipe_long_slow` 按下 60 → 释放 2060（间隔 2000）；`swipe_with_report_cost`（5 ms/报告）按下 65 → 释放 2065（间隔 2000）；末条报告均 `buttons=0`。
- 仓库外副本 mutation（`src/firmware/hid_bridge` + `tests/unit/{test_firmware_swipe.py,firmware_stubs,firmware_sketch_probe.cpp}` 复制到临时目录，只改副本）：

|mutation|结果|
|---|---|
|固定 8 ms 节奏无补偿（旧 `glideTo` 形态）|5 failed / 12 passed|
|固定 `delay(duration/reports)` 无补偿|1 failed（仅 `swipe_with_report_cost`）|
|`started` 移到 `mouse.press` 之后|1 failed（仅 `swipe_with_report_cost`）|
|按住期间前一半报告停在起点（移动集中后半段）|3 failed（long / min / far 的 `has_interior` 与前后半段断言）|
|释放后继续发移动报告|17 failed|
|删除最终 `mouse.release`|17 failed|
|终点 off-by-one|5 failed|
|时长减半|6 failed|
|先移动后长按（未按下移动到目标 → press → hold）|4 failed|
|按下后瞬跳到目标再长按（`jump_then_hold`）|4 failed|
|起点爆发式发出全部移动报告后 `delay` 补足时长（`burst_then_hold`）|17 passed ← 见 f004|
|移动全部在按住前半段完成、后半段停在目标（`front_loaded_movement`）|17 passed ← 见 f004|

- `git status --short` 与审查开始时一致；仅 `progress.md` / `task.md` / 固件与测试为实施改动，未跟踪项只有两份 review 报告。`task.py review-status` 因 `progress.md` 处置表里的非法 finding id 直接失败（见「未进表的提示」），指纹改用 `repo_task.monitoring.review_scope_fingerprint` 独立重算，得 `efe4974d57838f15`，与本轮记录一致。

### Findings

#### t014_test_f004 - 分布断言按报告索引对半切，不约束时间分布；爆发式移动后长按可全绿

- 严重度：minor
- 锚点：测试策略「断言报告次序、时间轴」的覆盖扩展；AC-001 / AC-002 字面仍成立（按下至释放间隔、终点、释放均正确），故不阻断
- 位置：`tests/unit/test_firmware_swipe.py:161`
- 问题：`half = len(pressed) // 2` 按按下报告在数组中的序号对半切，而不是按 `at_ms` 时间对半切，因此只能识别「前一半报告停在起点」这种形态。仓库外副本把移动报告一次性爆发发出（16 条移动报告全部落在按下后的同一毫秒），随后用一次 `delay` 补足到请求时长再释放，17 项全绿；把移动压缩到按住时长的前 1/2、后半段停在目标，同样 17 项全绿。该实现仍满足 AC-001（间隔等于时长）、AC-002（终点与释放），但「短距离慢滑快速完成」的原始症状在运动层面并未消除——指针瞬移后在目标点长按。当前生产实现按 `started + duration*i/reports` 均匀分布，不存在该缺陷，故记 minor。
- 建议：把前后半段判定改为按时间而非按序号，例如要求存在 `at_ms < press_ms + duration // 2` 的中间坐标报告，且存在 `at_ms >= press_ms + duration // 2` 的中间坐标报告；`swipe_with_report_cost` 也可纳入该断言。

### 结论

- 前轮 finding 复核：
    - `t014_test_f003`：已消除。`tests/unit/test_firmware_swipe.py:90` 新增 `release_index == len(reports) - 1`，删除 `released[-1] is reports[-1]`；`:109` 的 `released[-1]["at_ms"]` 因 `released` 由该索引切出且长度恒为 1 而是有效取值。仓库外「释放后继续发报告」mutation 17 项全红，证明该断言可判红且非恒真。
    - Round 2 提示「stub 不模拟 abs 每报告耗时」：已消除。`tests/unit/firmware_stubs/USBHID.h:29` 注入 `test_hid_report_cost_ms`，`firmware_sketch_probe.cpp:129-131` 提供 5 ms/报告场景；固定 `delay(duration/reports)` mutation 仅该场景判红，「`started` 放在 press 之后」mutation 也仅该场景判红，说明该用例真实约束截止时间补偿，且生产侧 `started` 提前到按下前的修复被测试钉住。
    - Round 2 提示「移动可集中后半段」：部分消除。「前一半报告停在起点」形态已判红（3 failed），但时间维度的集中未被覆盖，转为 `t014_test_f004`。
- 改测方向复核：无。既有用例只新增参数行（`swipe_with_report_cost`）与断言，未删除、反转或弱化任何既有断言；`press_and_release` 的变化是把恒真断言换成结构性校验，方向正确。
- 本轮新发现：1 条，minor（`t014_test_f004`）。
- 未进表的提示：
    - `task.py review-status --task-dir docs/tasks/t014_hid_swipe_duration` 当前直接 FAIL：`finding_id 非法：'t014_hint_001'`。`docs/tasks/t014_hid_swipe_duration/progress.md:57-58` 把 Round 2 的两条「未进表提示」当作 finding 写进处置表，`t014_hint_00N` 不符合 full 级 `t014_test_fNNN` / `t014_code_fNNN` 格式，机器门禁无法计算 review-status。提示不是 finding，应删除这两行（或不再占用 finding id），否则报告指纹无法被脚本比对。
    - `interval` 容差 ±2 ms 对确定性 fake clock 属合理取整余量，未发现用它掩盖时长的证据。
    - 未发现 `.skip` / `.only` / 注释断言 / `# type: ignore` / mock 被测逻辑；`run_scenario` 过滤 `warn ` 行为既有已知项，不影响 AC。
- 总体判断：f003 与 Round 2 两项提示的实质诉求已落地，新增耗时断言可判红且被 mutation 证明有负载，AC-001/002 仍有真实测试支撑，仅余 1 条不违反 AC 的覆盖扩展 minor，无 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。6 场景覆盖 100/2000 ms 上下限与长/短/零距离，按下报告到释放报告间隔逐一匹配（容差 ±2 ms）；固定 8 ms 节奏 5 项判红、半时长 6 项判红、无补偿 1 项判红。
- AC-002：TICK-VALID，re_verified。6 场景断言最后一个按下报告坐标等于目标、释放为末条报告且 `buttons=0`；删除释放 17 项判红、终点 off-by-one 5 项判红、释放后发报告 17 项判红。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T09:52:25+08:00)

reviewed_scope: f1a56ed824aa8d03

### 取证与复验

- `pytest tests/unit -q`：224 passed。
- `pytest tests/unit/test_firmware_swipe.py -q`：20 passed（时长 7 / 终点 7 / 按住期间移动 6）。
- 直接运行探针读取 `at_ms`（生产实现）：`swipe_long_slow` 按下 60 → 释放 2060（2000 ms）；`swipe_far_max_duration` 60 → 2060（2000 ms）；`swipe_far_min_duration`（1 ms/报告）61 → 162（101 ms，容差内）；`swipe_zero_distance` 60 → 360（300 ms）；`swipe_with_report_cost`（5 ms/报告）65 → 2065（2000 ms）。全部场景末条报告 `buttons=0`，最后一条按下报告坐标等于目标。
- 仓库外副本 mutation（`src/firmware` + `tests` + `pytest.ini` 复制到临时目录，只改副本）：

|mutation|结果|
|---|---|
|删除 `duration / SWIPE_REPORT_FLOOR_MS` 报告数上限|1 failed（仅 `swipe_far_min_duration` 实测间隔 251 ms vs 请求 100 ms）|
|起点爆发：全部移动报告在按下后同刻发出，再 `delay(duration)` 释放|4 failed（long/far_max 的移动断言 + with_report_cost/far_min 的时长断言）|
|移动均匀压缩到 `duration/2`，随后 `delay(duration/2)` 再释放（`M3`）|20 passed ← 见 f005|
|删除最终 `mouse.release`|20 failed|
|时长减半|7 failed（全部时长用例）|
|零距离不保持时长|1 failed（`swipe_zero_distance` 时长）|
|`started` 移到 `mouse.press` 之后|1 failed（仅 `swipe_with_report_cost`）|
|释放后追加一条移动报告|20 failed（`release_index == len(reports) - 1`）|
|释放前追加 `moveTo(x2 - 1, y2)` 终点 off-by-one|10 failed（7 终点 + 3 移动）|

- 不动仓库：审查前后 `git status --short` 一致；`reviewed_scope` 由 `repo_task.monitoring.review_scope_fingerprint` 独立重算为 `f1a56ed824aa8d03`，与本轮记录一致。

### Findings

#### t014_test_f005 - 时间中点按报告跨度归一化，移动在前半段完成后停在目标仍全绿（f004 残留）

- 严重度：minor
- 锚点：f004 的修复目标「按住中点时刻位移进度落在 0.25–0.75」；AC-001 / AC-002 字面仍成立（间隔、终点、释放均正确），无假绿，故不阻断
- 位置：`tests/unit/test_firmware_swipe.py:168`
- 问题：`halfway` 用 `pressed[0]["at_ms"]` 与 `pressed[-1]["at_ms"]`（最后一条按下报告）取中，而非按住区间（press 到 release；`reports[-1]` 已被断言为释放）。实现若提前结束移动、后半段只保持按下不再发报告，报告跨度随之收缩，中点被归一化回移动中段。仓库外副本把 long/far 场景移动均匀压缩到 `duration/2`、再 `delay(duration/2)` 释放（`M3`），20 项全绿；实测 `swipe_long_slow` / `swipe_far_max_duration` / `swipe_far_min_duration` 的真实按住中点位移进度均为 1.0（中点时指针已在目标），而测试按报告跨度算得 0.5 通过。这正是 Round 3 f004 所列「移动压缩到按住前半段、后半段停在目标」形态，故 f004 仅对「起点爆发」形态闭环，对该形态未闭环。
- 建议：把中点锚到真实按住区间，例如 `halfway = pressed[0]["at_ms"] + (reports[-1]["at_ms"] - pressed[0]["at_ms"]) // 2`（`reports[-1]` 已由本用例断言为释放报告）；或把 `duration` 加进参数化表并用 `press_ms + duration // 2`。改后 `M3` 应转红。

### 结论

- 前轮 finding 复核：
    - `t014_test_f004`：修不彻底。起点爆发形态已闭环（`M2` 4 failed），`swipe_far_min_duration` 与 `duration/2ms` 报告数上限已落地且上限被 `M1` 判红；但「移动在前半段完成、后半段停在目标」仍 20 项全绿，转记 `t014_test_f005`。
- 改测方向复核：无。本轮只新增 `swipe_far_min_duration` 参数行与时间维度断言，未删除、反转或弱化任何既有断言；既有 `pressed[:half]` / `pressed[half:]` 索引断言保持原样。
- 本轮新发现：1 条，minor（`t014_test_f005`）。
- 未进表的提示：
    - 时长上限确有负载（删除后 far_min 判红），但「每报告至少 2 ms 余量」这一具体值未被钉住：把 `SWIPE_REPORT_FLOOR_MS` 从 2 改为 1 仍 20 passed（1 ms/报告成本下两种上限都在 ±2 ms 内）。可选补 2 ms/报告场景区分，属覆盖扩展。
    - `swipe_min_duration` 只有 2 条移动报告，其报告跨度中点位移实测为 0，因此时间断言把它排除在集合外是必要的；若未来更改报告数需同步复核该集合。
    - `python3 .repo_template/scripts/task.py review-status --task-dir docs/tasks/t014_hid_swipe_duration` 当前显示 `test_verdict=PASS`、`overall=FAIL`，FAIL 来自 code 轴 `TICK-VOID`/`review_scope=stale`（另一 agent 负责），不影响本轴判定；本轮指纹与当前 worktree 一致。
    - 未发现 `.skip` / `.only` / 注释断言 / `# type: ignore` / mock 被测逻辑；`run_scenario` 过滤 `warn ` 行为既有已知项，不影响 AC。
- 总体判断：AC-001/002 均有真实测试与 mutation 支撑，前轮 f004 的爆发形态已修，仅余 1 条不违反 AC 的时间分布覆盖 minor，无 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。7 场景覆盖 100/2000 ms 上下限、零距离、1500 ms 短距离与 1/5 ms 报告成本，实测按下→释放间隔等于请求值（100/300/1500/2000）；时长减半 7 项判红、删除报告数上限 far_min 判红、零距离不保持判红。
- AC-002：TICK-VALID，re_verified。7 场景断言最后一条按下报告坐标等于目标、释放为末条报告且 `buttons=0`；删除释放 20 项判红、终点 off-by-one 10 项判红、释放后追加报告 20 项判红。

coverage = 2 / 2

verdict: PASS

## Round 5 (2026-12-02T09:59:02+08:00)

reviewed_scope: fdce3d540ef841c4

### 取证与复验

- `pytest tests/unit -q`：224 passed。
- `pytest tests/unit/test_firmware_swipe.py -q`：20 passed（时长 7 / 终点 7 / 按住期间移动 6）。
- 直接运行探针读取 `at_ms` / 坐标（生产实现）：

|场景|请求时长|按下→释放实测|按下报告数|最后一个按下报告坐标|末条 `buttons`|释放为末条报告|
|---|---|---|---|---|---|---|
|swipe_long_slow|2000|2000|17|(1000,0)|0|是|
|swipe_zero_distance|300|300|2|(500,500)|0|是|
|swipe_min_duration|100|100|3|(100,0)|0|是|
|swipe_far_max_duration|2000|2000|251|(32767,0)|0|是|
|swipe_short_distance_long_duration|1500|1500|2|(10,0)|0|是|
|swipe_with_report_cost（5 ms/报告）|2000|2000|17|(1000,0)|0|是|
|swipe_far_min_duration（1 ms/报告）|100|100|51|(32767,0)|0|是|

- 仓库外副本 mutation（`src/firmware` + `tests/unit` + `pytest.ini` 复制到临时目录，只改副本）：

|mutation|结果|判红断言|
|---|---|---|
|M3：移动均匀压缩到 `duration/2`，随后 `delay(duration/2)` 再释放|3 failed / 17 passed（long / far_max / far_min 的 movement）|`tests/unit/test_firmware_swipe.py:174` `assert 1.0 <= 0.75`|
|`SWIPE_REPORT_FLOOR_MS` 2 → 1|1 failed（far_min movement）|`tests/unit/test_firmware_swipe.py:178` `assert 1.0 >= 1.8`|
|起点爆发：全部移动报告同刻发出，再 `delay(duration)` 释放|5 failed（with_report_cost/far_min 时长 + 3 条 movement）|`:111` 与 `:174`|
|删除 `duration / SWIPE_REPORT_FLOOR_MS` 报告数上限|1 failed（far_min 时长 251 ms vs 100 ms）|`:111`|
|删除最终 `mouse.release`|20 failed|`press_and_release` 的释放断言|
|时长减半|8 failed（7 条时长 + far_min movement 平均间隔）|`:111` / `:178`|
|零距离不保持时长|1 failed（`swipe_zero_distance` 时长）|`:111`|
|释放后追加一条移动报告|20 failed|`:90` / `:154`|
|终点 off-by-one|9 failed（7 终点 + 2 movement）|`:129`|
|先移动到目标（未按下）再 press + 保持（f001 原形态）|5 failed|`:157` / `:163` / `:174`|
|按下后只发 1 条移动报告（跳变）|4 failed|`minimum_pressed` / `:157`|

- 不动仓库：审查前后 `git status --short` 一致；`reviewed_scope` 由 `repo_task.monitoring.review_scope_fingerprint` 独立重算为 `fdce3d540ef841c4`，与本节记录一致。

### Findings

本轮无新 finding。

### 结论

- 前轮 finding 复核：
    - `t014_test_f005`：已消除。`tests/unit/test_firmware_swipe.py:168` 中点改用 `pressed[0]["at_ms"] + (reports[-1]["at_ms"] - pressed[0]["at_ms"]) // 2`，锚定真实按下区间（`:154` 已独立断言 `release_index == len(reports) - 1`，`reports[-1]` 即释放报告）。仓库外 M3 mutation 由 Round 4 的 20 passed 变为 3 failed，失败值为 `assert 1.0 <= 0.75`，证明该断言可判红且非恒真。
    - Round 4 提示「floor 2→1 仍全绿」：已消除。`tests/unit/test_firmware_swipe.py:175-178` 新增 far_min 平均报告间隔断言；floor 改 1 后 `average_interval` 实测 1.0，`assert 1.0 >= 1.8` 判红。带 `test_hid_report_cost_ms = 1` 的场景使断言有真实负载，不是恒真。
    - `t014_test_f004`：随 f005 闭环。起点爆发形态 5 failed，前半段完成移动形态 3 failed，两种「瞬时/前置完成位移后长按」均无法再冒充滑动。
    - `t014_test_f001` / `t014_test_f002` / `t014_test_f003`：保持已消除。「先移动后长按」5 failed；释放后追加报告 20 failed；删除释放 20 failed。
- 改测方向复核：无。本轮只把中点锚点从报告跨度改为释放时刻，并新增 far_min 平均间隔断言；未删除、反转或弱化任何既有断言，也未把旧预期改成当前实现输出。
- 本轮新发现：0 条。
- 未进表的提示：
    - 4 参数 `swipe x1 y1 x2 y2`（默认 350 ms）的时长行为未被固件时序用例覆盖，`test_firmware_protocol.py` 只验证解析；属可选覆盖扩展，不影响 AC-001/002 的现有证据。
    - 本轮独立重建的 M3 得 3 failed（long / far_max / far_min），与实施侧自述「4 红」数量不同，但形态一致且足以判红，不影响 f005 闭环结论。
    - 中点断言仍只作用于 long / far_max / far_min 三个场景；`swipe_with_report_cost` 未纳入，但其时长与平均间隔已由其它断言覆盖。
    - `review-status --task-dir docs/tasks/t014_hid_swipe_duration` 当前仍为 `overall=INCOMPLETE` / `review_scope=stale`：`review_code.md` 最后一轮指纹为 `f1a56ed824aa8d03`，与本轮当前指纹 `fdce3d540ef841c4` 不一致。代码轴需按同一 worktree 重审第 5 轮，非本轴问题。
    - 未发现 `.skip` / `.only` / 注释断言 / `# type: ignore` / mock 被测逻辑；`test_hid_report_cost_ms` 属硬件边界 stub 参数，合法。`run_scenario` 过滤 `warn ` 行为既有已知项，不影响 AC。
- 总体判断：f005 与 Round 4 提示均已闭环，两条关键时间断言经 mutation 验证可判红且非恒真，AC-001/002 证据真实，无 critical / important / minor finding。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。7 场景覆盖 100/2000 ms 上下限、零距离、1500 ms 短距离与 1/5 ms 报告成本，探针实测按下→释放间隔分别为 100/300/1500/2000 ms 且与请求值逐一相等；时长减半 7 条时长用例判红、删除报告数上限 far_min 判红、零距离不保持判红。
- AC-002：TICK-VALID，re_verified。7 场景最后一个按下报告坐标等于目标、释放为末条报告且 `buttons=0`；删除释放 20 项判红、终点 off-by-one 9 项判红、释放后追加报告 20 项判红。

coverage = 2 / 2

verdict: PASS
