# Task review t009（reviewer_focus: 代码）

- task：`t009_agent_observation_freshness`
- spec：`docs/tasks/t009_agent_observation_freshness/task.md`
- diff_anchor：`22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`
- target：`git diff 22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`
- round：1
- reviewed_at：2026-12-02T05:55:21+08:00

## Findings

### t009_code_f001 - `_stale_step` 薄包装且 `frame` 参数只用于透传

- 严重度：minor
- 锚点：行为缺陷（可维护性，无错误行为）
- 位置：`scripts/agent_runtime.py:561`（定义与 `:570` 返回）、调用点 `scripts/agent_runtime.py:718`
- 问题：`_stale_step(step_index, package, decision, reason, frame)` 只做 `self._blocked_record(...)` 加常量 `"blocked_stale"`，`frame` 参数唯一用途是原样返回；调用方 `return self._stale_step(...)` 之后 `run()` 立即以 `blocked_stale` 终止（`scripts/agent_runtime.py:785`），返回的 frame 不会再被消费。属于转发型 helper + 死参数。
- 建议：删除该 helper，在 `except StaleObservationError` 处直接构造 `_blocked_record` 并返回 4 元组。

### t009_code_f002 - observer 缺 `ui_state` 时伪造 `unlocked=True` 与旧帧几何，观察复核静默降级

- 严重度：minor
- 锚点：AC-001（锁屏与屏幕几何两半在降级路径上不生效）
- 位置：`scripts/agent_runtime.py:530`（`:536-541` 为回退分支）
- 问题：`_read_ui_state` 在 observer 没有 `ui_state` 时返回 `unlocked=True` 且 `width/height` 取 `frame.width/frame.height`（决策帧）。该帧几何在复核时必然与自身相等，`_observation_change` 的几何分支永不触发，锁屏分支也恒为 `True==True`。即任何只实现 `current_package()` 的 observer 上，AC-001 只剩包名校验，且无日志提。当前唯一生产 observer 是 `Adb`（`tests/e2e/e2e_agent.py:233` 已实现 `ui_state`），故现在不可观测，属协议回归风险。
- 建议：把 `ui_state` 定为 observer 必需能力（缺失时抛错），或回退时至少 `logger.warning` 声明只校验包名；不要用 `unlocked=True` 伪造已校验。

### t009_code_f003 - `Adb.ui_state()` 重复实现 `is_unlocked()` 与 `current_package()` 的解析

- 严重度：minor
- 锚点：行为缺陷（重复已带来分叉风险，尚未产生可观测错值）
- 位置：`tests/e2e/e2e_agent.py:233`（对比 `tests/e2e/e2e_agent.py:113` 与 `:224`）
- 问题：`ui_state` 内联复制了 `is_unlocked` 的 `mWakefulness`/`isKeyguardShowing` 解析和 `current_package` 的焦点行解析，同一语义出现三份正则。现在三处一致；但 `doctor` 与 `execute_goal` 用的是 `is_unlocked`，运行时校验用 `ui_state`，任何一处字段名修正都可能只改一边，导致「doctor 判定已解锁」与「运行时判为锁屏」相反。附带成本：每步多 2 次 `dumpsys ...` shell（原先每步 1 次 `current_package`）。
- 建议：抽出 `_parse_focus(window)` 与 `_parse_lock(power, window)`，`ui_state` / `is_unlocked` / `current_package` 复用同一解析。

### t009_code_f004 - 恢复路径先置 `recovery_triggered` 后复核，失败时记录与实际不符

- 严重度：minor
- 锚点：行为缺陷（结构化记录/摘要错误，不影响动作安全性）
- 位置：`scripts/agent_runtime.py:823`
- 问题：`record.recovery_triggered = True` 在 `_revalidate` 与 `_trigger_recovery` 之前执行。若复核抛 `StaleObservationError`，该步记录（及 `--summary-json` 输出）声称已触发恢复，但 `actuator.back()` 从未下发。另外 `_trigger_recovery` 偶数次分支只 `time.sleep`（`scripts/agent_runtime.py:611-615`），其复核失败信息仍写「已丢弃旧观察的动作」，对无动作分支措辞不成立。
- 建议：复核通过后再置位 `recovery_triggered`；无动作分支不复用「已丢弃旧观察的动作」措辞。

### t009_code_f005 - 回读新鲜度边界是「到达接收端晚于动作」，与 AC-002「动作前已采集」措辞不完全等价

