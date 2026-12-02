# Task review t016（reviewer_focus: 测试）

- task：`t016_relative_hid_agent_support`
- spec：`docs/tasks/t016_relative_hid_agent_support/task.md`
- diff_anchor：`9d240e6b99f1ef2746c8a1b2a868461e73b08c5a`
- target：`git diff 9d240e6b99f1ef2746c8a1b2a868461e73b08c5a`
- round：1
- reviewed_at：2026-12-02T10:49:00+08:00

## Findings

### t016_test_f001 - 相对模式的“明确提示”只锁定了模式名，未锁定可执行指引

- 严重度：minor
- 锚点：AC-001（调用方收到明确提示）
- 位置：`tests/unit/test_e2e_agent.py:418`
- 问题：`pytest.raises(E2EError, match="相对模式")` 只验证错误文案含“相对模式”。实现中真正可执行的部分是“绝对鼠标构建（USE_ABS_MOUSE=1）”和“请使用 hid_client 手动命令”（`tests/e2e/e2e_agent.py:370-372`）。文案若退化为“相对模式不支持”，测试仍绿，AC-001 要求的“明确提示”未被固定。
- 建议：match 同时覆盖指引关键词（如 `match="相对模式.*绝对|USE_ABS_MOUSE"`），或对 `str(error.value)` 断言含“绝对构建”。零手势断言保留。

### t016_test_f002 - AC-002 的文档一致性与“全部 AC 可自动测试”声明无自动验证

- 严重度：minor
- 锚点：AC-002（手动相对操作的说明与编排限制一致）
- 位置：`README.md:136`、`src/firmware/hid_bridge/README.md:82`；对照 `tests/unit/test_e2e_agent.py:399`
- 问题：abs 手势转发有单测，但“rel 构建不提供 tap/hold/swipe 编排、手动 move/scroll 仍可用”这段文档与固件 `#if USE_ABS_MOUSE`（`src/firmware/hid_bridge/hid_bridge.ino:204-261`）的一致性无自动测试。`task.md` 可测试性声明写“全部 AC 可自动测试”，测试策略写“核对 README”；若核对靠人审，则与声明不一致，若预期自动则缺失。仓库已有同类先例 `tests/unit/test_firmware_scroll.py:137` 的 `test_readme_documents_the_scroll_support_matrix`。
- 建议：参照 t015 增加 README 断言（固件 README 含 rel 不编译 tap/hold/swipe 及 `status.mode` 说明），或在 `task.md` 把该子句标为人工验证而非自动测试。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 改测方向复核：无“迁就实现”的改测。`tests/unit/test_e2e_agent.py:103`、`:115` 仅新增构造参数 `mode="abs"`，原断言（`bridge.type_text` 调用/未调用、`bridge.send` 未调用、`adb._send_testapp_text` 未调用）逐条保留；被测量是 `input_text` 的包名门禁，与固件模式正交，显式传 mode 未削弱原断言。
- 本轮新发现：2 条（均 minor）。
- 未进表的提示：
    - `execute_goal` 中 `HidGestures(adb, bridge)` 的装配（`tests/e2e/e2e_agent.py:558`）无单测；若该行被改回 adb 执行器，现有用例仍绿。属可选覆盖扩展，核心判断逻辑已由构造函数用例覆盖。
    - 错误路径下 `bridge.close()` 不在 finally 内（`tests/e2e/e2e_agent.py:557-558`），rel 失败会留下已连接 socket；属实现层观察，交 code reviewer。
    - 已独立 mutation：移除 rel 守卫、吞掉状态读取错误、long_press 改 click/swipe 改固定时长、未知模式放行为 abs，均使对应用例判红；239 项单测全绿（`pytest tests/unit -q`）。
- 总体判断：无 critical / important，测试触达生产逻辑且对 rel、未知模式、状态探测失败有红敏感断言，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:414` 断言 rel 构造抛“相对模式”且 tap/hold/swipe/send 均未调用；mutation 移除守卫后该用例判红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:399` 断言 abs 下 tap/hold/swipe 分别以 `(250,500)`、`(250,500,650)`、`(100,200,800,900,450)` 转发且 status 只查一次；`README.md:136`、`src/firmware/hid_bridge/README.md:82` 的 rel 限制与固件 `#if USE_ABS_MOUSE` 一致。

coverage = 2 / 2

reviewed_scope: 1552fe950781e2e4

verdict: PASS

## Round 2 (2026-12-02T10:55:58+08:00)

### t016_test_f003 - 文档一致性断言只锁定「不适合编排/err unknown command」前缀，文档被改成「rel 支持 tap/hold/swipe」仍绿

