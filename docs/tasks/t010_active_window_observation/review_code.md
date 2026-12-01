# Task review t010（reviewer_focus: 代码）

- task：`t010_active_window_observation`
- spec：`docs/tasks/t010_active_window_observation/task.md`
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`
- round：1
- reviewed_at：2026-12-02T06:45:53+08:00

## Findings

### t010_code_f001 - `checked` 未按 `checkable` 过滤，普通控件被提示成「未选中」

- 严重度：minor
- 锚点：AC-001（控件提示反映当前可交互层）；行为缺陷 + 提示语义错误
- 位置：`tests/e2e/e2e_agent.py:85`、`:93`（消费点 `scripts/agent_runtime.py:277-278`）
- 问题：`uiautomator dump` 对每个 `<node>` 都输出 `checkable="…" checked="…"`（例如测试夹具里的 `Button` 也是 `checked="false"`）。解析器把 `checked="false"` 记成 `False` 而不是 `None`，`format_elements` 因此给每个按钮、文本、容器标注「未选中」。旧观察源（`TestUiDumpReceiver`）只在 `CompoundButton` 上写 `checked`，其余节点无该字段。结果：模型收到「打开列表页」Button 可点/**未选中** @(…) 这类误导提示；同时 `element_signature` 里 checked 位对非勾选控件恒为 `False`，失去区分能力（`scripts/agent_runtime.py:242-258`）。
- 建议：仅当 `node.get("checkable") == "true"` 且 `checked in ("true","false")` 时保留布尔值，否则置 `None`。

### t010_code_f002 - 控件节点未过滤，容器噪声挤占 60 条提示配额

- 严重度：minor
- 锚点：AC-001（控件提示反映当前可交互层）；可观测的提示缺失
- 位置：`tests/e2e/e2e_agent.py:69-97`（生成元素）、`scripts/agent_runtime.py:271`（`elements[:60]` 截断）
- 问题：旧 `TestUiDumpReceiver` 只序列化 `text/desc/clickable/editable` 的视图；新解析对每个 bounds 合法的 `<node>` 都产出一条元素，包含无文本、不可点击的 `DecorView`/`FrameLayout`/`LinearLayout` 等容器。`root.iter("node")` 是深度优先文档序，`format_elements` 只取前 60 条，容器先占配额，靠后（如底部区域或深层嵌套）的可交互控件可能整段不出现在模型控件提示里，只能靠截图猜坐标。可复现：构造 60 个以上容器节点、按钮在树尾的页面，模型提示中无该按钮。
- 建议：过滤为「`label` 来自 text/content-desc，或 clickable/editable/checkable 为真」的节点；或改用 `uiautomator dump --compressed` 减少无意义布局节点；截断时优先保留可交互节点。

### t010_code_f003 - bounds 正则丢弃负号，部分裁切节点坐标偏移

- 严重度：minor
- 锚点：行为缺陷（部分可见控件坐标错误，影响点击落点）
- 位置：`tests/e2e/e2e_agent.py:70-77`
- 问题：`re.findall(r"\d+", node.get("bounds", ""))` 会吃掉负号。uiautomator 对滚动容器中部分越界的节点会输出负坐标，例如 `bounds="[-100,300][400,420]"` 解析为 left=100、center_x=250（真实 150），`nx` 由约 139 偏移到约 231；完全在左侧外的窄节点（`[-100,300][-20,420]`）则被 `left >= right` 误判丢弃。影响限于被裁切节点，故不 blocking。
- 建议：改用 `re.findall(r"-?\d+", …)`，并保留现有 `left >= right or top >= bottom` 过滤。

### t010_code_f004 - 观察 shell 超时绕过保守阻断，以 traceback 退出

- 严重度：minor
- 锚点：AC-002（观察不可用时保守处理）
- 位置：`scripts/agent_runtime.py:768-773`、`:716-729`；异常源 `tests/e2e/e2e_agent.py:118`
- 问题：`Adb.run` 用 `subprocess.run(..., timeout=30)`，超时抛 `subprocess.TimeoutExpired`，不是 `AgentRuntimeError`；`step()` 与 `_execute_and_readback()` 都只 `except AgentRuntimeError`。设备卡顿、无线 adb 掉线或 `uiautomator` 卡死时，运行会以未捕获异常退出：没有 `blocked_stale` 记录、没有可读的 `blocked_reason`，`--summary-json` 也不会写出。动作不会下发（安全性未被破坏），但与 AC-002「观察无法支撑安全判定时保守处理」要求的可观测失败形态不一致。
- 建议：在 `Adb.run` 把 `TimeoutExpired` 包装成 `E2EError`（保留原异常信息），或在两个观察捕获点补 `except subprocess.TimeoutExpired` 转 `blocked_stale`。

### t010_code_f005 - 回读失败记录与 `_observation_block` 重复构造

- 严重度：minor
- 锚点：行为缺陷（重复已埋下分叉风险，尚未产生不一致）
- 位置：`scripts/agent_runtime.py:720-729`（对比 `:631-643`）
- 问题：本 task 刚抽出 `_observation_block` 统一「观察失败 → StepRecord + blocked_stale」，但 `_execute_and_readback` 的 `except AgentRuntimeError` 仍逐字复制同一失败记录（`changed="未知"`、`blocked_reason`、返回 4 元组），只差 `action/description`。后续若调整失败记录字段（如增加诊断字段或统一 description），两处会分叉。
- 建议：给 `_observation_block` 增加可选 `action`/`description` 参数后复用，或抽 `_failed_record(...)`。

### t010_code_f006 - 空树保守停止被 `--allow-risky` 旁路，文档未说明

- 严重度：minor
- 锚点：AC-002（保守处理）；文档与实现不一致
- 位置：`scripts/agent_runtime.py:774-777`；`README.md:107`；`docs/blueprint/architecture.md:24`
- 问题：空控件树阻断条件写成 `if not elements and not self.config.allow_risky`，于是 `--allow-risky`（CLI 帮助仅为「允许模型标记的高风险操作」，`tests/e2e/e2e_agent.py:619`）同时关闭了「观察为空则停止」。README 与 architecture 均写「控件树读取失败或为空时保守停止」，没有这个限定。若 AC-002 要求保守处理无条件生效，这里不满足；若有意由 `--allow-risky` 放行，需要把该语义写进文档与帮助文本，否则使用者会按文档相信空树必然阻断。
- 建议：二选一并保持一致——把空树检查移出 `allow_risky` 门（失败仍阻断），或在 README/architecture/`--allow-risky` 帮助里明确「放行空控件树，模型只能依据截图决策」及理由。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮。
- 本轮新发现：6 条，全部 minor；无 critical / important。
- 未进表的提示：
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 963 行（锚点 929 行，本 task 净增 34 行，越过实现源码 800 行阈值）；已有 follow-up `p028`（拆分 agent_runtime），本 task 未因过大产生可观测缺陷。`tests/e2e/e2e_agent.py` 641 行、`tests/unit/test_agent_runtime.py` 761 行，均未达测试源码 1200 行阈值。
    - 圈复杂度 ≥10：`AgentRuntime.step` 约 10（`_observe`/包名/控件树/空树/风险/门禁/终止多分支，本次新增 3 个分支，未达 15，不进 finding）；`AgentRuntime.run` 约 12（本 task 未改该函数）。`_execute_and_readback` 约 7、`parse_ui_elements` 约 7。
    - 每步新增 1 次 `uiautomator dump`（非视觉模式前后各 1 次，约 1-3s/次），决策帧相对决策时刻更旧；属观察成本，未观察到越界行为，不出 finding。
    - 视角覆盖：安全（新增 shell 为固定路径 `mktemp`/`uiautomator dump`/`cat`，无外部输入拼接；dump 文本只用于风险扫描与提示，未落盘或进日志；无凭证/PII 新增）、契约·Breaking（`Adb.ui_elements` 语义由「失败返回 []」改为「失败抛错」，调用方仅 `AgentRuntime`，未见其他消费方；`parse_ui_elements` 为新增函数）、性能（每步 1-2 次 uiautomator dump，见上）、健壮性（f004）、文档一致性（f006）均独立扫过。
    - 验证：`pytest tests/unit -q` 90 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest .repo_template/tests -q -m contract` 389 passed / 1 skipped；`git diff --check` 干净。Android Gradle 构建/lint 因本 diff 未触及 Android 源码未重跑。
    - 审查期间工作区推进：派审指纹为 `ac00c2a3969770ad`，审阅过程中实现侧（响应测试 review f001–f003）于 06:40 追加/调整了 `tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py` 与 `progress.md`，代码文件（`scripts/agent_runtime.py`、`tests/e2e/e2e_agent.py`）自 06:35 未变。本报告以当前完整交付为准（新增用例已阅读并随套件重跑），末尾 `reviewed_scope` 绑定当前指纹；上述 6 条代码 finding 不受测试增补影响。
    - 范围外观察：`docs/pending/p006_active_window_observation.md` 在仓库中不存在（`git log --all` 无记录），spec 的「来源 p006」与「保留来源 pending 原内容」无从核对；本报告不据此判实现缺陷，供流程核对。
