# Task review t018（reviewer_focus: 代码）

- task：`t018_capture_bitmap_cancellation`
- spec：`docs/tasks/t018_capture_bitmap_cancellation/task.md`
- diff_anchor：`a3fbd09b567602fc703281aa083e4af35cfe635c`
- target：`git diff a3fbd09b567602fc703281aa083e4af35cfe635c`
- round：1
- reviewed_at：2026-12-02T11:43:35+08:00

## Findings

### t018_code_f001 - 取消/超时后的截图回调泄漏 ScreenshotResult.hardwareBuffer

- 严重度：important

- 锚点：行为缺陷（资源泄漏）+ AC-001 取消路径：协程已停止时回调到达，`HardwareBuffer` 未关闭

- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:221-222`

- 问题：本次重构把取消检查从 `result.hardwareBuffer.use { ... }` 内部提到外部：

    ```kotlin
    override fun onSuccess(result: ScreenshotResult) {
        if (!sink.isActive) return              // 221
        val captured = result.hardwareBuffer.use { buffer -> ... }  // 222
    ```

    `a3fbd09` 版本是 `val captured = result.hardwareBuffer.use { buffer -> if (!continuation.isActive) return ... }`——`use` 是 inline，非本地 `return` 仍会走它的 `finally`，buffer 被 `close()`。现在早退发生在进入 `use` 之前，`ScreenshotResult.hardwareBuffer`（`AutoCloseable`，框架把关闭责任交给回调方）永远不关闭。

    失败场景：共享循环持有一帧在途时用户停止共享（`stopSharing` → `job.cancel()`），或截图超过 `CAPTURE_TIMEOUT_MS` 后回调才到达；此时 `sink.isActive` 为 false，回调直接返回，每发生一次就泄漏一个全屏 `AHardwareBuffer`（GPU/原生内存，通常还带 fd）。这与本 task「取消期间资源所有权」的目标正好落在同一条路径上，且现有测试只覆盖 `captureWithHandoff` 与 Robolectric Bitmap，不覆盖 `captureBitmap().onSuccess`；lint 与单测均绿灯，无法发现。

- 建议：把 `if (!sink.isActive) return` 移回 `result.hardwareBuffer.use { ... }` lambda 内，恢复非本地 return 触发的 `close()`；或直接删除该检查，统一由 `sink.deliver(captured)` 在取消时走 `onCancellation` 释放（已创建 Bitmap 时也一并回收）。

### t018_code_f002 - AiFeiAccessibilityService 残留未使用 import

- 严重度：minor
- 锚点：死代码（未使用的 import）
- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:31`、`:37`
- 问题：`import kotlinx.coroutines.suspendCancellableCoroutine` 与 `import kotlin.coroutines.resume` 在 `captureBitmap` 改走 `captureWithHandoff` 后已无任何引用（`grep` 仅命中 import 行本身；`withTimeoutOrNull` 的 import 已正确删除），编译器与 lint 不报，属遗留死代码。
- 建议：删除这两行 import。

## 结论

- 前轮 finding 复核：无（Round 1）。
- 本轮新发现：2 条（1 important、1 minor）。
- 未进表的提示：
    - 文件规模：`AiFeiAccessibilityService.kt` 299 行、`capture_handoff.kt` 51 行、`CaptureHandoffTest.kt` 93 行、`CaptureBitmapHandoffTest.kt` 50 行，均低于实现源码 400 / 测试 600 阈值，不出 finding。
    - 圈复杂度：`captureBitmap` 约 7、`captureWithHandoff` 约 5，均低于 10，无提示。
    - 范围外观察（低置信度、未出 finding）：`capture_handoff.kt:38-41` 对任何重复 `deliver` 的值一律 `release`；若同一实例在成功交接后再次交付（回调契约违约），会回收调用方正在使用的 Bitmap。当前调用方在 `onSuccess` 顶部有 `isActive` 守卫，实际不可达。
    - 范围外观察（低置信度、未出 finding）：`ScreenshotResult.hardwareBuffer.use` 的 `close()` 抛异常时 `sink.deliver` 不会被调用，只能等 4s 超时返回 null（Bitmap 也会随之丢失）。该行为在 `a3fbd09` 已存在，非本次引入。
- 总体判断：取消/超时路径的 Bitmap 交接与「恰好释放一次」实现正确、AC 打勾成立，但重构把 `HardwareBuffer` 的关闭挪到了取消早退之后，新增一处真实资源泄漏（f001），阻断 PASS。
- 系统性 follow-up：无（缺陷为 task 内引入，现有 backlog 无等价条目）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:37-47` 以 `finished` CAS 守卫重复回调、以 `resume(value, onCancellation = { release(value) })` 在取消/超时后释放；`CaptureHandoffTest` 的取消、超时、重复交付、失败四例与 `CaptureBitmapHandoffTest` 的取消后交付例独立重跑通过（`--rerun-tasks`，7/7 绿）。注：同路径上的 `HardwareBuffer` 泄漏属另一类资源，见 f001。
- AC-002：TICK-VALID，re_verified。成功交付走 `capture_handoff.kt:46`，不触发 release；`AiFeiAccessibilityService.kt:157` 先编码、`:183-187` 在 `finally` 中按 `isRecycled` 回收恰好一次，Robolectric 用例断言交付后 Bitmap 仍可用、由持有方回收。

coverage = 2 / 2

reviewed_scope: 4e7bad17fe4dd7e7

verdict: FAIL

## Round 2 (2026-12-02T12:06:21+08:00)

reviewed_scope: f72f053847723bb7

### t018_code_f003 - 释放通道使用实验性协程 API 但未显式 opt-in

- 严重度：minor
- 锚点：可维护性 / 健壮性（依赖实验 API，缺编译期保护）
- 位置：`src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt:51`
- 问题：`continuation.resume(value, onCancellation = { release(value) })` 属 `@kotlinx.coroutines.ExperimentalCoroutinesApi`，`src/app/src/main/java` 下无任何 `@OptIn`。`:app:compileDebugKotlin` 对该调用输出 Kotlin 警告 `This declaration needs opt-in. Its usage should be marked with '@kotlinx.coroutines.ExperimentalCoroutinesApi' or '@OptIn(...)'`，是该模块唯一编译警告。这一行是 AC-001「取消/超时后恰好释放一次」的唯一释放通道，语义依赖实验 API，协程库升级时只有行为漂移、没有编译期提示。
- 建议：在 `captureWithHandoff` 上加 `@OptIn(ExperimentalCoroutinesApi::class)`，保留现有 `resume(value, onCancellation)`；不要退回 `invokeOnCancellation { release } + resume(value)`，那会重开「已交付仍被释放」的竞态。

### 前轮 finding 复核

- t018_code_f001（important，取消路径漏关 `ScreenshotResult.hardwareBuffer`）：已消除。`capture_handoff.kt:75-77` 现为 `result.hardwareBuffer.use { buffer -> if (!active) return@use null ... }`，早退仍在 inline `use` 内，`close()` 照常执行；`ScreenshotCallbackTest > inactive converter closes the hardware buffer and delivers nothing` 断言 `hardware.isClosed` 并通过。仓库外副本把 `use` 改成 `let` 后该用例转红（30 项 1 失败），确认关闭行为由测试真实绑定，而非假绿。
- t018_code_f002（minor，死 import）：已消除。`AiFeiAccessibilityService.kt`、`capture_handoff.kt` 的 import 逐条与正文比对无零引用项；`suspendCancellableCoroutine` / `withTimeoutOrNull` / `kotlin.coroutines.resume` 已移出服务文件，只在 `capture_handoff.kt` 保留必需项。当前仅剩测试文件 `CaptureHandoffTest.kt:6` 的 `delay` 未使用（见提示，归测试轴）。

### 本轮结论

- 本轮新发现：1 条（minor）。
- 审查期间工作树变动（需知悉）：11:57–12:01 实现侧仍在改代码——`AiFeiAccessibilityService.kt` 11:57:45、`capture_handoff.kt` 11:58:35 与 12:00:03、`CaptureHandoffTest.kt` 12:01:13、`CaptureBitmapHandoffTest.kt` 12:01:17；期间 `withCapturedScreenshot` 一度写作 `?.let(block)`（成功路径不回收 Bitmap），随后改为 `?.consume(block)`。本报告以 12:05 后稳定内容为准（`reviewed_scope: f72f053847723bb7`），全部复跑与 mutation 都在该状态上完成。
- 未进表的提示：
    - 文件规模：`capture_handoff.kt` 139 行、`AiFeiAccessibilityService.kt` 248 行（净减 51）、`CaptureBitmapHandoffTest.kt` 155 行、`CaptureHandoffTest.kt` 99 行、`ScreenshotCallbackTest.kt` 75 行，均低于实现 400 / 测试 600 阈值。
    - 圈复杂度：`captureWithHandoff` ≈ 6、`captureFromScreenshot` ≈ 7、`withCapturedScreenshot` ≈ 2，低于 10。`startSharing` 内层循环 lambda（`AiFeiAccessibilityService.kt:107-186`）≈ 20，本 task 只是把原 try/finally 换成 `withCapturedScreenshot` 回调，分支未增，仅提示后续可再拆。
    - 覆盖残余（交测试轴）：`AiFeiAccessibilityService.kt:130-136` 的 `take` lambda 里那次 `takeScreenshot(...)` 调用仍无测试——仓库外副本把 `screenshotCallback(active, deliver)` 换成 `screenshotCallback(active) {}` 后 30 项仍全绿。其余接线（转换、回调、交接、`consume` 回收）已由 `ScreenshotCallbackTest` 与 `CaptureScreenshotIntoTest` 覆盖，AC 证据不再依赖未覆盖语义。
    - 既有行为（非本 task 引入）：`capture_handoff.kt:78-96` 的 `runCatching { }.getOrNull()` 吞掉包括 `OutOfMemoryError` 的 `Throwable` 且不写日志，失败只体现为 UI「当前画面无法捕获」；`a3fbd09` 已如此，不据此出 finding，建议转 pending 收录。
    - 文档措辞：`docs/blueprint/architecture.md` 新增句「重复回调也只释放一次」偏松——`deliver` 对首次交付后的每次非空交付各释放一次（同一实例重复交付会二次 `recycle`，只是 `Bitmap.recycle` 幂等）；真实回调每次 `onSuccess` 都重新转换，不会触发。建议改为「所有权只移交一次；额外交付按各自资源各释放一次」。
    - 结构提示（低置信度）：`captureWithHandoff` → `captureBitmapWithHandoff` → `withCapturedScreenshot` → `consume` 共四层，`captureBitmapWithHandoff` 只有 `withCapturedScreenshot` 一个调用方；若后续不出现第二个使用者，可合并层数以降低阅读成本。
    - 日常门禁 `docs/blueprint/testing.md` 的 `test_cmd` 不含 `:app:testDebugUnitTest`，Android 单测需手工执行；对应既有 backlog t025，不重复报告。
- 总体判断：取消/超时路径的 `HardwareBuffer` 关闭、Bitmap 恰好释放一次、成功帧所有权与 `finally` 回收三项语义均按 AC 落地，经 30 项单测与 5 组仓库外 mutation 交叉验证；仅剩一条编译警告级 minor，不阻断。
- 系统性 follow-up：无新增（Android 单测未入门禁对应既有 t025）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:43-51` 以 `finished` CAS 保证所有权只移交一次，以 `resume(value, onCancellation = { release(value) })` 在超时/取消/停止共享后释放；取消后到达的回调先经 `captureFromScreenshot`（`:75-77`，检查在 `use` 内故 `HardwareBuffer` 必关）再走 `deliver`；`sink.isActive` 与 `sink::deliver` 的接线由 `withCapturedScreenshot`（`:126-132`）统一。隔离副本 `:app:testDebugUnitTest --rerun-tasks` 30/30 绿；5 组 mutation（`use`→`let` 1 红、删 `onCancellation` 5 红、删 `finished` 守卫 1 红、`?.consume`→`?.let` 1 红、`consume` 不回收 3 红）确认测试与实现同源。
- AC-002：TICK-VALID，re_verified。成功交付走 `:51` 正常 resume 分支，不触发 release；`withCapturedScreenshot` 以 `?.consume(block)`（`:115-120`、`:132`）在 `finally` 回收，服务循环 `AiFeiAccessibilityService.kt:128-185` 已移除自带 try/finally 后仍有且仅有这一处回收；`CaptureScreenshotIntoTest > production wiring delivers the captured frame to the caller` 断言 block 执行后 `isRecycled`，`consume releases the bitmap exactly once after the frame work` 断言返回值可用后再回收；`:app:assembleDebug lintDebug` BUILD SUCCESSFUL。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T12:09:15+08:00)