- 严重度：minor
- 锚点：AC-002（边界语义），行为缺陷置信度低
- 位置：`tests/e2e/e2e_agent.py:398`（`frame_is_fresh`）、`docs/blueprint/architecture.md:22`
- 问题：水位取 `received_at`（Mac 收到 JPEG 的时刻，`scripts/screen_receiver.py:130` 生成 `X-Frame-Age-Ms`），帧头没有采集时间戳。于是「动作前采集、但上传延迟超过动作耗时」的帧若在 `action_finished_at` 之后到达接收端，仍会被当作回读结果；AC-002 写的是「动作前已采集的缓存帧」，`docs/blueprint/architecture.md:22` 则改写为「动作完成后才到达接收端」，两者语义不同。默认 `post_action_delay=1.0s` 与 `age_ms >=` 严格不等式把该窗口压得很小（须延迟 > 动作耗时 + 已过时间），实际触发概率低，故不给 blocking。
- 建议：二选一——在 AC/architecture 明确「到达接收端」是已保证边界并作为 spec 收口，或让帧带采集时间戳（跨设备时钟代价见 spec 风险节）。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮。
- 本轮新发现：5 条，全部 minor。
- 未进表的提示：
    - 文件过大：`scripts/agent_runtime.py` 894 行（本任务 779 → 894，净增 115 行，越过实现源码 800 行 important 阈值；本轮未因此产生可观测缺陷，故仅提示）；`tests/e2e/e2e_agent.py` 635 行（越过测试源码 600 行 minor 阈值）。
    - 圈复杂度：`AgentRuntime.step` 约 14、`AgentRuntime.run` 约 13（均 ≥10 提示，未达 15）；`frame_is_fresh`、`_observation_change` 均在 5 以下。
    - 范围外观察：分段输入的复核点在一次 `input_text` dispatch 之前；若将来对非测试 App 开放混合文本（`scripts/chinese_input.py:250` 会拆成多条 adb 命令），逐段复核仍是空白。当前允许路径（测试 App 走单条广播）不构成缺陷，故不出 finding。
    - 验证缺口：黑盒因设备锁屏未执行，`dumpsys window`/`dumpsys power` 的字段格式只在 mock 上验证；该解析与既有 `is_unlocked` 同源，风险由 f003 覆盖，不额外出 finding。
    - 审查期漂移：`tests/unit/test_e2e_agent.py` 在审查过程中被追加 2 个用例（`pytest tests/unit -q` 由 68 变为 70 passed），`scripts/agent_runtime.py` 与 `tests/e2e/e2e_agent.py` 内容未变；本报告 `reviewed_scope` 对应含该追加的最新 worktree。
    - 视角覆盖：安全（无新外部输入、无日志泄密）、契约·Breaking（`RunResult.status` 新增值仅 `tests/e2e/e2e_agent.py:569` 消费，已同步；`capture`/`execute_action` 均为追加参数）、性能（新增每步 2 次 shell，记录于 f003）、文档一致性（README/architecture 已同步，边界措辞见 f005）均扫过，未另命中。
- 总体判断：两条 AC 的实现与打勾成立，未发现 critical / important；存在的 5 条 minor 属可维护性与边界措辞，不阻断。
- 系统性 follow-up：建议「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；现有 task 列表无等价项。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:628,706,717` 观察→模型→复核→动作；独立脚本复验：前台变化时返回 `blocked_stale` 且 `actuator.calls == []`，分段输入在点击后、发送前复核失败时调用序列只有 `('tap', ...)`；`pytest tests/unit -q` 70 passed。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:720-741,840-858` 以动作/恢复完成时刻为 `not_before` 回读、失败转 `blocked_stale`；`tests/e2e/e2e_agent.py:398-409` 序号+年龄+水位三条件；独立脚本复验动作前到达帧被拒、动作后到达帧被接受、同序号帧被拒。

coverage = 2 / 2

reviewed_scope: 46cdfa4b55ca2d1d

verdict: PASS

## Round 2 (2026-12-02T06:03:07+08:00)

本轮按当前 worktree 重算范围指纹：第 1 轮的 `46cdfa4b55ca2d1d` 已因修复改动失效（`task.py review-status` 报 `review_scope=stale`）。审查期间实施侧于 06:03 追加了测试 finding `t009_test_f002` 的用例（`tests/unit/test_agent_runtime.py` +32 行）并更新 `progress.md`；实施源码（`scripts/agent_runtime.py` 05:58、`tests/e2e/e2e_agent.py` 05:58）与文档未再变。工作区稳定后重跑 `pytest tests/unit -q`（72 passed）并重算指纹，当前为 `b5965769c6f123c2`。`git status --short` 的未跟踪项只有 `review_code.md` / `review_test.md` 两个流程文件，均被指纹排除，无隐藏的未跟踪交付物。

### t009_code_f006 - `Adb` 锁屏/几何解析失败静默降级为「无变化」，AC-001 两半失效且无提示

- 严重度：minor
- 锚点：AC-001（解析失败时锁屏与屏幕几何变化不再被检测）；行为缺陷置信度中，当前设备不触发
- 位置：`tests/e2e/e2e_agent.py:123`（`_parse_unlocked`）、`tests/e2e/e2e_agent.py:134`（`_parse_screen_size`）、`scripts/agent_runtime.py:545-551`（`_observation_change` 的相等比较）
- 问题：`_parse_unlocked` 在 `mWakefulness` 或 `isKeyguardShowing` 缺失时返回 `False`，`_parse_screen_size` 在 `cur=` 缺失时返回 `(0, 0)`。动作前复核只比较前后快照是否不等，于是 `False == False`、`(0, 0) == (0, 0)` 永远不触发 stale，动作照常下发且无任何日志。对照 `_parse_focus` 返回 `"unknown"` 会被 `package_allowed` 判否进入 `blocked_package`（fail-closed），同一组 helper 的失败语义不一致：设备升级或换机导致字段名变化时，AC-001 的锁屏与几何两半静默变成空检查，最坏场景是「决策时已解锁、下发前用户锁屏」仍执行动作。本轮已只读核对真机 `adb shell dumpsys window`：输出含 `cur=1080x2400`、`isKeyguardShowing=true`，当前魅族 20 不触发，故不给 blocking。
- 建议：解析失败返回 `None` 并由 `ui_state()` 抛 `AgentRuntimeError`（与 f002 的 fail-closed 一致），或至少对 miss 记录 `logger.warning` 并在几何为 `(0, 0)` 时拒绝复核通过。

### t009_code_f007 - `AgentRuntime.step` 圈复杂度约 19，本 task 继续加分支

