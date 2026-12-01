# Task review t008（reviewer_focus: 测试）

- task：`t008_agent_action_scope`
- spec：`docs/tasks/t008_agent_action_scope/task.md`
- diff_anchor：`1594f90fd9e36bca742695d09276dbea1608a7a7`
- target：`git diff 1594f90fd9e36bca742695d09276dbea1608a7a7`
- round：2
- reviewed_at：2026-12-02T05:32:52+08:00

reviewed_scope: da4bbd852690473d

## Findings

|编号|严重度|锚点|位置|
|---|---|---|---|
|无|-|-|-|

本轮 0 条 finding。diff 中测试改动全部为新增，无删除、无改测、无跳过标记。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 改测方向复核：无。`git diff --numstat` 显示 `tests/unit/test_agent_runtime.py` 98 行新增 0 删除、`tests/unit/test_e2e_agent.py` 51 行新增 0 删除、`tests/e2e/e2e_agent.py` 5 行新增 0 删除；既有用例（含 `test_runtime_blocks_non_whitelist_package_and_open_app`，`tests/unit/test_agent_runtime.py:198`）原样保留且仍绿，无「让断言迁就实现」的改测。
- 红灯归因：生产代码不信任自述，独立核对旧实现。`git show 1594f90fd9e36bca742695d09276dbea1608a7a7:scripts/agent_runtime.py` 在内存中加载后，`package_allowed` 对 `com.android.systemui.overlay.common`、`com.android.settings.intelligence`、`com.android.launcher3.quickstep`、`com.meizu.flyme.launcher.evil`、`com.google.android.gms` 均返回 `True`，且旧版无 `input_text_allowed`。故新增的 5 项（白名单精确集、运行时前置输入拦截、open_app 前缀相似拒绝、ADB/HID 输入拦截）在旧实现上必红，红由实现缺陷导致，不是测试写错；实施笔记所称「8 项新增中 5 项先验失败」与该核对一致。
- 本轮新发现：0 条。
- 未进表的提示：
    - 危险模式逐条扫描结论（均已调查，非语法命中）：无恒真断言、无删/反转 expect、无注释掉断言、无 `skip`/`only`/`xfail`、无 `type: ignore`/`eslint-disable`；断言均为 `assert` 精确值（如 `tests/unit/test_agent_runtime.py:307` 断言 `[("tap", 100, 200), ("input_text", "hello")]` 全量调用序列），无 `toContain`/正则/`>=` 弱化。
    - mock 边界已调查：`tests/unit/test_e2e_agent.py:70-107` mock 的是 `Adb.current_package`（device I/O 边界，需 dumpsys）与 `Adb._send_testapp_text` / `bridge`（副作用观测点），被审逻辑 `input_text_allowed` 判定与 `ChineseInputRouter.dispatch` 仍走真实实现，未 mock 被测逻辑本身；`Mock` 仅用于 ADB 命令与 HID 桥边界，符合「只在系统边界 mock」。
    - 有条件扩展空间但未构成 AC 缺口（不进 finding）：`open_app` 正向打开系统界面（如 `com.android.settings`）在运行时层无专门用例，其判定依赖 `package_allowed`，已由 `tests/unit/test_agent_runtime.py:233` 正向覆盖；`tests/unit/test_e2e_agent.py:81` 用 `call_args` 未用 `assert_called_once_with`，重复下发不会被捕获，但 AC-002 不约束单次发送。
    - 范围外观察：系统界面包集合本轮仅由单测固定，真机包名依赖实施侧 `pm list packages` 自述（设备 Dozing 无法跑 `tests/e2e/test_testapp.py`）；该风险已登记在 spec「风险与回退」，属 code/回归轴，不计入测试轴 finding。
    - 运行验证：`pytest tests/unit -q` → 55 passed in 0.38s。
- 总体判断：AC-001 与 AC-002 均有可信、可判红的行为级测试支撑，无 blocking 问题，PASS。
- 系统性 follow-up：无。

### 危险模式扫描记录

|检查项|结果|证据|
|---|---|---|
|恒真断言|未命中|新用例均断言状态/原因/调用序列|
|删或反转 expect|未命中|测试 diff 无删除行|
|注释掉断言|未命中|逐行读取新增块|
|弱化断言|未命中|`assert not package_allowed(...)`、`actuator.calls == [...]`、`assert_not_called`|
|删测试 / 跳过 / 独占|未命中|无 `skip`/`only`/`xfail`，无删除|
|静默错误压制|未命中|无 `type: ignore` / `eslint-disable`|
|mock 误用|未命中|仅边界 mock，逻辑层真实执行|
|阈值掩盖|未命中|新用例不依赖 timeout/重试/容差；`post_action_delay=0` 仅加速|
|条件跳过弱化断言|未命中|无 `if` 包裹断言|
|程序赋值替代真实交互|未命中|`bridge.type_text` 为生产代码调用的 sender，不是测试代填|

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:233` 逐项断言精确白名单（含 `com.android.systemui` 等系统界面放行）与前缀相似包/第三方包拒绝，`:310` 断言运行时 `open_app` 对 `com.android.systemui.overlay.common` 返回 `blocked_package` 且 `actuator.calls == []`，`:198` 保留前台与 `open_app` 第三方拦截；旧实现对该组负例返回 `True`，构成有效红灯。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:260` 在前台 `com.android.systemui` 下 `input_text` 被拒且 `actuator.calls == []`（证明未执行前置 tap），`:280` 证明测试 App 上 tap→input_text 正常执行；`tests/unit/test_e2e_agent.py:70` / `:91` 断言 ADB 与 HID 对系统界面拒绝且未发生任何发送（`shell.call_count == 0`、`bridge.type_text/send` 未调用），`:81` / `:105` 断言仅测试 App 放行。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T05:32:52+08:00)