- 总体判断：活动窗口观察源（`uiautomator dump` 无 `--windows`，仅 `getRootInActiveWindow`）与失败保守阻断方向正确，两条 AC 的实现成立；仅有 6 条 minor（提示保真度、超时形态、重复构造、文档限定），无未解决 blocking。
- 系统性 follow-up：沿用既有 `p028`（slug `agent_runtime_split`，非阻断）；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:330-336` 的观察源为 `uiautomator dump`（无 `--windows`）后 `cat`；核对 AOSP `DumpCommand` 源码确认该命令只 dump `getRootInActiveWindow()`（`--windows` 才 dump 多窗口），因此活动窗口（系统弹窗/测试 App Dialog/BottomSheet）成为唯一控件来源，底层 Activity 不会替代；`parse_ui_elements`（`:69-97`）与 7 项解析/观察源用例（`tests/unit/test_e2e_agent.py:266-341`）覆盖活动窗口、系统窗口、BottomSheet、可编辑/勾选与越界节点，`pytest tests/unit -q` 90 passed。提示保真度问题见 f001–f003，不否定观察源。
- AC-002：TICK-VALID，re_verified。高风险阻断：`scripts/agent_runtime.py:778-791` 在决策前对活动窗口 `elements` 做关键词扫描（纯视觉模式同样读取、仅不注入模型，`tests/unit/test_agent_runtime.py:692-707` 覆盖）；观察不可用保守处理：`ui_elements` 抛错空树分别返回 `blocked_stale`（`scripts/agent_runtime.py:768-777`、`:714-729`），空树用例断言不下发动作，回读 `ui_elements` 抛错分支也新增了用例（`tests/unit/test_agent_runtime.py:735-761`）；回读变化：`_detect_change` 用前后元素签名（`:588-599`），`test_runtime_detects_popup_change_from_element_signature` 断言弹窗变化回读为「是」。重跑 90 项单测全部通过；超时异常未进入该保守路径，见 f004。

coverage = 2 / 2

reviewed_scope: 98b18cf3e564e02d

verdict: PASS

## Round 2 (2026-12-02T06:53:13+08:00)

- round：2
- reviewed_at：2026-12-02T06:53:13+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

#### t010_code_f007 - 阻断/失败记录构造仍分三处，字段组合已不一致

- 严重度：minor
- 锚点：行为缺陷（同类记录字段分叉：`thought` 在回读失败路径丢失），非 AC 违反
- 位置：`scripts/agent_runtime.py:631-650`（`_observation_block`）、`:572-586`（`_blocked_record`）、`:786-794`（高风险拦截内联构造）
- 问题：f005 修完后 `blocked` / `blocked_stale` 记录有三种构造途径：`_blocked_record`（带 `decision["thought"]`、`changed="否"`）、`_observation_block`（`thought=""`、`changed="未知"`）、高风险拦截内联（`action="blocked"`、`description="高风险界面拦截"`、`changed="否"`）。三者的 `thought` 与 `changed` 组合靠调用点记忆维持。可观测差异：`scripts/agent_runtime.py:726-733` 回读失败路径走 `_observation_block`，虽然当时已有 `decision`，历史记录里的模型 `thought` 被清空，与同一次运行中其他阻断步骤（`_blocked_record`）不一致，`--summary-json` 的 history 丢该步推理。高风险拦截内联块与 `_observation_block` 仅差 `action`/`description`/`changed` 三个字段，属可直接合并的重复。属残留重复（非本轮修复引入），不阻断。
- 建议：把 `_observation_block` 扩成通用 `_block_record(step_index, package, *, action, description, thought="", changed, reason)`，`_blocked_record` 与高风险拦截改为薄委托（`_blocked_record` 传 `decision["thought"]`，回读失败传 `decision["thought"]`）。

### 结论

- 前轮 finding 复核（共 9 条，全部以当前 `git diff` 与代码为据，不采信处置表自述）：
    - `t010_code_f001`（`checked` 未按 `checkable` 过滤）→ 已消除。`tests/e2e/e2e_agent.py:96-99` 现为 `checked == "true" if checkable and checked in ("true","false") else None`；用例 `tests/unit/test_e2e_agent.py:288-303` 断言 `Button(checkable=false, checked=false)` 得 `checked is None`、`CheckBox` 得 `True`。
    - `t010_code_f002`（容器噪声占提示配额）→ 已消除。`tests/e2e/e2e_agent.py:86-88` 过滤「无 text/content-desc 且非 clickable/editable/checkable」节点；用例 `tests/unit/test_e2e_agent.py:329-340` 断言 `FrameLayout` 被丢弃、`clickable` 的 `LinearLayout` 保留。
    - `t010_code_f003`（bounds 负号丢失）→ 已消除。`tests/e2e/e2e_agent.py:69` 用 `r"-?\d+"`；用例 `tests/unit/test_e2e_agent.py:316-326` 断言 `[-100,300][400,420]` 的 `nx == round(150/1080*1000)`。
    - `t010_code_f004`（`TimeoutExpired` 绕过保守阻断）→ 已消除。`tests/e2e/e2e_agent.py:124-128` 把 `subprocess.TimeoutExpired` 包装为 `E2EError`（`AgentRuntimeError` 别名，`:57`），会落入 `scripts/agent_runtime.py:774-777` 的 `blocked_stale` 分支；用例 `tests/unit/test_e2e_agent.py:373-384` 覆盖。
    - `t010_code_f005`（回读失败记录重复构造）→ 已消除。`scripts/agent_runtime.py:726-733` 改为复用 `_observation_block`（`:631-650` 新增 `action`/`description` 可选参数），用例 `tests/unit/test_agent_runtime.py:454-480` 断言 `blocked_stale`、`changed == "未知"`、动作已下发一次。
    - `t010_code_f006`（空树阻断被 `--allow-risky` 旁路）→ 已消除。`scripts/agent_runtime.py:778-781` 空树检查移出 `allow_risky` 门（风险关键词扫描仍在 `:782` 门内）；用例 `tests/unit/test_agent_runtime.py:673-689` 参数化 `allow_risky=[False, True]` 两种都断言 `blocked_stale` 且不下发动作。README `:107`、`docs/blueprint/architecture.md:27` 与 CLI 帮助（`tests/e2e/e2e_agent.py:628` 仅「允许模型标记的高风险操作」）三方一致。
    - `t010_test_f001`（遮挡断言恒不失败）→ 已消除。`tests/unit/test_e2e_agent.py:267-275` 删除 `assert "底层页面" not in ...`，改为 `dialog` / `activity` 两个夹具的 `_labels` 精确列表断言（`:273-274`），夹具差异真实存在。
    - `t010_test_f002`（回读控件树失败无测试）→ 已消除。新增 `tests/unit/test_agent_runtime.py:454-480`，观察器首次正常、第二次抛错，断言原因含「回读控件树失败」。
    - `t010_test_f003`（空白 dump 响应无测试）→ 已消除。`tests/unit/test_e2e_agent.py:347-349` 补 `parse_ui_elements("   ", ...)` 断言抛 `控件树为空响应`。
- 本轮新发现：1 条（f007，minor）。
- 未进表的提示：
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 967 行（锚点 929 行，本 task 净增 38 行，越过实现源码 800 行阈值）；沿用 follow-up `p028`（slug `agent_runtime_split`，已存在）。`tests/e2e/e2e_agent.py` 650 行、`tests/unit/test_agent_runtime.py` 763 行、`tests/unit/test_e2e_agent.py` 384 行，均未达测试源码 1200 行阈值。
    - 圈复杂度 ≥10：`AgentRuntime.step` 约 11（新增控件树 try/except、空树、风险、门禁分支）、`AgentRuntime.run` 约 12（本 task 未改）；`_execute_and_readback` 约 8、`parse_ui_elements` 约 7。均未达 15，不进 finding。
    - 行为影响（有意，非缺陷）：空树检查无条件生效后，无任何带标签或可交互节点的界面（如全屏画布/视频页）会直接 `blocked_stale`，`--allow-risky` 与纯视觉模式均不例外；这是 AC-002「观察无法支撑安全判定时保守处理」与 f006 处置的直接结果，README 已写明，供合并前确认既有场景可接受。
    - 观察成本：非视觉模式每步 2 次 `uiautomator dump`（决策前 + 回读），纯视觉模式由 0 次变为 1 次（仅风险扫描，不注入模型，`scripts/agent_runtime.py:806` 传 `[]`）。属规格要求，未观察到越界行为。
    - 视角覆盖：安全（`tests/e2e/e2e_agent.py:339-345` 的 shell 为固定 `mktemp` 模板 + 固定路径 `cat`，无外部输入拼接；`trap` 保证临时文件清理；dump 文本只用于风险扫描与提示，不落盘不进日志；无凭证/PII 新增）、契约·Breaking（`Adb.ui_elements` 保持「抛 `E2EError`」语义，全仓消费方仅 `scripts/agent_runtime.py`，`grep -rn ui_elements` 无其他生产调用）、性能（同上）、健壮性（`trap`+`&&` 使 dump 失败不再返回空串，f004 覆盖超时）、文档一致性（f006 三方一致）均独立扫过。
    - 范围外观察（沿用 Round 1）：`docs/pending/p006_active_window_observation.md` 仍不存在，spec「来源 p006」无法核对；不据此判实现缺陷。
    - 派审一致性：`git status --short` 仅有 4 个已跟踪修改文件 + 2 个未跟踪 `review_code.md` / `review_test.md`（均属指纹排除的流程文件），无 reviewer 看不到的未跟踪交付文件；`task.py review-status` 显示 `review_scope=stale` 属本轮报告尚未回填指纹，不构成 INCOMPLETE。
    - 验证：`pytest tests/unit -q` → 94 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest .repo_template/tests -q -m contract` → 389 passed / 1 skipped；`git diff --check` 干净。Android Gradle 构建/lint 未重跑（本 diff 未触及 Android 源码）。
