---
tid: "t030"
slug: "current_docs_consistency"
title: "更新 README 与交接事实"
status: "done"
branch: "t030_current_docs_consistency"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "2ba9a24b326f74c3c2796527029f3b12615ace94"
spec_source_sha: "2ba9a24b326f74c3c2796527029f3b12615ace94"
depends_on: ""
conflicts_with: "t016,t023,t028"
note: "来源 p026; review single -> full: 用户明确要求代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先写 `tests/unit/test_docs_consistency.py`：README 测试 App 链接已通过，其余 3 项在旧文档上分别因缺少固定 head_commit、README 仍写 core 3.3.x、handoff 仍把固件记为未编译而判红。
- 更新 README 固件段与 handoff：core 固定为 `esp32:esp32@4.0.0`，区分离线双分支编译已通过、未烧录实机；handoff 记录 `branch: main` 与固定 `head_commit` 基线，并把门禁行刷新为本轮实跑的 292 项单元测试；同步固件头部 core 版本注释。
- Round 1 双审阅 4 条 minor 全部修复：补 arduino-cli 安装入口并统一 core 版本提示；文档测试增加 SHA 与分支祖先关系、旧矛盾表述负向断言和 detached 检出兼容。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T14:05:10+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t030_code_f001|minor|已修|安装指引补 `brew install arduino-cli`，`build.sh` 提示锁定 `esp32:esp32@4.0.0`|README.md、src/firmware/build.sh|
|t030_test_f001|minor|已修|增加 `head_commit` 必须是 handoff 分支祖先的断言|tests/unit/test_docs_consistency.py|
|t030_test_f002|minor|已修|补充 `3.3`、`未编译` 等旧矛盾表述的负向断言|tests/unit/test_docs_consistency.py|
|t030_test_f003|minor|已修|分支解析回退 `refs/remotes/origin/<branch>`，兼容 detached 检出|tests/unit/test_docs_consistency.py|

### Round 2 (2026-12-02T14:08:03+08:00)

Round 2 零 finding。代码与测试双审阅均 PASS，review scope 与最终交付内容一致。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：离线文档一致性 4 项通过，单元测试 292 项通过。Python 语法、Android Debug 构建和 lint 通过，模板契约 389 项通过、1 项按项目验证策略跳过。
- 黑盒：真机黑盒另有队列在跑，本轮未执行，黑盒待补跑。按用户授权，以离线文档一致性测试验收 README 链接、handoff 固定 SHA 与状态区分。
- 黑盒补跑（2026-12-02，魅族 20 已连接 / Awake / commit `008fcfd`）：本 task 仅涉及 README 链接、handoff 固定 SHA 与状态区分，`test_testapp.py` 无对应用例，未运行真机套件；以 `pytest tests/unit/test_docs_consistency.py -q` 复核离线文档一致性并通过。
- review：代码 Round 2 与测试 Round 2 均 PASS，Round 1 的 4 条 minor 全部已修，review scope 与最终交付内容一致（`review_code.md` / `review_test.md`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- README 明确 `esp32:esp32@4.0.0` 下相对/绝对双分支离线编译已通过、固件未烧录实机；测试 App 链接指向 `src/testapp`。
- handoff 记录可解析的 `main` 分支与固定基线 SHA，区分已交付的 `scripts/agent_runtime.py` 编排和待验证的 USB 枚举、绝对 HID、中文输入等实机状态。

### 长期文档闭环

- specs_index: not_applicable: 本次修复契约记录于 t030，未关联长期 spec。
