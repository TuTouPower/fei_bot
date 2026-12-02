---
tid: "t011"
slug: "receiver_tls_accept"
title: "接收端 TLS 握手并发"
status: "done"
branch: "t011_receiver_tls_accept"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "763e7764428e884f67e1144c5c9298494254c3a2"
spec_source_sha: "763e7764428e884f67e1144c5c9298494254c3a2"
depends_on: ""
conflicts_with: ""
note: "来源 p007"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先验失败。5 项新用例先红（构造参数缺失）；另用旧实现离线探针复现：一个停滞的 TCP 连接使合法 TLS 客户端在 1.5 秒超时内无法完成握手。
- 接受循环不再同步 `wrap_socket`；TLS 握手移到连接线程，主循环继续接纳连接。
- 握手受独立超时与并发上限约束：超时、失败或并发已满时关闭连接；成功后恢复 HTTP 连接超时并交给原处理线程。
- 本地真实 TLS 回归覆盖慢握手期间合法请求、POST/GET/401 契约、超时释放、失败释放与并发上限。
- 测试 review 判 FAIL（关闭判断把超时当已关闭），按规则撤回全部 AC 打勾。修复：严格区分超时与关闭、暴露 `active_handshakes` 供测试轮询、补单槽超时/失败释放与 POST-after-failure 用例，并用两个 mutation 验证可判红；重新验证后重新打勾。
- 验证：106 项 Python 单测、Python 语法、Android Debug 构建与 lint、模板契约 389 通过 / 1 跳过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T07:30:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t011_code_f001|minor|已修|握手拒绝/失败日志改为 INFO，`serve` 启动时配置日志级别，默认路径可见|scripts/screen_receiver.py|
|t011_test_f001|important|已修|`_closed_by_server` 不再把等待超时当已关闭；新增单槽释放与并发上限用例，并用 mutation 验证可判红|tests/unit/test_screen_receiver.py|
|t011_test_f002|minor|已修|用 `active_handshakes` 轮询替代固定 sleep，确认停滞连接已占槽后再断言|tests/unit/test_screen_receiver.py、scripts/screen_receiver.py|
|t011_test_f003|minor|已修|新增 import 合并到文件顶部|tests/unit/test_screen_receiver.py|

### Round 2 (2026-12-02T07:40:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t011_code_f002|minor|已修|握手失败与拒绝日志限流为每秒最多一条，并汇总省略条数|scripts/screen_receiver.py、tests/unit/test_screen_receiver.py|
|t011_test_f004|minor|已修|新增用例经 `process_request_thread` 触发失败握手并断言日志，覆盖接线；限流用例保留|tests/unit/test_screen_receiver.py|
|t011_test_f005|minor|已修|参数化覆盖 `handshake_timeout<=0` 与 `max_handshakes<=0` 的拒绝分支|tests/unit/test_screen_receiver.py|

### Round 3 (2026-12-02T07:52:00+08:00)

Round 3 零 finding（代码轴与测试轴均 PASS，reviewed_scope `7392c803aab994fb`）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法、106 项 Python 单测（新增 9 个 TLS 用例，含真实握手与日志接线）、Android Debug 构建与 lint 通过，模板契约 389 通过 / 1 跳过。
- 黑盒：接收端在本机用自签证书建立真实 TLS 连接完成接入与帧契约验证；真机 `tests/e2e/test_testapp.py` 与本次改动无关，ADB 设备未连接亦未执行。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py --only 首页` 1/1 通过，确认设备安装与启动链路正常；接收端 TLS 接入与本 task 的 AC 已由本机自签证书真实握手覆盖，测试 App 套件无对应真机用例。
- review：第 3 轮代码轴与测试轴均 PASS（`7392c803aab994fb`），零新增 finding；前两轮 8 条 finding 全部已修并复验。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- TLS 握手与接入循环隔离、握手资源上限与失败释放保留在 t011 worktree。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec。已更新 README 与架构的接收端连接说明。