- 总体判断：6 条代码 finding 与 3 条测试 finding 均已在代码层真实闭环，本轮仅剩 1 条 minor（记录构造残余重复），两条 AC 实现成立，无未解决 blocking。
- 系统性 follow-up：沿用 `p028`（`agent_runtime_split`，非阻断）；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。观察源 `tests/e2e/e2e_agent.py:339-345` 为 `uiautomator dump`（无 `--windows`，仅活动窗口根）后 `cat`，底层 Activity 不能替代前景窗；`parse_ui_elements`（`:60-101`）经 f001–f003 修正后提示字段（`checked` 仅限 `checkable`、容器过滤、负坐标）与 7 项解析/观察源用例（`tests/unit/test_e2e_agent.py:267-371`）一致；重新走查 `git diff` 确认无回退。
- AC-002：TICK-VALID，re_verified。高风险拦截 `scripts/agent_runtime.py:782-795`（纯视觉同样读取控件树、只以 `[]` 注入模型 `:806`，`test_runtime_checks_ui_risk_in_vision_only_mode` 覆盖）；观察失败/空树保守护 `:772-781`（`test_runtime_blocks_when_ui_observation_fails`、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`、超时包装用例）；回读失败保守护 `:721-733`（`test_runtime_blocks_when_readback_ui_observation_fails`）；弹窗变化回读 `_detect_change` `:588-599`（`test_runtime_detects_popup_change_from_element_signature` 断言「是」）。94 项单测全部通过。

coverage = 2 / 2

reviewed_scope: 1629ab0a75f142e3

verdict: PASS

## Round 3 (2026-12-02T06:58:56+08:00)

- round：3
- reviewed_at：2026-12-02T06:58:56+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

#### t010_code_f008 - 阻断记录只合并了失败路径，包名/高风险拦截仍内联构造

- 严重度：minor
- 锚点：代码质量（DRY 残留，当前无可观测行为分叉）
- 位置：`scripts/agent_runtime.py:774-782`（包名拦截）、`:799-807`（高风险拦截）；对照 `:623-642`（`_failure_record`）
- 问题：f007 引入的 `_failure_record` 已把 `action` / `description` / `changed` 参数化，可表达全部阻断态记录，但上述两处仍逐字复制同一字段组合（`action="blocked"`、`thought=""`、`changed="否"`、`blocked_reason=reason`），只有 `package` / `description` / `reason` 不同。当前三处输出一致，属残留 verbatim 重复；后续若给阻断记录加字段（如 `recovery_triggered` 或统一 `blocked_reason` 前缀），失败路径与直接阻断路径需分别改，已出现过一次同类分叉（f007 的 `thought` 丢失）。
- 建议：两处改为 `self._failure_record(step_index, package, reason, description="包名拦截" / "高风险界面拦截", changed="否")`，与 `_blocked_record` 同源；顺手把 `_failure_record` 更名为 `_blocked_step_record`，消除「failure 构造 `changed="否"` 记录」的命名歧义（可选）。

### 结论

- 前轮 finding 复核（以当前 `git diff f320ce0c` 与代码为准，不采信处置表）：
    - `t010_code_f001`（`checked` 未按 `checkable` 过滤）→ 已消除。`tests/e2e/e2e_agent.py:96-99` 仍是 `checked == "true" if checkable and checked in ("true","false") else None`；用例 `tests/unit/test_e2e_agent.py` 的 `test_parse_ui_elements_reports_editable_and_checked_nodes` 断言普通按钮 `checked is None`、`checkable` 且 `checked=false` 得 `False`（三态齐备），本轮重跑通过。
    - `t010_code_f002`（容器噪声占提示配额）→ 已消除。`tests/e2e/e2e_agent.py:87` 过滤「无标签且非 clickable/editable/checkable」节点；`test_parse_ui_elements_drops_layout_noise_but_keeps_clickable_containers` 断言 `FrameLayout` 丢弃、`clickable` 的 `LinearLayout` 保留。
    - `t010_code_f003`（bounds 负号丢失）→ 已消除。`:70` 为 `r"-?\d+"`；`test_parse_ui_elements_keeps_clipped_nodes_with_negative_bounds` 断言 `[-100,300][400,420]` 的 `nx == round(150/1080*1000)`（若丢负号会算成 250 → 断言失败）。
    - `t010_code_f004`（`TimeoutExpired` 绕过保守阻断）→ 已消除。`:124-128` 把 `subprocess.TimeoutExpired` 包装为 `E2EError`（即 `AgentRuntimeError`），落入 `blocked_stale` 分支；`test_adb_run_wraps_command_timeouts` 覆盖。
    - `t010_code_f005`（回读失败记录重复构造）→ 已消除。`scripts/agent_runtime.py:723-731` 直接调用 `_failure_record`，`:644-663` 的 `_observation_block` 委托同一构造函数，全仓阻断/失败记录只剩一个 `StepRecord` 构造点（另有 f008 的两处未合并）。
    - `t010_code_f006`（空树阻断被 `--allow-risky` 旁路）→ 已消除。`:791-794` 空树检查在 `:795` 的 `allow_risky` 门之外无条件生效，风险关键词扫描仍在门内；`test_runtime_blocks_on_empty_ui_tree_even_with_risky_override` 参数化两种 `allow_risky` 均断言 `blocked_stale` 且不下发动作，README `:107`、`docs/blueprint/architecture.md:27` 与 CLI 帮助三方一致。
    - `t010_code_f007`（失败记录三处构造、回读丢失 `thought`）→ 核心缺已消除，残留重复单列为 f008。`scripts/agent_runtime.py:738-746` 回读失败复用 `_observation_block` 并传 `thought=decision["thought"]`；`:618`、`:723-731`、`:578-586` 全部经 `_failure_record`；`test_runtime_blocks_when_readback_ui_observation_fails` 断言 `history[-1].thought == "点击列表"`（本轮重跑通过）。风险拦截与包名拦截的内联构造未合并，见 f008（minor，不阻断）。
    - 测试轴 `t010_test_f001`–`f005` 不在本报告判定范围；抽查其对应断言（`_labels` 精确列表、回读失败用例、空白 dump 抛错、`checkable` 三态、观察源否定断言）均存在于 `tests/unit/test_e2e_agent.py` 与 `tests/unit/test_agent_runtime.py`。
- 本轮新发现：1 条（f008，minor）；无 critical / important。
- 未进表的提示：
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 980 行（锚点 929 行，本 task 净增 51 行，越过实现源码 800 行阈值）；沿用既有 follow-up `p028`（`agent_runtime_split`，非阻断）。`tests/e2e/e2e_agent.py` 650 行、`tests/unit/test_agent_runtime.py` 764 行、`tests/unit/test_e2e_agent.py` 388 行，均未达测试源码 1200 行阈值。
    - 圈复杂度 ≥10：`AgentRuntime.step` 约 12（观察 try/except、空树、风险、门禁、终止分支）、`AgentRuntime.run` 约 12（本 task 未改）、`_execute_and_readback` 约 9、`parse_ui_elements` 约 7；均未达 15，不进 finding。
    - 视角覆盖：安全（`tests/e2e/e2e_agent.py:340-344` 的 shell 为固定 `mktemp` 模板 + 固定路径 `cat`，无外部输入拼接，`trap` 清理临时文件；dump 文本仅用于风险扫描与提示，不落盘不进日志；`ET.fromstring` 默认不解析外部实体；无凭证/PII 新增）、契约·Breaking（`Adb.ui_elements` 保持抛 `E2EError`，生产消费方仅 `scripts/agent_runtime.py`；`parse_ui_elements` 为测试辅助新增函数）、性能（每步 1-2 次 `uiautomator dump`，属 AC-002 要，未观察到越界行为）、健壮性（f004 超时包装、空树/回读失败保守护）、文档一致性（f006 三方一致）均独立扫过。
    - 范围外观察（沿用 Round 1）：`docs/pending/p006_active_window_observation.md` 仍不存在，spec「来源 p006」无法核对；不据此判实现缺陷。
    - 派审一致性：`git status --short` 仅有 4 个已跟踪修改文件 + 2 个未跟踪 `review_code.md` / `review_test.md`（均为指纹排除的流程文件），无 reviewer 看不到的未跟踪交付文件；按当前 worktree 重算指纹为 `f8146e038f3cc463`，与派审渲染值一致。
    - 验证（本轮重跑）：`pytest tests/unit -q` → 94 passed；`pytest tests/unit/test_agent_runtime.py -k "ui_observation or empty_ui_tree or vision_only_mode or popup_change or readback_ui"` → 6 passed；`pytest tests/unit/test_e2e_agent.py -k "parse_ui_elements or active_window"` → 8 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest .repo_template/tests -q -m contract` → 389 passed / 1 skipped；`git diff --check` 干净。Android Gradle 构建/lint 未重跑（本 diff 未触及 Android 源码）。
