# Task review t016（reviewer_focus: 代码）

- task：`t016_relative_hid_agent_support`
- spec：`docs/tasks/t016_relative_hid_agent_support/task.md`
- diff_anchor：`9d240e6b99f1ef2746c8a1b2a868461e73b08c5a`
- target：`git diff 9d240e6b99f1ef2746c8a1b2a868461e73b08c5a`
- round：1
- reviewed_at：2026-12-02T10:49:43+08:00

reviewed_scope: 1552fe950781e2e4

## Findings

### t016_code_f001 - 模拟桥 status 不含 mode，README 文档化的无 ESP32 实机 e2e 路径启动即失败

- 严重度：important
- 锚点：行为缺陷——新契约要求 `status.mode ∈ {abs, rel}`，但仓库内被 README 指定为 HID 替身的 `mock_hid_bridge` 不返回 `mode`，绝对路径的编排（AC-002 所依赖的 tap/长按/swipe 链路）在替身上 0 步即报错；相关文档与实现不一致。
- 位置：`tests/e2e/mock_hid_bridge.py:119-121`（`status` 分支只返回 `{"mock": true, "screen": ...}`），消费方 `tests/e2e/e2e_agent.py:353-361`；文档 `README.md:112-113`
- 问题：`README.md:109-116` 明确给出 `python3 tests/e2e/mock_hid_bridge.py --port 7203 --token test-token &` 后接 `e2e_agent.py run --executor hid` 的流程，`tests/e2e/run_regression.py:178` 也默认 `--executor hid`。本次改动让 `HidGestures` 构造时必须从 `status.mode` 读到 `abs`，而 mock 的 status 回复为 `ok {"mock": true, "screen": "1080x2400"}`。用替身复现（未改任何文件）：`MockBridge.run("status")` → `ok {"mock": true, ...}` → `hid_firmware_mode` 抛 `E2EError: HID 固件模式无法识别: {'mock': True, 'screen': '1080x2400'}`。结果是文档里唯一不接 ESP32 实机的编排入口（仍需 Android 设备与 WorkBuddy）在连接后立即失败，`run_regression.py` 的多场景回归同样每个场景都记 error。
- 建议：在 `MockBridge.run("status")` 的 JSON 中加入 `"mode": "abs"`（若要继续覆盖 rel 分支，可做成 `--mode` 参数）；并在 README 的 mock 段落补一句 mock 上报 `abs`。这是最小修复，不需要改固件或回退启动校验。

### t016_code_f002 - status 读取的网络/JSON 异常未包装为 E2EError，超时场景输出 traceback

- 严重度：minor
- 锚点：行为缺陷——`hid_firmware_mode` 只捕获 `BridgeError`，固件无响应（读超时）或返回非 JSON 时抛未包装的 `OSError` / `ValueError`，`main()` 只捕获 `E2EError`，用户看到 Python traceback 而不是「HID 固件模式」提示。
- 位置：`tests/e2e/e2e_agent.py:354-357`；异常来源 `scripts/hid_client.py:113-115`（`send()` 内的 `sendall` / `readline` 可抛 `socket.timeout`，`json.loads` 可抛 `ValueError`）；未捕获点 `tests/e2e/e2e_agent.py:660`
- 问题：`HidBridge.status()` 只有协议层错误（对端断开、`err` 回复等）会转成 `BridgeError`；TCP 已建连但固件卡死超过 `timeout=8` 秒时抛 `TimeoutError`（`OSError` 子类），固件回复畸形 JSON 时抛 `json.JSONDecodeError`（`ValueError`）。两者都会穿透 `except BridgeError`。这与实施笔记「状态读取失败也给出明确错误」不完全一致，也与新增用例 `test_hid_gestures_reports_status_query_failure` 只覆盖 `BridgeError` 的证据面不符。定为 minor 而非 important：主路径（rel/未知模式）已覆盖，且未包装的 `OSError` 与既有 `bridge.connect()` 行为同源。
- 建议：`except (BridgeError, OSError, ValueError) as error:`，或在 `HidBridge.status()` 内统一转换；测试补一条超时/非 JSON 用例（测试层由 test reviewer 复核）。