reviewed_scope: f72f053847723bb7

派审时给定的上一版报告 scope 为 `ca7a5f4793c66af5`。落笔期间该文件被外部改写（现 Round 2 标注 `12:06:21`、scope `f72f053847723bb7`），内容已自审同一批变更；本小节仍按派审要求独立复核当前工作树（`f72f053847723bb7`）。相对 `ca7a5f` 的变化集中在所有权结构：新增 `withCapturedScreenshot` / `CapturedBitmap.consume`，循环不再持有裸 `Bitmap`；`@OptIn` 补齐；`ScreenshotCallbackTest.kt` 进入 diff；新增 `CaptureScreenshotIntoTest`。复核代码、测试与构建，未发现新的实现缺陷。

### 本轮 finding

无。本轮未使用新 `finding_id`（下一轮可用起点仍为 `t018_code_f005`）。

### 语义迁移等价性核对（本轮专项）

- 所有权：`capture_handoff.kt:126-132` 为 `captureBitmapWithHandoff(timeoutMs){...}?.consume(block)`。`consume`（`:115-120`）以 `try/finally` 回收，仅在 `!bitmap.isRecycled` 时 `recycle()`。循环只拿 `CapturedBitmap` 并在 block 内同步使用，block 结束（含异常/提前 return）必定回收；与旧代码 `try { ... } finally { captured.bitmap.recycle() }` 等价。
- 修复旧泄漏窗口：旧实现中 `canCapture()` 在 `try/finally` 之前求值，若其抛异常则 Bitmap 泄漏；新结构把 `!canCapture()` 放进 `consume` 的 block，该异常也会被 `finally` 回收。属改善，非回归。
- `!canCapture()` 二次检查：旧代码在 `withTimeoutOrNull` 返回后、null 判断前执行；新代码作为 block 首句执行（`AiFeiAccessibilityService.kt:138-142`），成功帧路径语义一致（不编码、不发送、reset throttle/backoff、IDLE 轮询、Bitmap 由 `consume` 回收）。
- 超时/失败分支：旧 `captured == null` → `report("当前画面无法捕获…")` + `continue`；新 `?: run`（`:182-185`）→ 同文案 + `IDLE_POLL_INTERVAL_MS`，随后 `delay(nextDelayMs)`（`:186`）。等价。
- 唯一非等价点（非缺陷）：截图为 null 且当次 `canCapture()` 为 false 时，旧代码先命中 `!canCapture()` 报「屏幕已锁定或熄屏」并 reset，新代码走 `?:` 报「当前画面无法捕获」。仅状态文案不同，下一次轮询顶部（`:113-119`）即恢复并 reset；无资源、无帧发送影响。不计 finding。
- 双释放复核：`deliver`（`:42-52`）以 `finished` CAS 保证所有权只移交一次；`resume(value, onCancellation)` 与正常 resume 互斥，`consume` 与 `onCancellation` 不会对同一实例同时生效。