- 总体判断：f007 的回读 `thought` 丢失已真实修复，两条 AC 实现与用例在完整交付内容上成立；本轮仅新增 1 条 minor（阻断记录残余重复），无未解决 blocking。
- 系统性 follow-up：沿用 `p028`（`agent_runtime_split`，非阻断）；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。观察源 `tests/e2e/e2e_agent.py:339-345` 为 `uiautomator dump`（不带 `--windows`，只 dump `getRootInActiveWindow()`）后 `cat`，底层 Activity 无法替代前景层；`parse_ui_elements`（`:60-104`）保留 `checkable` 三态、容器过滤与负坐标；`test_parse_ui_elements_separates_activity_and_dialog_windows`、`..._covers_system_window_and_bottom_sheet`、`test_adb_ui_elements_uses_active_window_dump` 等 8 项用例本轮重跑通过，并否定断言 `am broadcast` / `ui.json` 旧路径。
- AC-002：TICK-VALID，re_verified。高风险拦截 `scripts/agent_runtime.py:795-808`（纯视觉模式同样读取控件树、仅以 `[]` 注入模型 `:818`，`test_runtime_checks_ui_risk_in_vision_only_mode` 覆盖）；观察失败/空树保守护 `:785-794`（`test_runtime_blocks_when_ui_observation_fails`、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`、超时包装用例）；回读失败保守护 `:733-746`（`test_runtime_blocks_when_readback_ui_observation_fails` 同时断言 `changed == 未知` 与 `thought` 保留）；弹窗变化回读 `_detect_change` `:594-595`（`test_runtime_detects_popup_change_from_element_signature` 断言「是」）。94 项单测全部通过。

coverage = 2 / 2

reviewed_scope: f8146e038f3cc463

verdict: PASS

## Round 4 (2026-12-02T07:03:16+08:00)

- round：4
- reviewed_at：2026-12-02T07:03:16+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

#### t010_code_f009 - 观察失败路径未复用 `_observation_block`，阻断四元组仍手写

- 严重度：minor
- 锚点：代码质量（DRY 残留；当前无可观测行为分叉），非 AC 违反
- 位置：`scripts/agent_runtime.py:618-619`（对照 `:644-663`）
- 问题：f008 已把阻断/失败记录构造统一到 `_failure_record`，但 `_observe` 仍手写「`_failure_record(...)` + `return None, (record, frame, "blocked_stale", reason)`」，与 `_observation_block` 的返回体（`record, frame, "blocked_stale", reason`）逐字相同，仅多包一层 `None`、`description` 走不同字面量。阻断四元组的状态字面量与 reason 因此在两处各自维护：若后续细分状态（如 `blocked_observe`）或调整元组形状，这条路径会被漏改，属与 f007 相同类别的分叉风险。当前行为一致，不改结果。
- 建议：改为 `return None, self._observation_block(step_index, "unknown", reason, frame, description="观察失败")`，让三个观察失败出口共用同一构造点。

### 结论

- 前轮 finding 复核（以当前 `git diff f320ce0c` 与代码为准，不采信处置表）：
    - `t010_code_f008`（包名/高风险拦截内联构造）→ 已消除。`scripts/agent_runtime.py:774-776` 包名拦截、`:793-795` 高风险拦截均改为 `_failure_record(...)`；对照旧内联字段：`action="blocked"`、`thought=""` 走默认值，`changed="否"` 显式传入，`description` 分别为「包名拦截」「高风险界面拦截」，与修改前逐字段一致，无行为变化；`grep -n "StepRecord("` 只剩 3 处（`:634` `_failure_record`、`:747` 正常回读、`:818` finish/ask_user），全部 `blocked` / `blocked_stale` 记录单一构造点（残余四元组重复见 f009）。
    - `t010_code_f001`–`f007` 抽查未回退：`tests/e2e/e2e_agent.py:96-99` `checked` 三态、`:87` 容器过滤、`:70` 负坐标、`:124-127` 超时包装仍在；`scripts/agent_runtime.py:785-788` 空树检查在 `:789` 的 `allow_risky` 门之外无条件生效；`:738-746` 回读失败复用 `_observation_block` 且保留 `thought`；`tests/unit/test_agent_runtime.py:737-763` 仍断言 `changed == "未知"` 与 `thought == "点击列表"`。
- 本轮新发现：1 条（f009，minor）；无 critical / important。
- 未进表的提示：
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 968 行（锚点 929 行，本 task 净增 39 行，越过实现源码 800 行阈值）；沿用既有 follow-up `p028`（`agent_runtime_split`，非阻断）。`tests/e2e/e2e_agent.py` 650 行、`tests/unit/test_agent_runtime.py` 764 行、`tests/unit/test_e2e_agent.py` 388 行，均未达测试源码 1200 行阈值。
    - 圈复杂度 ≥10：`AgentRuntime.step` 约 12（观察 try/except、空树、风险、门禁、终止分支）、`AgentRuntime.run` 约 12（本 task 未改）、`_execute_and_readback` 约 9、`parse_ui_elements` 约 7；均未达 15，不进 finding。
    - 视角覆盖：安全（`tests/e2e/e2e_agent.py:340-344` 的 shell 为固定 `mktemp` 模板 + 固定路径 `cat`，无外部输入拼接，`trap` 清理临时文件；dump 文本只用于风险扫描与提示，不落盘不进日志；`ET.fromstring` 不解析外部实体；无凭证/PII 新增）、契约·Breaking（`Adb.ui_elements` 保持抛 `E2EError`，生产消费方仅 `scripts/agent_runtime.py`；本次仅内部私有方法收敛，无公开签名变更）、性能（每步 1-2 次 `uiautomator dump`，属 AC-002 要求，未观察到越界行为）、健壮性（超时包装、空树/回读失败保守护均在）、文档一致性（README `:107` 与 `docs/blueprint/architecture.md:27` 与实现三方一致）均独立扫过。
    - 范围外观察（沿用 Round 1）：`docs/pending/p006_active_window_observation.md` 仍不存在，spec「来源 p006」无法核对；不据此判实现缺陷。
    - 派审一致性：`git status --short` 仅 4 个已跟踪修改文件 + 2 个未跟踪 `review_code.md` / `review_test.md`（均为指纹排除的流程文件），无 reviewer 看不到的未跟踪交付文件；按当前 worktree 重算指纹为 `47ce6cbb25d876b8`，与派审渲染值一致，不构成 INCOMPLETE。
    - 验证（本轮重跑）：`pytest tests/unit -q` → 94 passed；`pytest tests/unit/test_agent_runtime.py -q` → 27 passed；`pytest tests/unit/test_e2e_agent.py -q` → 33 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest .repo_template/tests -q -m contract` → 389 passed / 1 skipped；`git diff --check` 干净。Android Gradle 构建/lint 未重跑（本 diff 未触及 Android 源码）。