### t016_code_f003 - `HidGestures(mode=...)` 是可绕过固件探测的公开测试缝

- 严重度：minor
- 锚点：行为缺陷/可维护性——构造参数 `mode` 一旦由调用方传入，就完全跳过 `status.mode` 探测，AC-001 的「开始手势前判断固件模式」防线只对默认路径成立；现有单测已示范用 `mode="abs"` 绕过。
- 位置：`tests/e2e/e2e_agent.py:365-368`；绕过实例 `tests/unit/test_e2e_agent.py:103,115`
- 问题：`self.mode = hid_firmware_mode(bridge) if mode is None else mode` 使 `mode` 成为纯测试注入点，但它位于生产类签名上，且不对「调用方声称 abs」做任何复核。未来任何生产调用点（例如回归脚本里为了省一次 status 往返）传入 `mode="abs"` 时，rel 固件会在第一个 `tap` 上收到 `err unknown command`，AC-001 的提前失败承诺失效。当前仓库只有 `execute_goal` 一个生产调用点且不传该参数，故不构成现实缺陷，仅记 design 风险。
- 建议：改成 keyword-only 且命名表明测试用途（如 `_mode`），或让测试的 `Mock.status()` 直接返回 `{"mode": "abs"}`，删掉注入参数。

### t016_code_f004 - 固件 README 新句称两构建都可用 scroll，与同文件的滚动支持矩阵冲突

- 严重度：minor
- 锚点：文档与实现不一致——新句「Manual `move`/`scroll` remain available in both builds」与同文件表格「absolute 构建水平滚动返回 `err scroll horizontal unsupported in absolute mode`」相矛盾。
- 位置：`src/firmware/hid_bridge/README.md:82`，矩阵 `src/firmware/hid_bridge/README.md:70-72`；同一措辞也出现在 `README.md:136`（「手动 `move`/`scroll` 仍可用」）
- 问题：绝对构建下 `scroll V H` 只要 `H != 0` 就整体失败（`src/firmware/hid_bridge/hid_bridge.ino:318-321`），因此「scroll 在两构建都可用」对绝对构建只对垂直分量成立。读者可能据此以为绝对构建可手动水平滚动，进而误判 t015 的拒绝行为是回归。
- 建议：改为「vertical `scroll` remains available in both builds; horizontal `scroll` only in the relative build」或直接引用上方矩阵。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 本轮新发现：4 条（important 1 / minor 3）。
- 未进表的提示：
    - 文件过大：`tests/e2e/e2e_agent.py` 667 行（测试源码阈值 ≥600 记 minor 建议拆分；本 task 净 +17 行），未作为 finding 计入。
    - 圈复杂度：新增 `hid_firmware_mode`（≈4）、`HidGestures.__init__`（≈3）均低于提示阈值；`execute_goal` 为既有长函数，本 task 只增 2 行，未新增分支层级。
    - 范围外观察：`execute_goal` 在 `try/finally` 之前建连并构造执行器，模式拒绝时 `bridge.close()` 不执行；CPython 出栈后由析构立即释放，且既有 `tests/e2e` 资源所有权问题已登记 `t027`，不重复报告。