### 前轮 finding 复核

- t018_code_f001（important，取消路径漏关 `HardwareBuffer`）：已消除。`capture_handoff.kt:76-77` `result.hardwareBuffer.use { buffer -> if (!active) return@use null ... }`，早退在 inline `use` 的 lambda 内，`close()` 照常执行；`ScreenshotCallbackTest > inactive converter closes the hardware buffer and delivers nothing` 本轮随 30 项全绿。
- t018_code_f002（minor，死 import）：已消除。`AiFeiAccessibilityService.kt:3-36` 与 `capture_handoff.kt:3-9` 逐条比对正文，无零引用符号；`suspendCancellableCoroutine` / `withTimeoutOrNull` / `kotlin.coroutines.resume` 仅保留在 `capture_handoff.kt`。
- t018_code_f003（minor，实验 API 无 opt-in）：已消除。`capture_handoff.kt:29` `@OptIn(ExperimentalCoroutinesApi::class)` 覆盖 `:51` 的 `resume(value, onCancellation)`；本轮 `:app:compileDebugKotlin --rerun-tasks` 输出 `BUILD SUCCESSFUL` 且 `w:`/`e:` 均为 0 行。
- t018_code_f004（minor，测试文件未进 diff）：已消除。`git -C … status --short` 中 `ScreenshotCallbackTest.kt` 为 `A`，已出现在 `git diff a3fbd09b…` 中。

