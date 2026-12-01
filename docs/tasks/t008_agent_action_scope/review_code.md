# Task review t008（reviewer_focus: 代码）

- task：`t008_agent_action_scope`
- spec：`docs/tasks/t008_agent_action_scope/task.md`
- diff_anchor：`1594f90fd9e36bca742695d09276dbea1608a7a7`
- target：`git diff 1594f90fd9e36bca742695d09276dbea1608a7a7`
- round：1
- reviewed_at：2026-12-02T05:29:36+08:00

reviewed_scope: da4bbd852690473d

## Findings

|编号|严重度|标题|位置|
|---|---|---|---|
|t008_code_f001|minor|系统界面白名单缺少 Google 系 DocumentsUI/安装器变体|`scripts/agent_runtime.py:77-89`|
|t008_code_f002|minor|新增 input_text 拦截第三次逐字复写阻断记录构造|`scripts/agent_runtime.py:623-634`|

### t008_code_f001 - 系统界面白名单缺少 Google 系 DocumentsUI/安装器变体

- 严重度：minor
- 锚点：AC-001「只放行测试 App 与明确支持的系统界面」；失败场景：GMS 设备前台为 `com.google.android.documentsui`（系统文件选择器）时，`package_allowed` 返回 False，`AgentRuntime.step` 立即以 `blocked_package` 终止整个 run。
- 位置：`scripts/agent_runtime.py:77-89`（`SYSTEM_UI_PACKAGES`），关联文档 `README.md:118`、`docs/blueprint/architecture.md:32`
- 问题：白名单收录了 Google 变体的权限弹窗 `com.google.android.permissioncontroller`，却只列 AOSP 的 `com.android.documentsui`，没有 `com.google.android.documentsui`、`com.google.android.packageinstaller`、`com.android.intentresolver`。README 与 architecture 明确把「文件选择器」「系统分享」列为支持界面，旧实现的前缀放行本来覆盖这些包，本次精确化后在 GMS 设备上构成可观测回归。当前声明回归机为魅族 20（无 GMS），未证实受影响，故不定 blocking；spec「风险与回退」已登记「系统界面集合要覆盖实际回归环境」。
- 建议：补齐常见 GMS 变体（至少 `com.google.android.documentsui`；如 agent 需驱动分享/相册选图再补 `com.android.intentresolver`、`com.google.android.packageinstaller`），同步 `tests/unit/test_agent_runtime.py:233` 的精确集用例；若确定只支持 AOSP 包名，则把该限制写进 README/architecture，避免「支持文件选择器」的表述与白名单不一致。

### t008_code_f002 - 新增 input_text 拦截第三次逐字复写阻断记录构造

- 严重度：minor
- 锚点：行为缺陷风险（DRY）：`StepRecord` 的 blocked 构造现在三处同形复写，字段变更需三处同步。
- 位置：`scripts/agent_runtime.py:551-561`（前台拦截）、`610-621`（open_app 拦截）、`623-634`（本轮新增 input_text 拦截）
- 问题：新增块与既有两处结构逐字一致（`step/package/action/description/thought/changed/blocked_reason`），仅取值不同。本文件已 784 行，继续复制会放大后续字段/状态分叉风险（例如新增字段只改一处导致记录不一致）。
- 建议：抽 `_blocked_record(step_index, package, action, decision, reason)` 私有 helper，三处共用；不改变行为。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 本轮新发现：2 条（均 minor，非阻断）。
- 未进表的提示：
    - 文件过大：`scripts/agent_runtime.py` 784 行（手写脚本阈值 400/800），本 task 净增 +33 行；未越 800 行重要阈值，仅提示后续不要再堆逻辑。
    - 圈复杂度：`AgentRuntime.step` 手算 McCabe ≈14（本 task 新增 input_text 分支 +1，含短路 `and`），≥10 建议拆分拦截分支；未达 15，不出 finding。
    - `agent_runtime.execute_action` 对 `input_text` 先 `tap`、后由执行器复核包名（`scripts/agent_runtime.py:310-314`）。当前唯一调用方是 `AgentRuntime.step`，门禁在 `:623` 已先于 `:648` 拦截，无绕过路径；`tests/e2e/e2e_agent.py:40` 的 `execute_action as execute` 导入未被使用（基线已存在，非本 diff 引入）。仅提示，不进 finding。
    - 七视角扫描：安全（包名精确匹配收窄，无注入/敏感信息）、正确性（门禁先于动作）、契约·Breaking（`package_allowed` 语义由前缀改为精确匹配，仅 e2e/运行时内部消费，README 已同步）、性能·资源（每步一次 `dumpsys` 由既有 `current_package` 承担，无新增 N+1）、架构·可维护性（见 f002）、健壮性·可观测（失败 fail-closed，`blocked_reason` 含包名但非敏感）、测试·文档·规格（AC 覆盖见下，README/architecture 已同步）。
    - 验证记录：`pytest tests/unit -q` → 55 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`git status --short -uall` 无未跟踪交付文件；当前 worktree 指纹与 `reviewed_scope` 一致。
