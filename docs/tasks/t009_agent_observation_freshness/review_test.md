# Task review t009（reviewer_focus: 测试）

- task：`t009_agent_observation_freshness`
- spec：`docs/tasks/t009_agent_observation_freshness/task.md`
- diff_anchor：`22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`
- target：`git diff 22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`
- round：1
- reviewed_at：2026-12-02T05:51:26+08:00

reviewed_scope: e44aab56eb3d1f42

## Findings

### t009_test_f001 - ScreenFrameSource 测试替换掉 wait_frame，回读新鲜度循环的 not_before 接线未被执行

- 严重度：minor
- 锚点：AC-002 的 e2e 实现链路；属「覆盖可更广」，不是假绿（`frame_is_fresh` 本身有独立测试）
- 位置：`tests/unit/test_e2e_agent.py:137-149`；`tests/e2e/e2e_agent.py:412-428`
- 问题：唯一触达 `ScreenFrameSource` 的测试用 `monkeypatch.setattr(e2e_agent, "wait_frame", fake_wait_frame)` 把整个 `wait_frame` 替换掉，只断言 `not_before`/`min_sequence` 被转发。`wait_frame` 内真正执行新鲜度判断的一行 `frame_is_fresh(frame, min_sequence, not_before, requested_at)`，以及 `requested_at` 取在 `fetch_frame` 之前这一时序选择，没有任何测试执行。若实现误删该行的 `not_before` 实参，或把 `requested_at` 移到 fetch 之后，当前 68 个单测仍全绿，但 e2e 真实链路上的 AC-002 已失效。
- 建议：在 `test_e2e_agent.py` 中改为 monkeypatch 系统边界 `screen_receiver.fetch_frame`：第 1 次返回 age 大于本步已过时间的动作前帧，第 2 次返回新鲜帧，断言 `wait_frame` 丢弃首帧、返回次帧并带上 `not_before`。保留现有 `frame_is_fresh` 与 `Adb.ui_state` 测试。

## 结论

- 改测方向复核：无。既有 `tests/unit/test_agent_runtime.py` 仅给 `FakeFrameSource.capture` 增加 `not_before` 形参，未改动何断言；无删测试、无 `.skip`/`.only`、无注释断言。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 恢复路径只测了前台包名变化；锁屏/屏几何变化未参数化（`tests/unit/test_agent_runtime.py:475-499`）。步骤路径已用参数化覆盖三种变化且共用同一 `_revalidate` 实现，属可选覆盖扩展。
    - `Adb.ui_state` 的 dumpsys 片段是手工构造（`tests/unit/test_e2e_agent.py:152-184`），未用真机输出校验正则；仓库已有 `tests/e2e/run_regression.py` 真机回归可覆盖，不阻断。
    - `execute_goal` 新增对 `blocked_stale` 的致命处理（`tests/e2e/e2e_agent.py:566-569`）无单测，属可选覆盖扩展。
- 总体判断：两条 AC 的打勾均有真实测试支撑（断言落在 `RunResult.status`、`blocked_reason`、执行器是否被调用等可观察结果上），无 critical/important，仅 1 条 minor 覆盖缺口，判 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:410-433` 参数化验证前台/锁屏/屏几何变化后 `status == "blocked_stale"` 且 `actuator.calls == []`；`:436-454` 验证分段输入在 tap 后、text 发送前复核，锁屏时仅 `("tap", 100, 200)` 下发、text 未发送；`:475-499` 验证卡死恢复 back 下发前前台变化时不执行 back。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:457-472`、`:502-525` 验证动作后/恢复后回读无法证明新鲜时返回 `blocked_stale` 并报告画面失败；`:548-569` 验证回读水位取在动作完成之后；`tests/unit/test_e2e_agent.py:122-134` 验证「序号更大但动作前采集」的帧与过期帧被 `frame_is_fresh` 拒绝，`:156-167` 验证 `Adb.ui_state` 解析锁屏与几何。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T06:02:11+08:00)

### 前轮 finding 复核