- 总体判断：AC 实现与测试支撑真实，但新契约打断了 README 文档化的 mock e2e 入口，属可观测回归，需修复后重审。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:353-373` 在构造执行器时查询 `status.mode`，非 `abs`（含 `rel`、缺失/非字典/未知值）在零手势前抛 `E2EError`；`tests/unit/test_e2e_agent.py:414-447` 覆盖 rel/未知/None/读取失败，且断言 `tap`/`hold`/`swipe`/`send` 均未调用；实跑 `pytest tests/unit -q` = 239 passed。
- AC-002：TICK-VALID，re_verified。绝对模式路径未改，`tests/unit/test_e2e_agent.py:399-412` 以 `status={"mode":"abs"}` 断言 `tap`/`hold`/`swipe` 原样下发；`README.md:136`、`src/firmware/hid_bridge/README.md:82`、`docs/blueprint/architecture.md:37` 均写明相对构建不支持编排手势、手动命令仍可用。mock 入口回归另记 f001，不影响绝对固件路径本身。

coverage = 2/2

verdict: FAIL

## Round 2 (2026-12-02T10:55:39+08:00)

reviewed_scope: 0edfbaaf21a5f0a9

### Findings

#### t016_code_f005 - `status.mode` 非字符串时抛未捕获 TypeError，畸形状态仍以 traceback 失败

- 严重度：minor
- 锚点：行为缺陷——`status.get("mode")` 返回 list/dict（JSON 合法但模式值畸形）时，`mode not in {"abs", "rel"}` 对不可哈希对象抛 `TypeError`，`main()` 只捕获 `E2EError`，用户看到 traceback 而非「HID 固件模式无法识别」提示，恰是 f002 想覆盖的畸形状态分支。
- 位置：`tests/e2e/e2e_agent.py:359`（`if mode not in {"abs", "rel"}:`），取值处 `tests/e2e/e2e_agent.py:358`
- 问题：复现（未改任何文件）：`bridge.status()` 返回 `{"mode": ["abs"]}`，`HidGestures(Adb(), bridge)` → `TypeError: cannot use 'list' as a set element (unhashable type: 'list')`；`{"mode": {"a": 1}}` 同理。非字符串 mode 只来自固件/代理异常输出，概率低，故 minor；但「状态读取失败给出明确错误」的承诺在该分支不成立。
- 建议：`if not isinstance(mode, str) or mode not in {"abs", "rel"}:` 再抛 `E2EError`。

#### t016_code_f006 - architecture.md 称未知模式也「提示改用绝对构建」，实际只报「无法识别」

- 严重度：minor
- 锚点：文档与实现不一致——新增句把 `rel` 与未知模式的提示合并描述，未知模式分支没有该提示。
- 位置：`docs/blueprint/architecture.md:37`；实现 `tests/e2e/e2e_agent.py:359-360`
- 问题：`rel` 分支报「HID 固件为相对模式（rel）……绝对鼠标构建（USE_ABS_MOUSE=1）」；未知模式分支报「HID 固件模式无法识别: {...}」，不含「改用绝对构建」。按文档排查未知模式会期待一个不存在的指引。
- 建议：改为「`rel` 模式失败并提示改用绝对构建；未知模式同样在零手势下报错」。

### 结论

- 前轮 finding 复核：
    - t016_code_f001（important，mock status 缺 `mode`）：已消除。`tests/e2e/mock_hid_bridge.py:121` 返回 `{"mock": true, "screen": ..., "mode": "abs"}`；实起 mock 服务经真实 socket 复验 `status` → `{'mock': True, 'screen': '1080x2400', 'mode': 'abs'}`，`HidGestures` 构造成功且 `mode == "abs"`，README:112-116 文档化的 mock e2e 启动路径恢复；新增 `test_mock_bridge_status_reports_absolute_mode` 锁定。
    - t016_code_f002（minor，状态读取异常未包装）：已消除。`tests/e2e/e2e_agent.py:356` 捕获 `BridgeError`/`OSError`/`ValueError`；真实 socket 复验非 JSON 状态 → `AgentRuntimeError 无法读取 HID 固件模式: ...`，`{"mock": true}` → `HID 固件模式无法识别`；超时属 `OSError` 子类，单测参数化覆盖。仅剩 f005 的不可哈希值边角，另记。
    - t016_code_f003（minor，`mode` 参数可绕过探测）：已消除。`HidGestures.__init__(self, adb, bridge)` 无 `mode` 参数，构造即探测；`grep` 确认生产调用点仅 `tests/e2e/e2e_agent.py:558`，单测改为 `bridge.status.return_value` 注入。
    - t016_code_f004（minor，固件 README scroll 说明冲突）：已消除。`src/firmware/hid_bridge/README.md:82` 改为「Manual `move` remains available in both builds; `scroll` follows the support matrix above (absolute builds are vertical-only)」，与同文件支持矩阵及 `hid_bridge.ino` 行为一致；`README.md:136` 的「手动 `move`/`scroll` 仍可用」整句主语是相对构建（相对构建两轴均可），不再构成冲突。
- 本轮新发现：2 条（minor 2）。
- 未进表的提示：
    - 文件过大：`tests/e2e/e2e_agent.py` 667 行（测试源码阈值 ≥600，本 task 累计净 +19），建议后续拆分；与 Round 1 同一项，未作为 finding。
    - 圈复杂度：新增 `hid_firmware_mode` ≈5、`HidGestures.__init__` ≈4，均低于阈值。
    - 范围外观察：`tests/unit/test_e2e_agent.py` 新增 `test_mode_compatibility_is_documented_in_readmes_and_architecture` 把单测逐字绑定 README/架构措辞，改文案即失败，属测试轴的脆弱断言，本报告不重复计入；`rel` 拒绝时 `bridge.close()` 不在 try/finally 内，归既有 `t027`。
- 总体判断：前轮 1 条 important 与 3 条 minor 均已真实修复，mock 入口与真实 socket 路径经实测恢复；本轮仅 2 条 minor，无 blocking。
- 系统性 follow-up：无（rel 拒绝时的资源释放已登记 `t027`）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:353-373` 在构造执行器时读取 `status.mode`，`rel`/缺失/非字典/未知字符串均在发出任何手势前抛 `E2EError`；`tests/unit/test_e2e_agent.py:416-455` 断言 rel 与未知模式下 `tap`/`hold`/`swipe`/`send` 零调用，实跑 `pytest tests/unit -q` = 243 passed；真实 socket 复验 rel 固件返回含 `USE_ABS_MOUSE=1` 与 `hid_client` 的明确提示。
- AC-002：TICK-VALID，re_verified。绝对模式路径未改，`tests/unit/test_e2e_agent.py:401-414` 断言 `bridge.tap/hold/swipe` 原样转发且 `status` 仅探测一次；`README.md:136`、`src/firmware/hid_bridge/README.md:82`、`docs/blueprint/architecture.md:37` 与实现一致（仅 f006 的未知模式措辞偏差与 `hid_bridge.ino` 无关）。

