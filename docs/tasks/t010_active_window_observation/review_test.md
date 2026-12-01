# Task review t010（reviewer_focus: 测试）

- task：`t010_active_window_observation`
- spec：`docs/tasks/t010_active_window_observation/task.md`
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`
- round：1
- reviewed_at：2026-12-02T06:39:36+08:00

## Findings

### t010_test_f001 - 遮挡断言恒不失败，无法证明「遮挡内容不会替代前景窗口」

- 严重度：minor
- 锚点：AC-001（「遮挡内容不会替代前景窗口」子句）
- 位置：`tests/unit/test_e2e_agent.py:273`（`test_parse_ui_elements_reads_active_window_only`）
- 问题：`DIALOG_WINDOW_XML`（`tests/unit/test_e2e_agent.py:243`）本身不含任何底层 Activity 节点，因此 `assert "底层页面" not in _labels(dialog)` 无论解析实现是否正确都恒成立，不能作为「遮挡内容不替代前景窗口」的证据；该子句的真实保障实际来自 `tests/unit/test_e2e_agent.py:317` 对观察源为 `uiautomator dump` 当前活动窗口的断言（旧 `am broadcast ... DUMP_UI` 观察源会失败）。已调查：不属于「唯一 AC 证据被恒真断言冒充」的情况，故不按危险模式定级。
- 建议：删除该恒不失败断言，或让夹具显式包含「底层 Activity 节点 + 弹窗节点」并在断言前说明 dump 只含活动窗口；若需验证端到端遮挡行为，在真机 e2e 中断言弹窗打开后控件列表不含底层 Activity 标签。

### t010_test_f002 - 回读阶段控件树失败分支无测试

- 严重度：minor
- 锚点：AC-002（观察不可用时保守处理的回读分支）
- 位置：`scripts/agent_runtime.py:715`（`_execute_and_readback` 的 `except AgentRuntimeError` → `回读控件树失败`）
- 问题：新增的「动作后回读 `ui_elements` 抛错则返回 `blocked_stale`」分支没有任何测试触达；现有 `test_runtime_blocks_when_ui_observation_fails` 只覆盖动作前 `step()` 的同类分支。若该分支被写坏（例如误用旧帧或漏返回 blocked 状态），测试套件不会报警。
- 建议：在 `tests/unit/test_agent_runtime.py` 增加观察器「首次 `ui_elements` 正常、回读时抛 `AgentRuntimeError`」的用例，断言 `status == "blocked_stale"`、`changed == "未知"`、reason 含「回读控件树失败」。

### t010_test_f003 - 空 dump 响应（空白 XML）分支无测试

- 严重度：minor
- 锚点：AC-002（观察不可用时保守处理）
- 位置：`tests/e2e/e2e_agent.py:62`（`parse_ui_elements` 的 `if not xml or not xml.strip(): raise E2EError("控件树为空响应")`）
- 问题：`test_parse_ui_elements_accepts_empty_tree_and_rejects_malformed_xml` 覆盖了空 `<hierarchy/>` 与畸形 XML，但未覆盖 `uiautomator dump` 成功退出却输出空白的情况（该分支直接决定空响应是否被保守判定为观察失败）。这是新增错误路径的未覆盖分支，属可补强项而非 AC 完全缺失。
- 建议：补一个 `parse_ui_elements("   ", 1080, 2400)` 断言抛 `E2EError("控件树为空响应")` 的用例。

## 结论

- 前轮 finding 复核：本轮为首轮，无前轮 finding。
- 改测方向复核：无。`tests/unit/test_agent_runtime.py` 与 `tests/unit/test_e2e_agent.py` 的 diff 全部为新增用例，未修改、删除或反转既有断言；`tests/e2e/e2e_agent.py` 观察源重写未伴随旧测试改预期。
- 本轮新发现：3 条（均 minor，见 f001–f003）。
- 未进表的提示：`progress.md` 已说明真机未连接，`tests/e2e/test_testapp.py` 未执行；系统弹窗/对话框的真实活动窗口观察仅有夹具与观察源断言支撑，建议合并前在真机上抽查一次「打开对话框后回读控件标签不含底层 Activity 标签、关闭后恢复」。
- 总体判断：新增 11 项测试均真实触达生产逻辑（运行时编排、`Adb.ui_elements`、`parse_ui_elements`），未发现恒真断言冒充 AC、mock 被测逻辑、跳过/弱化既有断言等阻断问题；仅有 3 条可补强项，不阻断。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_parse_ui_elements_reads_active_window_only` / `test_parse_ui_elements_covers_system_window_and_bottom_sheet` 断言对话框、系统窗口、BottomSheet 夹具的控件标签，`test_adb_ui_elements_uses_active_window_dump` 断言观察源为 `uiautomator dump` 活动窗口（回退旧广播源会失败）；遮挡子句另有冗余断言（f001），不影响该 AC 成立。
- AC-002：TICK-VALID，re_verified。`test_runtime_blocks_when_ui_observation_fails` 与 `test_runtime_blocks_on_empty_ui_tree_without_risky_override` 断言观察失败/空树时 `blocked_stale` 且不下发动作，`test_runtime_checks_ui_risk_in_vision_only_mode` 断言纯视觉高风险 `blocked_risk`，`test_runtime_detects_popup_change_from_element_signature` 断言弹窗变化回读为「是」；已重跑 `pytest tests/unit -q` 89 passed。