- t009_test_f001（minor）：已消除。`tests/unit/test_e2e_agent.py:188-200` monkeypatch 系统边界 `screen_receiver.fetch_frame`：首帧 `age_ms=500`、次帧 `age_ms=20`，`not_before = time.monotonic() - 0.1`。若 `wait_frame` 忽略 `not_before`（旧条件 `frame.sequence > min_sequence and frame.age_ms < 4500`），首帧会被接受并返回 `age_ms=500`，断言 `frame.age_ms == 20` 失败；该用例真实执行 `frame_is_fresh` 调用行而非替换整个 `wait_frame`。`tests/unit/test_e2e_agent.py:203-216` 验证只剩陈旧帧时抛 `E2EError` 且匹配「动作后」。复跑 `pytest tests/unit -q` 71 passed；`-k "wait_frame or frame_is_fresh"` 连跑 5 次均稳定 4 passed。
- 相关代码 review minor（f002/f003/f004）对应的测试侧证据已具备：`tests/unit/test_agent_runtime.py:578-591` 覆盖观察器缺 `ui_state()` 时 fail-closed；`tests/unit/test_e2e_agent.py:153-185` 经 `ui_state()` 间接覆盖抽取后的 `_parse_focus`/`_parse_unlocked`/`_parse_screen_size`；`tests/unit/test_agent_runtime.py:480-505` 断言 `recovery_triggered is False`，覆盖恢复标记时序修复。

### t009_test_f002 - 恢复后回读的 not_before 只有「非 None」证据，水位取在恢复完成后的时序未被断言

- 严重度：minor
- 锚点：AC-002「恢复后的回读不会将动作前已采集的缓存帧当作结果」；属「可以再加一个 case」，不是假绿（动作后回读水位与 `wait_frame` 新鲜度均已有可信测试）
- 位置：`tests/unit/test_agent_runtime.py:508-531`（`test_recovery_reports_failure_when_readback_frame_is_not_fresh`）、`tests/unit/test_agent_runtime.py:392-402`（`RecoveryFrameSource.capture`）；被测实现 `scripts/agent_runtime.py:831-836`
- 问题：`RecoveryFrameSource.capture` 只区分 `not_before is None` / 非 None，从不记录或断言其值；唯一断言水位数值的用例 `tests/unit/test_agent_runtime.py:573-575` 只覆盖普通动作后的回读（`source.not_before_values[1] >= actuator.tap_at`），不触达恢复分支。若把 `recovery_finished_at = time.monotonic()` 移到 `_trigger_recovery(...)` 之前（例如在 back 下发前取时刻），现有 71 项单测仍全绿，但 back 执行期间到达接收端的帧会被当作恢复后结果，违反 AC-002 的「恢复后」边界。
- 建议：新增一个恢复路径用例，让执行器记录 `back` 时刻、帧源记录恢复回读的 `not_before`，断言 `not_before >= back_at`；或在现有 `RecoveryFrameSource` 上记录取值并断言。

### 结论（Round 2）

- 前轮 finding 复核：t009_test_f001 已消除，见上；无「换形式弱化」。
- 改测方向复核：无。既有测试的修改只有 `FakeFrameSource.capture` 追加 `not_before` 形参、`FakeObserver` 增加 `ui_state()`，均为追加能力，未改任何断言；`tests/e2e/e2e_agent.py` 的删除行是把焦点/锁屏/尺寸解析抽为 helper 的重构，解析语义由 `test_adb_ui_state_*` 覆盖，无删测试、无 `.skip`/`.only`、无注释断言、无恒真断言。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 恢复路径的锁屏/几何变化仍未参数化（`tests/unit/test_agent_runtime.py:480-505` 只测前台变化）；与普通动作共用 `_revalidate` 且普通路径已覆盖三种变化，属可选扩展（Round 1 已提示）。
    - 几何用例 `_state(width=2400, height=1080)` 同时改宽高，未单测仅高度变化；`_parse_screen_size` 依赖 `cur=` 字段，真机 dumpsys 格式仍未校验（黑盒因设备锁屏未执行），不阻断。
    - `test_runtime_reports_failure_when_readback_frame_is_not_fresh` 未断言 tap 已执行；动作执行由 `test_runtime_single_step_and_multi_step_finish` 覆盖，可选扩展。
    - `execute_goal` 对 `blocked_stale` 的致命处理仍无单测（Round 1 已提示）。
    - `test_screen_frame_source_forwards_action_time` 仍以 monkeypatch 替换同模块 `wait_frame`，仅验证参数转发；因真实 `wait_frame` 已由新增用例直接覆盖，不再构成覆盖缺口。
