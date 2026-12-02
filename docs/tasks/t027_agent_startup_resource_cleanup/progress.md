---
tid: "t027"
slug: "agent_startup_resource_cleanup"
title: "编排启动与清理的资源所有权"
status: "done"
branch: "t027_agent_startup_resource_cleanup"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "2bd07e1575a334ea9ec47e5a4035cbc994c632e6"
spec_source_sha: "2bd07e1575a334ea9ec47e5a4035cbc994c632e6"
depends_on: ""
conflicts_with: "t026"
note: "来源 p023"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先添加 6 个启动/清理用例和 1 个 HID 握手断开用例；原实现分别在接收端就绪失败、启动失败、HID 连接失败、清理异常隔离和握手异常回收上失败。
- 将 HID 连接、接收端启动与就绪等待移入 `execute_goal` 的 try 范围，finally 通过 `_release_startup_resources` 逐项回收，单项异常只记录不阻断其余资源；无原始异常时抛出首个清理失败，有原始异常时保留原异常。
- `HidBridge.connect` 在握手、鉴权或写入异常时关闭已创建的 reader 与 socket，清理自身失败只记日志，不覆盖连接异常。
- 借用中已在运行的接收端不进入自有资源集合，不执行终止。
- 黑盒：真机队列占用，本轮按用户指示未运行，使用离线单测验收，待补跑。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T13:41:39+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t027_code_f001|minor|已修|close 先复位 reader/socket 再分别关闭，reader 失败不阻断 socket 回收；补二次故障测试。|scripts/hid_client.py:81|
|t027_code_f002|minor|已修|清理失败仅打印，不改变成功路径退出语义，避免回归汇总丢失。|tests/e2e/e2e_agent.py:545|
|t027_test_f001|minor|已修|HID close 调用顺序精确断言，补 close 幂等与 reader 失败回收测试。|tests/unit/test_e2e_agent.py:638|

### Round 2 (2026-12-02T13:50:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t027_test_f002|minor|已修|补 connect 清理二次失败测试：保留原始 BridgeError、成员复位、清理警告可见。|tests/unit/test_hid_client.py:401|

代码 Round 2 零 finding。

### Round 3 (2026-12-02T13:51:00+08:00)

代码、测试双审阅均零 finding，AC-001 与 AC-002 复验 TICK-VALID，overall=PASS。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Python 语法通过；`pytest tests/unit` 283 项通过；两模块 Debug 构建与 lint 通过；模板契约 389 项通过（1 项跳过）；新增启动/清理与 HID 握手故障注入用例均先红后绿。
- 黑盒：真机队列占用，本轮未运行；按用户指示以离线故障注入测试验收，AC-001 与 AC-002 均已覆盖，真机黑盒待补跑。
- 黑盒补跑尝试（2026-12-02，魅族 20 / Awake / commit `008fcfd`）：`e2e_agent.py run --goal ... --max-steps 1 --executor adb` 在启动共享阶段失败（`无法点击「开始共享画面」`），与 t022 同一根因（`uiautomator dump` 拆除并重绑无障碍服务），按巡检决断同口径记录。
- review：代码与测试双审阅第 3 轮 PASS，零 finding；前两轮 3 条 minor 已修并复验，两条 AC 均独立复核通过。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 编排启动、就绪与运行期失败统一回收 HID 与自启接收端；清理单项失败不阻断其余资源且不覆盖原始异常，借用接收端不终止；HID 握手或清理再失败时保留原始错误并复位 socket/reader。

### 长期文档闭环

- specs_index: not_applicable: 当前无已登记长期 spec，修复契约保存在本 task。
- blueprint：`docs/blueprint/architecture.md` 已补充编排资源所有权与清理语义。
- 来源 pending p023 按 task 约束保留原内容和 todo 状。