- 总体判断：f008 已真实闭环，失败/阻断记录构造统一且字段无变化；两条 AC 的实现与用例在完整交付内容上成立；本轮仅新增 1 条 minor（观察失败四元组残余重复，不改行为），无未解决 blocking。
- 系统性 follow-up：沿用 `p028`（`agent_runtime_split`，非阻断）；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。观察源 `tests/e2e/e2e_agent.py:339-345` 为 `uiautomator dump`（不带 `--windows`，只 dump `getRootInActiveWindow()`）后 `cat`，底层 Activity 无法替代前景层；`parse_ui_elements`（`:60-104`）保留 `checkable` 三态、容器过滤与负坐标，`test_parse_ui_elements_separates_activity_and_dialog_windows`、`..._covers_system_window_and_bottom_sheet`、`test_adb_ui_elements_uses_active_window_dump` 等 8 项用例本轮重跑通过，并否定断言 `am broadcast` / `ui.json` 旧路径。
- AC-002：TICK-VALID，re_verified。高风险拦截 `scripts/agent_runtime.py:789-796`（纯视觉模式同样读取控件树、仅以 `[]` 注入模型 `:806`，`test_runtime_checks_ui_risk_in_vision_only_mode` 覆盖）；观察失败/空树保守护 `:779-788`（`test_runtime_blocks_when_ui_observation_fails`、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`、超时包装用例）；回读失败保守护 `:733-746`（`test_runtime_blocks_when_readback_ui_observation_fails` 同时断言 `changed == 未知` 与 `thought` 保留）；弹窗变化回读 `_detect_change` `:588-599`（`test_runtime_detects_popup_change_from_element_signature` 断言「是」）。94 项单测全部通过。

coverage = 2 / 2

reviewed_scope: 47ce6cbb25d876b8

verdict: PASS

## Round 5 (2026-12-02T07:08:20+08:00)

- round：5
- reviewed_at：2026-12-02T07:08:20+08:00
- diff_anchor：`f320ce0cc05a7279598c67f742bd1cc066aa6132`
- target：`git diff f320ce0cc05a7279598c67f742bd1cc066aa6132`

### Findings

本轮无新发现（0 条；无 critical / important / minor）。仅复核前轮闭环与 AC 成立性，非阻断残留写在结论段提示。

### 结论

- 前轮 finding 复核（以当前 `git diff f320ce0c` 与代码为准，不采信处置表自述）：
    - `t010_code_f009`（`_observe` 失败仍手写 failed 元组）→ 已消除。`scripts/agent_runtime.py:611-621` 现为 `return None, self._observation_block(step_index, "unknown", str(error), frame, description="观察失败")`；对照 `:644-663`，`_observation_block` → `_failure_record` 产出 `action="blocked"`、`changed="未知"`、`thought=""`、`description="观察失败"`、`blocked_reason=reason`，并返回 `(record, frame, "blocked_stale", reason)`，与原手写四元组逐字段一致，无行为变化。`pytest tests/unit/test_agent_runtime.py -k "observer_observation or ui_observation"` 通过。
    - `t010_code_f001`–`f008` 本轮逐条抽查未回退：`tests/e2e/e2e_agent.py:70` 负坐标 `r"-?\d+"`、`:87` 容器过滤、`:95-99` `checked` 三态、`:124-127` 超时包装；`scripts/agent_runtime.py:774-776` 包名拦截与 `:793-795` 高风险拦截均走 `_failure_record`；`:785-787` 空树检查仍在 `:789` 的 `allow_risky` 门之外无条件生效；`:738-746` 回读控件树失败复用 `_observation_block` 且保留 `thought`；`:578-586` `_blocked_record` 委托同一构造点；`:806` 纯视觉模式仍以 `[]` 注入模型。`grep -n "StepRecord(" scripts/agent_runtime.py` 仅剩 `:634`（`_failure_record`）、`:747`（正常回读）、`:818`（finish/ask_user）三处。
- 本轮新发现：0 条。
- 未进表的提示：
    - 残留重复（不阻断、不改行为）：`scripts/agent_runtime.py:723-731` 帧捕获失败路径仍手写 `_failure_record(...) + return record, frame, "blocked_stale", reason`，与 f009 修掉的形态同类，是最后一个未走 `_observation_block` 的 `blocked_stale` 出口。当前字段与 `_observation_block` 输出一致（`changed="未知"`、`action`/`description`/`thought` 显式传入），无状态分叉；如后续要彻底收敛，可改为 `return self._observation_block(step_index, package, reason, frame, action=..., description=..., thought=...)`。本轮按「纯代码质量残留」处理，不进 finding 表。
    - 文件过大（按规则仅提示）：`scripts/agent_runtime.py` 968 行（锚点 929 行，本 task 净增 39 行，越过实现源码 800 行阈值）；沿用既有 follow-up `p028`（`agent_runtime_split`，非阻断）。`tests/e2e/e2e_agent.py` 650 行、`tests/unit/test_agent_runtime.py` 764 行、`tests/unit/test_e2e_agent.py` 388 行，均未达测试源码 1200 行阈值。
    - 圈复杂度 ≥10：`AgentRuntime.step` 约 12（观察 try/except、空树、风险、门禁、终止分支）、`AgentRuntime.run` 约 12（本 task 未改）、`_execute_and_readback` 约 9、`parse_ui_elements` 约 7；均未达 15，不进 finding。
    - 范围外观察（沿用 Round 1）：`docs/pending/p006_active_window_observation.md` 仍不存在，spec「来源 p006」无法核对；不据此判实现缺陷。另：旧观察通道 `src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt`（及 `src/testapp/src/main/AndroidManifest.xml:32-35` 的 `DUMP_UI` 注册）在 Python 侧改用 `uiautomator dump` 后已无生产方，成为测试 App 内死代码；本 diff 未触及 Android 源码，且无行为影响，仅建议后续清理。
    - 视角覆盖：安全（`tests/e2e/e2e_agent.py:340-344` 的 shell 为固定 `mktemp` 模板 + 固定路径 `cat`，`$xml` 由设备侧展开，无外部输入拼接；`trap` 清理临时文件；dump 文本只用于风险扫描与提示，不落盘不进日志；`ET.fromstring` 不解析外部实体；无凭证/PII 新增）、契约·Breaking（`Adb.ui_elements` 保持「失败抛 `E2EError`」，生产消费方仅 `scripts/agent_runtime.py`，本轮仅私有方法收敛，公开签名未变）、性能（非视觉模式每步 2 次 `uiautomator dump`，纯视觉模式 1 次，属 AC-002 要求，未观察到越界行为）、健壮性（超时包装、空树/观察失败/回读失败保守护均在）、文档一致性（README `:107`、`docs/blueprint/architecture.md:27` 与实现三方一致）均独立扫过。
    - 派审一致性：`git status --short` 仅 8 个已跟踪修改文件中的交付项（`README.md`、`docs/blueprint/architecture.md`、`docs/tasks/t010_active_window_observation/task.md`、`scripts/agent_runtime.py`、`tests/e2e/e2e_agent.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_agent.py`）加 `progress.md` 与未跟踪 `review_code.md` / `review_test.md`（均为指纹排除的流程文件），无 reviewer 看不到的未跟踪交付文件；按当前 worktree 重算指纹为 `995605b0563838b3`，与派审渲染值一致，不构成 INCOMPLETE。
    - 验证（本轮重跑）：`pytest tests/unit -q` → 94 passed；`pytest tests/unit/test_agent_runtime.py -k "ui_observation or empty_ui_tree or vision_only_mode or popup_change or readback_ui or observer_observation"` → 8 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest .repo_template/tests -q -m contract` → 389 passed / 1 skipped；`git diff --check` 干净。Android Gradle 构建/lint 未重跑（本 diff 未触及 Android 源码；progress 记录的构建结果为实施侧自述，未采信为 review 证据）。