### 本轮验证

- `JAVA_HOME=… ./src/gradlew -p src :app:testDebugUnitTest assembleDebug lintDebug --console=plain` → BUILD SUCCESSFUL；`:app:testDebugUnitTest --rerun-tasks` 30/30 通过（交接 5、Bitmap 交接 2、回调 3、截图接/consume 4、其余 16）。
- `:app:lintDebug` 报告 0 errors / 7 warnings，均为既有 manifest 类提示，非本 task 引入。
- 在仓库外临时副本做 3 组 mutation，确认测试与实现同源：去掉 `consume` 的 `finally` → 3 红；`withCapturedScreenshot` 把 `?.consume(block)` 换成 `?.let { block(it) }` → 接线用例 1 红；`captureBitmapWithHandoff` 的 `release` 置空 → 超时后交付与取消用例 2 红。临时目录已删除，仓库无改动。

### 未进表的提示

- 文件规模：`capture_handoff.kt` 139 行、`AiFeiAccessibilityService.kt` 248 行；测试 `CaptureBitmapHandoffTest.kt` 155、`CaptureHandoffTest.kt` 99、`ScreenshotCallbackTest.kt` 75，均低于实现 400 / 测试 600 阈值。
- 圈复杂度：`startSharing` ≈ 20（本轮只是把 if/else 移入 lambda，分支数不变）；`captureFromScreenshot` ≈ 7、`captureWithHandoff` ≈ 5、`consume` ≈ 2、`withCapturedScreenshot` ≈ 2，均低于 15。
- 低置信度设计观察（不出 finding，当前无调用方可触发）：`withCapturedScreenshot` 返回 `T?` 把「未拿到截图」与「block 返回 null」合并；服务侧 `?:` 一律按截图失败处理。现 block 返回 `Long` 非空，不构成缺陷；若后续 block 改为可空返回，成功帧会被误报「当前画面无法捕获」。
- 既有行为（非本 task 引入）：`captureFromScreenshot` 用 `runCatching{}.getOrNull()` 吞 `Throwable`（含 `OutOfMemoryError`）且不写日志；`HardwareBuffer.use` 的 `close()` 抛异常时 bitmap 丢失并等 4s 超时。二者在 `a3fbd09` 已存在，维持第 2 轮判断不入表。
- `CaptureScreenshotIntoTest` 定义在 `CaptureBitmapHandoffTest.kt` 文件内，类名与文件名不一致，属测试结构清理，交测试轴/后续处理。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 均确认已消除，无「修不彻底」或「撤回」。
- 本轮新发现：0 条。
- 未进表的提示：见上（文件规模、圈复杂度、`T?` 语义合并、既有吞错行为、测试文件归类）。
- 总体判断：所有权改为结构性保证后，取消/超时/成功三条路径的释放点唯一且互斥，语义迁移与旧实现等价（仅一处状态文案差异），AC-001/AC-002 打勾成立。
- 系统性 follow-up：无新增（Android 单测未入 `test_cmd` 对应既有 t025）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:34-55` 以 `finished` CAS 保证只交付一次、`resume(value, onCancellation = { release(value) })` 在取消/超时后释放；`capture_handoff.kt:76-77` 保证取消后回调仍关闭 `HardwareBuffer`；本轮 30 项全绿，并在仓库外副本置空 `release` 使「取消后交付」「超时后交付」2 例转红，证明释放通道真实生效。
- AC-002：TICK-VALID，re_verified。成功交付走 `capture_handoff.kt:51` 正常 resume 分支；`withCapturedScreenshot`（`:126-132`）经 `consume`（`:115-120`）在 block 正常结束与抛异常时各回收一次，服务 `AiFeiAccessibilityService.kt:155` 在 block 内编码、`:186` 出块后进入下一轮；`CaptureBitmapHandoffTest > successful capture keeps the bitmap until the caller recycles it` 与 `CaptureScreenshotIntoTest` 两例断言交付后可编码、随后回收；去掉 `finally` 使 3 例转红，确认结构性保证真实承载 AC。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T12:20:06+08:00)

reviewed_scope: 980f89da4d141449

本轮相对 Round 3（`f72f053847723bb7`）的变化：`capture_handoff.kt` 新增 `takeScreenshotInto`（`:116-125`），服务 `take` lambda 收为纯参数转发（`AiFeiAccessibilityService.kt:130-138`）；新增 `CaptureHandoffTest > delivering the same instance twice releases it twice`（`:76-91`）与 `ScreenshotCallbackTest > take wiring passes the caller's active check and delivery into the callback`（`:67-87`）。服务文件 248→250 行，交接文件 139→152 行，其余实现未动。`git status --short` 中除 `review_code.md` / `review_test.md` 两个流程文件外无未跟踪交付物，不存在 reviewer 看不到的交付文件。

