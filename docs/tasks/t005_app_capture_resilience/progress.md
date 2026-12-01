---
tid: "t005"
slug: "app_capture_resilience"
title: "加固取屏 App 画面节流与网络重连"
status: "done"
branch: "t005_app_capture_resilience"
worktree: ""
review_level: "full"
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

- 新增纯 Kotlin 帧节流决策器 `FrameThrottlePolicy` 与像素指纹 `FrameFingerprint`（`src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt`）：连续 3 帧静止后采集间隔由 1s 拉长至 2.5s，同时保证 3.5s 保底心跳帧（小于接收端 5s `FRAME_TTL`），画面变化或锁屏解锁后立即恢复 1s 正常采集频率。
- 新增纯 Kotlin 指数退避状态机 `ReconnectBackoffPolicy`（`src/app/src/main/java/com/aifei/agent/net/reconnect_backoff.kt`）与状态文案格式化器 `SharingStatusFormatter`（`src/app/src/main/java/com/aifei/agent/service/sharing_status.kt`）：失败按 1s→2s→4s→8s→16s 退避持续重连并在 `MainActivity` 展示主状态与 `tvDetail` 详情，网络或 Wi-Fi 恢复后无需重启服务即可恢复发帧。
- 保持最小权限边界：`AndroidManifest.xml` 与 `accessibility_service_config.xml` 未引入任何点击/滑动/输入执行权限或接口。
- 同步更新 `docs/blueprint/architecture.md` 的数据流节流与重连说明。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T02:53:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t005_test_f001|minor|遗留|非阻塞测试边界扩展，已登记 pending 后续补充 `forceSend` 与 `channelTolerance` 边界用例|p001|
|t005_test_f002|minor|遗留|非阻塞断言收紧建议，已登记 pending 后续改为精确相等断言并补 `lastSuccessTime = null` 用例|p001|

### Round 2 (2026-12-02T02:54:25+08:00)

Round 2 零 finding（追加 `p001` 后对齐 `reviewed_scope` 复审，code/test 均 PASS）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`./src/gradlew -p src :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 通过（3 个测试类 10 个 JVM 单测全绿）；`docs/blueprint/testing.md` `test_cmd` 全量通过（`py_compile` 通过、`pytest tests/unit -q` 16 passed、`assembleDebug lintDebug` 通过、`pytest .repo_template/tests -q -m contract` 389 passed, 1 skipped）
- 黑盒：未执行（无解锁魅族 20 真机；按 `docs/blueprint/testing.md` 规定以 `test_cmd` 静态、单测与构建检查作为替代验收）
- review：Round 1 & Round 2 `review_code.md` PASS（0 finding，AC-001/002/003 全部 TICK-VALID）；`review_test.md` PASS（Round 1 2 minor finding 已登记 `p001` 遗留，Round 2 0 新 finding；AC-001/002 TICK-VALID re_verified，AC-003 TICK-VALID trust_prior）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 完成取屏 App 静止画面节流（含 3.5s 保底心跳帧）、网络失败指数退避重连与 UI 状态反馈，并通过 `:app:testDebugUnitTest`、`:app:assembleDebug`、`:app:lintDebug` 与仓库 `test_cmd`。遗留：`p001`。

### 长期文档闭环

- specs_index: not_applicable: `task.md` 上下文区关联 spec 为「无」，本 task 无长期 spec 索引变更。