coverage = 2/2

verdict: PASS

## Round 3 (2026-12-02T10:59:51+08:00)

reviewed_scope: 693f7d0516591f9c

### Findings

本轮零 finding。

### 结论

- 前轮 finding 复核：
    - t016_code_f005（minor，非字符串 `mode` 触发未捕获 `TypeError`）：已消除。`tests/e2e/e2e_agent.py:359` 为 `if not isinstance(mode, str) or mode not in {"abs", "rel"}`，短路顺序保证 list/dict 值走 `E2EError` 而非集合哈希；`tests/unit/test_e2e_agent.py:431-445` 参数化覆盖 `{"mode": ["abs"]}`、`{"mode": {"x": 1}}`，实跑 `pytest tests/unit -q` = 245 passed，确认不再 `TypeError`。
    - t016_code_f006（minor，架构文档混淆 `rel` 与未知模式）：已消除。`docs/blueprint/architecture.md:37` 明确「`rel` 在发出任何手势前失败并提示改用绝对构建；未知模式直接报错拒绝启动」，与 `tests/e2e/e2e_agent.py:368-373`（`rel` 提示 `USE_ABS_MOUSE=1`/`hid_client`）及 `:360`（未知模式报「无法识别」）两个分支一一对应。
    - Round 1/2 的 f001-f004 已在前轮闭环，本轮 diff 无回归。
    - 测试轴 `t016_test_f003` 属并行 test 报告范围，本报告不重复判定；本轮 diff 中 `tests/unit/test_e2e_agent.py:461-475` 的文档断言已锁定「不编译 `tap`/`hold`/`swipe`」「refuses to run gestures against a `rel` build」「未知模式直接拒绝」等限制子句，与实现行为不冲突。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`tests/e2e/e2e_agent.py` 667 行（测试源码阈值 ≥600 建议拆分；本轮未净增），延续 Round 1/2 提示，不作为 finding。
    - 圈复杂度：`hid_firmware_mode` ≈5、`HidGestures.__init__` ≈4，均低于提示阈值。
    - 范围外观察：`rel` 拒绝发生在 `execute_goal` 的 `try/finally` 之前，`bridge.close()` 不执行；既有 `t027`（编排启动与清理的资源所有权）已登记，不重复报告。