- 严重度：minor
- 锚点：AC-002（手动相对操作的说明与编排限制一致）
- 位置：`tests/unit/test_e2e_agent.py:465-471`（`test_mode_compatibility_is_documented_in_readmes_and_architecture`）
- 问题：新测试只断言 `"相对构建不适合编排"`、`"err unknown command"`、`"vertical-only"`、`"status.mode"`，没有锁定“rel 构建不编译 tap/hold/swipe”这条与固件 `#if USE_ABS_MOUSE` 直接对应的限制。仓库外副本 mutation 验证 `README.md:136` 的 `它不编译 tap/hold/swipe` 改成 `它编译 tap/hold/swipe`、`src/firmware/hid_bridge/README.md:82` 的 `omits tap/hold/swipe` 改成 `supports tap/hold/swipe` 后，该用例仍 `1 passed`；此时两份文档与固件行为、执行器守卫相互矛盾，而 AC-002 的文档一致性仍显示为通过。
- 建议：把限制子句本身纳入断言，例如 README 断言包含「不编译 tap/hold/swipe」，固件 README 断言包含「omits tap/hold/swipe」（或用正则同时排除 supports）；保留现有断言。

## 结论（Round 2）

- 前轮 finding 复核：
    - `t016_test_f001`：已消除。`tests/unit/test_e2e_agent.py:423-424` 现断言错误文案含 `USE_ABS_MOUSE=1` 与 `hid_client`；仓库外副本分别删除 `USE_ABS_MOUSE=1`、删除 `hid_client` 均使 `test_hid_gestures_relative_mode_fails_before_any_gesture` 判红（`1 failed`），零手势断言保留。
    - `t016_test_f002`：已消除（残留子句级缺口另记 `t016_test_f003`）。`tests/unit/test_e2e_agent.py:457-471` 新增三份文档断言；在仓库外副本分别回退 `README.md`、`src/firmware/hid_bridge/README.md`、`docs/blueprint/architecture.md` 的模式说明，该用例均判红，断言非恒真。
- 改测方向复核：无「迁就实现」的改测。`tests/unit/test_e2e_agent.py:98`、`:112` 仅新增 `bridge.status.return_value = {"mode": "abs"}` 以适配构造函数新增的模式探测，原有 `bridge.type_text` / `bridge.send` / `_send_testapp_text` 断言逐条保留；`test_e2e_agent.py` 相对 anchor 只有新增行，无删除或反转的既有断言。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - mock e2e 路径已恢复：仓库外直接运行 `MockBridge(adb).run("status")` 得 `mode: abs`，再喂给 `hid_firmware_mode` 返回 `abs`，接缝闭合；`tests/e2e/mock_hid_bridge.py:121` 未破坏 `screen` 字段。
    - `README.md:109-116` 的 mock 段落仍未写明 mock 上报 `abs`（前轮 code axis 的建议项，未实现）；不影响 AC，属文档可选补充。
    - 前轮已提示的 `execute_goal` 中 `HidGestures` 装配无单测仍在，属可选覆盖扩展。
    - 验证：`pytest tests/unit -q` = 243 passed；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；8 项仓库外 mutation（mock 缺 mode、去错误包装、去 rel 守卫、删文案指引、未知模式放行、回退三处文档）全部判红。
- 总体判断：前轮 2 条 minor 已实质闭环，mock e2e 入口恢复，新发现仅 1 条不阻断的文档断言收紧项，PASS。
- 系统性 follow-up：无。

### AC 复验方式（Round 2）

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:416-428` 构造 `HidGestures` 即抛「相对模式」且断言 `USE_ABS_MOUSE=1`、`hid_client`、tap/hold/swipe/send 零调用；`:431-442` 覆盖空字典、未知值、None；`:445-454` 覆盖 `BridgeError`/超时/坏 JSON 的包装；仓库外移除 rel 守卫、放行未知模式、去错误包装均判红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:401-413` 在 abs 下断言 tap/hold/swipe 原样下发 `(250,500)`、`(250,500,650)`、`(100,200,800,900,450)` 且 status 只查一次；`:457-471` 断言 README、固件 README、architecture 的模式兼容说明，回退任一处即判红；`tests/unit/test_e2e_agent.py:474-483` 锁定 mock `status` 上报 `abs`，与 `tests/e2e/mock_hid_bridge.py:121` 一致。

coverage = 2 / 2

reviewed_scope: 0edfbaaf21a5f0a9

verdict: PASS

## Round 3 (2026-12-02T11:02:03+08:00)

### t016_test_f004 - 固件 README 的「omits tap/hold/swipe」子句仍未锁定，翻转为 supports 仍绿（f003 残留）