coverage = 2 / 2

reviewed_scope: ac00c2a3969770ad

verdict: PASS

## Round 2 (2026-12-02T06:59:30+08:00)

### Findings

#### t010_test_f004 - `checkable=true` 且未选中分支无断言

- 严重度：minor
- 锚点：AC-001（控件提示反映当前可交互层）；覆盖补强
- 位置：`tests/unit/test_e2e_agent.py:288-305`（被测逻辑 `tests/e2e/e2e_agent.py:86-99`）
- 问题：派审快照（06:50）中 `checked` 的三态语义只断言了 `True`（选中 CheckBox）与 `None`（非 checkable 按钮），`checkable="true" checked="false"` 应返回 `False` 的分支没有用例；若实现把「可勾选但未选中」写成 `None`，模型控件提示会丢失「未选中」状态而套件仍绿。
- 状态：审查期间已修复并复核。`tests/unit/test_e2e_agent.py:296` 已加入 `android.widget.CheckBox ... checkable="true" checked="false"` 节点，`:305` 断言 `elements[4]["checked"] is False`。
- 建议：保持该三态断言；后续新增勾选控件解析逻辑时同步扩充夹具。

#### t010_test_f005 - 活动窗口观察源只断言「包含」dump，未排除旧广播源

- 严重度：minor
- 锚点：AC-001（「遮挡内容不会替代前景窗口」子句）
- 位置：`tests/unit/test_e2e_agent.py:355-365`（被测逻辑 `tests/e2e/e2e_agent.py:337-346`）
- 问题：派审快照（06:50）中该用例只写 `assert "uiautomator dump" in command` 与 `assert "cat " in command`，只证明新观察源存在；`shell_text` 被 mock 成固定返回对话框 XML，任何在同一命令字符串里拼接旧 `am broadcast ... DUMP_UI` / `files/ui.json` 的实现都能通过，旧底层 Activity 内容会重新混入控件提示。
- 状态：审查期间已修复并复核。`tests/unit/test_e2e_agent.py:364-365` 已补 `assert "am broadcast" not in command` 与 `assert "ui.json" not in command`，封住旧观察源拼接场景，未引入弱化。
- 建议：保留这两条否定断言，后续若新增观察回退源，需同步更新断言与 AC 证据。

### 前轮 finding 复核