- 总体判断：前轮两条 minor 均已真实修复且未引入新问题，实现与文档一致，无 blocking。
- 系统性 follow-up：无（启动期资源释放归既有 `t027`）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:353-362` 读取 `status.mode` 并仅接受 `abs`/`rel`，非字符串/未知/缺失/非字典状态统一抛 `E2EError`；`HidGestures.__init__` 在发出任何手势前对 `rel` 抛错（`:368-373`），`tests/unit/test_e2e_agent.py:416-429` 断言 `tap`/`hold`/`swipe`/`send` 零调用，`:431-458` 覆盖 list/dict 与状态读取失败，实跑 `pytest tests/unit -q` = 245 passed。
- AC-002：TICK-VALID，re_verified。绝对模式路径未改，`tests/unit/test_e2e_agent.py:401-413` 断言 `status` 仅探测一次且 `tap`/`hold`/`swipe` 原样转发；`README.md:136`、`src/firmware/hid_bridge/README.md:82`、`docs/blueprint/architecture.md:37` 与固件行为一致（`src/firmware/hid_bridge/hid_bridge.ino:204-263` 仅在绝对构建编译 tap/hold/swipe，相对构建落 `:340-341` default 返回 `err unknown command`；scroll 支持矩阵与 `:319-325` 一致）。

coverage = 2/2

verdict: PASS

## Round 4 (2026-12-02T11:06:59+08:00)

reviewed_scope: 47f94e18d05c13cb

### Findings

本轮零 finding。

### 结论

- 前轮 finding 复核（以 diff 与实跑为准，不采信处置表）：
    - t016_code_f001（important，mock status 缺 `mode`）：已消除。`tests/e2e/mock_hid_bridge.py:121` 仍返回 `"mode": "abs"`，`tests/unit/test_e2e_agent.py:479-487` 的 `test_mock_bridge_status_reports_absolute_mode` 实跑通过；`HidGestures` 在 `tests/e2e/e2e_agent.py:558` 的生产构造点经真实 socket 复验可成功进入 `abs` 路径。
    - t016_code_f002（minor，状态读取异常未包装）：已消除。`tests/e2e/e2e_agent.py:355` 捕获 `BridgeError`/`OSError`/`ValueError`；本轮真实 socket 复验异常分支均转成 `E2EError`，无裸 traceback。
    - t016_code_f003（minor，`mode` 注入可绕过探测）：已消除。`HidGestures.__init__(self, adb, bridge)` 无 `mode` 参数，`grep` 确认生产调用点只有 `tests/e2e/e2e_agent.py:558`。
    - t016_code_f004（minor，固件 README scroll 措辞冲突）：已消除。`src/firmware/hid_bridge/README.md:82` 为「Manual `move` remains available in both builds; `scroll` follows the support matrix above (absolute builds are vertical-only)」，与同文件支持矩阵 `:70-76` 及 `hid_bridge.ino:319-325` 一致。
    - t016_code_f005（minor，非字符串 `mode` 触发 `TypeError`）：已消除。`tests/e2e/e2e_agent.py:359` 的 `not isinstance(mode, str) or ...` 短路先行；`tests/unit/test_e2e_agent.py:431-445` 覆盖 `{"mode": ["abs"]}`、`{"mode": {"x": 1}}`，实跑通过。
    - t016_code_f006（minor，architecture 混淆 `rel` 与未知模式）：已消除。`docs/blueprint/architecture.md:37` 分述「`rel` 在发出任何手势前失败并提示改用绝对构建；未知模式直接报错拒绝启动」，与 `tests/e2e/e2e_agent.py:359-373` 两个分支一一对应。
    - 并行测试轴 `t016_test_f004`（固件 README 的 `omits tap/hold/swipe` 未入文档断言）：本轮由测试侧补强，code 轴复核断言与固件行为一致。`tests/unit/test_e2e_agent.py:469` 断言 `omits \`tap\`/\`hold\`/\`swipe\``；内存变异（把该句换成 `supports`，未落盘）后同一断言为 False，说明断言确实会红。实现侧佐证：`src/firmware/hid_bridge/hid_bridge.ino:217-261`把`kAbs`/`kTap`/`kHold`/`kSwipe`编在`#if USE_ABS_MOUSE`内，相对构建落`:340-341`的`default`返回`err unknown command\`，因此「omits」表述成立。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`tests/e2e/e2e_agent.py` 667 行（测试源码阈值 ≥600 建议拆分；本 task 相对 anchor 净增，延续 Round 1-3 提示，按规则只进结论段）。
    - 圈复杂度：`hid_firmware_mode`（≈5）、`HidGestures.__init__`（≈3）均低于提示阈值；`execute_goal` 既有长函数本轮未新增分支。
    - 范围外观察：`rel`/未知模式拒绝发生在 `execute_goal` 的 `try:` 之前（`tests/e2e/e2e_agent.py:558` vs `:572`），`finally` 中的 `bridge.close()` 不执行；进程随即 `parser.exit` 退出，无实际泄漏，且资源所有权归既有 `t027`，不重复报告。
- 总体判断：本轮改动仅补强测试断言，未触及实现代码；前轮 6 条 finding 全部真实闭环，实现与固件、README、architecture 三方一致，无 blocking。
- 系统性 follow-up：无（启动期资源释放归既有 `t027`）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`tests/e2e/e2e_agent.py:353-373` 在构造执行器时通过 `bridge.status()` 读取 `mode`，仅接受 `abs`/`rel`；本轮以真实 TCP 假固件复验：`rel` → `E2EError`「HID 固件为相对模式（rel）……绝对鼠标构建（USE_ABS_MOUSE=1）……hid_client 手动命令」，未知值/`None` → `E2EError`「HID 固件模式无法识别」，`abs` → 构造成功且 `mode == "abs"`；`tests/unit/test_e2e_agent.py:416-458` 断言 rel/未知/读取失败时 `tap`/`hold`/`swipe`/`send` 零调用，实跑 `pytest tests/unit -q` = 245 passed。
- AC-002：TICK-VALID，re_verified。`tests/unit/test_e2e_agent.py:401-413` 断言绝对模式 `status` 只探测一次且 `tap`/`hold`/`swipe` 原样转发；`README.md:136`、`src/firmware/hid_bridge/README.md:82`、`docs/blueprint/architecture.md:37` 与固件实现（`hid_bridge.ino:217-261` 绝对构建编入手势、`:340-341` 相对构建回 `err unknown command`、`:319-325` 滚动支持矩阵）一致，且 `tests/unit/test_e2e_agent.py:457-476` 逐句锁定这些限制说明，实跑通过。

coverage = 2/2

verdict: PASS
