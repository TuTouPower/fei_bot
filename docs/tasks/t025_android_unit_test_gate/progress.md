---
tid: "t025"
slug: "android_unit_test_gate"
title: "日常门禁运行 Android JVM 单测"
status: "done"
branch: "t025_android_unit_test_gate"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "663d76f581eb7bff805dd2b6f1aacc07c4fe1f35"
spec_source_sha: "663d76f581eb7bff805dd2b6f1aacc07c4fe1f35"
depends_on: ""
conflicts_with: ""
note: "来源 p021; review single -> full: 用户要求代码与测试双审阅"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 缺口复现：`./src/gradlew -p src assembleDebug lintDebug --dry-run` 任务图中无 `:app:testDebugUnitTest`，与 p021 描述一致。
- 测试先行：临时新增 `ZzGateProbeTest`（断言失败，未入库）后执行 `:app:testDebugUnitTest`，Gradle 报 `34 tests completed, 1 failed` 并 `BUILD FAILED`，退出码 1，证明失败可传播。
- 实现：`docs/blueprint/testing.md` 的 `test_cmd` 在 Gradle 行追加 `:app:testDebugUnitTest`；同步 `verification_notes`、门禁类别清单与首段范围说明。
- 验收：按新 `test_cmd` 全量执行，临时失败用例在位时命令退出码 1（`:app:assembleDebug`、`:app:lintDebug` 已执行，失败于 `:app:testDebugUnitTest`）；移除临时用例后同一入口退出码 0，`src/app/build/test-results/testDebugUnitTest/` 共 33 项 0 失败 0 跳过，含 `FrameThrottlePolicyTest` 5、`ReconnectBackoffPolicyTest` 3、`SharingStatusFormatterTest` 2；`:app:testDebugUnitTest --rerun-tasks` 强制重跑亦通过。
- 决策：不新增 App 行为用例、不调整 Gradle 版本，符合非范围；不新增文档断言类 Python 测试，避免用测试固定文档文本，验收以真实命令执行为准。
- 来源 p021 按 task 依赖与约束保留原内容和 `status: todo`，不在本 task 关闭。
- review：用户要求代码与测试双审阅，`review-upgrade` 升 full。
- Round 1（full：code/test）均 PASS，code 提 2 条 minor；已修：门禁类别清单改为「JVM 用例（含 Robolectric 场景）」；`test_cmd` 四步改为 `&&` 串联，JVM 单测失败即中断后续命令并返回非零。修改后按新命令块全量重跑退出码 0（274 项 Python 单测、389 通过 1 跳过 contract、BUILD SUCCESSFUL），进入 Round 2 复审。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T13:30:30+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t025_code_f001|minor|已修|门禁类别清单把三个纯 JVM 用例误标为 Robolectric，改为「JVM 用例（含 Robolectric 场景）」|docs/blueprint/testing.md:62|
|t025_code_f002|minor|已修|`test_cmd` 四步改为 `&&` 串联，JVM 单测失败即短路并返回非零，与正文结论一致|docs/blueprint/testing.md:30-36|

### Round 2 (2026-12-02T13:42:08+08:00)

Round 2 零 finding；前轮两条 minor 经独立复核确认已消除，code/test 均 PASS。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：按更新后的 `test_cmd` 全量执行退出码 0：`py_compile` 通过、`pytest tests/unit` 274 项通过、Gradle `assembleDebug lintDebug :app:testDebugUnitTest` BUILD SUCCESSFUL（`src/app/build/test-results/testDebugUnitTest/` 9 个 testsuite、33 项 0 失败 0 跳过，含 `FrameThrottlePolicyTest` 5、`ReconnectBackoffPolicyTest` 3、`SharingStatusFormatterTest` 2）、contract 389 通过 1 跳过；`--rerun-tasks` 强制重跑通过。
- 黑盒：未执行（本轮按用户安排用离线测试验收，真机黑盒另有队列在跑）；按 `testing.md` 未接真机约定以 `test_cmd` 静态与构建检查验收，`tests/e2e/test_testapp.py` 与 `run_regression.py --mode all` 待真机队列补跑。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：`test_testapp.py` 全量 11/11 通过（11 类页面能力），确认日常门禁涉及的设备回归入口可用；`run_regression.py --mode all` 因取屏 App 无法进入共享状态被阻断，未完成。
- review：full 双审阅（code/test）两轮均 PASS；Round 1 两条 minor 已修，Round 2 零 finding，reviewed_scope `160ad0df0cb4a000`。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- `docs/blueprint/testing.md` 的 `test_cmd` 加入 `:app:testDebugUnitTest` 并以 `&&` 串联，JVM 单测失败即门禁非零；验证范围、门禁类别清单同步更新。
- 来源 `docs/pending/p021_android_unit_test_gate.md` 按 task 依赖与约束保留原内容和 `status: todo`，本 task 不关闭。
- 评审提示范围外：`src/testapp` 单测仍未在日常门禁，按非范围处理，本 task 不扩展。

### 长期文档闭环

- specs_index: not_applicable: 当前仓库无已登记长期 spec（`docs/specs/` 无 active 条目），修复契约记录于本 task。
- 无正式 spike。