### 本轮 finding 表

|finding_id|severity|锚点|位置|
|---|---|---|---|
|（本轮无新 finding）|—|—|—|

本轮未使用新 `finding_id`，下一轮可用起点仍为 `t018_code_f005`。

### 前轮 finding 复核

- t018_code_f001（important，取消路径漏关 `HardwareBuffer`）：已消除。`capture_handoff.kt:76-78` 仍为 `result.hardwareBuffer.use { buffer -> if (!active) return@use null ... }`，早退在 inline `use` 的 lambda 内，`close()` 必执行；本轮在仓库外副本把 `use`→`let`（同步改 `return@use`→`return@let`）后 `ScreenshotCallbackTest > inactive converter closes the hardware buffer and delivers nothing` 转红（4 项 1 失败，`ScreenshotCallbackTest.kt:63`），证明关闭行为由测试真实绑定。
- t018_code_f002（minor，死 import）：已消除。对 `AiFeiAccessibilityService.kt`（34 条 import）与 `capture_handoff.kt`（8 条 import）做符号引用扫描，零未使用项；`suspendCancellableCoroutine` / `withTimeoutOrNull` / `kotlin.coroutines.resume` 只保留在交接文件。
- t018_code_f003（minor，实验 API 无 opt-in）：已消除。`capture_handoff.kt:30` `@OptIn(ExperimentalCoroutinesApi::class)` 覆盖 `:52` 的 `resume(value, onCancellation)`；`:app:compileDebugKotlin :app:compileDebugUnitTestKotlin --rerun-tasks` 后 `w:` / `e:` 均为 0 行。
- t018_code_f004（minor，`ScreenshotCallbackTest.kt` 未进 diff）：已消除。`git status --short` 为 `A`，`git diff a3fbd09b…` 含该文件 99 行，`reviewed_scope` 覆盖其内容。

### 本轮验证

