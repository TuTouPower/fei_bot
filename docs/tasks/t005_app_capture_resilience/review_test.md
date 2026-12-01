# Task review t005（reviewer_focus: 测试）

- task：`t005_app_capture_resilience`
- spec：`docs/tasks/t005_app_capture_resilience/task.md`
- diff_anchor：`57f3c36fbc16da360346497e6709ea0a3611be73`
- target：`git diff 57f3c36fbc16da360346497e6709ea0a3611be73`
- round：1
- reviewed_at：2026-12-02T02:52:45+08:00

reviewed_scope: ab5ef3d3037d78d7

## Findings

### t005_test_f001 - 补充 `forceSend` 与指纹容差边界单测

- 严重度：minor
- 锚点：AC-001 / AC-002 边界覆盖扩展
- 位置：`src/app/src/test/java/com/aifei/agent/service/FrameThrottlePolicyTest.kt`
- 问题：`AiFeiAccessibilityService` 在重连恢复路径中传入 `forceSend = backoff.consecutiveFailures > 0`（`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:151`），且 `FrameFingerprint.matches` 默认 `channelTolerance = 6`（`src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt:24,41`），但当前 `FrameThrottlePolicyTest` 未覆盖 `forceSend = true` 在静止帧下强制发送且重置静止计数，也未覆盖通道差值 6 与 7 的容差边界。
- 建议：在 `FrameThrottlePolicyTest` 增加 `forceSend = true` 与 `channelTolerance`（diff=6 匹配、diff=7 不匹配）两个单测。

### t005_test_f002 - `SharingStatusFormatterTest` 失败详情可改为精确相等断言

- 严重度：minor
- 锚点：测试断言严格性
- 位置：`src/app/src/test/java/com/aifei/agent/service/SharingStatusFormatterTest.kt:41-42,53-54`
- 问题：对 `failure.detail` 使用两次 `.contains(...)` 断言，未验证整体格式（如 `"2s 后重试 · timeout"`）是否包含多余前缀或分隔符异常；同时 `connected(..., lastSuccessTime = null)` 分支未覆盖。
- 建议：将两处 `detail` 断言收紧为 `assertEquals("2s 后重试 · timeout", reconnecting.detail)` 与 `assertEquals("8s 后重试 · HTTP 503", error.detail)`，并补充 `lastSuccessTime = null` 的用例。

## 结论

- 改测方向复核：无（本轮仅新增 3 个测试文件，未修改任何既有测试）
- 本轮新发现：2 条（均为 minor，0 条 blocking）
- 未进表的提示：无
- 总体判断：核心节流决策器、指数退避状态机与状态文案格式化均已有真实且可信的 JVM 单测覆盖，未发现危险模式或假绿，仅有 2 条边界覆盖与断言收紧建议。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查 `src/app/src/test/java/com/aifei/agent/service/FrameThrottlePolicyTest.kt` 的 5 个单测及 `src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 接线，验证了首帧发送、连续静止触发节流与保底心跳、画面变化恢复正常间隔、锁屏 `reset()` 恢复及局部像素变化检测；底层 `takeScreenshot` 与真机帧率属上下文区「有意不测」。
- AC-002：TICK-VALID，re_verified。已核查 `src/app/src/test/java/com/aifei/agent/net/ReconnectBackoffPolicyTest.kt`（3 个单测）与 `src/app/src/test/java/com/aifei/agent/service/SharingStatusFormatterTest.kt`（2 个单测）及 `AiFeiAccessibilityService.kt` / `MainActivity.kt` 状态上报与展示逻辑，验证了指数退避上限、错误阶段升级、成功重置及 UI 状态文案。
- AC-003：TICK-VALID，trust_prior。当前评审环境未配置可用 Java Runtime（执行 `./src/gradlew -p src :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 返回 `Unable to locate a Java Runtime`），无法独立重跑；依赖工作区已产出的 `src/app/build/test-results/testDebugUnitTest/TEST-*.xml`（3 个测试类共 10 个用例全部通过，`skipped="0" failures="0" errors="0"`）、`src/app/build/outputs/apk/debug/app-debug.apk` 与 `src/app/build/reports/lint-results-debug.html`。

coverage = 2 / 3
建议合并前人工抽查 trust_prior 项

verdict: PASS

## Round 2 (2026-12-02T02:54:20+08:00)

reviewed_scope: ab5ef3d3037d78d7

### 前轮 finding 复核

- `t005_test_f001`（minor）：仍存在（本轮仅登记 `docs/pending/p001_app_unit_test_boundaries.md` 并重渲染 prompt，代码与测试未修改；非阻断）。
- `t005_test_f002`（minor）：仍存在（代码与测试未修改；非阻断）。

### 本轮新发现

无。

- 改测方向复核：无
- 本轮新发现：0 条
- 未进表的提示：无
- 总体判断：代码与测试相对 Round 1 未发生变化，仅更新 `reviewed_scope` 锚点并复核 AC，无 blocking finding。
- 系统性 follow-up：无（已有 `docs/pending/p001_app_unit_test_boundaries.md`）

### AC 复验方式

- AC-001：TICK-VALID，re_verified。已核查 `src/app/src/test/java/com/aifei/agent/service/FrameThrottlePolicyTest.kt` 的 5 个单测及 `src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 接线，验证了首帧发送、连续静止触发节流与保底心跳、画面变化恢复正常间隔、锁屏 `reset()` 恢复及局部像素变化检测；底层 `takeScreenshot` 与真机帧率属上下文区「有意不测」。
- AC-002：TICK-VALID，re_verified。已核查 `src/app/src/test/java/com/aifei/agent/net/ReconnectBackoffPolicyTest.kt`（3 个单测）与 `src/app/src/test/java/com/aifei/agent/service/SharingStatusFormatterTest.kt`（2 个单测）及 `AiFeiAccessibilityService.kt` / `MainActivity.kt` 状态上报与展示逻辑，验证了指数退避上限、错误阶段升级、成功重置及 UI 状态文案。
- AC-003：TICK-VALID，trust_prior。当前评审环境未配置可用 Java Runtime（执行 `./src/gradlew -p src :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` 返回 `Unable to locate a Java Runtime`），无法独立重跑；依赖工作区已产出的 `src/app/build/test-results/testDebugUnitTest/TEST-*.xml`（3 个测试类共 10 个用例全部通过，`skipped="0" failures="0" errors="0"`）、`src/app/build/outputs/apk/debug/app-debug.apk` 与 `src/app/build/reports/lint-results-debug.html`。

coverage = 2 / 3
建议合并前人工抽查 trust_prior 项

verdict: PASS