- 总体判断：两条 AC 的打勾在本轮 worktree 上均有真实、可观察的测试支撑；前轮 minor 已闭环，本轮仅 1 条覆盖扩展类 minor，无 critical/important，判 PASS。
- 系统性 follow-up：无新增；Round 1 建议的「拆分 agent_runtime 编排与回读模块」（slug `agent_runtime_split`）仍适用，非阻断。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:415-438` 参数化前台/锁屏/几何变化后 `status == "blocked_stale"` 且 `actuator.calls == []`；`:441-459` 分段输入在 tap 后、text 发送前复核，锁屏时仅 `("tap", 100, 200)` 下发；`:480-505` 恢复 back 下发前前台变化时不执行 back 且 `recovery_triggered is False`；`:578-591` 观察器缺 `ui_state()` 时抛错，不外发动作。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:123-135` 验证动作前到达帧、同序号帧与过期帧被拒；`:188-216` 验证 `wait_frame` 真实丢弃动作前帧、只剩陈旧帧时报失败；`tests/unit/test_agent_runtime.py:462-531` 验证动作后/恢复后无新鲜帧转 `blocked_stale` 并报告画面失败；`:554-575` 验证动作后回读水位 `>= tap_at`。

coverage = 2 / 2

reviewed_scope: bbf617f4a530cbf6

verdict: PASS

## Round 3 (2026-12-02T06:11:00+08:00)

本轮按当前 worktree 重审：`git status --short` 只有 8 个受审改动文件 + `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无 reviewer 看不到的未跟踪交付物。`pytest tests/unit -q` = 73 passed（连跑 20 次相关子集，13 passed 稳定）。变异实验在 `.scratch/mut009` 的临时副本上执行（只读审查，worktree 未改；实验后已删），用于证明各用例非空转。

### 前轮 finding 复核

- t009_test_f001（Round 1，minor）：仍处已消除状态。`tests/unit/test_e2e_agent.py:188-200` 直接 monkeypatch 系统边界 `screen_receiver.fetch_frame`，真实执行 `wait_frame` 内的 `frame_is_fresh` 调用；变异（删掉 `tests/e2e/e2e_agent.py:399-405` 的 `not_before` 分支）后 `test_frame_is_fresh_rejects_frames_received_before_the_action`、`test_wait_frame_skips_frames_received_before_the_action`、`test_wait_frame_reports_failure_when_only_stale_frames_arrive` 三条全部失败。
- t009_test_f002（Round 2，minor）：已消除，且非换形式弱化。修复用例 `tests/unit/test_agent_runtime.py:604-628` 用 `TimedActuator.back()` 记录 `back_at`、`RecordingFrameSource` 记录恢复回读的 `not_before`，硬断言 `source.not_before_values[2] >= actuator.back_at`（不是「非 None」）。两处变异均被击杀：把 `scripts/agent_runtime.py:873` 的 `recovery_finished_at = time.monotonic()` 移到 `_trigger_recovery(...)` 之前 → 该用例失败（`test_agent_runtime.py:628`，`not_before` 早于 `back_at`）；把 `:878` 的 `not_before=recovery_finished_at` 改为 `None` → 该用例与 `test_recovery_reports_failure_when_readback_frame_is_not_fresh` 均失败。用例还隐含要求卡死恢复确实触发（`not_before_values` 长度不足会 IndexError 而红），不靠恒真断言通过。

其余 Round 2 之前的提示（恢复路径锁屏/几何未参数化、`execute_goal` 对 `blocked_stale` 无单测、真机 dumpsys 格式只在 mock 上验证）状态不变，仍属可选扩展，不阻断。

### t009_test_f003 - 新增 fail-closed 用例只锁住屏幕几何条件，`dumpsys power` 缺 `mWakefulness=` 时静默把锁屏检测变空仍全绿

- 严重度：minor
- 锚点：AC-001「锁屏发生变化时不执行旧观察产生的动作」的失败检测（可信度缺口）；属「可以再加一个 case」，当前无假绿
- 位置：`tests/unit/test_e2e_agent.py:219-224`；被测实现 `tests/e2e/e2e_agent.py:249-254`
- 问题：`ui_state()` 的三个 fail-closed 条件是 OR（缺 `mWakefulness=`、缺 `isKeyguardShowing=`、`cur=` 解析失败）。新用例的 fixture 只给了 `mWakefulness=Awake` + 无 `isKeyguardShowing`/`cur=` 的 window，因此只能证明「window 缺字段」会拒绝。变异实验：单独删掉 `tests/e2e/e2e_agent.py:250` 的 `"mWakefulness=" not in power` 一行，`pytest tests/unit -q` 仍 73 passed；单独删掉 `:251` 同理。该分支缺失时 `_parse_unlocked` 返回 `False`，`scripts/agent_runtime.py:548` 只比较前后 `unlocked` 是否不同，两次都是 `False` 即判「无变化」，锁屏检测静默变空——正是代码轴 f006 要堵的场景，而测试无法发现该条件被删。
- 建议：把用例参数化为三组 fixture（power 缺 `mWakefulness=` 且 window 完整、window 缺 `isKeyguardShowing=` 且 `cur=` 完整、window 缺 `cur=`），每组都断言 `E2EError`；或至少为「power 缺字段」单独加一条。

### 结论 (Round 3)

- 前轮 finding 复核：t009_test_f001 已消除（变异验证仍成立）；t009_test_f002 已消除（新增用例呈硬时间顺序断言，两处变异均失败，无弱化）。前轮 2 条 finding 全部闭环。
- 改测方向复核：无。本轮测试文件改动只有追加（`git diff` 中 0 处 `-def test_`、16 处 `+def test_`，无删除断言），既有改动是 `FakeFrameSource.capture` 追加 `not_before` 形参、`FakeObserver` 追加 `ui_state()`，均为追加能力而非迁就实现；`tests/e2e/e2e_agent.py` 把解析抽成 `_parse_focus` / `_parse_unlocked` / `_parse_screen_size` 属重构，`execute_goal` 把 `blocked_stale` 加入致命状态是收紧而非放宽。
- 隐患模式扫描：无 `.skip` / `.only` / `xfail` / `# type: ignore`（`tests/` 内仅 `scripts/chinese_input.py:191` 既有忽略，非本 task）、无注释断言、无常真断言、无删测试；mock 只在系统边界（`screen_receiver.fetch_frame`、`adb.shell_text`、`time.sleep`）或协作者接口 fake 上使用，未 mock 被测逻辑；`assert isinstance(source.not_before_values[1], float)` 与 `>= tap_at` 成对出现，不是纯存在性断言。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - `test_runtime_requires_observer_observation_capability`（`tests/unit/test_agent_runtime.py:583-601`）只断言 `blocked_stale` 与 `ui_state` 文案，未断言 `actuator.calls == []`；该分支在决策前返回，缺断言属可选强化。
    - `_read_ui_state` 的 `state is None` 分支（`scripts/agent_runtime.py:534-535`）无对应用例，删除后全套仍绿；现实生产者不会返回 `None`，仅提示。
    - `frame_is_fresh` 的 `age_ms >= 4500` 精确边界只测了 4600（`tests/unit/test_e2e_agent.py:135`），`age_ms` 与 `int((now-not_before)*1000)` 相等时的取舍未锁；属边界取值可选扩展。
    - 恢复路径的锁屏/几何变化仍未参数化（`tests/unit/test_agent_runtime.py:480-505` 只测前台），与普通动作共用 `_revalidate`，Round 1/2 已提示，不重复要求。
    - 真机 dumpsys 字段格式仍只在 mock 上验证（设备锁屏，黑盒未执行），Round 1/2 已提示。
