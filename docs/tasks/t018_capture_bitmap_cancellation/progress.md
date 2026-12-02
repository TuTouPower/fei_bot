---
tid: "t018"
slug: "capture_bitmap_cancellation"
title: "截图 Bitmap 取消期间的所有权"
status: "done"
branch: "t018_capture_bitmap_cancellation"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "a3fbd09b567602fc703281aa083e4af35cfe635c"
spec_source_sha: "a3fbd09b567602fc703281aa083e4af35cfe635c"
depends_on: ""
conflicts_with: ""
note: "来源 p014"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：新增 `CaptureHandoffTest` 无法解析 `captureWithHandoff`，Android 单测编译失败；实现后 5 项行为用例与 2 项 Robolectric Bitmap 用例转绿。
- 实现：新增 `capture_handoff.kt`，`captureWithHandoff` 负责超时与 `CaptureSink` 交接；`deliver` 用 `resume(value, onCancellation)` 在取消/超时时释放，`AtomicBoolean` 守卫重复回调；`captureBitmap` 改为经 sink 交付，成功所有权交给编码循环。
- 服务接线：`withTimeoutOrNull` 移入交接函数，截图失败 `deliver(null)`；回调在取消后仍会创建的资源也走同一释放路径。
- 验证：Android `:app:testDebugUnitTest` 33 项（新增 14 项）、249 项 Python 单测、Python 语法、Android 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查。
- mutation：去掉 `onCancellation` 释放、去掉重复回调守卫，均使对应用例判红。
- 第 1 轮代码 important：`isActive` 检查移到 `hardwareBuffer.use` 外导致取消后回调漏关全屏 buffer；已改回 `use` 内 `return@use null`，并移除两行死 import。
- 第 1 轮测试 important：服务接线零覆盖；已抽出生产 `captureFromScreenshot`、`screenshotCallback`、`captureBitmapWithHandoff`，用 Robolectric 真实 ScreenshotResult/HardwareBuffer/Bitmap 覆盖交付、失败、未激活关 buffer、取消回收与成功可编码。
- 其余测试 minor：exactly-once 计数、成功后 JPEG 可编码、failure 用例显式泛型均已补。
- mutation：置空 release、回调不交付、失败不交付、未激活不关 buffer，均判红（未激活检查外移的变体编译失败）。
- 第 2 轮测试 important 再修：所有权改为结构性保证——`withCapturedScreenshot(timeoutMs, take, block)` 内部 `captureBitmapWithHandoff(...)?.consume(block)`，循环不再持有裸 Bitmap，删除 `.consume` 或去掉 `consume` 的 finally 即判红。新增 `CaptureScreenshotIntoTest` 覆盖生产接线交付、超时后交付释放、consume 抛异常仍回收、consume 正常回收。
- 第 2 轮后 mutation：去掉 sink 交付（2 红）、去掉 wiring 的 consume（1 红）、去掉 consume finally（3 红）、去掉取消释放（5 红）。
- 架构措辞按 code review 建议收敛为「同一实例重复交付不再释放，不同实例各自释放一次」；测试等待 sink 改为 `awaitSink` 循环，消除单次 `yield()` 的调度偶发。
- 第 3 轮测试 minor：取屏接线再抽一层 `takeScreenshotInto`（`take` 函数可注入）；`deliver` 丢弃、`active` 硬编码、`convert` 丢失均判红；补同实例重复交付计次用例。
- 第 4 轮测试 minor：同实例重复交付按 `handedOff` 判等只释放一次（AC-001 字面「不重复释放」）；服务取屏接线再收敛为 `screenshotTaker(take, executor)` 工厂，服务只剩函数引用传递。
- 真机黑盒未执行：ADB 无设备；Bitmap 生命周期用 Robolectric 资源计数覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T20:00:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t018_code_f001|important|已修|`isActive` 检查放回 `hardwareBuffer.use` 内，取消时仍关闭全屏 buffer|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt|
|t018_code_f002|minor|已修|移除无引用的两个 import|src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt|
|t018_test_f001|important|已修|第 1 轮抽生产函数，第 2 轮再改为结构性所有权：`withCapturedScreenshot(...)?.consume(block)`，循环不再持有裸 Bitmap；去掉 deliver、去掉 wiring consume 均判红|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt、src/app/src/test/java/com/aifei/agent/service/|
|t018_test_f002|minor|已修|同实例重复交付改为 `handedOff` 判等后只释放一次，用例断言 `releases == 1`（去掉判等即 1 红）；`consume` finally 由 `CaptureScreenshotIntoTest` 直接断言（去 finally 3 红）|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt、src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt|
|t018_test_f003|minor|已修|成功用例断言交付后的 Bitmap 可 JPEG 编码再回收|src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt|
|t018_test_f004|minor|已修|failure 用例显式 `captureWithHandoff<String>`|src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt|

### Round 2 (2026-12-02T20:40:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t018_code_f003|minor|已修|`captureWithHandoff` 显式 `@OptIn(ExperimentalCoroutinesApi::class)`，消除模块唯一编译警告|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt|
|t018_code_f004|minor|已修|`ScreenshotCallbackTest.kt` 已 `git add -N`，进入 diff 与审查范围|src/app/src/test/java/com/aifei/agent/service/ScreenshotCallbackTest.kt|
|t018_test_f005|minor|已修|服务取屏接线抽为可测 `takeScreenshotInto`；`deliver` 丢弃、`active` 硬编码 `true`、`convert` 回退默认三个 mutation 均判红|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt|
|t018_test_f006|minor|已修|服务不再手写参数转发，改由 `screenshotTaker(take, executor)` 工厂产出 `take`；工厂内 `deliver` 丢弃、`active` 硬编码、`convert` 丢失均判红|src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：Android `:app:testDebugUnitTest` 33 项（含 7 项交接语义 + 2 项 Bitmap 交接 + 3 项回调 + 6 项截图接线/consume）、249 项 Python 单测、Python 语法、Android 构建与 lint、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；Bitmap 生命周期由 Robolectric 与资源计数覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`）：Bitmap 取消/超时所有权属取屏服务内部资源生命周期，`test_testapp.py` 无对应用例，未运行真机套件；设备基线见 t009 全量 11/11 通过，AC 由 Robolectric 与资源计数覆盖。
- review：代码轴与测试轴各 5 轮，最终均 PASS；累积 6 条 finding（1 important + 5 minor）全部闭环，`review_scope` 与当前交付一致。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 截图取消/超时后回调创建的 Bitmap 恰好回收一次（同一实例不重复释放）；成功帧所有权经 `withCapturedScreenshot` 的 `consume` 块交给编码逻辑，块结束即回收。
- 遗留：native 内存压力需真机验证（本 task 以资源计数替代）。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无关联长期 spec；已更新架构中的取屏资源交接约束。