- `t010_test_f001`（遮挡断言恒不失败）：已消除。旧的 `assert "底层页面" not in _labels(dialog)` 已删除（`grep "not in _labels"` 无命中）；改为 `test_parse_ui_elements_separates_activity_and_dialog_windows`（`tests/unit/test_e2e_agent.py:267-276`）对对话框与 Activity 两个夹具分别断言精确标签列表，注释说明 dump 只输出活动窗口。
- `t010_test_f002`（回读失败分支无测试）：已消除。新增 `test_runtime_blocks_when_readback_ui_observation_fails`（`tests/unit/test_agent_runtime.py:737-764`）断言 `blocked_stale`、reason 含「回读控件树失败」、`history[-1].changed == "未知"`、`history[-1].thought == "点击列表"`，并用 `actuator.calls == [("tap", 100, 200)]` 证明动作已下发、失败发生在回读阶段；对应生产分支 `scripts/agent_runtime.py:735-746` 已核对。
- `t010_test_f003`（空白 dump 响应无测试）：已消除。`test_parse_ui_elements_accepts_empty_tree_and_rejects_malformed_xml`（`tests/unit/test_e2e_agent.py:344-352`）新增 `parse_ui_elements("   ", 1080, 2400)` 断言抛 `E2EError("控件树为空响应")`，未用弱化断言替代。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 三条均已真实闭环（见上），无「换形式弱化」。
- 改测方向复核：无。`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py` 相对锚点的 diff 全部为新增用例，未改/删除/反转既有断言；`tests/e2e/e2e_agent.py` 观察源重写未伴随旧测试改预期。第二轮代码轴修复引入的 checked 过滤、容器过滤、负 bounds、超时包装、空树无条件阻断均有对应用例，且未出现迁就实现的改测。
- 审查期间工作区变化：派审注入指纹为 `1629ab0a75f142e3`，审查过程中实现侧继续修复（`_failure_record` 抽取、回读失败保留 `decision["thought"]`、观察源否定断言、`checked=false` 断言）。本报告对最终工作区重新核对并重跑 `pytest tests/unit -q` 94 passed；f004 / f005 均已在最终工作区闭环，末尾 `reviewed_scope` 绑定最终指纹。若流程要求严格跨轮确认，可再派一轮复核；当前交付不存在未解决项。
- 本轮新发现：2 条（f004、f005），均 minor 且审查期间已修复复核，无未解决项。
- 未进表的提示：
    - 本轮只复验单测（`pytest tests/unit -q`），未执行真机 e2e（`tests/e2e/test_testapp.py` 需要测试 App 配对与共享流程）。AC-001 的系统窗口/独立弹窗遮挡由活动窗口夹具与观察源断言支撑；建议合并前在真机抽查一次「打开对话框后回读标签不含底层 Activity 标签，关闭后恢复」。
    - `test_parse_ui_elements_accepts_empty_tree_and_rejects_malformed_xml` 名称已不覆盖同用例新增的空白响应分支（风格项，不入表）。
    - 派审到本轮开始之间实现侧仍改动交付文件，导致注入指纹 `1629ab0a75f142e3` 在审查开始前即失效；建议后续派审前冻结工作区，避免 reviewer 对移动目标取指纹。