- 总体判断：两条 AC 的打勾在本轮 worktree 上均有真实、可观察且经变异验证的测试支撑，前轮 2 条 minor 已闭环，本轮仅 1 条覆盖扩展类 minor，无 critical / important，判 PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮无新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:415-438` 参数化覆盖模型返回后前台/锁屏/几何三种变化，断言 `status == "blocked_stale"` 且 `actuator.calls == []`；`:441-459` 分段输入在 tap 后、text 发送前复核失败，调用序列只有 `("tap", 100, 200)`；`:480-505` 恢复 back 下发前前台变化时不执行 back 且 `recovery_triggered is False`；`:583-601` 观察器缺 `ui_state()` 时拒绝下发。变异验证：删执行前 `_revalidate` → 4 条用例红；删 `before_input` 复核 → 分段用例红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:123-135` 拒绝动作前到达帧、同序号帧与超龄帧；`:188-216` 真实 `wait_frame` 丢弃动作前帧、只剩陈旧帧时报「动作后」失败；`tests/unit/test_agent_runtime.py:462-477`、`:508-531` 动作后/恢复后无法证明新鲜时转 `blocked_stale` 并报告画面失败；`:559-580` 断言动作后回读水位 `>= tap_at`；`:604-628` 断言恢复回读水位 `>= back_at`。变异验证：删 `not_before` 过滤 → 3 条用例红；恢复水位前移或传 `None` → 两条恢复用例红。