- 严重度：minor
- 锚点：AC-002（手动相对操作的说明与编排限制一致）
- 位置：`tests/unit/test_e2e_agent.py:468-471`（`test_mode_compatibility_is_documented_in_readmes_and_architecture`）；对照 `src/firmware/hid_bridge/README.md:82`
- 问题：本轮新增断言锁住了固件 README 同段的后半句「refuses to run gestures against a rel build」与「err unknown command」，但 f003 点名的前半句「omits tap/hold/swipe」仍未进入断言。仓库外副本把该子句改成「supports tap/hold/swipe」（其余文本不动）后，该用例仍 `1 passed`。此时该段变成「rel 构建支持 tap/hold/swipe」+「这些命令返回 err unknown command」，文档自相矛盾，也与固件 `#if USE_ABS_MOUSE`（`src/firmware/hid_bridge/hid_bridge.ino:204-263`）实际不编译这三个命令矛盾，而 AC-002 的文档一致性检查显示通过。
- 建议：补一条断言，要求固件 README 含「omits tap/hold/swipe」（或断言该段不含「supports tap/hold/swipe」），与 README 侧已锁的「不编译 tap/hold/swipe」对齐；保留现有断言。

## 结论（Round 3）

- 前轮 finding 复核：
    - `t016_test_f001`：已消除。`tests/unit/test_e2e_agent.py:420-424` 断言异常文案含 `相对模式`、`USE_ABS_MOUSE=1`、`hid_client`，零手势断言（`:425-428`）保留；仓库外副本删除 `USE_ABS_MOUSE=1` / `hid_client` 均判红（m9）。
    - `t016_test_f002`：已消除。`tests/unit/test_e2e_agent.py:457-474` 三份文档断言在仓库外副本分别翻转 README 子句、architecture 的 rel 行、architecture 的未知模式行后均判红（m1/m3/m4），非恒真。
    - `t016_test_f003`：**部分闭环**。README.md 侧已锁（`tests/unit/test_e2e_agent.py:467`，翻转 `不编译` 判红 m1）；固件 README 侧未锁（`omits`→`supports` 仍绿 m2），残留转为 `t016_test_f004`。
- 改测方向复核：无「迁就实现」的改测。相对 anchor 的测试改动只有新增；既有 `test_hid_input_text_rejected_on_system_ui_before_sending` / `test_hid_input_text_allowed_on_test_app` 仅补 `bridge.status.return_value = {"mode": "abs"}` 以适配构造函数新增的模式探测（`:101`、`:115`），原 `type_text` / `send` / `_send_testapp_text` 断言逐条保留，无删除、无反转。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 文档断言使用整句精确子串（「它不编译 tap/hold/swipe」、「rel 在发出任何手势前失败并提示改用绝对构建」），文案正常润色会误挤红；属可接受的 brittle（偏向「宁红不假绿」），只作提示。
    - `execute_goal` 中 `HidGestures(adb, bridge)` 的装配（`tests/e2e/e2e_agent.py:559`）仍无单测，前轮已提示，属可选覆盖扩展。
    - 本轮验证：`pytest tests/unit -q` = 245 passed；仓库外副本 9 项 mutation —— README 翻转子句、architecture rel 行、architecture 未知模式行、mock 去 `mode`、去 rel 守卫、未知模式放行、非字符串 mode 放行、错误文案退化，全部判红（8/9）；固件 README `omits`→`supports` 仍绿（1/9，记 f004）。
- 总体判断：f003 仅在固件 README 子句上残留 1 条 minor，无 critical / important，AC-001 / AC-002 的测试触达生产逻辑且对 rel、未知模式、非字符串 mode、文档退化有红敏感断言，PASS。
- 系统性 follow-up：无。

### AC 复验方式（Round 3）

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:416-428` 构造 `HidGestures` 即抛「相对模式」并断言 `USE_ABS_MOUSE=1`、`hid_client` 与 tap/hold/swipe/send 零调用；`:431-442` 覆盖空字典、未知值、None、非字符串；`:445-454` 覆盖 `BridgeError`/超时/坏 JSON 的包装；仓库外去 rel 守卫、放行未知模式、放行非字符串、错误文案退化均判红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:401-413` 在 abs 下断言 tap/hold/swipe 原样下发 `(250,500)`、`(250,500,650)`、`(100,200,800,900,450)` 且 status 只查一次；`:457-474` 断言 README、固件 README、architecture 的模式兼容说明，回退任一处即判红（固件 README `omits` 子句残留见 f004）；`:477-486` 锁定 mock `status` 上报 `abs`，与 `tests/e2e/mock_hid_bridge.py:121` 一致。

coverage = 2 / 2

