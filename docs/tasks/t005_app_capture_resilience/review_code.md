# Task review t005（reviewer_focus: 代码）

- task：`t005_app_capture_resilience`
- spec：`docs/tasks/t005_app_capture_resilience/task.md`
- diff_anchor：`57f3c36fbc16da360346497e6709ea0a3611be73`
- target：`git diff 57f3c36fbc16da360346497e6709ea0a3611be73`
- round：1
- reviewed_at：2026-12-02T02:52:44+08:00

reviewed_scope: ab5ef3d3037d78d7

## Findings

无（本次变更在规格合规、正确性、安全、并发/资源释放与边界条件上未发现缺陷）。

## 结论

- 本轮新发现：0 条
- 未进表的提示：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 中 `startSharing` 函数近似圈复杂度约 14（≥ 10 提示阈值、未达 15 finding 阈值），后续可考虑将单帧采集与上送分支提取为独立 helper；所有修改与新增源码文件行数均低于 400 行阈值（最大为 `AiFeiAccessibilityService.kt` 299 行）。
- 总体判断：实现完整满足 AC-001 至 AC-003，严格守住采集与执行分离及 TLS + Bearer 鉴权边界，无 blocking 或 minor finding。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt`（`FrameThrottlePolicy.evaluate`）与 `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt`（`startSharing` L116-L157），连续静止达 3 帧后间隔拉长至 2500ms 并保留 3500ms 保底心跳，画面变化立即恢复 1000ms，锁屏/熄屏时 `!canCapture()` 重置节流器并暂停。
- AC-002：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/net/reconnect_backoff.kt`、`src/app/src/main/java/com/aifei/agent/service/sharing_status.kt`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt`（L148-L181）与 `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt`（L170-L173），`IOException` 触发 1s-16s 指数退避并更新 `tvStatus`/`tvDetail`（重连中/连接异常），`forceSend` 确保恢复后无需重启服务即可继续发帧。
- AC-003：TICK-VALID，re_verified。在工作区执行 `./src/gradlew -p src :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain`（按 `docs/blueprint/testing.md` 配置 `JAVA_HOME` 与 `ANDROID_HOME`），退出码 0（`BUILD SUCCESSFUL`）。

coverage = 3 / 3

verdict: PASS

## Round 2 (2026-12-02T02:54:11+08:00)

- round：2
- reviewed_at：2026-12-02T02:54:11+08:00

reviewed_scope: ab5ef3d3037d78d7

## Findings

无（`git status --short` 仅新增 `docs/pending/p001_app_unit_test_boundaries.md` 及两份 review 报告，代码与测试未发生任何修改）。

## 结论

- 前轮 finding 复核：Round 1 无 finding，本轮代码与测试无变更。
- 本轮新发现：0 条
- 未进表的提示：同 Round 1，`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 中 `startSharing` 近似圈复杂度约 14（≥ 10 提示阈值、未达 15 finding 阈值）。
- 总体判断：代码与测试未变更，实现仍完整满足 AC-001 至 AC-003，无 blocking 或 minor finding。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/service/frame_throttle.kt`（`FrameThrottlePolicy.evaluate`）与 `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt`（`startSharing` L116-L157），连续静止达 3 帧后间隔拉长至 2500ms 并保留 3500ms 保底心跳，画面变化立即恢复 1000ms，锁屏/熄屏时 `!canCapture()` 重置节流器并暂停。
- AC-002：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/net/reconnect_backoff.kt`、`src/app/src/main/java/com/aifei/agent/service/sharing_status.kt`、`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt`（L148-L181）与 `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt`（L170-L173），`IOException` 触发 1s-16s 指数退避并更新 `tvStatus`/`tvDetail`（重连中/连接异常），`forceSend` 确保恢复后无需重启服务即可继续发帧。
- AC-003：TICK-VALID，re_verified。Round 1 已独立执行 `./src/gradlew -p src :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --console=plain` 并通过（`BUILD SUCCESSFUL`），本轮代码与测试未修改。

coverage = 3 / 3

verdict: PASS
