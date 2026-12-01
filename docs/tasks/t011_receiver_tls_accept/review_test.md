# Task review t011（reviewer_focus: 测试）

- task：`t011_receiver_tls_accept`
- spec：`docs/tasks/t011_receiver_tls_accept/task.md`
- diff_anchor：`763e7764428e884f67e1144c5c9298494254c3a2`
- target：`git diff 763e7764428e884f67e1144c5c9298494254c3a2`
- round：1
- reviewed_at：2026-12-02T07:22:30+08:00

reviewed_scope: a5603056e374f762

指纹说明：prompt 注入的 `9af784c393864f8e` 与当前 worktree 不符。prompt 渲染于 07:16:06，之后 `scripts/screen_receiver.py` 在 07:19:30 被修改（`:81`、`:89` 由 `logger.debug` 改为 `logger.info`，`main()` 增加 `logging.basicConfig(level=logging.INFO)` 于 `:258`），当前实测指纹为 `a5603056e374f762`。本报告以下结论、验证命令与 mutation 均针对该当前内容重跑；`tests/unit/test_screen_receiver.py` 自 07:14:30 未再变动。

## Findings

### t011_test_f001 - `_closed_by_server` 把「等待超时」当成「服务端已关闭」，释放与并发上限断言不具判别力

- 严重度：important
- 锚点：AC-002「超时或失败的握手释放该连接资源」；同时覆盖 spec 范围「限制握手资源」
- 位置：`tests/unit/test_screen_receiver.py:95-100`（受影响断言 `tests/unit/test_screen_receiver.py:148`、`:160`、`:178`）
- 问题：helper 用 `except OSError: return True` 兜底，而 CPython 的 `socket.timeout` / `TimeoutError` 是 `OSError` 子类。结果是「服务端在 timeout 秒内毫无动作」与「服务端主动关闭」返回同一个 True，断言在两种相反结果下都通过。两条可复现证据：
    1. 独立探针：对端只 `accept()` 后保持连接不关闭，`_closed_by_server(conn, timeout=2.0)` 在 2.00s 返回 `True`（本应 False）。
    2. mutation：把 `Receiver.process_request_thread` 的并发上限整段删除（`handshake_slots` 完全不参与），`pytest tests/unit/test_screen_receiver.py -q` 仍 `8 passed`（耗时 2.51s，多出的 ~1.5s 正是该用例在 `recv` 上等超时）。即 `test_handshake_slots_limit_stalled_connections` 无法区分「上限生效」与「完全没有上限」，唯一覆盖「限制握手资源」的用例是假绿。
        另外，`wrap_socket` 失败时 CPython 自身已关闭底层 socket（探针实测失败后 `conn.fileno() == -1`，客户端收到 `ConnectionResetError`），所以 `:160` 断言的是标准库行为，不构成对 `receiver` 自身释放动作的验证。
- 建议：helper 只把「`recv` 返回 `b""`」与「`ConnectionResetError`/`ECONNRESET`」判为已关闭，显式让 `TimeoutError`/`socket.timeout` 判 False 或直接不捕获（让超时变成测试失败）；上限用例改为断言「第三个连接在极短界限（如 0.3s）内收到 EOF」，并对 `max_handshakes` 做 1/2 两组参数化，使「无上限」实现必然红。

### t011_test_f002 - 用例靠固定 `sleep` 保证并发窗口，前置条件未被验证

- 严重度：minor
- 锚点：AC-001（握手等待期内合法连接可完成帧请求）的测试前置
- 位置：`tests/unit/test_screen_receiver.py:108`、`tests/unit/test_screen_receiver.py:173`、`tests/unit/test_screen_receiver.py:176`
- 问题：`time.sleep(0.15)` / `time.sleep(0.2)` 用来假定「停滞连接已被 accept 并进入握手」。在慢机或高负载下若 accept 尚未发生，`test_slow_handshake_does_not_block_valid_requests` 会退化为「没有并发握手时的普通 404 请求」并照样通过，断言仍在但没有执行 AC-001 描述的并发场景；`_closed_by_server(third, timeout=1.5)` 的 1.5s 界限同样只覆盖「够慢」这一种时序。
- 建议：用轮询替代固定 sleep——重试直到观察到服务端已接纳该连接（可用 `Receiver` 上的只读计数，例如当前占用槽位数），再发起合法请求；上限用例同理，先确认前 N 个停滞连接确实占住槽位再断言第 N+1 个被关闭。