reviewed_scope: 693f7d0516591f9c

verdict: PASS

## Round 4 (2026-12-02T11:08:37+08:00)

本轮无新增 finding。

## 结论（Round 4）

- 前轮 finding 复核：
    - `t016_test_f001`：已消除（保持）。`tests/unit/test_e2e_agent.py:420-424` 仍断言异常文案含「相对模式」、`USE_ABS_MOUSE=1`、`hid_client`，`:425-428` 零手势断言保留；本轮仓库外副本分别删除 `USE_ABS_MOUSE=1`、删除 `hid_client` 均判红（m11/m12）。
    - `t016_test_f002`：已消除（保持）。`tests/unit/test_e2e_agent.py:457-475` 三份文档断言；仓库外副本删除固件 README 整段限制（m2）、翻转 README「不编译」（m3）、删除 architecture rel 行（m4）、删除 architecture 未知模式句（m5）全部判红，断言非恒真。
    - `t016_test_f003`：已消除。README 侧子句仍由 `tests/unit/test_e2e_agent.py:467` 锁定（m3 判红），无回退。
    - `t016_test_f004`：**已消除**。`tests/unit/test_e2e_agent.py:469` 新增对固件 README 的 `omits tap/hold/swipe` 断言；仓库外副本把 `src/firmware/hid_bridge/README.md:82` 的 `omits` 翻转为 `supports` 后该用例判红（m1：`1 failed, 44 passed`）。`grep` 确认 `omits` 在仓库文档中仅此一处，断言无法被别处文本顺带满足。
- 改测方向复核：无「迁就实现」的改测。相对 anchor 的测试改动仍是纯新增 `tests/unit/test_e2e_agent.py:395-487`；既有用例只在 `:101`、`:115` 补 `bridge.status.return_value = {"mode": "abs"}` 以适配构造函数新增模式探测，`type_text` / `send` / `_send_testapp_text` 断言逐条保留。`git diff` 中测试相关删除行仅 3 行（import 改 BridgeError、HID 启动打印加模式、mock status 加 `mode` 字段），无删测试、无删/反转断言、无 `.skip` / `.only` / `xfail` / `type: ignore`。
- 本轮新发现：0 条。
- 未进表的提示：
    - 本轮验证：`pytest tests/unit -q` = 245 passed，`-rs` 无 skip；仓库外副本 16 项 mutation，15 项判红，1 项（`swipe` 的 `duration` 换成同值 450）为等价变异体——改用默认值 350 替换后判红，非覆盖缺口。
    - `execute_goal` 中 `HidGestures(adb, bridge)` 装配（`tests/e2e/e2e_agent.py:559`）仍无单测，前轮已提示，属可选覆盖扩展；错误提示最终经 `main()` 的 `except E2EError` 打到 stderr（`:660-661`），AC-001「调用方收到明确提示」的通路成立，但该装配未进自动测试。
    - 文档断言仍用整句精确子串，文案润色会误挤红；属可接受 brittle（宁红不假绿）。
    - `task.py review-status` 的 `review_scope=stale` / `round=3` 为本轮报告写入前的状态，与注入指纹一致；本轮 reviewed_scope 已重算为当前工作区值。
- 总体判断：f001-f004 全部闭环，三处文档断言（README、固件 README、architecture）与 mock `status.mode`、rel 守卫、未知模式、状态探测失败、abs 手势转发均有红敏感断言，无 critical / important，PASS。
- 系统性 follow-up：无。

### AC 复验方式（Round 4）

- AC-001：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:416-428` 构造 `HidGestures` 即抛「相对模式」并断言 `USE_ABS_MOUSE=1`、`hid_client` 与 tap/hold/swipe/send 零调用；`:431-442` 覆盖空字典、未知值、None、非字符串；`:445-454` 覆盖 `BridgeError`/超时/坏 JSON 的包装；仓库外去 rel 守卫（m7）、未知模式放行为 abs（m8）、非字符串 mode 放行（m9）、去错误包装（m10）、错误文案退化（m11/m12）全部判红。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:401-413` 在 abs 下断言 tap/hold/swipe 原样下发 `(250,500)`、`(250,500,650)`、`(100,200,800,900,450)`、status 只查一次；坐标交换（m15）、hold 时长（m13）、swipe 时长改默认值均判红；`:457-475` 锁住 README「不编译 tap/hold/swipe」、固件 README「omits tap/hold/swipe」（f004）、architecture rel 与未知模式说明，回退任一处即判红（m1-m5）；`:478-487` 锁定 mock `status` 上报 `abs`（m6 判红）。

coverage = 2 / 2

reviewed_scope: 47f94e18d05c13cb

verdict: PASS
