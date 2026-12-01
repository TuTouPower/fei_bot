# Task review t011（reviewer_focus: 代码）

- task：`t011_receiver_tls_accept`
- spec：`docs/tasks/t011_receiver_tls_accept/task.md`
- diff_anchor：`763e7764428e884f67e1144c5c9298494254c3a2`
- target：`git diff 763e7764428e884f67e1144c5c9298494254c3a2`
- round：1
- reviewed_at：2026-12-02T07:18:53+08:00

reviewed_scope: 9af784c393864f8e

## Findings

### t011_code_f001 - 握手拒绝/失败日志在默认运行路径下不可见

- 严重度：minor
- 锚点：行为缺陷（可观测性），不锚定 AC
- 位置：`scripts/screen_receiver.py:21`、`scripts/screen_receiver.py:81`、`scripts/screen_receiver.py:89`，对照 `scripts/screen_receiver.py:212-219`、`scripts/screen_receiver.py:240-264`
- 问题：新增的 `logger = logging.getLogger(__name__)` 只在 `serve()`/`main()` 之外定义，`main()` 与 `serve()` 都没有 `logging.basicConfig` 或任何 handler/level 设置，文件内输出仍走 `print`。默认 root logger 为 WARNING，`logger.debug` 实际不会落到任何输出，`logging.lastResort` 也只处理 WARNING 以上。结果是：并发槽满拒绝连接（`:81`）与 TLS 握手失败/超时（`:89`）在本脚本的真实启动方式（`python3 scripts/screen_receiver.py serve`）下完全无痕，手机连不上时运维没有可诊断信息。复现：直接运行 `serve`，用 `nc` 打开一个不完成握手的连接，5 秒后连接被关闭且 stdout/stderr 无任何记录。
- 建议：在 `main()` 入口按固定格式调用 `logging.basicConfig(level=logging.INFO)`（或提供 `--log-level`），并把「并发握手已满」与「握手失败」的日志级别提到 `info`/`warning`；若刻意保持静默，则应删除这两行无效的 `logger.debug`，避免留下不可达诊断路径。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 文件规模：`scripts/screen_receiver.py` 268 行、`tests/unit/test_screen_receiver.py` 183 行，均未达 400/600 阈值，不出 finding。
    - 复杂度：`Receiver.process_request_thread`（`:79-95`）近似 McCabe CC≈3，未达 10；`Receiver.__init__` 只做参数校验与赋值，无复杂度问题。
    - 残余风险（非本 diff 引入，不进 finding）：`handshake_timeout` 施加在 socket 上，属于「每次读写」超时而非「整次握手」总时限，客户端可逐字节慢速投喂使 8 个槽位被长期占用，此时合法连接在 `:80-83` 被直接关闭。该饱和型 DoS 是任何并发上限的固有代价（anchor 实现更差：单个停滞连接即阻塞全部），且 AC-001 只覆盖「独立连接握手」场景，故仅作提示。
    - 范围外观察：`task.md` 的「来源」与「依赖与约束」引用 `docs/pending/p007_receiver_tls_accept.md`，该文件在 anchor 与当前 worktree 均不存在（`git ls-tree` 无该 blob），属 spec 侧引用悬空，不影响本 diff 判定，建议 finalization 时修正来源说明。
    - 测试层（交 test reviewer，不在此出 finding）：`tests/unit/test_screen_receiver.py` 第 20-30 行在中段追加 import；多条用例依赖 `time.sleep` 的时序裕度。
- 总体判断：实现把 TLS 握手从 `get_request` 移入连接线程，主接入循环不再被阻塞，握手具备超时与并发上限且失败路径关闭 socket、释放信号量；两条 AC 均经独立复验成立，仅存 1 条 minor 可观测性问题。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`pytest tests/unit/test_screen_receiver.py -q` 8 条全过（含 `test_slow_handshake_does_not_block_valid_requests`，断言停滞连接存在时合法请求 \<1.5s 完成并返回 404）；另用 anchor 版本 `scripts/screen_receiver.py` 在临时目录做对照探针：同一场景下合法 TLS 握手 3.00s 后 `TimeoutError`，证明该用例对旧实现是真红、对新实现才绿，不是恒真断言。
- AC-002：TICK-VALID，re_verified。以 `max_handshakes=1, handshake_timeout=0.1` 独立探针连发 30 次停滞连接 + 30 次坏握手：进程 fd 数 6→6→6、线程数 2→2→2 无增长（`:88-93` 捕获 `OSError` 后 `shutdown_request` 并 `finally` 释放信号量），随后已认证 `GET /frame` 正常返回 404；配套 `test_handshake_timeout_releases_connection`、`test_failed_handshake_releases_connection`、`test_authenticated_post_and_get_contract_survives_handshakes`（POST 204 / GET 200 带 `X-Frame-Sequence: 1` / 错 token 401）均通过。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T07:28:16+08:00)

