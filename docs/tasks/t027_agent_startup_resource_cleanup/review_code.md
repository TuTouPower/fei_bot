# Task review t027（reviewer_focus: 代码）

- task：`t027_agent_startup_resource_cleanup`
- spec：`docs/tasks/t027_agent_startup_resource_cleanup/task.md`
- diff_anchor：`2bd07e1575a334ea9ec47e5a4035cbc994c632e6`
- target：`git diff 2bd07e1575a334ea9ec47e5a4035cbc994c632e6`
- round：1
- reviewed_at：2026-12-02T13:41:39+08:00
    reviewed_scope: 5919bbcec6a0edee

## 验证记录

- `pytest tests/unit/test_e2e_agent.py tests/unit/test_hid_client.py -q` → 75 passed
- `pytest tests/unit -q` → 281 passed（无跨模块回归）
- `python3 -m py_compile scripts/*.py tests/e2e/*.py` → 通过
- 独立复验（`.scratch/` 一次性脚本，不入交付范围）：用真实 `execute_goal` + 桩协作者复跑下列未入单测的分支，全部符合 AC：
    - `HidGestures` 因固件 rel 模式抛错（连接已建立）→ `bridge.close` 执行、接收端未启动；
    - 启动成功后 `AgentRuntime.run` 抛 `RuntimeError` → bridge close、自启 receiver terminate+wait、`stop_sharing` 均执行，原始 `RuntimeError` 可见；
    - `receiver_running` 探活抛错 → bridge 回收、原始错误可见；
    - `keep_sharing=True` 且就绪失败 → 不调用 `stop_sharing`，其余资源照常回收；
    - 借用接收端 + 后续失败 → receiver 无 terminate/wait；
    - 仅清理失败（成功路径）→ 首个清理异常抛出；
    - 清理失败 + 原始失败叠加（stop_sharing/close/wait 全失败）→ 原始 `E2EError` 优先，四项清理全部被尝试。
- 独立复验（真实 socket）：握手阶段对端断开、鉴权返回 `err`、端口拒绝连接三种失败后 `bridge.socket`/`bridge.reader` 均为 `None`；`reader.close()` 自身抛错时警告可见但 socket 未回收（见 f001）。

## Findings

### t027_code_f001 - `HidBridge.close` 非原子释放，reader 关闭失败时 socket 未回收

- 严重度：minor
- 锚点：AC-001（任一启动阶段失败后释放已取得的 HID）；触发条件是清理本身再失败，属二次故障
- 位置：`scripts/hid_client.py:81-87`（`HidBridge.close`），配合新增的 `scripts/hid_client.py:74-79`
- 问题：`close()` 先 `self.reader.close()` 再 `self.socket.close()`，两步之间无 `try/finally`：若 reader 关闭抛错，socket 既不被关闭、成员也不复位，随后 `connect()` 新增的 `except` 分支只 `logger.warning` 后重抛，fd 随对象一起泄漏且无法再通过 `close()` 回收（`reader` 仍非 `None`，下次调用同样在第一步失败）。实测：让 `socket.makefile` 返回的 reader 在 `close()` 抛 `OSError` 时，`connect()` 正确保留原始 `BridgeError("连接已断开")`，但 `bridge.socket` 仍为未关闭 socket、`bridge.reader` 仍指向旧对象。真实 `reader.close()` 极少抛错，故只判 minor；但本 task 的核心承诺是「失败后释放已取得 HID」，这条双故障路径与之不符。
- 建议：`close()` 内对 reader / socket 各自 `try/finally` 复位并保证两步互不阻断（如先取本地引用并立即置 `None`，再在 `finally` 中关闭），使 one-resource-cleanup-failure 语义在 `close` 内部也成立。

### t027_code_f002 - 成功路径的清理失败直接抛出，会中断回归汇总并丢失已完成场景结果