- 严重度：minor
- 锚点：代码质量（圈复杂度 ≥15 且本 task 净增该函数分支），非 AC
- 位置：`scripts/agent_runtime.py:608`（`step`）
- 问题：`step` 同时承担观察读取、包名/风险门禁、模型决策、执行前复核、分段输入复核、回读与记录构造。手算近似 McCabe 从基线 16 升至约 19（新增 `try/except StaleObservationError`、`if action == "input_text"`、回读 `try/except AgentRuntimeError` 三处分支），嵌套约 4 层。已出现 f004 这类「置位时机」缺陷，继续堆叠容易再出分支漏处理或状态不一致。复杂度本身未产生本轮可观测缺陷，故仅 minor。
- 建议：把「复核 → 执行 → 回读」抽成 `_dispatch_and_readback(...)` 返回 `(record, frame, terminal_status, detail)`，`step` 只保留门禁与终止分支决策。

### 结论 (Round 2)

- 前轮 finding 复核（以 diff 为准，不采信处置表）：
    - f001 已消除：`grep _stale_step` 无命中；`scripts/agent_runtime.py:706-708` 直接构造 `_blocked_record` 返回 4 元组。
    - f002 已消除：`scripts/agent_runtime.py:530-539` 对缺失/非可调用 `ui_state` 及 `None` 返回均抛 `AgentRuntimeError`；`tests/unit/test_agent_runtime.py:579-594` 覆盖缺失能力路径。
    - f003 已消除：`tests/e2e/e2e_agent.py:114-136` 抽出 `_parse_focus` / `_parse_unlocked` / `_parse_screen_size`，`ui_state`（`tests/e2e/e2e_agent.py:245`）、`is_unlocked`、`current_package` 共用同一解析，未再发现语义分叉。
    - f004 已消除：`scripts/agent_runtime.py:817-830` 先复核再置位 `recovery_triggered`；`scripts/agent_runtime.py:598-605` 仅 back 分支复核，偶数次无动作分支不复核；stale 文案统一为「观察已过期」，无「已丢弃旧观察的动作」残留。
    - f005 同意按 spec 收口：`task.md:47` 有意不测新增「回读以帧到达接收端时刻为可证明边界」，`docs/blueprint/architecture.md:22` 同步为「动作完成后才到达接收端」。与实现水位语义一致。
- 本轮新发现：2 条，均 minor。
- 未进表的提示：
    - 文件过大：`scripts/agent_runtime.py` 885 行（≥800 实现源码 important 阈值，本 task 净增，未直接产生可观测缺陷，故不进表）；`tests/e2e/e2e_agent.py` 636 行（≥600 测试源码 minor 阈值）。
    - 圈复杂度 ≥10：`step` 约 19（已出 f007）、`detect_high_risk` 约 14、`run` 约 13、`execute_action` 约 12；`tests/e2e/e2e_agent.py` 的 `execute_goal` 约 14、`start_sharing` 约 13（后两处既有函数，本 task 未改其分支，仅提示）。
    - 范围外观察：`tests/e2e/e2e_agent.py:41` 的 `execute_action as execute` 别名全文件零引用，为既有死 import，非本 task 引入，不计入本轮 finding。
    - 视角覆盖：安全（新增 shell 均为固定 `dumpsys` 命令，无外部输入拼接、无凭证/日志泄密）、契约·Breaking（`RunResult.status` 新增 `blocked_stale` 已同步 `tests/e2e/e2e_agent.py:570`，`capture`/`execute_action` 均为追加可选参数）、性能（每步新增 2 次 `ui_state` 读取属 AC-001 复核必要成本，见结论提示）、文档一致性（README 与 architecture 已同步）均扫过，未另命中。
- 总体判断：前轮 5 条 minor 全部闭环，本轮无 critical / important，两条 AC 实现与打勾成立，PASS。
- 系统性 follow-up：沿用第 1 轮建议「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:696-708` 在模型返回后、动作下发前调用 `_revalidate(observed)` 比较前台/锁屏/几何，变化即返回 `blocked_stale`；`scripts/agent_runtime.py:700` 分段输入在点击与发送之间再复核；`scripts/agent_runtime.py:598-605` 恢复 back 下发前复核。独立脚本复验：锁屏、几何、前台三种变化均 `blocked_stale` 且 `actuator.calls == []`；分段输入复核失败时调用序列只有 `('tap', 1, 2, 1080, 2400)`。`pytest tests/unit -q` 72 passed。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:717-731` 以动作完成时刻 `action_finished_at` 作 `not_before` 回读、失败转 `blocked_stale`；`scripts/agent_runtime.py:832-848` 恢复后同法回读；`tests/e2e/e2e_agent.py:399-426` 以序号、年龄上限与到达水位三条件过滤。独立脚本复验：动作前到达帧被拒、动作后到达帧被接受、同序号帧与超龄帧被拒。

coverage = 2 / 2

reviewed_scope: b5965769c6f123c2

verdict: PASS

## Round 3 (2026-12-02T06:11:00+08:00)