reviewed_scope: 7dc5003dad6ddf91

本轮基于当前 worktree 全量重算范围（含未跟踪的 review 报告、排除 progress/task 处置表正文），不沿用第 1 轮结论。范围仍为 `git diff 763e7764428e884f67e1144c5c9298494254c3a2`：`scripts/screen_receiver.py`、`tests/unit/test_screen_receiver.py`、`README.md`、`docs/blueprint/architecture.md`、`docs/tasks/t011_receiver_tls_accept/task.md`。相对第 1 轮，`scripts/screen_receiver.py` 新增 `active_handshakes` 只读计数与 `main()` 的 `logging.basicConfig`（`:81-85`、`:270`），测试侧改写 `_closed_by_server` 并补 4 条接入用例。

### t011_code_f002 - 未认证连接可无限放大 INFO 日志输出（f001 修复的副作用）

- 严重度：minor
- 锚点：行为缺陷（可观测性 / 资源），不锚定 AC
- 位置：`scripts/screen_receiver.py:89`、`scripts/screen_receiver.py:99`，对照 `scripts/screen_receiver.py:270`
- 问题：f001 把「并发握手已满」与「TLS 握手失败」提到 `INFO`，并在 `serve` 路径启用 `basicConfig(level=INFO)`。这两条日志的触发条件是**未经认证**的任意 TCP 连接：局域网内任何人（或反复重连的故障客户端）每开一个不完成握手的连接就产生一行日志，且无速率限制或抽样。把 `serve` 输出重定向到文件 / journald 时磁盘无界增长；即使输出到终端，也会被噪声淹没 f001 想暴露的诊断信息。实测：一次 `not a tls client` 连接立刻产生 `TLS 握手失败 ('127.0.0.1', 55951): [SSL: WRONG_VERSION_NUMBER] ...`；并发 6 条停滞连接在 `max_handshakes=2` 下产生 4 行「并发握手已满」。
- 建议：最小改动是把重复失败降级为 `debug`、只保留首次或按秒聚合的 `info`；或在 `Receiver` 内维护一个按时间窗口的失败计数，仅在阈值跨越时打 `warning`。不要回到静默。

## 结论

- 前轮 finding 复核：
    - `t011_code_f001`（minor，日志不可见）已消除。`main()` 在 `serve` 分支调用 `logging.basicConfig(level=logging.INFO, format="%(message)s")`（`scripts/screen_receiver.py:270`），两条日志均为 `logger.info`（`:89`、`:99`）。独立复验：用 `init --host 127.0.0.1 --port 18443` 生成真实自签证书后以 `serve` 启动，发送一段明文，stderr 出现 `TLS 握手失败 ('127.0.0.1', 55951): [SSL: WRONG_VERSION_NUMBER] wrong version number`，默认启动路径已可见。
    - 测试轴 `t011_test_f001`（important）/`f002` /`f003`：以代码视角看修复已落地——`_closed_by_server` 显式 `except TimeoutError: return False`（`tests/unit/test_screen_receiver.py:93-101`），不再把等待超时当已关闭；`Receiver.active_handshakes`（`scripts/screen_receiver.py:81-85`）供 `_wait_for_active_handshakes`（`tests/unit/test_screen_receiver.py:103-107`）轮询；`import` 已并入文件头部。权威判定由测试轴本轮报告给出。
    - 修复过程未引入新 blocker。本轮核对新增代码路径：`finally` 中 `_active_handshakes -= 1` 与 `handshake_slots.release()` 成对（`:102-105`），槽位释放发生在 HTTP 请求处理之前（`:106-107`），`shutdown_request` 在握手失败路径被调用两次（`:100` 与本轮实测 ssl 层已先关闭 socket，`socketserver.shutdown_request` 吞掉 `OSError`，无异常外泄）；`BoundedSemaphore` 无重复 release 路径。