- 严重度：minor
- 锚点：行为缺陷（`tests/e2e/run_regression.py` 只捕获 `AgentRuntimeError`）+ AC-002 只要求「原始失败可见」
- 位置：`tests/e2e/e2e_agent.py:656-657`；受影响调用方 `tests/e2e/run_regression.py:180`、`tests/e2e/run_regression.py:262-266`
- 问题：`finally` 在无原始异常时 `raise failures[0][1]`。这比 AC-002 的要求多走一步（AC 只要求原始失败不被清理失败掩盖），并把原先「`stop_sharing` 失败仅打印」改成抛出。具体失败场景：`run_regression --mode all` 多场景执行，某场景正常 `finished` 后设备断连导致 `adb.stop_sharing()` 抛 `OSError` → `execute_goal` 抛非 `AgentRuntimeError` → `run_scenarios` 的 `except AgentRuntimeError` 不命中 → 整轮中止，`--output` 汇总不写，前面场景已产出的 `ScenarioResult` 全部丢失；`command_run` 侧也从「打印后退出 0」变为未捕获 traceback（`main` 只格式化 `E2EError`）。spec「风险与回退」已预告「错误传播或终止等待顺序改变可能影响回归退出」，故按 minor 记录，需实施侧确认是否为有意取舍。
- 建议：二选一——(a) 清理失败计数/聚合后随结果返回或仅打印，保留既有退出语义；(b) 保留抛出，但在 `run_scenarios` 增补 `except Exception`，把单个场景的清理失败记为 `status="error"` 并继续后续场景、照常写汇总。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 本轮新发现：2 条（均 minor，不阻断）。
- 未进表的提示：
    - 文件过大：`tests/e2e/e2e_agent.py` 705 行、`tests/unit/test_e2e_agent.py` 737 行，均越过测试源码 600 行 minor 阈值且本 task 净增（+81 / +250），建议后续拆分（本 task 的编排改动与用例分组粒度尚可，未因此产生可观测缺陷）。实现文件 `scripts/hid_client.py` 236 行，未超阈值。
    - 圈复杂度：`execute_goal` 近似 CC≈17（≥15 提示阈值），本 task 新增的分支是线性 guard（`except` + `finally` 内单条件），未产生分支漏处理；按「复杂度本身不 blocking」在结论提示，不出 finding。
    - 命名：`_release_startup_resources` 实际在每个退出路径调用（含运行期结束），名字偏「仅启动阶段」，`_release_execution_resources` 更贴切；纯命名建议。
    - 范围外观察：黑盒真机回归未跑（队列占用），但契约区 AC 无 `[deploy]` 且可测试性声明为全部可自动测试，不据此判 FAIL。
- 总体判断：启动/就绪/运行期失败路径的资源回收与异常隔离均按 AC 实现，独立复验通过；仅 2 条 minor，无 critical / important。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`execute_goal` 把 HID 连接、接收端启动与就绪等待纳入同一 `try`，`finally` 统一回收；真实代码复跑接管后 rel 模式失败、就绪失败、`start_receiver`/`receiver_running` 抛错、运行期异常四类路径，均观察到 `bridge.close` 与自有 receiver `terminate`+`wait`；真实 socket 三处握手失败后 `socket`/`reader` 均已复位。
- AC-002：TICK-VALID，re_verified。`_release_startup_resources` 对 stop_sharing / bridge.close / terminate / wait 各自独立 `try`，注入全部失败时四项仍全部被调用且原始 `E2EError` 优先抛出；借用接收端（`receiver_running` 为真）不进自有资源集合，无 terminate/wait。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T13:47:56+08:00)

reviewed_scope: 003e43f1497585be

### 前轮 finding 复核（以 diff 与代码为准，不采信处置表）

- `t027_code_f001`（`HidBridge.close` 非原子释放）：**已消除**。`scripts/hid_client.py:81-96` 现先把 `reader`/`socket` 一次性取出并复位成员，再各自独立 `try/except`，最后抛出首个错误。独立复验：reader `close()` 抛 `OSError` 时 socket 仍被关闭、`reader`/`socket` 均 `None`；reader 与 socket 同时抛错时两者都执行关闭，抛出首个错误（`reader boom`），第二次 `close()` 为静默空操作。真实 socket 建连后 `close()` 一次/两次均正常，`connect()` 握手断连路径仍保持 `socket`/`reader` 为 `None`。
- `t027_code_f002`（成功路径清理失败抛出、中断回归汇总）：**已消除**。`tests/e2e/e2e_agent.py:649-651` 的 `finally` 只调用 `_release_execution_resources`，`original_error` 机制与 `raise failures[0][1]` 已删除。独立复验：成功路径 + `stop_sharing` 抛 `OSError` → 结果照常返回（`status=finished`），错误仅打印到 stderr，调用序列 `stop_sharing`/`close`/`terminate`+`wait` 齐全；原始失败 + 多处清理失败叠加 → 原始 `E2EError` 正常抛出，flush 顺序不变。
- `tests/e2e/run_regression.py:180` 只捕获 `AgentRuntimeError` 的约束不再被触发：清理失败不再从 `execute_goal` 抛出，`--output` 汇总不会因清理失败丢失。

### 本轮新发现

无。修复只触及 `HidBridge.close` 与清理辅助函数，未引入分支漏处理、类型/契约变化、安全面变化或异常路径不一致。

### 验证记录

- `pytest tests/unit/test_e2e_agent.py tests/unit/test_hid_client.py -q` → 76 passed
- `pytest tests/unit -q` → 282 passed
- `python3 -m py_compile scripts/*.py tests/e2e/*.py` → 通过
- 独立复验脚本（`.scratch/` 一次性，不入交付）：`close` 双故障与幂等、成功路径清理失败不抛、原始失败+清理失败叠加、rel 模式失败、借用接收端失败 —— 均与 AC 期望一致
- 审查范围重算：`review_scope_fingerprint` → `003e43f1497585be`；`git status --short` 仅本 task 的 process 文件与已改交付文件，无 reviewer 不可见的未跟踪交付物

### 结论