本轮按当前 worktree 完整重算审查范围，不沿用 Round 2 结论：`task.py review-status` 报 `review_scope=stale`（Round 2 之后又有修复改动），重算得 `329ef22573f75fe7`；审查期间实施侧于 06:10:49 又改了一次 `tests/unit/test_e2e_agent.py`（把 fail-closed 用例参数化为三组，仅测试侧，实现文件 mtime 仍为 06:06:42），最终重算指纹为 `3cec89a6969f20af`，本报告绑定后者。`git status --short` 的未跟踪项只有 `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无隐藏未跟踪交付物。锚点仍为 `22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`，diff 覆盖 8 个文件（`README.md`、`docs/blueprint/architecture.md`、`task.md`、`progress.md`、`scripts/agent_runtime.py`、`tests/e2e/e2e_agent.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py`）。

### t009_code_f008 - 恢复被 stale 拦截时仍计入 `stuck_recoveries`，摘要与单步记录自相矛盾

- 严重度：minor
- 锚点：行为缺陷（结构化结果数值错误，不影响动作安全性）
- 位置：`scripts/agent_runtime.py:857`（`stuck_recoveries += 1`）与 `:859-871`（本轮新增 `except StaleObservationError` 直接返回 `stuck_recoveries=stuck_recoveries`）
- 问题：计数器在 `_trigger_recovery` 之前自增；当恢复前复核失败、`back` 未下发时，返回值仍记 `stuck_recoveries=1`，而同一次运行的 `history[-1].recovery_triggered` 为 `False`（`tests/unit/test_agent_runtime.py:504` 亦断言 False）。独立脚本实测：前台在恢复前变为 `com.tencent.mm` 时得到 `status=blocked_stale, stuck_recoveries=1, last_record.recovery_triggered=False, actuator=['tap']`，日志同时打印「触发第 1 次恢复」，`--summary-json`（`tests/e2e/e2e_agent.py:573`）把未发生的恢复写成已发生。
- 建议：把 `stuck_recoveries += 1` 移到 `_trigger_recovery` 成功之后；或在该 `except` 分支回退计数再返回。

### t009_code_f009 - `Adb.ui_state` 只校验锁屏字段名存在，值不可解析时静默退化为恒等比较

- 严重度：minor（低置信度，属 f006 的窄化残余，当前无故障）
- 锚点：AC-001（锁屏这一半在字段值格式变化时失效）
- 位置：`tests/e2e/e2e_agent.py:245-259`（存在性判断 `"isKeyguardShowing=" not in window`）与 `:123-132`（`_parse_unlocked` 无 `None` 哨兵）
- 问题：`ui_state()` 仅在 `mWakefulness=` / `isKeyguardShowing=` 完全缺失时抛错；若字段名仍在但值不是 `true|false`（或 `mWakefulness` 后无 token），`_parse_unlocked` 返回 `False` 而非抛错，前后两次读取恒为 `False`，锁屏变化分支永久不触发，与 f006 同一失效模式。几何侧无此缺口（`_parse_screen_size` 匹配失败返回 `None`，已抛错）。当前魅族 20 的 `mWakefulness=Awake|Dozing`、`isKeyguardShowing=true|false` 均正常，故不出 blocking。
- 建议：`_parse_unlocked` 改为返回 `Optional[bool]`，解析失败返回 `None` 并由 `ui_state()` 抛 `E2EError`，与几何路径的 fail-closed 对齐。

### 结论 (Round 3)

- 前轮 finding 复核（以 diff 与代码为准，不采信处置表）：
    - f001 已消除：`grep -rn _stale_step scripts tests` 无命中；`scripts/agent_runtime.py:724-726` 直接返回 `_observe` 构造的 4 元组。
    - f002 已消除：`scripts/agent_runtime.py:530-542` 对「缺失/不可调用 `ui_state`」「返回 `None`」「观察器抛 `AgentRuntimeError`」三类均转 `StaleObservationError`；`tests/unit/test_agent_runtime.py:583-601` 覆盖缺失能力。实测缺 `ui_state` 的观察器返回 `blocked_stale` 且 `actuator.calls == []`。
    - f003 已消除：`tests/e2e/e2e_agent.py:113-140` 的 `_parse_focus` / `_parse_unlocked` / `_parse_screen_size` 由 `ui_state`、`is_unlocked`、`current_package` 共用，无第三份正则，无行为分叉。
    - f004 已消除：`scripts/agent_runtime.py:872` 在 `_trigger_recovery` 返回后才置 `recovery_triggered`；`:601-609` 仅 back 分支复核，偶数次无动作分支不复核。实测恢复前前台变化时 back 未下发且 `recovery_triggered=False`（计数值残留单列为本轮 f008）。
    - f005 同意按 spec 收口，保持：`docs/tasks/t009_agent_observation_freshness/task.md:47` 与 `docs/blueprint/architecture.md:22` 均以「帧到达接收端时刻」为边界，与 `tests/e2e/e2e_agent.py:405-415` 的 `frame_is_fresh` 水位语义一致。
    - f006 已消除（主因）：`tests/e2e/e2e_agent.py:245-259` 在缺锁屏/尺寸字段时抛 `E2EError`（即 `AgentRuntimeError`，`:56`），`scripts/agent_runtime.py:536-539` 转为 `StaleObservationError`；`tests/unit/test_e2e_agent.py:219-232` 参数化覆盖「power 缺 `mWakefulness=`」「window 缺 `isKeyguardShowing=`」「window 缺 `cur=`」三条路径，运行时侧（实测 ui_state 抛错 → `blocked_stale`）亦 fail-closed。值不可解析的窄化残余见本轮 f009。
    - f007 已消除：`step` 只保留观察、包名、UI 风险、决策、门禁与终止分支，手算近似 McCabe 约 8（原约 19）；`_observe` 2、`_execute_and_readback` 6、`_decision_gate` 6，均低于阈值。
- 本轮新发现：2 条，均 minor。
- 未进表的提示：
    - 文件过大：`scripts/agent_runtime.py` 927 行（≥800 实现源码阈值，本 task 净增，未直接产生可观测缺陷）；`tests/unit/test_agent_runtime.py` 628 行、`tests/e2e/e2e_agent.py` 642 行（≥600 测试源码阈值）。
    - 圈复杂度 ≥10：`run` 约 10（本轮新增 `blocked_stale` 终止分支与两个 `except`，未达 15，不进 finding）。其余函数均 \<10。
    - 性能：`Adb.ui_state()` 每次执行 `dumpsys power` + `dumpsys window`，每步至少 2 次（观察 + 复核），`input_text` 再多 1 次；属 AC-001 复核必要成本，未另出 finding。
    - 容错：观察器抛非 `AgentRuntimeError` 异常（如 `subprocess.TimeoutExpired`）会穿透 `_read_ui_state`/`_observe` 中断运行，而非转 `blocked_stale`；根因是 `tests/e2e/e2e_agent.py:74-83` 的 `Adb.run` 未包装超时，非本轮引入，仅提示。
    - `progress.md:70` 收尾报告仍写「72 项 Python 单测」，当前 `pytest tests/unit -q` 为 75 passed（含参数化后的三条 `test_adb_ui_state_fails_closed_when_dumpsys_lacks_fields`）；流程文件计数未同步，不计 finding。
    - 范围外观察：`tests/e2e/e2e_agent.py:41` 的 `execute_action as execute` 别名全文件零引用，既有死 import，非本 task 引入。
    - 视角覆盖：安全（新增 shell 均为固定 `dumpsys` 命令，无外部输入拼接，无凭证/日志泄密）、契约·Breaking（`capture(not_before=)`、`execute_action(before_input=)` 均为追加可选参数；`RunResult.status` 新增 `blocked_stale` 已在 `tests/e2e/e2e_agent.py:576` 消费）、性能（见上）、文档一致性（README 与 architecture 已同步）均扫过，未另命中。
- 总体判断：前轮 7 条 finding 全部闭环（f006 的值解析残余收窄为 f009），本轮无 critical / important，两条 AC 打勾成立，PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:661` 在模型返回后、动作下发前 `_revalidate(observed)`；`:663-664` 分段输入在点击与发送之间经 `before_input` 再复核；`:605-607` 恢复 back 下发前复核。独立脚本（不依赖单测断言）实测：前台、锁屏、几何三种变化均返回 `blocked_stale` 且 `actuator.calls == []`；分段输入锁屏时调用序列仅 `('tap', 1, 2, 1080, 2400)`；恢复前前台变化时 back 未下发。`pytest tests/unit -q` 75 passed。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:677-698` 以 `action_finished_at` 作 `not_before` 回读、失败转 `blocked_stale`；`:873-891` 恢复后同法回读；`tests/e2e/e2e_agent.py:405-415` 以序号、年龄上限与到达水位三条件过滤。独立脚本实测回读水位 `not_before >= tap 时刻`，动作后无新帧时返回 `blocked_stale` 且不再调用模型。

coverage = 2 / 2

reviewed_scope: 3cec89a6969f20af

verdict: PASS

## Round 4 (2026-12-02T06:18:30+08:00)

本轮按当前 worktree 重算审查范围：Round 3 绑定的 `3cec89a6969f20af` 已失效（`task.py review-status --task-dir docs/tasks/t009_agent_observation_freshness` 报 `review_scope=stale`），说明 Round 3 之后 f008/f009 的修复已落盘。审查开始时重算为 `9bb9d686bfcc6041`。审查期间 worktree 有两次漂移：06:17:39 给 `tests/unit/test_agent_runtime.py` 追加 1 个用例（`test_runtime_blocks_when_observer_observation_fails`，+20 行）；06:19:02 修改 `scripts/agent_runtime.py`，把卡死恢复的 warning 移到复核成功之后并补 stale 分支日志（即本轮 f010 的修复）。两次改动后 worktree 稳定（截至 06:20:31 未再变），`pytest tests/unit -q` 为 78 passed。按稳定后的 worktree 重算得 `0505bb13cb13e6b3`，本报告绑定该值；`scripts/agent_runtime.py` 的修复已在本轮内按新内容逐行复核并实测（见 f010「现状」）。`git status --short` 的未跟踪项只有 `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无隐藏未跟踪交付物；`.scratch/mut009_r4` 亦在指纹排除列表内。锚点仍为 `22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`，diff 覆盖 8 个文件。逐条 review 维度对最终内容独立扫描，不复用 Round 3 结论。