- 本轮新发现：1 条（minor）。
- 未进表的提示：
    - 文件规模：`scripts/screen_receiver.py` 281 行、`tests/unit/test_screen_receiver.py` 213 行，均低于 400/600 阈值，不出 finding。
    - 复杂度：`Receiver.process_request_thread`（`:87-107`）近似 McCabe CC≈4，`main()` 分支链 CC≈5，均未达 10。
    - 设计提示（非缺陷）：`active_handshakes` 是为测试可观察性新增的生产属性，本身是无副作用只读计数，也在 `serve` 诊断中有意义，不视作越界；若后续无生产消费点，可在 finalization 时评估是否降为测试内省钩子。
    - 健壮性提示（不进 finding）：`process_request_thread` 覆写了基类，绕过了 `ThreadingMixIn` 的 `handle_error`/`shutdown_request` 兜底。若 `wrap_socket` 或 `settimeout` 抛出非 `OSError`（现实中 server 侧握手失败均为 `SSLError`/`TimeoutError`/`ConnectionError`，皆属 `OSError`），socket 不会被显式关闭且线程会带 traceback 退出。概率极低，未构成可复现缺陷。
    - 残余风险（与第 1 轮同，非本 diff 新增可修项）：`handshake_timeout` 是 socket 单次读超时而非整次握手总时限，逐字节慢速投喂的客户端可持续占槽；`max_handshakes` 饱和时合法连接在 `:88-91` 被直接拒绝。AC 只覆盖「独立连接握手」场景，此为并发上限的固有代价，仅作提示。
    - 范围外观察：`docs/pending/p007_receiver_tls_accept.md`（`task.md` 的「来源」引用）在 anchor 与当前 worktree 均不存在，spec 侧引用悬空，建议 finalization 时修正；`.scratch/receiver_backup.py` 是当前实现的完整副本（已 gitignore，与工作副本一致），属草稿，待 `repo-cleanup` 清理。
- 独立复验证据（不采信 progress 自述）：
    - `pytest tests/unit/test_screen_receiver.py -v` 9 条全过；`pytest tests/unit -q` 100 条全过；`python3 -m py_compile scripts/*.py` 通过。
    - AC-001 反向对照：把 anchor 版 `scripts/screen_receiver.py` 放到仓库外临时目录跑同一场景（1 条停滞裸 TCP + 1 条合法 TLS 请求），合法请求耗时 4.79s（被停滞连接的 5s socket 超时拖住），远超用例的 1.5s 断言；当前实现同场景 \<1.5s 返回 404。证明该用例对旧实现是真红，不是恒真断言。
    - AC-002 资源回收：`handshake_timeout=0.3, max_handshakes=2` 连发 20 条超时/坏握手连接，`active_handshakes` 从 0 回到 0，进程 fd 11→11→11、线程 2→2→2；随后已认证 `GET /frame` 正常返回 404。
    - AC-002 契约：`handshake_timeout=0.2, max_handshakes=1` 单槽超时后 `POST /frame` 返回 204、`GET /frame` 返回 200 且带 `X-Frame-Sequence: 1` 与完整 body、错 token 返回 401。
    - 并发上限语义：`max_handshakes=2` 下 6 条停滞连接，`active_handshakes` 峰值恰为 2，未突破上限，线程数无增长。