### t011_test_f003 - 模块级 import 追加在测试函数之后

- 严重度：minor
- 锚点：测试代码结构（非 AC 行为）
- 位置：`tests/unit/test_screen_receiver.py:21-29`
- 问题：`socket` / `ssl` / `subprocess` / `threading` / `time` / `contextmanager` / `monotonic` / `Receiver` 的 import 被追加在既有 3 个测试函数之后，属 PEP 8 E402（module level import not at top of file）；后续引入 ruff/flake8 或按 import 排序整理时会产生报错与无谓 diff。
- 建议：把新增 import 合并进文件顶部第 1-4 行的 import 区。

## 结论

- 前轮 finding 复核：Round 1，无前轮 finding。
- 改测方向复核：无。diff 对 `tests/unit/test_screen_receiver.py` 只有追加（新增 5 条用例），既有 3 条 `test_lan_address_*` 未改动、未删除、未弱化。
- 本轮新发现：3 条（important 1、minor 2）。
- 未进表的提示：
    - 红灯归因观察：新增 5 条用例在 anchor 实现上失败的直接原因是 `TypeError: Receiver.__init__() got an unexpected keyword argument 'handshake_timeout'`，红灯来自 API 缺失而非行为差异。我另做行为 mutation（把握手搬回 `get_request` 同步执行）验证 `test_slow_handshake_does_not_block_valid_requests` 确实失败（`TimeoutError`，整文件 8.39s），说明该用例对目标回归有判别力，AC-001 的红绿不是纯构造参数噪声。
    - 槽位释放有间接覆盖：mutation「失败/超时路径不释放信号量」会使 `test_handshake_slots_limit_stalled_connections` 在收尾 `:183` 失败（`ssl.SSLEOFError`，槽位被耗尽后合法连接被拒），所以 AC-002 的资源释放不是零覆盖，只是在释放用例内部无法判别。
    - AC-002 的「失败后契约仍可用」只验到 GET：`:163` 断言后续 `GET /frame` 返回 404；`test_authenticated_post_and_get_contract_survives_handshakes`（`:118`）实际没有任何并发/失败握手参与，用例名与覆盖不符，PASS 后再补 POST-after-failure 更完整，属可选扩展。
    - 危险模式扫描：无 `.skip` / `.only` / `xfail`、无注释掉的断言、无 `# type: ignore` / `noqa`、无 mock（5 条新用例走真实 TLS + 临时自签证书 + 真实 socket，未 mock 被测逻辑）。
    - 验证执行：`pytest tests/unit -q` → `99 passed in 1.46s`；`tests/unit/test_screen_receiver.py` 连跑 10 次均 `8 passed`（~1.0s），立运行时未见 flake。
    - 范围漂移（流程观察，交派审方）：`docs/tasks/t011_receiver_tls_accept/review_code.md` 钉的是 `9af784c393864f8e`，当前 worktree 已是 `a5603056e374f762`；即代码 review 写完后实现又被改过（`logger.debug`→`logger.info` 与 `main()` 的 `logging.basicConfig`），该份 code review PASS 已失效，需按当前内容重审。
- 总体判断：真实 TLS 端到端测试方向正确、AC-001 有判别力，但关闭/上限断言被 helper 的 `except OSError: return True` 抹平，实测「完全无并发上限」也能全绿，修复前不可信任。
- 系统性 follow-up：无（该 helper 仅存在于本 task 新增测试文件，属本 diff 内问题，不构成跨 task 测试基础设施缺口）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`pytest tests/unit -q` 99 passed，`test_slow_handshake_does_not_block_valid_requests` 在停滞连接存在时断言合法请求 \<1.5s 完成并返回 404；把握手改回 `get_request` 同步执行后同一用例失败（TimeoutError），证明断言可被判红。
- AC-002：TICK-VOID，re_verified。打勾依赖的释放断言 `_closed_by_server`（`:95-100`）在「服务端关闭」与「服务端无动作」两种结果下都返回 True，实测删除并发上限后全套用例仍 8 passed；「释放连接资源」仅由 `test_handshake_slots_limit_stalled_connections` 收尾的合法请求间接、偶然覆盖，不足以支撑该 AC 打勾（POST/GET/401 契约部分 `:118-140` 有真实覆盖）。

coverage = 1 / 2

verdict: FAIL

## Round 2 (2026-12-02T07:34:00+08:00)