- 总体判断：第 1 轮 3 条 minor 已修，代码轴 6 条 minor 的修复均有可信用例支撑，当前 94 项单测通过，无未解决 critical / important；本轮 2 条 minor 亦已闭环，判定 PASS。
- 系统性 follow-up：无（沿用既有 `p028` 拆分 agent_runtime，不属测试轴）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_parse_ui_elements_separates_activity_and_dialog_windows`（`tests/unit/test_e2e_agent.py:267`）与 `test_parse_ui_elements_covers_system_window_and_bottom_sheet`（`:278`）断言对话框、系统窗口、BottomSheet 夹具的精确标签列表，`test_adb_ui_elements_uses_active_window_dump`（`:355`）断言观察源为 `uiautomator dump` + `cat` 且不含 `am broadcast` / `ui.json`（`:364-365`），`test_parse_ui_elements_reports_editable_and_checked_nodes`（`:288`）覆盖 checked 三态（`:305`）；重跑 `pytest tests/unit -q` 94 passed。
- AC-002：TICK-VALID，re_verified。界面高风险：`test_runtime_blocks_high_risk_action_and_interface`（`tests/unit/test_agent_runtime.py:186`）与 `test_runtime_checks_ui_risk_in_vision_only_mode`（`:694`）断言 `blocked_risk`；观察不可用：`test_runtime_blocks_when_ui_observation_fails`（`:652`）、`test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`（`:675`，`allow_risky` 两态）、`test_runtime_blocks_when_readback_ui_observation_fails`（`:737`）断言 `blocked_stale` 且决策/动作未发起或如实记录，`test_adb_run_wraps_command_timeouts`（`tests/unit/test_e2e_agent.py:378`）断言超时转为 `E2EError`；回读变化：`test_runtime_detects_popup_change_from_element_signature`（`:713`）在帧字节相同的条件下断言弹窗变化回读为「是」。重跑 94 passed。

coverage = 2 / 2

reviewed_scope: 47ce6cbb25d876b8

verdict: PASS

## Round 4 (2026-12-02T07:02:54+08:00)

- round：4
- reviewed_at：2026-12-02T07:02:54+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

本轮无新 finding（0 条）。

|finding_id|severity|状态|
|---|---|---|
|t010_test_f001|minor|已闭（Round 2）|
|t010_test_f002|minor|已闭（Round 2）|
|t010_test_f003|minor|已闭（Round 2）|
|t010_test_f004|minor|已闭（Round 2）|
|t010_test_f005|minor|已闭（Round 2）|

### 前轮 finding 复核

以当前 worktree 与 `git diff f320ce0cc05a7279598c67f742bd1cc066aa6132` 为准，不采信处置表：

- `t010_test_f001`（遮挡断言恒不失败）→ 已消除。旧 `assert "底层页面" not in _labels(dialog)` 全仓无命中；现行 `tests/unit/test_e2e_agent.py:267-275` 对 `ACTIVITY_WINDOW_XML` / `DIALOG_WINDOW_XML` 分别断言精确标签列表，两夹具真实差异化。遮挡不替代前景的结构性证据由 `tests/unit/test_e2e_agent.py:361-365` 的观察源断言承担（`uiautomator dump` + `cat`，且否定 `am broadcast` / `ui.json`）。
- `t010_test_f002`（回读失败分支无测试）→ 已消除。`tests/unit/test_agent_runtime.py:737-764` 观察器首次正常、第二次抛 `AgentRuntimeError`，断言 `blocked_stale`、reason 含「回读控件树失败」、`changed == "未知"`、`thought == "点击列表"`，并用 `actuator.calls == [("tap", 100, 200)]` 证明失败发生在动作下发后的回读阶段；对应生产分支 `scripts/agent_runtime.py:733-746` 已读。
- `t010_test_f003`（空白 dump 响应无测试）→ 已消除。`tests/unit/test_e2e_agent.py:349-350` 对 `"   "` 断言抛 `E2EError("控件树为空响应")`，与畸形 XML（`:351-352`）分列，未用弱化断言替代。
- `t010_test_f004`（`checkable=true checked=false` 无断言）→ 已消除。`tests/unit/test_e2e_agent.py:296` 提供未选中 CheckBox，`:305` 断言 `checked is False`；`:294`/`:303` 选中 `True`、`:295`/`:304` 普通按钮 `None`，三态完整。
- `t010_test_f005`（观察源未排除旧广播源）→ 已消除。`tests/unit/test_e2e_agent.py:364-365` 保留 `am broadcast` / `ui.json` 否定断言，旧观察源混入会失败。

代码轴 f008（包名拦截与高风险拦截复用 `_failure_record`）复核：`scripts/agent_runtime.py:774-776`、`:793-795` 与修复前字段组合一致（`action="blocked"`、`thought=""`、`changed="否"`），仅构造入口收敛，属行为中性重构；相关用例 `tests/unit/test_agent_runtime.py:186-205`、`:208-224` 重跑通过，无测试需随行为变化调整。

### 结论

- 前轮 finding 复核：`t010_test_f001`–`f005` 五条均真实闭环，无「换形式弱化」，见上表与逐条说明。
- 改测方向复核：无。`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py` 相对锚点的 diff 仍全部为新增用例，未修改、删除或反转既有断言；`tests/e2e/e2e_agent.py` 的观察源重写未伴随旧测试改预期。
- 本轮新发现：0 条。
- 未进表的提示：
    - 报告文件缺 Round 3 小节：派审上下文称第 3 轮测试 review 零 finding、PASS，但 `review_test.md` 在本次追加前最后一次记录为 Round 2，无 Round 3 正文可复核。本轮已对当前 worktree 全量重审并重算指纹，不继承该轮结论；建议流程侧确认是否丢失写入。
    - 代码轴指纹：本轮开始时 `review_code.md` 的末轮（Round 3）绑定 `f8146e038f3cc463`，早于 f008 修复；审查结束时点代码轴已追加 Round 4 并绑定同一 `47ce6cbb25d876b8`，`task.py review-status` 现报 `review_scope=ok`。该变化属代码轴独立审查，不影响本轴结论。
    - 断言强度（风格级，不阻断）：`tests/unit/test_agent_runtime.py:669` 用 `"控件" in result.blocked_reason` 作原因证据，子串过宽，建议改为「无法读取当前窗口控件树」；该用例的阻断结论已由 `status == "blocked_stale"`、`decider.seen_calls == []`、`actuator.calls == []` 共同锁定，不构成假绿。
    - 真机回归仍缺（沿用 Round 1–2）：`adb devices` 为空，`tests/e2e/test_testapp.py` 未执行；AC-001 的系统窗口真实遮挡行为只有夹具与观察源断言支撑，属 spec「有意不测」约定范围，建议合并前人工抽查一次。
    - 可选覆盖扩展：无单测把 `parse_ui_elements` 输出直连 `AgentRuntime` 风险判定（现由 `parse_ui_elements` 用例、`detect_high_risk` 用例与 `FakeObserver` 集成用例分段覆盖）；若要防字段契约漂移可再加一条链路用例，不阻断。
- 总体判断：两条 AC 在测试层均有真实、可信、可失败的证据，前轮 5 条 minor 全部闭环，本轮 0 finding，无未解决 critical / important。
- 系统性 follow-up：无（沿用既有 `p028` 拆分 `agent_runtime`，不属测试轴）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_parse_ui_elements_separates_activity_and_dialog_windows`（`tests/unit/test_e2e_agent.py:267`）与 `test_parse_ui_elements_covers_system_window_and_bottom_sheet`（`:278`）对对话框、Activity、系统窗口、BottomSheet 夹具断言精确标签列表；`test_adb_ui_elements_uses_active_window_dump`（`:355`）断言观察源为 `uiautomator dump` + `cat` 且不含 `am broadcast` / `ui.json`（`:364-365`）；`test_parse_ui_elements_reports_editable_and_checked_nodes`（`:288`）锁定 `checkable` 三态（`:305`）。重跑 `pytest tests/unit -q` 94 passed，定向 9 passed。
- AC-002：TICK-VALID，re_verified。高风险阻断：`test_runtime_blocks_high_risk_action_and_interface`（`tests/unit/test_agent_runtime.py:186`）与纯视觉 `test_runtime_checks_ui_risk_in_vision_only_mode`（`:694`）断言 `blocked_risk` 且 `decider.seen_calls == []` / `actuator.calls == []`；观察不可用：`test_runtime_blocks_when_ui_observation_fails`（`:652`）、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`（`:675`，`allow_risky` 两态）、`test_runtime_blocks_when_readback_ui_observation_fails`（`:737`）断言 `blocked_stale` 且动作未下发或已如实记录，`test_adb_run_wraps_command_timeouts`（`tests/unit/test_e2e_agent.py:378`）断言超时转 `E2EError`；弹窗变化：`test_runtime_detects_popup_change_from_element_signature`（`:713`）在两帧 jpeg 字节相同条件下断言回读 `changed == "是"`，只有按控件签名比较才能通过。重跑 94 passed。

coverage = 2 / 2

reviewed_scope: 47ce6cbb25d876b8

verdict: PASS

## Round 5 (2026-12-02T07:06:33+08:00)

- round：5
- reviewed_at：2026-12-02T07:06:33+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

本轮无新 finding（0 条），无 critical / important。

|finding_id|severity|状态|
|---|---|---|
|t010_test_f001|minor|已闭（Round 2）|
|t010_test_f002|minor|已闭（Round 2）|
|t010_test_f003|minor|已闭（Round 2）|
|t010_test_f004|minor|已闭（Round 2）|
|t010_test_f005|minor|已闭（Round 2）|

### 前轮 finding 复核

以当前 worktree、`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132` 与测试文件本身为准，不采信处置表：

- `t010_test_f001`（遮挡断言恒不失败）→ 已消除。全仓 `grep "not in _labels"` 无命中；`tests/unit/test_e2e_agent.py:267-276` 对 `ACTIVITY_WINDOW_XML` / `DIALOG_WINDOW_XML` 两个真实差异化夹具分别断言精确标签列表（`["底层页面", "打开列表页"]` / `["测试对话框", "确定", "取消"]`）；遮挡不替代前景的结构性证据由 `tests/unit/test_e2e_agent.py:355-367` 的观察源断言承接（`uiautomator dump` + `cat`，且否定 `am broadcast` / `ui.json`）。
- `t010_test_f002`（回读失败分支无测试）→ 已消除。`tests/unit/test_agent_runtime.py:737-764` 观察器首次正常、第二次抛 `AgentRuntimeError`，断言 `status == "blocked_stale"`、reason 含「回读控件树失败」、`changed == "未知"`、`thought == "点击列表"`，并以 `actuator.calls == [("tap", 100, 200)]` 证明失败发生在动作下发后的回读阶段；对应生产分支 `scripts/agent_runtime.py:733-746` 已比对。
- `t010_test_f003`（空白 dump 响应无测试）→ 已消除。`tests/unit/test_e2e_agent.py:345-352` 对 `"   "` 断言抛 `E2EError("控件树为空响应")`，与畸形 XML、空 `<hierarchy/>` 分列，未以弱化断言替代。
- `t010_test_f004`（`checkable=true checked=false` 无断言）→ 已消除。`tests/unit/test_e2e_agent.py:296` 提供未选中 CheckBox，`:305` 断言 `checked is False`；`:294`/`:303` 选中 `True`、`:295`/`:304` 非 checkable 按钮 `None`，三态完整。
- `t010_test_f005`（观察源未排除旧广播源）→ 已消除。`tests/unit/test_e2e_agent.py:364-365` 保留 `am broadcast` / `ui.json` 否定断言，拼接旧观察源的实现会失败。

f009 行为中性重构复核（`_observe` 复用 `_observation_block`）：`scripts/agent_runtime.py:611-621` 现返回 `None, self._observation_block(step_index, "unknown", str(error), frame, description="观察失败")`，与重构前手写 `StepRecord(package="unknown", action="blocked", description="观察失败", thought="", changed="未知")` + `(record, frame, "blocked_stale", reason)` 逐字段一致；`_observation_block`（`:644-663`）经 `_failure_record`（`:623-642`）构造，默认值即上述组合。测试侧无需随行为调整，`test_runtime_blocks_when_observer_observation_fails`（`tests/unit/test_agent_runtime.py:632`）断言 `blocked_stale`、reason 含「无法复核界面状态」、`actuator.calls == []`，重跑通过。

### 结论

- 前轮 finding 复核：`t010_test_f001`–`f005` 五条均真实闭环，无「换形式弱化」，见上表与逐条说明。
- 改测方向复核：无。测试文件相对锚点的 diff 为 `tests/unit/test_agent_runtime.py` +115/-0、`tests/unit/test_e2e_agent.py` +154/-0，全部为新增用例；`tests/e2e/e2e_agent.py` 的观察源重写与超时包装未伴随旧测试改预期；无删除、反转、注释断言、`skip` / `xfail` / 类型忽略（`grep` 无命中）。
- 本轮新发现：0 条。
- 未进表的提示：
    - 断言强度（风格级，不阻断）：`tests/unit/test_agent_runtime.py:669` 以 `"控件" in result.blocked_reason` 作原因证据，子串过宽；阻断结论已由 `status == "blocked_stale"`、`decider.seen_calls == []`、`actuator.calls == []` 锁定，不构成假绿。建议后续改为「无法读取当前窗口控件树」。
    - 覆盖可选扩展（非阻断）：暂无单测把 `parse_ui_elements` 输出直连 `AgentRuntime` 风险判定，现由两段用例分段覆盖；如需防字段契约漂移可补一条链路用例。
    - 真机回归仍缺（沿用 Round 1–4）：`adb devices` 为空，`tests/e2e/test_testapp.py` 未执行；AC-001「遮挡内容不替代前景窗口」在真机上的行为仅由活动窗口夹具与观察源断言支撑，属 spec「有意不测」约定范围，建议合并前人工抽查一次。
    - 流程记录（沿用 Round 4）：`review_test.md` 缺 Round 3 正文，该轮结论不可复核；本轮已基于当前 worktree 全量重审并重算指纹，不继承其结论。
    - 派审一致性：`git status --short` 仅有 4 个已跟踪修改文件 + 2 个未跟踪 `review_code.md` / `review_test.md`（均属指纹排除的流程文件），无 reviewer 看不到的未跟踪交付文件；按当前 worktree 重算指纹为 `995605b0563838b3`。
    - 验证：`pytest tests/unit -q` → 94 passed；定向 `test_agent_runtime.py -k "ui_observation or empty_ui_tree or vision_only_mode or popup_change or readback_ui or observer_observation"` → 8 passed；定向 `test_e2e_agent.py -k "parse_ui_elements or active_window or wraps_command_timeouts"` → 9 passed；`git diff --check` 干净。
- 总体判断：两条 AC 在测试层均有真实、可失败、触达生产实现的证据；前轮 5 条 minor 全部闭环，f009 行为中性重构未使任何断言失效；本轮 0 finding，无未解决 critical / important。
- 系统性 follow-up：无（沿用既有 `p028` 拆分 `agent_runtime`，不属测试轴）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_parse_ui_elements_separates_activity_and_dialog_windows`（`tests/unit/test_e2e_agent.py:267`）与 `test_parse_ui_elements_covers_system_window_and_bottom_sheet`（`:278`）对对话框、Activity、系统窗口、BottomSheet 夹具断言精确标签列表；`test_adb_ui_elements_uses_active_window_dump`（`:355`）断言观察源为 `uiautomator dump` + `cat` 且不含 `am broadcast` / `ui.json`（`:364-365`）；`test_parse_ui_elements_reports_editable_and_checked_nodes`（`:288`）锁定 `checkable` 三态（`:305`）。重跑 `pytest tests/unit -q` 94 passed。
- AC-002：TICK-VALID，re_verified。高风险阻断：`test_runtime_blocks_high_risk_action_and_interface`（`tests/unit/test_agent_runtime.py:186`）与纯视觉 `test_runtime_checks_ui_risk_in_vision_only_mode`（`:694`）断言 `blocked_risk` 且 `decider.seen_calls == []` / `actuator.calls == []`；观察不可用：`test_runtime_blocks_when_ui_observation_fails`（`:652`）、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`（`:675`，`allow_risky` 两态）、`test_runtime_blocks_when_readback_ui_observation_fails`（`:737`）断言 `blocked_stale` 且动作未下发或已如实记录，`test_adb_run_wraps_command_timeouts`（`tests/unit/test_e2e_agent.py:378`）断言超时转 `E2EError`；弹窗变化：`test_runtime_detects_popup_change_from_element_signature`（`:713`）在两帧 jpeg 字节相同条件下断言回读 `changed == "是"`，只有按控件签名比较才能通过。重跑 94 passed。

coverage = 2 / 2

reviewed_scope: 995605b0563838b3

verdict: PASS