### t009_code_f010 - 恢复日志在复核前打印「触发第 N 次恢复」，stale 拦截时日志与结构化结果矛盾

- 严重度：minor
- 锚点：行为缺陷（可观测日志与实际下发不一致，不影响动作安全性；与 f004/f008 同一类「先置位后复核」残留）
- 位置：`scripts/agent_runtime.py:858`（当时的 `logger.warning("连续 %d 步无变化，触发第 %d 次恢复", ...)` 位于 `_trigger_recovery` 之前）
- 问题：f008 已把 `stuck_recoveries` 改为 `_trigger_recovery` 成功后才递增，但同一时刻的 warning 仍在 `_trigger_recovery` 之前打印。独立脚本（可控观察器，前台在恢复前变为 `com.tencent.mm`）实测：先输出 `连续 1 步无变化，触发第 1 次恢复`，随后返回 `status=blocked_stale, stuck_recoveries=0, history[-1].recovery_triggered=False`，`actuator.calls` 只有 `('tap', ...)`、无 `back`。按日志排查的人会认为 back 已下发，与结构化结果相反。
- 建议：把该 warning 移到 `stuck_recoveries = next_recoveries` 之后，或在 `except StaleObservationError` 分支补一条「恢复被观察复核拦截」的日志。
- 现状（对绑定指纹 `0505bb13cb13e6b3`）：已消除。`scripts/agent_runtime.py:857-874` 现为 `next_recoveries` → `try: _trigger_recovery` → `except StaleObservationError` 打印「第 N 次恢复被观察复核拦截」（`:861`）→ 成功后 `stuck_recoveries = next_recoveries`（`:872`）、置 `recovery_triggered`（`:873`）再打印「已触发第 N 次恢复」（`:874`）。独立脚本复跑：stale 拦截时日志只有「第 1 次恢复被观察复核拦截」，无「已触发」，`stuck_recoveries=0`；正常恢复时先下发 `back` 再打印「已触发第 1 次恢复」。本条不计为未解决；`progress.md:75` 处置表已登记（已修），与本轮实测一致。