coverage = 2 / 2

reviewed_scope: 329ef22573f75fe7

verdict: PASS

## Round 4 (2026-12-02T06:16:49+08:00)

本轮按当前 worktree 完整重审，不沿用 Round 3 结论。`git status --short` 只有 8 个受审改动文件（`README.md`、`docs/blueprint/architecture.md`、`progress.md`、`task.md`、`scripts/agent_runtime.py`、`tests/e2e/e2e_agent.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py`）加 `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无 reviewer 看不到的未跟踪交付物。`pytest tests/unit -q` = 77 passed，相关子集连跑 3 次、全量连跑 2 次均稳定。指纹重算为 `9bb9d686bfcc6041`（与派审提示一致）。变异实验在 `.scratch/mut009_r4` 临时副本执行（只读审查，worktree 未改；实验后已删）。

### 前轮 finding 复核（以 diff / 代码 / 变异为准，不采信处置表）

- t009_test_f001（Round 1，minor）：仍闭环。`tests/unit/test_e2e_agent.py:188-200` 通过 monkeypatch 系统边界 `screen_receiver.fetch_frame` 真实执行 `wait_frame` 内的 `frame_is_fresh`；复跑变异「删 `tests/e2e/e2e_agent.py` 中 `frame_is_fresh` 的 `not_before` 分支」后，`test_frame_is_fresh_rejects_frames_received_before_the_action`、`test_wait_frame_skips_frames_received_before_the_action`、`test_wait_frame_reports_failure_when_only_stale_frames_arrive` 三条全红，用例非空转。
- t009_test_f002（Round 2，minor）：仍闭环。`tests/unit/test_agent_runtime.py:605-629` 以 `TimedActuator.back_at` 与 `RecordingFrameSource.not_before_values` 硬断言 `not_before_values[2] >= back_at`；变异「把 `scripts/agent_runtime.py:879` 的 `not_before=recovery_finished_at` 改为 `None`」后，该用例与 `test_recovery_reports_failure_when_readback_frame_is_not_fresh` 均红。
- t009_test_f003（Round 3，minor）：已消除，且非换形式弱化。`tests/unit/test_e2e_agent.py:219-234` 参数化为 5 组：power 缺 `mWakefulness=`、window 缺 `isKeyguardShowing=`、window 缺 `cur=`、`mWakefulness=` 空值、`isKeyguardShowing=maybe` 非法值，每组都断言 `E2EError`。变异验证：`_parse_unlocked` 解析失败改回返回 `False`（而非 `None`）→ 4 组红；`_parse_screen_size` 解析失败改回返回 `(0, 0)` → 缺尺寸组红。旧缺口（只锁几何条件）已被逐字段覆盖。
- 代码轴修复的测试侧断言复核（非本轴 finding）：f008 由 `tests/unit/test_agent_runtime.py:504` 的 `assert result.stuck_recoveries == 0` 锁定，变异「恢复计数在 `_trigger_recovery` 之前自增」→ 该用例红；f009 由上述参数化第 4/5 组锁定，变异「`_parse_unlocked` 失败返回 `False`」→ 红。

### t009_test_f004 - observer 的 `ui_state()` 抛 `AgentRuntimeError` 转 `blocked_stale` 这条接线无测试，删掉包装仍全绿

- 严重度：minor
- 锚点：AC-001 的失败路径覆盖（「可以再加一个 case」，非假绿：Adb 侧抛错与运行时缺能力两侧均有测试）
- 位置：`tests/unit/test_agent_runtime.py:584-602`、`tests/unit/test_e2e_agent.py:219-234`；被测实现 `scripts/agent_runtime.py:536-539`
- 问题：`Adb.ui_state()` 解析失败抛 `E2EError`（即 `AgentRuntimeError`），依赖 `_read_ui_state` 的 `except AgentRuntimeError` 转成 `StaleObservationError` 才进入 `blocked_stale`。现有测试只各测一半：`test_adb_ui_state_fails_closed_when_dumpsys_lacks_fields` 证明 `ui_state` 会抛错，`test_runtime_requires_observer_observation_capability` 只覆盖「观察器缺 `ui_state` 方法」这一直接抛 `StaleObservationError` 的分支，没有任何用例让 observer 的 `ui_state()` 抛 `AgentRuntimeError` 再走运行时。变异实验：把 `scripts/agent_runtime.py:538` 的 `except AgentRuntimeError` 改成 `except ValueError`，`pytest tests/unit -q` 仍 77 passed；此时真实设备解析失败会让异常穿透 `_observe` / `run`，以未捕获异常中断而非结构化 `blocked_stale`，AC-001 的 fail-closed 接线无回归保护。
- 建议：新增一个 `RaisingObserver`（`ui_state` 抛 `AgentRuntimeError`）驱动 `runtime.run`，断言 `result.status == "blocked_stale"`、`actuator.calls == []` 且 `blocked_reason` 含底层错误文本。

### 结论 (Round 4)

- 前轮 finding 复核：t009_test_f001、t009_test_f002 仍闭环；t009_test_f003 已消除（5 组参数化 + 两处变异验证逐字段锁定）。前轮 3 条 test finding 全部闭环。
- 改测方向复核：无。本轮测试侧改动相对锚点只有追加：`tests/unit/test_agent_runtime.py` 的 `FakeFrameSource.capture` 追加 `not_before` 形参、`FakeObserver` 追加 `ui_state()`，`tests/e2e/e2e_agent.py` 把解析抽为 `_parse_focus` / `_parse_unlocked` / `_parse_screen_size` 属重构；`git diff` 中 0 处 `-def test_`、0 处删除 `assert`，无「迁就实现」改测。
- 隐患模式扫描：无 `.skip` / `.only` / `xfail` / `# type: ignore` / 注释断言 / 恒真断言 / 删测试；mock 只在系统边界（`screen_receiver.fetch_frame`、`adb.shell_text`、`time.sleep`）或协作者 fake 上使用；`assert isinstance(source.not_before_values[1], float)` 与 `>= tap_at` 成对出现，非纯存在性断言；`test_adb_ui_state_fails_closed_when_dumpsys_lacks_fields` 的 5 组参数均以 `pytest.raises` 断言真实抛错，未出现条件跳过。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - `_read_ui_state` 的 `state is None` 分支（`scripts/agent_runtime.py:540-541`）无对应用例，删掉后全套仍绿；现实生产者不会返回 `None`，可选扩展（Round 3 已提示）。
    - `frame_is_fresh` 的 `age_ms == 4500` 精确边界只测了 4600（`tests/unit/test_e2e_agent.py:135`），边界取舍未锁（Round 3 已提示）。
    - 恢复路径的锁屏/几何变化仍未参数化（`tests/unit/test_agent_runtime.py:480-506` 只测前台），与普通动作共用 `_revalidate` 且普通路径已覆盖三种变化（Round 1/2/3 已提示）。
    - `test_runtime_requires_observer_observation_capability` 未断言 `actuator.calls == []`（Round 3 已提示）；`execute_goal` 对 `blocked_stale` 的致命处理仍无单测；真机 dumpsys 字段格式仍只在 mock 上验证（设备锁屏，黑盒未执行）。