reviewed_scope: 15d676ed9e3a8065

指纹说明：prompt 注入的 `7dc5003dad6ddf91` 是 07:29 前的内容（含 6 条新用例、尚未含日志限流）。审查期间工作区又追加了 `t011_code_f002` 的日志限流实现与 `test_handshake_failure_logs_are_rate_limited`，当前实测指纹为 `15d676ed9e3a8065`（`git status --short` 除 process 文件外无未跟踪交付物）。本小节的重跑、mutation 与全部结论均针对该当前内容。

### 前轮 finding 复核

- t011_test_f001（important，`_closed_by_server` 把超时当已关闭）：已消除。`tests/unit/test_screen_receiver.py:93-100` 已显式 `except TimeoutError: return False`，仅把 `ConnectionResetError` / `ssl.SSLError` 判为已关闭。判别力实测：在临时副本上删除并发上限（`process_request_thread` 不再 acquire）后，`test_handshake_slot_limit_rejects_stalled_connections` 与 `test_handshake_limit_keeps_other_connections_served` 均因 `_closed_by_server` 返回 False 失败（2 failed），不再出现「无上限也全绿」。
- t011_test_f002（minor，固定 sleep 未经前置验证）：已消除。新增 `_wait_for_active_handshakes`（`tests/unit/test_screen_receiver.py:103-107`）轮询只读计数 `active_handshakes`，用例先确认停滞连接已占槽再断言；文件内除该轮询的 `time.sleep(0.01)` 外无其它固定等待。
- t011_test_f003（minor，import 追加在测试函数后）：已消除。新增 import 已合并到 `tests/unit/test_screen_receiver.py:1-11` 顶部。

### 本轮新发现

#### t011_test_f004 - 日志限流用例直接调用私有方法，锁死实现结构且不构成可观察行为覆盖

- 严重度：minor
- 锚点：行为缺陷：`test_handshake_failure_logs_are_rate_limited` 只验证 `Receiver._log_connection_event` 的私有实现，若 `process_request_thread` 的失败/拒绝路径漏调该方法，该用例仍为绿。
- 位置：`tests/unit/test_screen_receiver.py:216-234`
- 问题：用例在函数内 `import screen_receiver`，直接对 `server._log_connection_event("TLS 握手失败(a)"...)` 调用三次，并 `monkeypatch.setattr(screen_receiver, "monotonic", ...)` 注入固定 tick 序列；断言的是 `caplog.records` 数量与私有辅助函数的拼接结果。没有真实握手失败/槽位拒绝参与，也不经过 `process_request_thread` 到日志的接线。即使把 `_log_connection_event` 调用从失败路径删掉，用例仍通过。
- 建议：若该限流只是 code review 的非 AC 项，可删除此用例并在处置表说明；若要保留，改为触发 3 次真实握手失败（坏 ClientHello 或槽位占满后的连接）后断言 `caplog` 条数与「已省略」文案，至少覆盖从 `process_request_thread` 到日志的接线。

#### t011_test_f005 - 新增构造参数校验分支零覆盖

- 严重度：minor
- 锚点：覆盖缺口：新增的 `ValueError` 分支删除后无测试变红。
- 位置：`scripts/screen_receiver.py:62-66`（`handshake_timeout <= 0` / `max_handshakes <= 0`）；对应测试缺位于 `tests/unit/test_screen_receiver.py`
- 问题：`_receiver` 的 6 处调用只传正数（`handshake_timeout` 0.2/1.0/3.0/5.0，`max_handshakes` 1/2），无 0 或负值用例。若校验被删，`BoundedSemaphore(0)` 会使所有连接被拒、`settimeout(0)` 退化为非阻塞，现有用例均不会报警。
- 建议：补 2 条 `pytest.raises(ValueError)` 的构造参数校验用例（0 与负数各一），或按非 AC 项在处置表说明不覆盖。

### 改测方向复核