### 结论 (Round 4)

- 前轮 9 条 finding 复核（以 diff 与代码为准，不采信处置表）：
    - f001 已消除：`grep -rn _stale_step scripts tests` 无命中；`scripts/agent_runtime.py:724-726` 直接返回 `_observe` 构造的 4 元组。
    - f002 已消除：`scripts/agent_runtime.py:530-542` 对缺失能力 / 返回 `None` / 观察器抛 `AgentRuntimeError` 三类均转 `StaleObservationError`；独立脚本实测缺 `ui_state` 的观察器返回 `blocked_stale` 且 `actuator.calls == []`（`tests/unit/test_agent_runtime.py:584-602` 同步覆盖）。
    - f003 已消除：`grep -rn "mWakefulness\|mCurrentFocus\|isKeyguardShowing\|cur="` 在 `scripts/` 与 `tests/e2e/e2e_agent.py` 各只命中一处（`:114-133`），`ui_state`（`:242-254`）、`is_unlocked`（`:135-138`）、`current_package`（`:239-240`）共用同一解析，无第三份正则、无行为分叉。
    - f004 已消除：`scripts/agent_runtime.py:873` 在 `_trigger_recovery` 返回后才置 `recovery_triggered`；`:601-609` 仅奇数（back）分支复核，偶数分支无动作不复核；无「已丢弃旧观察的动作」残留措辞。独立脚本实测恢复 stale 时 `recovery_triggered=False` 且无 `back`（计数残留见 f008 已修）。
    - f005 同意按 spec 收口且保持一致：`docs/tasks/t009_agent_observation_freshness/task.md:47` 与 `docs/blueprint/architecture.md:22` 均以「帧到达接收端时刻」为已保证边界，与 `tests/e2e/e2e_agent.py:399-410` 的 `frame_is_fresh` 水位语义一致。
    - f006 已消除：`tests/e2e/e2e_agent.py:247-248` 在锁屏/尺寸任一不可解析时抛 `E2EError`（即 `AgentRuntimeError`），`scripts/agent_runtime.py:536-539` 转 `StaleObservationError`；`tests/unit/test_e2e_agent.py:219-234` 参数化覆盖缺 wakefulness、缺 keyguard、缺尺寸与两个非法值。
    - f007 已消除：`step`（`scripts/agent_runtime.py:713-789`）仅保留观察、包名、UI 风险、决策、门禁与终止分支，手算近似 McCabe 约 8（原约 19）；`_observe` 约 3、`_decision_gate` 约 5、`_execute_and_readback` 约 7。
    - f008 已消除：`:857-872` 先算 `next_recoveries`，`_trigger_recovery` 成功后才赋回 `stuck_recoveries`，stale 分支返回旧计数；`tests/unit/test_agent_runtime.py:480-503` 断言 `stuck_recoveries == 0` 且 `recovery_triggered is False`，独立脚本同样得到 0。仅日志时序残留，见本轮 f010。
    - f009 已消除：`tests/e2e/e2e_agent.py:122-128` 的 `_parse_unlocked` 解析失败返回 `None`，`:247-248` 由其抛错；独立脚本实测 `isKeyguardShowing=maybe` 与 `mWakefulness=` 均抛 `AgentRuntimeError`（`E2EError`），不再退化为恒等比较；`tests/unit/test_e2e_agent.py:219-234` 的参数化覆盖该两值。
- 本轮新发现：1 条 minor（f010，已于本轮内在绑定内容中修复并复核，未解决 = 0）。
- 未进表的提示：
    - 文件过大（仅提示，按规则不进 finding 表）：`scripts/agent_runtime.py` 929 行（≥800 实现源码阈值；相对锚点 779 行净增 150 行，仍继续堆大，未直接产生可观测缺陷）；`tests/e2e/e2e_agent.py` 636 行（584 → 636）、`tests/unit/test_agent_runtime.py` 649 行（356 → 649），均 ≥600 测试源码阈值且本 task 净增。
    - 圈复杂度 ≥10：`run` 约 11（新增 `blocked_stale` 终止分支与两个 `except`，未达 15，不进 finding）；`step` 约 8、`_execute_and_readback` 约 7、`_observation_change` 约 5，均低于阈值。
    - `_read_ui_state` 只校验可调用与 `None`（`scripts/agent_runtime.py:530-542`），不校验 `UiObservation` 形状：若观察器返回其他对象，`_observation_change` 会抛 `AttributeError` 穿透 `run`。动作不会下发（fail-closed），但失败形态是无结构 traceback；当前唯一生产实现 `Adb.ui_state` 返回 `UiObservation`，属协议回归风险，未出 finding。
    - 决策帧几何与观察快照未交叉校验：复核基线是 step 开始时读取的 `observed`（`scripts/agent_runtime.py:724`），而坐标换算用的是上一次回读帧的 `frame.width/height`（`:328`）。若几何在「帧采集 → step 开始观察」之间变化，AC-001 明示的「模型返回后」窗口内复核仍会通过，动作按旧几何换算。窗口通常为毫秒级，但 `run` 首帧 `capture(min_sequence=0)` 可为 4.5s 内的旧帧（`tests/e2e/e2e_agent.py:399-410`），首步窗口可放大到 `FRAME_MAX_AGE_MS`。该缺口在 AC 明示窗口之外且本 task 之前已存在，仅提示；若要收口，在 `_execute_and_readback` 增加 `(frame.width, frame.height) != (observed.width, observed.height)` 即阻断即可。
    - 文档：`docs/tasks/t009_agent_observation_freshness/task.md:41` 的 `../../pending/p005_agent_observation_freshness.md` 链接悬空（`docs/pending/` 只有 `p001`，`git log --all -- docs/pending/p005*` 无记录）。非本 diff 引入，仅提示；finalization 前建议改为实际来源或不带链接。
    - 既有死 import：`tests/e2e/e2e_agent.py:41` 的 `execute_action as execute` 全文件零引用，非本 task 引入，不计 finding。
    - 视角覆盖：安全（新增 shell 均为固定 `dumpsys power` / `dumpsys window`，无外部输入拼接，无凭证或 PII 进日志）、契约·Breaking（`capture(not_before=)`、`execute_action(before_input=)` 均为追加可选参数；`RunResult.status` 新增 `blocked_stale` 已在 `tests/e2e/e2e_agent.py:570` 消费，README 与架构说明同步）、性能（每步 4 次 dumpsys，属 AC-001 复核成本）、健壮性（`Adb.run` 未包装 `subprocess.TimeoutExpired`，观察器超时会以 traceback 失败而非 `blocked_stale`，动作仍不下发；Round 3 已提示，本轮未变）均扫过，未另命中。