- 总体判断：f009 已真实闭环且未改变行为，前轮 8 条代码 finding 均保持已修状态；两条 AC 的实现与用例在完整交付内容上成立；本轮零新 finding，无未解决 blocking。
- 系统性 follow-up：沿用 `p028`（`agent_runtime_split`，非阻断）；本轮未新增跨 task 缺口。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。观察源 `tests/e2e/e2e_agent.py:339-345` 为 `uiautomator dump`（不带 `--windows`，只 dump `getRootInActiveWindow()`）后 `cat`，系统窗口/测试 App 独立弹窗是当前活动窗口时成为唯一控件来源，底层 Activity 不替代前景层；`parse_ui_elements`（`:60-101`）保留 `checkable` 三态、容器过滤与负坐标；`test_parse_ui_elements_separates_activity_and_dialog_windows`、`..._covers_system_window_and_bottom_sheet`、`test_adb_ui_elements_uses_active_window_dump`（含 `am broadcast` / `ui.json` 否定断言）本轮重跑通过。
- AC-002：TICK-VALID，re_verified。高风险拦截 `scripts/agent_runtime.py:789-796`（纯视觉模式同样读取控件树做关键词扫描，仅以 `[]` 注入模型 `:806`，`test_runtime_checks_ui_risk_in_vision_only_mode` 覆盖）；观察失败/空树保守护 `:779-787`（`test_runtime_blocks_when_ui_observation_fails`、参数化 `test_runtime_blocks_on_empty_ui_tree_even_with_risky_override`、`test_adb_run_wraps_command_timeouts` / `test_adb_ui_elements_propagates_observation_failure`）；回读失败保守护 `:733-746`（`test_runtime_blocks_when_readback_ui_observation_fails` 断言 `changed == 未知`、`thought` 保留、动作已下发一次）；弹窗变化回读 `_detect_change` `:588-599`（`test_runtime_detects_popup_change_from_element_signature` 断言「是」）。94 项单测全部通过。

coverage = 2 / 2

reviewed_scope: 995605b0563838b3

verdict: PASS