- 本轮新发现：0 条。
- 未进表的提示：
    - `_release_execution_resources` 的返回值 `failures` 已无调用方使用（`tests/e2e/e2e_agent.py:569` 返回、`:649` 处忽略），属上一轮抛出逻辑的残留；可直接返回 `None` 或留给后续汇总使用，纯清理建议。
    - `HidBridge.close` 在 reader 与 socket 同时关闭失败时只抛首个错误、第二个错误被吞（`scripts/hid_client.py:90-95`）；该场景需双重故障，且 `connect()` 侧只记一条 warning，暂不构成可观测缺陷。
    - 文件过大：`tests/e2e/e2e_agent.py` 699 行、`tests/unit/test_e2e_agent.py` 737 行仍越测试源码 600 行阈值（本 task 净增），维持上轮提示；`scripts/hid_client.py` 246 行未超。
    - 圈复杂度：`execute_goal` 近似 CC≈16（本轮删除 `except` 分支后略降），仍 ≥15 提示阈值，无新增可观测缺陷。
- 总体判断：两条前轮 minor 均已真实修复，无新增 critical / important，两条 AC 在修复后代码上仍成立。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`close` 修复后，HID 连接/握手失败、`HidGestures` 拒绝、接收端启动与就绪失败、运行期异常各路径均回收 bridge 与自有 receiver；`connect` 断开后 `socket`/`reader` 复位，`close` 对 reader 失败仍完成 socket 释放。
- AC-002：TICK-VALID，re_verified。`_release_execution_resources` 四项清理各自独立 `try`，全部失败时仍全部被调用；原始失败在多处清理失败叠加时仍原抛出（独立复验确认），借用接收端从不 terminate/wait；清理失败仅打印，不改变成功路径返回值。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T13:50:56+08:00)

reviewed_scope: 816cc2223c7cf293

### 前轮 finding 复核（以 diff 与代码为准，不采信处置表）

- `t027_code_f001`（`HidBridge.close` 非原子释放）：**仍已消除**。本轮实现文件相对第 2 轮无改动（`scripts/hid_client.py` diff 仍为 46 行变更，`close` 保持先复位成员再各自独立关闭）。独立复验：构造 reader 与 socket 同时 `close` 抛错的连接，`connect()` 抛出原始 `BridgeError("连接已断开")`、`reader`/`socket` 均为 `None`、清理失败仅经 `logger.warning` 可见——与新增用例 `test_connect_cleanup_failure_keeps_original_error_and_resets_members` 断言一致。
- `t027_code_f002`（成功路径清理失败抛出、中断回归汇总）：**仍已消除**。`tests/e2e/e2e_agent.py:648-651` 的 `finally` 只调用 `_release_execution_resources`，无重新抛出逻辑。独立复验：`stop_sharing` 与 `bridge.close` 同时失败 → 两者均被尝试并逐条打印，函数返回失败清单，不中断调用方。

### 本轮新发现

无。本轮变更仅新增一条测试用例，实现代码（`scripts/hid_client.py`、`tests/e2e/e2e_agent.py`）与第 2 轮一致，未引入新的行为分支、契约变化或异常路径。

### 验证记录

- `pytest tests/unit -q` → 283 passed（较第 2 轮 +1，即新增用例）
- `pytest tests/unit/test_hid_client.py -q` → 26 passed
- `python3 -m py_compile scripts/*.py tests/e2e/*.py` → 通过
- 独立复验（inline，无落盘）：connect 清理双故障保留原始错误并复位成员；`_release_execution_resources` 双失败时两项清理都被尝试并逐条打印
- 审查范围重算：`review_scope_fingerprint` → `816cc2223c7cf293`；`git status --short` 仅本 task 交付文件与 process 文件，无 reviewer 不可见的未跟踪交付物

### 结论

- 本轮新发现：0 条。
- 未进表的提示（沿用第 2 轮，均未因本轮变更恶化）：
    - `_release_execution_resources` 返回值 `failures` 仍无调用方使用（`tests/e2e/e2e_agent.py:569` 返回、`:649` 忽略）。
    - `HidBridge.close` 双关闭失败时第二个错误被吞（`scripts/hid_client.py:90-95`），需双重故障，暂不构成可观测缺陷。
    - 文件过大：`tests/e2e/e2e_agent.py` 699 行、`tests/unit/test_e2e_agent.py` 737 行、`tests/unit/test_hid_client.py` 449 行；仅前两者越 600 行测试阈值（本 task 净增），维持提示。
    - 圈复杂度：`execute_goal` 近似 CC≈16，维持提示。
- 总体判断：实现无变化、AC 行为未回退，两条前轮 minor 仍处已修状态，本轮零 finding。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。失败路径统一在 `execute_goal` 的 `try/finally` 回收；`connect` 握手/鉴权失败与清理再失败时仍复位 `socket`/`reader` 并保留原始 `BridgeError`，本轮新增用例与独立复验双向确认。
- AC-002：TICK-VALID，re_verified。四项清理各自独立 `try`，双失败时仍全部被尝试；原始失败在多处清理失败叠加时仍原抛出，无原始失败时清理失败仅打印、不改变返回值；借用接收端不进入自有集合。

coverage = 2 / 2

verdict: PASS