无「迁就实现」改测。相对 Round 1，`_closed_by_server` 由 `except OSError: return True` 收紧为显式 `TimeoutError -> False`，是加强而非弱化；`test_authenticated_post_and_get_contract_survives_handshakes` 改名为 `test_authenticated_post_and_get_contract`（`tests/unit/test_screen_receiver.py:138`）是在纠正此前与实际覆盖不符的用例名，未删除用例、未改断言；3 条既有 `test_lan_address_*` 原样保留。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`pytest tests/unit -q` 101 passed；`test_slow_handshake_does_not_block_valid_requests` 在轮询确认 `active_handshakes >= 1` 后发真实 TLS `GET /frame`，断言 1.5s 内返回 404。mutation：在 `process_request_thread` 内用锁串行化 `wrap_socket` 后该用例因客户端握手超时（`TimeoutError: _ssl.c:1064`）失败，证明断言可判红。
- AC-002：TICK-VALID，re_verified。`test_handshake_timeout_releases_slot`（`handshake_timeout=0.2, max_handshakes=1`）断言超时后连接被服务端关闭（超时不再被误判为关闭），随后 `GET /frame` 仍返回 404；`test_failed_handshake_releases_slot_and_keeps_frame_contract` 断言坏 ClientHello 被关闭后 `POST /frame` 204、`GET /frame` 200 且 body 等于 `FRAME_BYTES`。mutation：删除 `self.handshake_slots.release()` 后两条释放用例均红（4 failed，含两个上限用例）；删除 `request.settimeout(self.handshake_timeout)` 后仅 `test_handshake_timeout_releases_slot` 红；上限复验见上。

coverage = 2 / 2

### 未进表的提示

- 验证执行：`pytest tests/unit -q` → `101 passed in 0.89s`；`pytest tests/unit/test_screen_receiver.py` 连跑 10 次均 10 passed（0.44-0.53s），另在 6 个忙等进程负载下连跑 3 次仍 10 passed，暂未观察到 flake。
- `_closed_by_server`（`tests/unit/test_screen_receiver.py:96`）把「收到任意非空字节」判为未关闭。若将来服务端在关闭前先发 TLS alert 字节，用例会假红（不是假绿）；当前实现/OpenSSL 组合下未复现，仅作时移风险提示。
- `test_handshake_timeout_releases_slot` 用 0.2s 握手超时 + 10ms 轮询，慢机上轮询窗口偏窄；失败表现为前置断言红而非假绿，可在慢机上调大 `handshake_timeout`。
- 超时分支只验了 GET 404，未验 POST-after-timeout；失败分支已验 POST 204 + GET 200。按 AC-002 合并证据成立，属可选扩展。
- 过程观察：prompt 注入指纹 `7dc5003dad6ddf91` 与当前 `15d676ed9e3a8065` 不同，原因是审查期间 implementer 又落入了日志限流改动与对应用例。若本轮报告落盘后代码/测试再变，本 PASS 按规则失效，需重算指纹重审。

### 结论

- 前轮 finding 复核：f001 已消除（helper 严格区分超时与关闭，且无上限 mutation 可判红）；f002 已消除（改用 `active_handshakes` 轮询）；f003 已消除（import 归位）。3 条均闭环。
- 改测方向复核：无。
- 本轮新发现：2 条（均 minor）。
- 未进表的提示：见上（flake 余量、helper 字节语义、POST-after-timeout 可选扩展、指纹漂移）。
- 总体判断：前轮 blocker 已按证据真修，AC-001/AC-002 的测试在真实 TLS 连接上可判红，仅余 2 条 minor，不阻断。
- 系统性 follow-up：无（问题均在 t011 新增测试/实现内，不构成跨 task 测试基础设施缺口）。

verdict: PASS

## Round 3 (2026-12-02T07:36:59+08:00)

reviewed_scope: 7392c803aab994fb

指纹说明：prompt 注入的 `7392c803aab994fb` 与当前 worktree 一致（`review_scope_fingerprint(763e776…, docs/tasks/t011_receiver_tls_accept)` 实测同值）。`git status --short` 仅 `README.md` / `architecture.md` / `progress.md` / `task.md` / `scripts/screen_receiver.py` / `tests/unit/test_screen_receiver.py` 与两份 review 报告，无未被 diff 覆盖的未跟踪交付物。

### 前轮 finding 复核