- 总体判断：两条 AC 在当前完整交付内容上真实成立，第 1 轮唯一 minor 已按最小方向修复；仅新增 1 条可观测性 minor，无未解决的 critical / important。
- 系统性 follow-up：无（`task.py list` 未见宿主的握手可观测性 / 日志限速类 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_slow_handshake_does_not_block_valid_requests` 在 1 条停滞握手占槽时合法请求 \<1.5s 返回 404 并通过；anchor 版实现同场景耗时 4.79s，证明用例可判红。
- AC-002：TICK-VALID，re_verified。单槽 `handshake_timeout=0.2` 超时后 `POST /frame` 204、`GET /frame` 200（含 `X-Frame-Sequence: 1` 与 body）、错 token 401；20 条超时/失败连接后 `active_handshakes` 归零，fd 与线程数无增长。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T07:37:27+08:00)

reviewed_scope: 7392c803aab994fb

本轮基于当前 worktree 全量重算范围（`repo_task.monitoring.review_scope_fingerprint`，ref=worktree），不沿用前两轮指纹。相对锚点变更的交付文件为 5 个：`README.md`、`docs/blueprint/architecture.md`、`docs/tasks/t011_receiver_tls_accept/task.md`、`scripts/screen_receiver.py`、`tests/unit/test_screen_receiver.py`；`progress.md`、`review_*.md` 等过程文件按规则排除。相对第 2 轮，实现文件未变（`:85-94` 限流、`:102-122` 握手线程、`:285` `basicConfig` 均在），新增内容全在测试文件（`:240-258` 接线用例、`:260-271` 参数化校验）。`task.py review-status` 现显示 `review_scope=stale`，原因是上一轮 handoff 记录的是旧指纹；本条即当前 Worktree 指纹。

### Findings

本轮无新增 finding。

### 结论

- 前轮 finding 复核（以 diff 与代码为准，不采信处置表）：
    - `t011_code_f001`（minor，日志不可见）：仍闭环。`main()` 在 `serve` 分支调用 `logging.basicConfig(level=logging.INFO, format="%(message)s")`（`scripts/screen_receiver.py:285`），两条连接事件日志走 `logger.info`（`:94`），默认启动路径可见。
    - `t011_code_f002`（minor，未认证连接放大 INFO 日志）：已闭环。`_log_connection_event`（`scripts/screen_receiver.py:85-94`）用 `monotonic()` + `_log_lock` 做 1 秒窗口限流，抑制计数在下一行聚合为「已省略 N 条」。独立实测（真实 `process_request_thread` 路径，非私有方法调用）：28 条坏握手连接只产生 2 行日志，窗口外首条带省略条数。配套用例 `tests/unit/test_screen_receiver.py:217-238` 断言 3 次事件只出 2 条消息并含省略计数，可判红（去掉限流即失败）。
    - 测试轴 `t011_test_f001` / `f002` / `f003`：以代码视角确认修复已落地——`_closed_by_server` 显式区分超时与关闭（`tests/unit/test_screen_receiver.py:107-115`），`_wait_for_active_handshakes` 轮询 `Receiver.active_handshakes`（`scripts/screen_receiver.py:96-100`），import 已并入文件头（`tests/unit/test_screen_receiver.py:1-12`）。权威判定由测试轴 Round 3 报告给出。
    - `t011_test_f004`（minor，限流用例未覆盖 `process_request_thread` 接线）：已闭环。`test_failed_handshake_is_logged_from_connection_thread`（`tests/unit/test_screen_receiver.py:240-258`）直接调用 `Receiver.process_request_thread(Mock(), ...)`——即 `ThreadingMixIn` 每连接线程的入口——让 `FailingTls.wrap_socket` 抛 `OSError`，断言 `caplog` 出现「TLS 握手失败」，覆盖的正是 `scripts/screen_receiver.py:111-116` 的日志接线；原限流用例保留。该用例用 `Mock()` 作 socket，`shutdown_request` 落到 no-op，故不证明失败路径关 socket，但该行为由真实套接字用例 `:166-179` 覆盖，不构成新缺口。
    - `t011_test_f005`（minor，构造参数校验零覆盖）：已闭环。`test_receiver_rejects_invalid_handshake_limits`（`tests/unit/test_screen_receiver.py:260-271`）参数化 4 组（`handshake_timeout` 0/-1、`max_handshakes` 0/-1），逐组断言 `ValueError`，与 `scripts/screen_receiver.py:62-65` 两条校验一一对应。
    - 修复过程未引入新的实现层问题：`BoundedSemaphore` 的 acquire/release 成对（`:103`、`:120`），`_active_handshakes` 增减对称（`:107-108`、`:118-119`），槽位在进入 HTTP 处理前释放（`:121-122`），失败路径 `shutdown_request` 先于 `finally`，`wrap_socket` 抛 `OSError` 后 `return` 不落空指针。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件规模：`scripts/screen_receiver.py` 296 行、`tests/unit/test_screen_receiver.py` 271 行，均低于 400/600 阈值，不出 finding。
    - 复杂度：`Receiver.process_request_thread`（`:102-122`）近似 McCabe CC≈5，`_log_connection_event`（`:85-94`）CC≈4，`Receiver.__init__`（`:53-78`）CC≈3，均未达 10。
    - 可观测性取舍（非缺陷）：「并发握手已满」与「TLS 握手失败」共用同一 1 秒窗口与同一聚合计数，饱和期间后者的原始信号可能被前一类的窗口占用而只留条数。属已知权衡，不构成 AC 偏差；若后续要区分诊断，可按事件类型各建窗口/计数。
    - 残余风险（前轮已提示，本 task 范围内无新增可修项）：`handshake_timeout` 是 socket 单次读写超时而非整次握手总时限，逐字节慢速投喂可长时间占槽；`max_handshakes` 饱和时合法连接在 `:103-106` 被直接关闭。AC 只覆盖「独立连接握手」场景，README 已声明上限语义。
    - 健壮性提示（非缺陷）：握手段只捕 `OSError`；若 `request.settimeout(...)`（`:110`）自身抛 `OSError`（对端已关闭或对象非 socket），异常会越过 `except` 经 `finally` 释放槽位后带 traceback 退出线程，socket 已由 ssl 层关闭，无 fd 泄漏。现实路径不可达，未出 finding。
    - 设计提示（前轮已提示）：`active_handshakes`（`:96-100`）当前仅测试消费，只读无副作用，finalization 时评估是否保留。
    - 范围外观察：`task.md` 的「来源」引用 `docs/pending/p007_receiver_tls_accept.md`，该文件在锚点与当前 worktree 均不存在（`git ls-tree` 无此 blob），spec 侧引用悬空，建议 finalization 修正。
- 独立复验证据（不采信 progress 自述）：
    - `pytest tests/unit -q`（`/Users/karson/.local/bin/pytest`，项目 `python3` 环境未装 pytest）→ 106 passed in 1.21s；`python3 -m py_compile scripts/screen_receiver.py tests/unit/test_screen_receiver.py` 通过。
    - AC-001 反向对照：从锚点动态加载 `scripts/screen_receiver.py`（无需落盘）与当前实现跑同一场景（1 条停滞裸 TCP 连接 + 1 条合法 TLS `GET /frame`）：当前实现 0.00s 返回 `HTTP/1.0 404`，锚点实现 4.70s 才返回；同时当前实现 `active_handshakes` 在停滞连接存在时为 1。证明用例对旧实现真红、对新实现才绿。
    - AC-002 资源与契约：`handshake_timeout=0.25, max_handshakes=1` 连发 20 条停滞 + 20 条坏握手后 `active_handshakes=0`，进程 fd 6→6→6、线程 2→2→2；随后 `POST /frame`→204、`GET /frame`→200 且带 `X-Frame-Sequence: 1`、body 与上传字节一致、错 token→401；槽位被占时第二条连接 0.00s 内被服务端关闭。
    - 结论有效性锚点：本轮 `reviewed_scope` 由 `repo_task.monitoring.review_scope_fingerprint` 对当前 worktree 重算，与报告内指纹一致；`git status --short` 中除已列交付文件与两份 review 报告外无其它未跟踪交付物。
- 总体判断：本轮交付未改变实现，测试补齐了 f004/f005 两个覆盖缺口；两条 AC 在当前完整交付内容上经独立复验成立，无未解决的 critical / important，无新增 finding。
- 系统性 follow-up：无（`.repo_template/scripts/task.py list` 未见宿主的握手并发/日志限速类 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_slow_handshake_does_not_block_valid_requests` 在停滞连接已占槽时合法请求 \<1.5s 返回 404；本轮独立对照锚点实现同场景 4.70s，当前实现 0.00s。
- AC-002：TICK-VALID，re_verified。`handshake_timeout=0.25, max_handshakes=1` 下 40 条超时/失败握手后 `active_handshakes` 归零、fd 与线程数无增长，随后 POST 204 / GET 200（`X-Frame-Sequence: 1` + body 一致）/ 错 token 401 均成立。

coverage = 2 / 2

verdict: PASS