- 总体判断：前轮 9 条 finding 全部闭环；本轮唯一新发现 f010 在绑定内容中已修复并复核，无未解决 critical / important / minor，两条 AC 的实现与打勾成立，PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:661` 在模型返回后、`execute_action` 前 `_revalidate(observed)` 比较前台/锁屏/几何；`:664` 分段输入在 tap 与 `input_text` 之间经 `before_input` 再复核；`:605-606` 恢复 `back` 下发前复核（`:601-609`）。独立脚本（不依赖单测断言，自建观察器/帧源/执行器）实测：前台、锁屏、几何三种变化均返回 `blocked_stale` 且 `actuator.calls == []`；分段输入锁屏时调用序列仅 `('tap', 1, 2, 1080, 2400)`；恢复前前台变化时 `stuck_recoveries=0`、`recovery_triggered=False`、无 `back`；缺 `ui_state` 的观察器同样 `blocked_stale`。`pytest tests/unit -q` 78 passed。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:677` 取动作完成时刻 `action_finished_at`，`:682-686` 以 `not_before=action_finished_at` 回读，失败转 `blocked_stale`（`:687-698`）；`:874-892` 恢复后以 `recovery_finished_at` 同法回读。独立脚本实测：回读 `not_before` ≥ tap 时刻、恢复回读 `not_before` ≥ back 时刻；动作后无新帧时返回 `blocked_stale` 且不再调用模型；`tests/e2e/e2e_agent.py:399-410` 的 `frame_is_fresh` 对「动作前到达」「同序号」「超龄 4600ms」三类帧均判否、对动作后到达帧判真（独立数值核对）。

coverage = 2 / 2

reviewed_scope: 0505bb13cb13e6b3

verdict: PASS

## Round 5 (2026-12-02T06:24:10+08:00)

本轮为 review 上限内最后一轮，按当前 worktree 完整重算审查范围：`0505bb13cb13e6b3`（与 Round 4 绑定值一致，说明 Round 4 之后交付内容未再变化；`task.py review-status` 的 `review_scope=stale` 是因其比对的是 Round 4 落盘时间点的登记值，不代表内容又变）。独立重算与复核前 `git status --short`：未跟踪项只有 `review_code.md` / `review_test.md` 两个流程文件（指纹排除），无隐藏未跟踪交付物；锚点仍为 `22dab4fdffbd3fa7b5eec42bdcf7e3b423c02957`，diff 覆盖 8 个文件。逐条 review 维度对本轮最终内容独立扫描，不复用 Round 4 文本结论。

### 前轮 finding 闭环复核

|finding|严重度|本轮结论|证据（相对锚点 diff 与当前代码）|
|---|---|---|---|
|t009_code_f001|minor|已消除|`grep -rn _stale_step scripts tests` 零命中；`scripts/agent_runtime.py:724-726` 直接返回 `_observe` 构造的 4 元组|
|t009_code_f002|minor|已消除|`scripts/agent_runtime.py:530-542`：缺失/不可调用 `ui_state`、返回 `None`、观察器抛 `AgentRuntimeError` 三类均转 `StaleObservationError`；`tests/unit/test_agent_runtime.py:584-602` 覆盖缺失能力|
|t009_code_f003|minor|已消除|`grep -rn "mWakefulness\|mCurrentFocus\|mFocusedApp\|isKeyguardShowing\|cur="` 在 `scripts/` 零命中、在 `tests/e2e/e2e_agent.py` 仅 `:116,124,125,132` 一处实现；`ui_state`（`:241-254`）、`is_unlocked`（`:134-138`）、`current_package`（`:239-240`）共用同一解析|
|t009_code_f004|minor|已消除|`scripts/agent_runtime.py:872-873` 先 `stuck_recoveries = next_recoveries` 再置 `recovery_triggered`，均在 `_trigger_recovery` 返回之后；`:601-609` 仅奇数（back）分支复核，偶数分支无动作不复核|
|t009_code_f005|minor|同意撤回（spec 收口）|`docs/tasks/t009_agent_observation_freshness/task.md:47` 与 `docs/blueprint/architecture.md:22` 均以「帧到达接收端时刻」为已保证边界，与 `tests/e2e/e2e_agent.py:399-410` 的 `frame_is_fresh` 水位语义一致|
|t009_code_f006|minor|已消除|`tests/e2e/e2e_agent.py:247-248`：锁屏或尺寸任一不可解析即抛 `E2EError`（`AgentRuntimeError` 子类），`scripts/agent_runtime.py:536-539` 转 `StaleObservationError`；`tests/unit/test_e2e_agent.py:219-234` 参数化覆盖缺字段与非法值|
|t009_code_f007|minor|已消除|`step`（`scripts/agent_runtime.py:713-789`）只手担观察、包名、UI 风险、决策、门禁与终止分支；手算近似 McCabe 约 8，`_observe` 约 3、`_decision_gate` 约 5、`_execute_and_readback` 约 7|
|t009_code_f008|minor|已消除|`scripts/agent_runtime.py:857-872`：`next_recoveries` 局部值，`_trigger_recovery` 成功后才赋回；stale 分支返回旧计数；独立脚本实测 stale 时 `stuck_recoveries=0` 且 `history[-1].recovery_triggered=False`|
|t009_code_f009|minor|已消除|`tests/e2e/e2e_agent.py:122-128`：`_parse_unlocked` 的正则 `(true\|false)` / `(\w+)` 匹配失败即返回 `None` 哨兵，`ui_state`（`:247-248`）据此抛错，不再退化为恒等比较|
|t009_code_f010|minor|已消除|`scripts/agent_runtime.py:861` 在 `except StaleObservationError` 打印「第 N 次恢复被观察复核拦截」；`:874` 的成功日志已移到 `_trigger_recovery`（`:859`）与计数赋值（`:872`）之后。独立脚本（自建观察器/帧源/执行器）复跑：stale 时日志仅「第 1 次恢复被观察复核拦截」、无「已触发」，`stuck_recoveries=0`、无 `back`；正常恢复时先下发 `back` 再打印「已触发第 1 次恢复」|