- 总体判断：两条 AC 的打勾在本轮 worktree 上均有真实、可观察且经变异验证的测试支撑；前轮 3 条 test finding 全部闭环；本轮仅 1 条新增覆盖扩展类 minor，无 critical / important，判 PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮无新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:423-438` 参数化覆盖模型返回后前台/锁屏/几何三种变化，断言 `status == "blocked_stale"` 且 `actuator.calls == []`；`:441-459` 分段输入在 tap 后、text 发送前复核失败，调用序列只有 `("tap", 100, 200)`；`:480-506` 恢复 back 下发前前台变化时不执行 back、`stuck_recoveries == 0`、`recovery_triggered is False`；`:584-602` 观察器缺 `ui_state()` 时拒绝下发；`tests/unit/test_e2e_agent.py:219-234` 五组参数化断言 dumpsys 缺字段/非法值时 `ui_state()` fail-closed 抛错。变异验证：删执行前 `_revalidate` → 4 条用例红；删 `before_input` 复核 → 分段用例红；`ui_state` 解析失败退化不再抛错 → 4 组参数红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:123-135` 拒绝动作前到达帧、同序号帧与超龄帧；`:188-216` 真实 `wait_frame` 丢弃动作前帧、只剩陈旧帧时报「动作后」失败；`tests/unit/test_agent_runtime.py:462-477`、`:509-532` 动作后/恢复后无法证明新鲜时转 `blocked_stale` 并报告画面失败；`:560-581` 断言动作后回读水位 `>= tap_at`；`:605-629` 断言恢复回读水位 `>= back_at`。变异验证：删 `not_before` 过滤 → 3 条用例红；恢复回读传 `None` → 两条恢复用例红。

