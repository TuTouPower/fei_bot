---
tid: "t001"
slug: "agent_runtime"
title: "生产化 Mac 决策编排、中文输入与纯视觉 E2E 回归"
status: "done"
branch: "t001_agent_runtime"
worktree: ""
review_level: "single"
review_limit: "5"
verify_limit: "5"
diff_anchor: "57f3c36fbc16da360346497e6709ea0a3611be73"
spec_source_sha: "57f3c36fbc16da360346497e6709ea0a3611be73"
depends_on: ""
conflicts_with: ""
note: ""
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02：检查魅族 20（`adb-381QYFF4223B3-0zCFN2._adb-tls-connect._tcp`）状态为 `mWakefulness=Dozing`、`mDreamingLockscreen=true`、`isKeyguardShowing=true`；默认输入法为 `com.tencent.wetype/.plugin.hld.WxHldService`（另有 `com.sohu.inputmethod.sogou.meizu/.SogouIME`）。因真机锁屏无法解锁，Flyme 输入法候选词 `UNVERIFIED-SPIKE` 与 `AC-005 [deploy]` 阻塞待解锁后验证。
- 2026-12-02：完成 `AC-001`~`AC-004` 离线实施：新增 `scripts/agent_runtime.py`、`scripts/chinese_input.py`、`tests/e2e/run_regression.py` 及 `tests/unit/` 单测，重构 `tests/e2e/e2e_agent.py` 复用正式运行时并保持既有 CLI 兼容，同步更新 `docs/blueprint/{architecture,domain,testing}.md`。
- 2026-12-02：魅族 20 解锁后完成 `UNVERIFIED-SPIKE` 实测（`TestFormActivity` + `com.tencent.wetype/.plugin.hld.WxHldService` + `TestTextReceiver`）并通过 `preflight t001 --require-verified`。配合 `mock_hid_bridge.py` 与 `WORKBUDDY_MODEL=fast-model`（`hy4flash-free` 网关当日返回 503 `no_healthy_account`）跑通纯视觉跨页面回归 `vision_only_list_and_back`（6 步 finished）及 `TestFormActivity` 中文输入「你好，测试」（4 步 finished），`AC-005` 实测通过并勾选。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T02:59:00+08:00)

Round 1 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest tests/unit -q` 31 passed；`pytest .repo_template/tests -q -m contract` 389 passed, 1 skipped
- 黑盒：魅族 20 解锁 + `mock_hid_bridge.py` + `WORKBUDDY_MODEL=fast-model` 实测：`run_regression.py --mode vision_only`（`vision_only_list_and_back` 6 步 finished）与 `e2e_agent.py run` 中文输入「你好，测试」（4 步 finished）均通过
- review：Round 1 独立通用审查 PASS（零 finding，reviewed_scope `033ab78877bc4886`，AC-001~AC-005 均为 TICK-VALID）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 抽离正式决策编排运行时 `scripts/agent_runtime.py`（支持单步/多步循环、高风险与非白名单包名拦截、卡死检测恢复与安全终止、纯视觉模式）及中文输入策略模块 `scripts/chinese_input.py`，重构 `tests/e2e/e2e_agent.py` 并新增 `tests/e2e/run_regression.py` 与 `tests/unit/` 单测，同步更新 `docs/blueprint/{architecture,domain,testing}.md`。

### 长期文档闭环

- specs_index: not_applicable: `task.md` 关联 spec 为无，无长期 spec 变更。