本轮 findings 表：无新增（0 条），因此最高 severity 为空（前轮最高为 minor，均已闭环）。

### 结论 (Round 5)

- 前轮 10 条 finding 复核：f001–f004、f006–f010 均已消除；f005 按 spec 收口撤回。逐条以当前 diff/代码与独立脚本为准，不采信 `progress.md` 自述。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 929 行（≥800 实现源码阈值，相对锚点 779 行净增 150 行）；`tests/unit/test_agent_runtime.py` 649 行、`tests/e2e/e2e_agent.py` 636 行（均 ≥600 测试源码阈值）。
    - 圈复杂度 ≥10：`run` 约 11（未达 15，不进 finding）；`step`、`_execute_and_readback`、`_decision_gate`、`_observation_change` 均低于 10。
    - 协议与失败形态（Round 4 已提示，本轮未变，不新增 finding）：`_read_ui_state`（`scripts/agent_runtime.py:530-542`）不校验 `UiObservation` 形状；观察器抛非 `AgentRuntimeError` 异常（如 `subprocess.TimeoutExpired`）会以 traceback 穿透而非 `blocked_stale`，动作仍不下发；`run` 首帧 `capture(min_sequence=0)` 可能取到 4.5s 内旧帧，与决策帧几何存在毫秒级交叉窗口（在 AC 明示窗口之外）。
    - 流程观察：Round 4 小节在本轮开始前被原地更新（文件 mtime 06:21:29，f010 由「未解决 minor」改为「已消除」、绑定哈希改为 `0505bb13cb13e6b3`）。本轮不依赖该文本，f010 结论来自本轮独立复跑；不构成交付缺陷，仅提示后续轮次应追加而非覆盖既有 Round。
    - 视角覆盖：安全（新增 shell 均为固定 `dumpsys power` / `dumpsys window`，无外部输入拼接，无凭证或 PII 进日志）、契约·Breaking（`capture(not_before=)`、`execute_action(before_input=)` 为追加可选参数；`RunResult.status` 新增 `blocked_stale` 已在 `tests/e2e/e2e_agent.py:570` 消费）、性能（每步最多 4 次 dumpsys 属 AC-001 复核成本）、健壮性、文档一致性（README 与 architecture 与本轮实现一致）均独立扫过，未另命中。
- 总体判断：两条 AC 实现与打勾成立，无未解决 critical / important / minor，PASS。
- 系统性 follow-up：沿用「拆分 agent_runtime 编排与回读模块」，slug `agent_runtime_split`，非阻断；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:661` 在模型返回后、`execute_action` 前 `_revalidate(observed)` 比较前台/锁屏/几何，`:663-664` 分段输入在 tap 与 `input_text` 之间经 `before_input` 再复核，`:605-606` 恢复 `back` 下发前复核。本轮独立脚本（不依赖单测断言，自建观察器/帧源/执行器）实测：前台 `com.tencent.mm`、锁屏、几何 2400x1080 三种变化均返回 `blocked_stale` 且 `actuator.calls == []`；分段输入锁屏时调用序列仅 `('tap', 100, 200, 1080, 2400)`、文字未发送；恢复前前台变化时 `stuck_recoveries=0`、`recovery_triggered=False`、无 `back`；缺 `ui_state` 的观察器同样 `blocked_stale`。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:677` 取动作完成时刻 `action_finished_at`，`:682-686` 以 `not_before=action_finished_at` 回读、失败转 `blocked_stale`（`:687-698`）；`:876-892` 恢复后以 `recovery_finished_at` 同法回读。本轮独立实测：首帧回读 `not_before=None`，动作后回读 `not_before >= tap 时刻`；恢复后回读 `not_before >= back 时刻`；动作后无新帧时返回 `blocked_stale` 且不再调用模型（`decide_calls == 1`）；`tests/e2e/e2e_agent.py:399-410` 的 `frame_is_fresh` 对动作前到达帧、同序号帧、4600ms 超龄帧均判假，对动作后到达帧判真（独立数值核对）。`pytest tests/unit -q` 78 passed。

coverage = 2 / 2

reviewed_scope: 0505bb13cb13e6b3

verdict: PASS