- 总体判断：AC-001/AC-002 实现真实完整，无未解决 critical/important，仅 2 条 minor，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:94-96` 改为精确集合匹配，`:549-561` 前台与 `:510-517` `open_app` 共用该判定；`tests/unit/test_agent_runtime.py:233-310` 逐项断言放行系统界面、拒绝 `com.android.systemui.overlay.common`/`com.meizu.flyme.launcher.evil`/`com.aifei.testapp.evil` 等前缀相似包，独立重跑 55 项单测通过。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:623-634` 在 `execute_action`（`:648`，其中 `:311` 才执行前置 tap）之前拦截非测试 App 的 `input_text`；`tests/e2e/e2e_agent.py:178-183` 与 `:335-338` 让 ADB 与 HID 执行器在执行前各自复核当前前台，仅 `TEST_APP` 放行；`tests/unit/test_agent_runtime.py:260-288` 与 `tests/unit/test_e2e_agent.py:70-107` 断言拒绝时无 tap/无发送，独立重跑通过。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T05:34:30+08:00)

- round：2
- reviewed_scope: 419f460e9c54908f

### Findings（本轮）

|编号|严重度|标题|位置|
|---|---|---|---|
|无|-|本轮未发现新 finding|-|

### 前轮 finding 复核

|finding_id|严重度|复核结论|证据|
|---|---|---|---|
|t008_code_f001|minor|已消除|`scripts/agent_runtime.py:77-91` 已补 `com.google.android.documentsui`、`com.google.android.packageinstaller`；`tests/unit/test_agent_runtime.py:233-259` 把两者放进正向精确集，并把 `com.android.systemui.overlay.common`、`com.android.settings.intelligence`、`com.meizu.flyme.launcher.evil` 等前缀相似包放进负向集。f001 建议中「如 agent 需驱动分享再补 `com.android.intentresolver`」是条件项，README 已不再宣称支持系统分享，不构成未闭环。|
|t008_code_f002|minor|已消除|`scripts/agent_runtime.py:521-536` 新增 `_blocked_record`，高风险 decision（`:617`）、open_app（`:623`）、input_text（`:628`）三处共用；字段与旧实现逐字等价（`step/package/action/description/thought/changed/blocked_reason`），未引入行为变化。前台包拦截与高风险界面拦截（`:571-579`、`:589-597`）的 `action="blocked"`/固定 `description` 与决策拦截语义不同，未被强行并入，判断合理。|

### 结论

- 前轮 finding 复核：f001、f002 均已在当前 worktree 消除，无「修不彻底」或「同意撤回」项；修复未引入新的分支/状态不一致。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`scripts/agent_runtime.py` 779 行（手写脚本阈值 400/800，基线 751 行，本 task 净增 +28 行），未越 800 重要阈值；本轮抽出 `_blocked_record` 后比第 1 轮的 784 行下降，不因规模出 finding。`tests/e2e/e2e_agent.py` 584 行（测试阈值 600）未越线。
    - 圈复杂度：`AgentRuntime.step` 手算 McCabe ≈14（含新增 `and` 分支），≥10 仅提示；未达 15，不影响本轮 verdict。
    - 范围外观察：README 括注枚举「桌面、状态栏、文件选择器、权限弹窗、系统设置」未提安装器，而白名单含 `com.android.packageinstaller` / `com.google.android.packageinstaller`（旧前缀放行本已覆盖，非能力扩张）；属文档措辞，不进 finding 表。
    - 基线遗留：`tests/e2e/e2e_agent.py:40` 的 `execute_action as execute` 未被使用，基线已存在，非本 diff 引入。
    - 七视角扫描：安全（包名精确匹配收窄为 fail-closed，无新增注入/敏感信息；输入拦截在 tap 之前）、正确性（`:626-629` 拦截早于 `:643` `execute_action`，后者 `:313` 才执行前置 tap）、契约·Breaking（`package_allowed` 前缀→精确语义变化仅运行时与 e2e 内部消费，README/architecture 已同步）、性能·资源（ADB/HID 各自一次 `current_package()` 原有调用，无新增 IO）、架构·可维护性（f002 已闭环，`input_text_allowed` 命名 predicate 清晰）、健壮性·可观测（拒绝路径 raise/`blocked_reason` 均含包名，非静默吞错，包名非敏感）、测试·文档·规格（AC 见下，文档无过期描述）。
    - 验证记录：`pytest tests/unit -q` → 55 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`git status --short -uall` 仅 review 报告为未跟踪，无隐藏交付文件；重算 worktree 指纹 `419f460e9c54908f` 与本轮 `reviewed_scope` 一致。
- 总体判断：AC-001/AC-002 实现与前置拦截真实完整，无未解决 critical/important，本轮 0 finding，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`scripts/agent_runtime.py:77-98` 用精确集合放行测试 App 与系统界面，`:568-580` 前台与 `:512-519` `open_app` 共用判定；`tests/unit/test_agent_runtime.py:233-259` 断言精确放行集并拒绝 `com.android.systemui.overlay.common` 等前缀相似包，`:312-331` 断言前缀相似 `open_app` 被 `blocked_package` 拦截且无执行器调用；独立重跑 55 项单测通过。
- AC-002：TICK-VALID，re_verified。`scripts/agent_runtime.py:626-629` 在 `execute_action`（`:643`，其中 `:313` 才执行前置 tap）之前拦截系统界面的 `input_text`，`tests/unit/test_agent_runtime.py:262-280` 断言 `actuator.calls == []`；`tests/e2e/e2e_agent.py:181-183` 与 `:336-338` 让 ADB 与 HID 各自复核当前前台，`tests/unit/test_e2e_agent.py:70-112` 断言拒绝时无 shell/桥调用、放行时只对测试 App 发送。

coverage = 2 / 2

verdict: PASS