reviewed_scope: 419f460e9c54908f

本轮基于当前完整 worktree 重审：`git diff 1594f90fd9e36bca742695d09276dbea1608a7a7 --numstat` 显示测试侧仍为纯新增（`tests/unit/test_agent_runtime.py` 100/0、`tests/unit/test_e2e_agent.py` 51/0、`tests/e2e/e2e_agent.py` 5/0），相对 Round 1 快照只多 2 行正例断言（`tests/unit/test_agent_runtime.py:239`、`:243`），无删除、无改测、无跳过。`pytest tests/unit -q` → 55 passed in 0.40s。

### Findings（Round 2）

|编号|严重度|锚点|位置|
|---|---|---|---|
|无|-|-|-|

本轮 0 条 finding。

### 前轮 finding 复核

- 测试轴 Round 1 为 0 finding，无待复核项；本轮独立重扫未发现新问题。
- 代码轴 2 条 minor 在测试层的复核（以 diff 为准，不采信处置表）：
    - `t008_code_f001`（补 GMS 白名单变体）已消除：`scripts/agent_runtime.py:83`、`:87` 加入 `com.google.android.documentsui` / `com.google.android.packageinstaller`，`tests/unit/test_agent_runtime.py:239`、`:243` 有对应正例断言；若变体被删，该两条断言即红，修复有测试锚定。
    - `t008_code_f002`（抽 `_blocked_record`）为行为等价重构：`scripts/agent_runtime.py:521` 被 high-risk（`:617`）、open_app（`:623`）、input_text（`:628`）三处复用；对应 `test_runtime_blocks_high_risk_action_and_interface`、`test_runtime_open_app_rejects_prefix_similar_system_package`、`test_runtime_rejects_input_text_on_system_ui_before_tap` 仍断言 status / reason / 无动作，55 项全绿，无覆盖丢失。
- 改测方向复核：无。diff 中不存在把既有断言改写成当前实现输出的改动。
- 本轮新发现：0 条。

### 危险模式扫描（Round 2 全量重扫）

|检查项|结果|证据|
|---|---|---|
|恒真断言|未命中|新增断言均精确匹配值或调用序列（`tests/unit/test_agent_runtime.py:305` 断言 `[("tap", 100, 200), ("input_text", "hello")]`）|
|删或反转 expect|未命中|测试 diff 0 删除行，无反转|
|注释掉断言|未命中|逐行读取新增块|
|弱化断言|未命中|无 `toContain` 等价物、无正则、无 `>=`；e2e 侧用 `pytest.raises(..., match="测试 App")` 为精确消息匹配|
|删测试 / 跳过 / 独占|未命中|无 `skip` / `only` / `xfail`|
|静默错误压制|未命中|无 `type: ignore` / `noqa` / `eslint-disable`|
|mock 误用|未命中|仅 mock 边界：`Adb.shell` / `Adb.current_package` / `Adb._send_testapp_text`（设备 I/O 副作用）与 HID `bridge`；`package_allowed`、`input_text_allowed`、`ChineseInputRouter.dispatch` 均跑真实实现|
|阈值掩盖|未命中|无 timeout / 重试 / 容差调整；`post_action_delay=0` 仅加速|
|条件跳过弱化断言|未命中|无 `if` 包裹断言|
|程序赋值替代真实交互|未命中|无 `.value` / 直接内存赋值绕过；`bridge.type_text` 是生产代码调用路径|

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:233` 精确断言白名单全集（测试 App、`android`、systemui、documentsui、permissioncontroller、packageinstaller、settings、launcher3、魅族桌面，含两个 GMS 变体）并断言 `com.android.systemui.overlay.common`、`com.android.settings.intelligence`、`com.android.launcher3.quickstep`、`com.meizu.flyme.launcher.evil`、`com.aifei.testapp.evil`、`com.aifei.testappx`、`com.tencent.mm`、`com.google.android.gms` 全部拒绝；`:312` 断言运行时 `open_app` 打开前缀相似包返回 `blocked_package` 且 `actuator.calls == []`；`:198` 断言非白名单前台与 `open_app` 拦截。旧实现前缀放行上述负例（`com.android.systemui.overlay.common` 返回真），构成有效红灯。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_agent_runtime.py:262` 在允许的 `com.android.systemui` 前台下发 `input_text` 得到 `blocked_package` 且 `actuator.calls == []`，证明点击前即拦截（`execute_action` 的 tap 在 `scripts/agent_runtime.py:643` 才执行）；`:282` 证明测试 App 上按 `tap → input_text` 顺序执行；`tests/unit/test_e2e_agent.py:70` / `:91` 断言 ADB 与 HID 对系统界面抛出 `E2EError` 且 `shell.call_count == 0`、`bridge.type_text/send` 与 `_send_testapp_text` 均未调用，`:81` / `:105` 断言仅测试 App 放行。

coverage = 2 / 2

verdict: PASS