coverage = 2 / 2

reviewed_scope: 9bb9d686bfcc6041

verdict: PASS

## Round 5 (2026-12-02T06:21:55+08:00)

本轮按当前 worktree 完整重审，不沿用 Round 4 结论。`git status --short` 只有 8 个受审改动文件（`README.md`、`docs/blueprint/architecture.md`、`progress.md`、`task.md`、`scripts/agent_runtime.py`、`tests/e2e/e2e_agent.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py`）加 `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无 reviewer 看不到的未跟踪交付物。`pytest tests/unit -q` = 78 passed（连跑 3 次稳定）。指纹重算为 `0505bb13cb13e6b3`（与派审提示一致）。变异实验在 `.scratch/mut009_r5` 临时副本执行（只读审查，worktree 未改；实验后已删）。

### 前轮 finding 复核（以 diff / 代码 / 变异为准，不采信处置表）

- t009_test_f001（Round 1，minor）：仍闭环。重跑变异「`tests/e2e/e2e_agent.py` 的 `frame_is_fresh` 忽略 `not_before`」→ `test_frame_is_fresh_rejects_frames_received_before_the_action`、`test_wait_frame_skips_frames_received_before_the_action`、`test_wait_frame_reports_failure_when_only_stale_frames_arrive` 三条红。
- t009_test_f002（Round 2，minor）：仍闭环。重跑变异「恢复回读 `not_before=recovery_finished_at` 改为 `None`」→ `test_recovery_reports_failure_when_readback_frame_is_not_fresh` 与 `test_recovery_readback_watermark_starts_after_back` 两条红。
- t009_test_f003（Round 3，minor）：仍闭环。重跑变异「`_parse_unlocked` 解析失败返回 `False` 而非 `None`」→ 参数化用例 4 组红；「`_parse_screen_size` 解析失败返回 `(0, 0)`」→ 缺尺寸组红。
- t009_test_f004（Round 4，minor）：已消除。新增 `tests/unit/test_agent_runtime.py:632-649` `test_runtime_blocks_when_observer_observation_fails`，observer 的 `ui_state()` 抛 `AgentRuntimeError`（生产侧 `E2EError = AgentRuntimeError`，`tests/e2e/e2e_agent.py:56`），断言 `result.status == "blocked_stale"`、`blocked_reason` 含包装文案、`actuator.calls == []`。两处变异均被击杀：把 `scripts/agent_runtime.py:538` 的 `except AgentRuntimeError` 改成 `except ValueError` → 该用例红（`AgentRuntimeError` 穿透 `run`）；整体删掉这层包装（直接 `state = reader()`）→ 同为该用例红。用例非空转。
- 代码轴 f010 的测试侧锁定（非本轴 finding）：变异「把 `stuck_recoveries = next_recoveries` 移到 `_trigger_recovery(...)` 之前」→ `test_recovery_back_is_rejected_when_foreground_changes` 红（该用例断言 `result.stuck_recoveries == 0`、`history[-1].recovery_triggered is False`），修复有时序回归保护。

### t009_test_f005 - `observer.ui_state()` 失败用例只锁包装文案前缀，底层错误文本丢失仍全绿

- 严重度：minor
- 锚点：AC-001 的失败报告可诊断性（「可以再加一个 case」，非假绿：状态与不外发动作均已断言）
- 位置：`tests/unit/test_agent_runtime.py:648`；被测实现 `scripts/agent_runtime.py:539`
- 问题：用例只断言 `"无法复核界面状态" in result.blocked_reason`。若实现把 `f"无法复核界面状态：{error}"` 改成 `"无法复核界面状态"`（丢掉 `{error}`），真实设备 dumpsys 失败原因不再出现在 `blocked_reason`，操作者只能看到笼统文案，而 78 项单测仍全绿。f004 的核心接线（异常转 `blocked_stale`）已覆盖，仅底层原因透传无回归保护。
- 建议：追加一行 `assert "dumpsys 读取失败" in result.blocked_reason`（或断言完整消息），成本约一行。

### 结论 (Round 5)

- 前轮 finding 复核：t009_test_f001～f004 全部闭环，逐一用变异实验复验（见上），无「换形式弱化」；f004 的新增用例直接击杀包装层缺失与异常类型收窄两种回归。前轮 4 条 test finding 无遗留。
- 改测方向复核：无。本轮测试侧相对锚点只有追加（17 个新增 `def test_`，0 个删除），`git diff` 中 0 处删除 `assert`、0 处 `-def test_`；`tests/e2e/e2e_agent.py` 的解析抽 helper 属重构且由 `test_adb_ui_state_*` 覆盖新入口；`scripts/agent_runtime.py` 的 `stuck_recoveries` 赋值后移属收紧，未为迁就测试放宽任何断言。
- 隐患模式扫描：无 `.skip` / `.only` / `xfail` / `# type: ignore` / 注释断言 / 恒真断言 / 删测试（`grep -rnE` 全量扫描 `tests/` 为空）；mock 仍只在系统边界（`screen_receiver.fetch_frame`、`adb.shell_text`、`time.sleep`）与协作者接口 fake 上使用；新增用例的 `assert "无法复核界面状态" in ...` 与 `status`、`actuator.calls` 断言成组，不属于以弱断言替代行为断言。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - `_read_ui_state` 的 `state is None` 分支（`scripts/agent_runtime.py:540-541`）仍无对应用例，删除后全套仍绿；现实生产者不会返回 `None`，可选扩展（Round 3/4 已提示）。
    - `frame_is_fresh` 的 `age_ms == 4500` 精确边界只测了 4600（`tests/unit/test_e2e_agent.py:135`），边界取舍未锁（Round 3/4 已提示）。
    - 恢复路径的锁屏/几何变化仍未参数化（`tests/unit/test_agent_runtime.py:480-506` 只测前台）；该分支与普通动作共用 `_revalidate`，三种变化的判定已由动作路径参数化 + 变异锁定，不阻断（Round 1–4 已提示）。
    - `test_runtime_requires_observer_observation_capability`（`tests/unit/test_agent_runtime.py:584-602`）仍未断言 `actuator.calls == []`；同型的新用例已断言，补一行即可（Round 3/4 已提示）。
    - `execute_goal` 对 `blocked_stale` 的致命处理（`tests/e2e/e2e_agent.py:570`）仍无单测；真机 dumpsys 字段格式仍只在 mock 上验证（设备锁屏，黑盒未执行）。