- t011_test_f001（important，`_closed_by_server` 把超时当已关闭）：保持已消除。`tests/unit/test_screen_receiver.py:94-101` 仍显式 `except TimeoutError: return False`，仅 `ConnectionResetError` / `ssl.SSLError` 判关闭。本轮 mutation「删除 `handshake_slots.release()`」使 4 条释放/上限用例全红（见下 AC-002），判别力仍成立。
- t011_test_f002（minor，固定 sleep 未验证前置）：保持已消除。`_wait_for_active_handshakes`（`:104-108`）轮询 `active_handshakes`，文件内无其它固定等待。
- t011_test_f003（minor，import 追加在测试函数后）：保持已消除。import 位于 `:1-12` 顶部。
- t011_test_f004（minor，限流用例不覆盖 `process_request_thread` 到日志的接线）：已修。新增 `tests/unit/test_screen_receiver.py:240-257` `test_failed_handshake_is_logged_from_connection_thread`，经 `process_request_thread` 触发失败握手并断言 `caplog` 含「TLS 握手失败」。本轮 mutation 删除失败分支的 `self._log_connection_event(...)`（`scripts/screen_receiver.py:114`）后该用例红（`assert False`），而旧限流用例 `test_handshake_failure_logs_are_rate_limited` 仍绿——证明新用例确实补上了旧用例缺失的接线判别力。余留：抑制计数仍只经私有 helper 直接调用验证，属非 AC 的 code-review 项，不重复出 finding。
- t011_test_f005（minor，`handshake_timeout<=0` / `max_handshakes<=0` 零覆盖）：已修。新增参数化 `test_receiver_rejects_invalid_handshake_limits`（`:260-271`，0 与 -1 各两例）。本轮 mutation 删除 `scripts/screen_receiver.py:62-65` 两段校验后 4 个参数化中 3 红（`max_handshakes=-1` 因 `BoundedSemaphore` 自身对负值抛 `ValueError` 仍绿），`0` 两例均红，足以判红，覆盖成立。

### 本轮新发现

无（0 条）。

### 改测方向复核

无「迁就实现」改测。本轮只追加 `test_failed_handshake_is_logged_from_connection_thread` 与 `test_receiver_rejects_invalid_handshake_limits`，既有 15 条用例的断言、阈值与用例名均未改动，未删除、未弱化；原限流用例保留。危险模式扫描：无 `.skip` / `.only` / `xfail`、无注释断言、无 `# type: ignore` / `noqa`，`Mock()` 与 `FailingTls` 只替换系统边界（socket 请求、TLS 上下文），未 mock `Receiver` 自身或被测逻辑。

### 未进表的提示

- 新用例 `test_failed_handshake_is_logged_from_connection_thread` 在测试线程内同步直调 `process_request_thread`，用例名含 `connection_thread` 但未真正起线程；验证的是该线程体方法本身，接线覆盖成立，属命名准确度提示，非覆盖缺口。
- 该用例仅断言 `any("TLS 握手失败" in message)`，未校验地址或错误文本，且 `Mock()` 作 request 跳过真实 socket 释放；AC-002 的资源释放由真实连接用例独立覆盖，可接受。
- 验证执行：`pytest tests/unit -q` → `106 passed in 0.85s`；`tests/unit/test_screen_receiver.py` 连跑 5 次均 `15 passed`（0.50–0.54s）。mutation 均在 `/private/var/folders/.../t011_r3.*` 临时副本执行，未改动仓库文件。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_slow_handshake_does_not_block_valid_requests`（`:124-136`）在轮询确认 `active_handshakes>=1` 后发真实 TLS `GET /frame`，断言 1.5s 内返回 404；本轮 mutation 用锁串行化 `wrap_socket` 后该用例因 `TimeoutError: _ssl.c:1064` 失败，断言可判红。
- AC-002：TICK-VALID，re_verified。`test_handshake_timeout_releases_slot`（`:154-163`）与 `test_failed_handshake_releases_slot_and_keeps_frame_contract`（`:166-178`）在 `max_handshakes=1` 下断言连接被关闭、随后 POST 204 / GET 200（body==`FRAME_BYTES`）/ GET 404；本轮 mutation 删除 `handshake_slots.release()` 后 4 条释放与上限用例全红，断言可判红。

coverage = 2 / 2

### 结论

- 前轮 finding 复核：f001 / f002 / f003 保持闭环；f004、f005 已按证据真修并闭环，5 条均闭环。
- 改测方向复核：无。
- 本轮新发现：0 条。
- 未进表的提示：见上（新用例命名/断言强度、验证执行与 mutation 隔离说明）。
- 总体判断：两条 AC 在当前 worktree 上均由可判红的真实 TLS 用例支撑，前轮 minor 已补齐，无新增阻断项。
- 系统性 follow-up：无（问题均在 t011 新增测试/实现内，不构成跨 task 测试基础设施缺口）。

verdict: PASS