- `JAVA_HOME=… ANDROID_HOME=… ./src/gradlew -p src :app:testDebugUnitTest assembleDebug lintDebug --console=plain` → `BUILD SUCCESSFUL`。
- `:app:testDebugUnitTest --rerun-tasks` → 32 项全绿、0 skip（9 个 result XML 汇总计数）。
- `:app:lintDebug` → 0 errors / 7 warnings，均为既有 `GradleDependency` 与 manifest `DataExtractionRules` 类提示，非本 task 引入。
- 仓库外副本 3 组 mutation（原工作树未改动，临时目录已清理）：`use`→`let` → `inactive converter closes the hardware buffer…` 1 红；`takeScreenshotInto` 的 `deliver` 换成丢弃 → `take wiring passes…` 1 红（新增用例确实判红取屏接线参数传递）；`withCapturedScreenshot` 的 `?.consume(block)` 换成 `?.let { block(it) }` → `production wiring delivers the captured frame to the caller` 1 红。

### 未进表的提示

- 文件规模：`capture_handoff.kt` 152 行、`AiFeiAccessibilityService.kt` 250 行；测试 `CaptureBitmapHandoffTest.kt` 155、`CaptureHandoffTest.kt` 115、`ScreenshotCallbackTest.kt` 99，均低于实现 400 / 测试 600 阈值。
- 圈复杂度：`captureFromScreenshot` ≈ 7、`captureWithHandoff` ≈ 5、`screenshotCallback` ≈ 1、`takeScreenshotInto` ≈ 1、`consume` ≈ 2、`withCapturedScreenshot` ≈ 2；`startSharing` 循环 lambda ≈ 20，本 task 未增加其分支。均低于 15，仅提示后续可再拆。
- 契约措辞（低置信度，不出 finding）：新增用例 `CaptureHandoffTest.kt:76-91` 断言同一实例重复 `deliver` 会 release 两次，而 `capture_handoff.kt:15-16` 的 KDoc 写「deliver 至多一次、否则恰好释放一次」、AC-001 写「不会重复释放」、`architecture.md` 写「额外交付按各自资源各释放一次」。该路径需调用方违反 `CaptureSink` 契约才会出现，生产 `screenshotCallback` 每次回调只交付一次且 `release` 实为幂等的 `Bitmap.recycle()`，无可观察坏结果，故按 Pre-Report Gate 不入 finding 表；建议测试轴或后续把用例名/断言改为「同一实例只释放一次」，或把 KDoc 明确为「违反至多一次契约时按每次交付各自释放」。
- 低置信度设计观察（同前轮）：`withCapturedScreenshot` 返回 `T?` 合并「未拿到截图」与「block 返回 null」；现 block 返回非空 `Long`，不构成缺陷。
- 既有行为（非本 task 引入）：`captureFromScreenshot` 的 `runCatching{}.getOrNull()` 吞 `Throwable`（含 `OutOfMemoryError`）且不写日志；`HardwareBuffer.use` 的 `close()` 抛异常时 bitmap 丢失并等 4s 超时。二者在 `a3fbd09` 已存在。
- 测试结构：`CaptureScreenshotIntoTest` 仍定义在 `CaptureBitmapHandoffTest.kt` 内，类名与文件名不一致，交测试轴/后续清理。
- 架构提示：`takeScreenshotInto` 是仅服务与测试使用的单行转发 helper；作为接线测试缝成立，但若后续无第二个调用方，可考虑与 `screenshotCallback` 合并。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 均确认闭环，无「修不彻底」或「撤回」。
- 本轮新发现：0 条。
- 未进表的提示：见上（文件规模、圈复杂度、同实例重复交付的契约措辞、`T?` 语义合并、既有吞错行为、测试文件归类、单行转发 helper）。
- 总体判断：本轮只增加测试缝与两个用例，服务 `take` lambda 仅做参数转发，取屏接线现可被判红；取消/超时/成功三条路径的释放点仍唯一且互斥，未发现新的实现缺陷，AC-001/AC-002 打勾成立。
- 系统性 follow-up：无新增（Android 单测未入 `test_cmd` 对应既有 t025）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:35-57` 以 `finished` CAS 保证所有权只移交一次、`:52` `resume(value, onCancellation = { release(value) })` 在取消/超时后释放；`:76-78` 的 `use` 保证取消后回调仍关闭 `HardwareBuffer`；服务入口经 `:116-125` `takeScreenshotInto` 接线，`ScreenshotCallbackTest > take wiring…` 断言 `active` 透传与 `deliver` 一次调用，丢弃 `deliver` 的 mutation 转红。本轮 `:app:testDebugUnitTest --rerun-tasks` 32/32 绿；`use`→`let` mutation 让「未激活关 buffer」用例转红。
- AC-002：TICK-VALID，re_verified。成功交付走 `:52` 正常 resume 分支、不触发 release；`withCapturedScreenshot`（`:139-145`）以 `?.consume(block)` 交给 `consume`（`:128-133`），在 block 正常结束与抛异常时各回收一次；`CaptureBitmapHandoffTest > successful capture keeps the bitmap until the caller recycles it` 断言交付后可 `compress`，`CaptureScreenshotIntoTest` 两例断言出块后 `isRecycled`；`?.consume`→`?.let` mutation 使用例转红。

coverage = 2 / 2

verdict: PASS

## Round 5 (2026-12-02T12:26:53+08:00)

reviewed_scope: 84368bfe397b7872

本轮相对 Round 4（`980f89da4d141449`）的变化：`capture_handoff.kt` 的 `deliver` 在重复交付分支增加 `value !== handedOff` 判等（`:41`、`:48`），KDoc（`:16-18`）改为「同一实例重复交付不再释放」；新增 `screenshotTaker` 工厂（`:119-127`），服务只传 `::takeScreenshot` 与 `screenshotExecutor`（`AiFeiAccessibilityService.kt:127-133`），并移除服务中已无引用的 `android.view.Display` import；`CaptureHandoffTest` 同实例用例断言 `releases == 1`（`:76-89`）；`ScreenshotCallbackTest` 新增 taker 用例（`:89-115`）。`git status --short` 中仅 `review_code.md` / `review_test.md` 两个流程文件未跟踪，无 reviewer 看不到的交付物。

### 本轮 finding 表

|finding_id|severity|锚点|位置|
|---|---|---|---|
|（本轮无新 finding）|—|—|—|

本轮未使用新 `finding_id`；`t018_code_f001`–`f004` 已用，后续轮次如需编号从 `t018_code_f005` 起。

### 前轮 finding 复核

- t018_code_f001（important，取消路径漏关 `HardwareBuffer`）：闭环。`capture_handoff.kt:80-82` 仍为 `result.hardwareBuffer.use { buffer -> if (!active) return@use null ... }`，早退在 inline `use` 的 lambda 内，`close()` 必执行。本轮在仓库外副本把 `if (!active)` 提到 `use` 之前（复现原缺陷），`ScreenshotCallbackTest > inactive converter closes the hardware buffer and delivers nothing` 精确转红（1 红），证明该用例真实绑定关闭行为。
- t018_code_f002（minor，死 import）：闭环。`AiFeiAccessibilityService.kt`（34 条 import）与 `capture_handoff.kt`（9 条 import）逐条与正文比对，零未使用项；`Display` 现只在 `capture_handoff.kt:6` 保留（`:126` 使用），服务文件已删除。
- t018_code_f003（minor，实验 API 无 opt-in）：闭环。`capture_handoff.kt:32` 的 `@OptIn(ExperimentalCoroutinesApi::class)` 仍覆盖 `:56` 的 `resume(value, onCancellation)`；本轮 `:app:compileDebugKotlin :app:compileDebugUnitTestKotlin --rerun-tasks` 的 `w:` / `e:` 均为 0 行。
- t018_code_f004（minor，`ScreenshotCallbackTest.kt` 未进 diff）：闭环。`git status --short` 为 `A`，`git diff a3fbd09b…` 含该文件 128 行，`reviewed_scope` 覆盖其内容。

### 本轮验证

- `JAVA_HOME=… ANDROID_HOME=… ./src/gradlew -p src :app:testDebugUnitTest assembleDebug lintDebug --console=plain` → `BUILD SUCCESSFUL`（107 tasks）。
- `:app:testDebugUnitTest --rerun-tasks` → 33 项全绿、0 skip、0 fail（result XML 逐类计数：3 + 2 + 6 + 4 + 2 + 5 + 5 + 2 + 4 = 33，含 `CaptureHandoffTest` 6、`ScreenshotCallbackTest` 5）。
- `:app:lintDebug` → 0 errors / 7 warnings，全部落在 `src/app/build.gradle.kts`（5）与 `AndroidManifest.xml`（2），本 task 文件零告警。
- 仓库外副本 4 组 mutation（原工作树未改动，临时目录已删除）：
    - 去掉 `&& value !== handedOff` → `CaptureHandoffTest > delivering the same instance twice releases it once` 1 红（`expected:<1> but was:<2>`）。
    - `screenshotTaker` 把 `Display.DEFAULT_DISPLAY` 改为 `+ 1` → `ScreenshotCallbackTest > screenshot taker forwards…` 1 红（`expected:<0> but was:<1>`），确认新用例绑定 display 接线。
    - `screenshotCallback` 的 `convert(result, active())` 改为 `convert(result, true)` → `take wiring…` 与 `screenshot taker…` 2 红，确认 `active` 透传被断言。
    - `captureFromScreenshot` 把 `!active` 提前到 `use` 外 → 「未激活关 buffer」1 红，见 f001 复核。

### 未进表的提示

- 文件规模：`AiFeiAccessibilityService.kt` 244 行（净减）、`capture_handoff.kt` 166 行；测试 `CaptureBitmapHandoffTest.kt` 155、`ScreenshotCallbackTest.kt` 128、`CaptureHandoffTest.kt` 115、`FrameThrottlePolicyTest.kt` 110、`SharingStatusFormatterTest.kt` 56，均低于实现 400 / 测试 600 阈值。
- 圈复杂度：本轮触及函数 `deliver` ≈ 5（CAS 失败 + `&&` + null 分支 + `isActive` 分支）、`captureFromScreenshot` ≈ 7、`screenshotTaker` ≈ 1、`takeScreenshotInto` ≈ 1；`startSharing` 循环 lambda 仍 ≈ 20，本 task 未增加其分支。均低于 15。
- 契约措辞已对齐（Round 4 提示闭环）：`capture_handoff.kt:16-18` KDoc、`CaptureHandoffTest.kt:76-89` 断言、`docs/blueprint/architecture.md` 新增句三者现均表述为「同一实例重复交付不再释放 / 不同实例各自释放一次」，不再与 AC-001「不会重复释放」冲突。
- 低置信度（不入表）：`handedOff` 是普通字段（非 `@Volatile`）。跨线程重复交付时 CAS 失败路径对 `handedOff` 的读不保证可见，理论上可把已交接实例再释放一次；但生产回调固定跑在 `screenshotExecutor` 单线程、每请求只回调一次，现无路径可触发。若后续 sink 可能被多线程回调，建议 `@Volatile` 或改用 `AtomicReference`。
- 低置信度（不入表）：`handedOff` 只记住最后一次交付实例。若调用方违约先交付 A（成功）、再交付 B（释放）、再交付 B（再次释放），B 会被释放两次；`Bitmap.recycle()` 幂等，且生产接线每次 `onSuccess` 都经 `convert` 新建包装对象，不可触发，无可观察坏结果。
- 测试卫生（交测试轴）：`ScreenshotCallbackTest.kt:46`、`:82`、`:109` 传入真实 `HardwareBuffer` 但 `convert` 用桩，buffer 未 `close()`；Robolectric 内无观察影响。
- 结构提示：`screenshotTaker → takeScreenshotInto → screenshotCallback` 为三层薄转发，用于隔离「默认 display」「回调接线」两个测试缝，各有用例直接覆盖；若后续无第三处使用可合并。
- 既有行为（非本 task 引入）：`captureFromScreenshot` 的 `runCatching{}.getOrNull()` 吞 `Throwable`（含 `OutOfMemoryError`）且不写日志；`HardwareBuffer.use` 的 `close()` 抛异常时 bitmap 丢失并等 4s 超时。二者在 `a3fbd09` 已存在，维持前轮判断不入表。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 均闭环，无「修不彻底」或「撤回」。
- 本轮新发现：0 条。
- 未进表的提示：见上（文件规模、圈复杂度、`handedOff` 可见性与只记最后实例、测试 buffer 未关、三层薄转发、既有吞错行为）。
- 总体判断：`handedOff` 判等使「同一实例不重复释放」在实现、用例、架构文档三处一致，取屏接线收为 `screenshotTaker` 工厂后服务仅剩函数引用传递且 display/executor/active 透传均被判红验证；取消/超时/成功三条路径的释放点仍唯一且互斥，未发现新的实现缺陷，AC-001/AC-002 打勾成立。
- 系统性 follow-up：无新增（Android 单测未入 `test_cmd` 对应既有 t025）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:46-57` 以 `finished` CAS 保证所有权只移交一次，`:41`/`:48` 的 `handedOff` 判等使同一实例重复交付只释放一次，`:56` 的 `resume(value, onCancellation = { release(value) })` 在取消/超时后释放；`:80-82` 的 `use` 保证取消后回调仍关闭 `HardwareBuffer`；服务经 `:119-127` `screenshotTaker`（固定 `Display.DEFAULT_DISPLAY` 与 `screenshotExecutor`）→ `:130-139` `takeScreenshotInto` 接线 `::takeScreenshot`。本轮 33/33 绿，mutation 分别让同实例只释放一次、taker display、active 透传、未激活关 buffer 四组用例转红。
- AC-002：TICK-VALID，re_verified。成功交付走 `:56` 正常 resume 分支、不触发 release；`withCapturedScreenshot`（`:153-159`）以 `?.consume(block)` 交给 `consume`（`:142-147`），block 正常结束与抛异常各回收一次；服务 `AiFeiAccessibilityService.kt:127-133` 在 block 内 `:151` 编码、出块后 `:182` 进入下一轮；`CapturedBitmapHandoffTest > successful capture keeps the bitmap until the caller recycles it` 断言交付后可 `compress`，`CaptureScreenshotIntoTest` 两例断言出块后 `isRecycled`。

coverage = 2 / 2

verdict: PASS