- 总体判断：两条 AC 的打勾在本轮 worktree 上均有真实、可观察且经变异验证的测试支撑；前轮 4 条 test finding 全部闭环；本轮仅 1 条新增覆盖扩展类 minor（错误文本透传），无 critical / important，判 PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；f005 建议作为本 task 内一行修复或登记 pending，不影响本轮 PASS。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:415-438` 参数化覆盖模型返回后前台/锁屏/几何三种变化，断言 `status == "blocked_stale"` 且 `actuator.calls == []`；`:441-459` 分段输入在 tap 后、text 发送前复核失败，调用序列只有 `("tap", 100, 200)`；`:480-506` 恢复 back 下发前前台变化时不执行 back、`stuck_recoveries == 0`、`recovery_triggered is False`；`:584-602` 观察器缺 `ui_state()` 时拒绝下发；`:632-649` 观察器 `ui_state()` 抛 `AgentRuntimeError` 时转 `blocked_stale` 且不外发动作；`tests/unit/test_e2e_agent.py:219-234` 五组参数化断言 dumpsys 缺字段/非法值时 `ui_state()` fail-closed 抛错。变异验证：删执行前 `_revalidate` → 参数化用例红；删 `before_input` 复核 → 分段用例红；`ui_state` 解析失败退化不再抛错 → 4 组参数红；`except AgentRuntimeError` 收窄或删包装 → 观察失败用例红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:123-135` 拒绝动作前到达帧、同序号帧与超龄帧；`:188-216` 真实 `wait_frame` 丢弃动作前帧、只剩陈旧帧时报「动作后」失败；`tests/unit/test_agent_runtime.py:462-477`、`:509-532` 动作后/恢复后无法证明新鲜时转 `blocked_stale` 并报告画面失败；`:560-581` 断言动作后回读水位 `>= tap_at`；`:605-629` 断言恢复回读水位 `>= back_at`。变异验证：删 `not_before` 过滤 → 3 条用例红；恢复回读传 `None` → 两条恢复用例红。

coverage = 2 / 2

reviewed_scope: 0505bb13cb13e6b3

verdict: PASS
