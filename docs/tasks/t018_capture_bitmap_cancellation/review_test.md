# Task review t018（reviewer_focus: 测试）

- task：`t018_capture_bitmap_cancellation`
- spec：`docs/tasks/t018_capture_bitmap_cancellation/task.md`
- diff_anchor：`a3fbd09b567602fc703281aa083e4af35cfe635c`
- target：`git diff a3fbd09b567602fc703281aa083e4af35cfe635c`
- round：1
- reviewed_at：2026-12-02T11:46:17+08:00

reviewed_scope: 94d5b69b82777330

## Findings

### t018_test_f001 - 服务接线零覆盖：删除生产交付/回收后全套测试仍全绿

- 严重度：important
- 锚点：AC-001、AC-002（打勾缺少覆盖 AC 实际路径的有效测试）
- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:125-185`、`:215-248`；`src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt`、`src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt`
- 问题：新增测试只直接调用 `captureWithHandoff`（helper 层），未覆盖任何服务接线。将当前 `src/` 复制到仓库外副本后逐项 mutation，均保持 21/21 全绿、BUILD SUCCESSFUL：
    1. 注释掉 `sink.deliver(captured)`（`AiFeiAccessibilityService.kt:241`）——生产代码永不交付帧，成功路径完全失效；
    2. `release = { it.bitmap.recycle() }`（`:216`）改成 `release = { }`——取消/超时后 Bitmap 永不回收（AC-001 核心）；
    3. 删除循环 `finally` 中 `captured.bitmap.recycle()`（`:181-184`）——成功编码后永不回收（AC-002 “完成后回收一次”）。
        对照组：helper 内部 mutation 能被捕获（去掉 `capture_handoff.kt:46` 的 `onCancellation = { release(value) }` → 3 项失败；去掉 `:38` 的 `finished` 守卫 → 1 项失败）。即现有测试证明的是 helper 语义，不是 AC 描述的服务行为；上述任一处接线错误或回归都不会被 CI 发现。本次派审期间该文件实际发生过一次修改（取消早退从 `use` 外移回 `use` 内），test 侧对此毫无感知，正好印证缺口。
- 建议：把 `captureBitmap` 的回调处理抽成可注入依赖的 internal 函数（接收 buffer/colorSpace 与 `CaptureSink`，buffer 关闭策略可替换），用 Robolectric + fake 源断言 deliver/release/close 次数；把循环内 `captured` 的回收收敛成可单测的 internal 函数，直接断言成功路径恰好释放一次。

### t018_test_f002 - “released exactly once” 未被真正断言

- 严重度：minor
- 锚点：AC-001「不会重复释放」的证据强度
- 位置：`src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt:40-56`、`src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt:29-45`
- 问题：取消用例交付两个**不同**资源（`"late frame"`、`"another frame"`）并断言 `releases == 2`，证明的是“每次交付各释放一次”，未证明同一资源不会被释放两次；测试名 `released exactly once` 与断言语义不一致。Bitmap 用例只断言 `isRecycled`，Robolectric 下重复 `recycle()` 不会失败，实现若对同一资源双重释放仍绿。
- 建议：同一资源 `deliver` 两次并断言 release 恰好 1 次（或改名并在注释说明“两个资源各一次”）。

### t018_test_f003 - AC-002 “可继续编码”仅以“未回收”代理，encode 路径未触达

- 严重度：minor
- 锚点：AC-002
- 位置：`src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt:36-45`
- 问题：成功用例断言 `isRecycled == false`，未对交付的 Bitmap 做真实读取/编码，无法发现“交付后像素不可用”类问题。
- 建议：可选补一步对交付 Bitmap 的像素读取或 `encode()` 调用，证明确实可继续编码。

### t018_test_f004 - failure 用例泛型被推断为 Nothing（编译警告）

- 严重度：minor
- 锚点：测试质量
- 位置：`src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt:76`
- 问题：`captureWithHandoff(1_000, ...) { sink -> sink.deliver(null) }` 未显式指定类型参数，编译期警告 “Returning type parameter has been inferred to Nothing implicitly”，实际实例化为 `captureWithHandoff<Nothing>`，类型证据弱于意图（应测 `String` 的 null 交付）。
- 建议：写成 `captureWithHandoff<String>(...)`。

## 结论

- 前轮 finding 复核（Round N≥2 才写）：首轮，无。
- 改测方向复核：无既有测试被修改或删除；本次 diff 只新增测试文件，不存在“迁就实现”的改测。
- 本轮新发现：4 条（important 1、minor 3）。
- 未进表的提示：
    - 派审后 `src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt` 于 11:44 被修改（取消早退改回 `result.hardwareBuffer.use` 内），派审 prompt 中的 `4e7bad17fe4dd7e7` 已失效；本报告基于当前工作树，指纹为 `94d5b69b82777330`。该修改不改变测试覆盖结论。
    - `CaptureHandoffTest.kt:6` 的 `delay` 导入未使用（风格）。
    - `src/app/src/main/java/com/aifei/agent/service/capture_handoff.kt:46` 使用 `resume(value, onCancellation)` 触发 `ExperimentalCoroutinesApi` opt-in 警告；属实现层噪音，非测试缺陷。
    - helper 层测试本身真实有效：直接调用生产 `captureWithHandoff`，Bitmap 用例在 Robolectric 下使用真实 `android.graphics.Bitmap`，无镜像逻辑、无 `.skip`/`.only`/`@Ignore`/抑制注解/恒真断言，未发现危险模式。
    - 真机未跑（ADB 无设备）不构成此处的覆盖缺口。
- 总体判断：helper 测试真实且能捕获 helper 内部回归，但 AC 所描述的服务路径零覆盖，删除生产投递或回收后测试仍全绿，打勾无有效证据；阻断 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。`--rerun-tasks` 重跑 21/21 通过，仓库外副本去掉 `onCancellation` 释放使 3 项转红，说明 helper 层真实可达；但服务接线 `release = { it.bitmap.recycle() }` 置空后全套仍全绿，打勾缺少 AC 实际路径的证据（f001）。
- AC-002：TICK-VOID，re_verified。`successful bitmap stays usable…` 只断言 helper 交付后未回收；删除循环 `finally` 的服务内回收后全套仍全绿，AC 的“完成后回收一次”无有效测试证据（f001）。

coverage = 0 / 2

verdict: FAIL

## Round 2 (2026-12-02T11:55:38+08:00)

reviewed_scope: ca7a5f4793c66af5

本轮基于当前工作树重审（`git diff a3fbd09b567602fc703281aa083e4af35cfe635c` + 未跟踪交付文件），基线 `:app:testDebugUnitTest --rerun-tasks` 26 项全绿（8 个测试类，0 skip / 0 failure）。全部 mutation 在仓库外副本执行，原工作树未改动。

### 前轮 finding 复核

- **t018_test_f001（important）— 修不彻底，仍阻断。** 回调层已抽出生产函数并有可判红证据：`capture_handoff.kt:98` 的 `screenshotCallback` 不交付 → 2 项红；`capture_handoff.kt:73` 的 `captureFromScreenshot` 把 `.use` 改成 `.let`（不关 buffer）→ 1 项红；`capture_handoff.kt:115` 的 `release = { it.bitmap.recycle() }` 置空 → 1 项红。这三处确已闭环。但**服务接线仍无红证据**：

    1. `AiFeiAccessibilityService.kt:220` 把 `sink::deliver` 改成 `{ _ -> }`（服务永不把回调结果交给 sink）→ `26 tests completed`、`BUILD SUCCESSFUL`。该 mutation 下 `screenshotCallback.onSuccess` 仍会先执行 `convert(...)` 创建 Bitmap，随后丢弃，等于 AC-001 的泄漏路径，测试全绿无法发现。
    2. `AiFeiAccessibilityService.kt:182-184` 删除循环 `finally` 内的 `captured.bitmap.recycle()`（AC-002「完成后回收一次」的唯一生产实现）→ `BUILD SUCCESSFUL`，26 项全绿。

    对照：`CaptureBitmapHandoffTest.kt:88` 的 `compress` 与 `:87` 的未回收断言能证明交付后可编码，但 `:89-90` 的 `result.bitmap.recycle(); assertTrue(result.bitmap.isRecycled)` 是测试自己调用回收后的恒真式，不构成「生产循环完成后回收一次」的证据。前轮要求的两件事只完成了一件（回调可注入可测），「把循环内 captured 的回收收敛成可单测函数」未做，服务路径（`captureBitmap` 的 `sink::deliver` 与 `sink.isActive` 接线）也没有任何测试触达。

- **t018_test_f002（minor）— 仍存在，不阻断。** `CaptureHandoffTest.kt:40-55` 仍未证明「同一资源」只释放一次：它交付两个不同字符串并断言 `releases == 2`。实现 `capture_handoff.kt:44-46` 对同一 value 第二次 `deliver` 会再次 `release(value)`；测试名与断言语义不符的问题未变。因 `TakeScreenshotCallback` 契约保证单次回调，维持 minor。

- **t018_test_f003（minor）— 已消除。** `CaptureBitmapHandoffTest.kt:88` 对交付 Bitmap 真实调用 `compress(JPEG, 75, ...)` 并断言返回 true，「可继续编码」已有真实证据。

- **t018_test_f004（minor）— 已消除。** `CaptureHandoffTest.kt:76` 已显式写 `captureWithHandoff<String>`，不再推断为 `Nothing`。

### 本轮新发现

无新增 finding。f001 的残余面（服务 deliver 接线、循环 finally 回收）已在前轮 finding 内复核，不另开编号。

### 改测方向复核

无。本轮 diff 仅新增测试文件与生产抽函数，未修改/删除任何既有测试，不存在「迁就实现」的改测。

### 未进表的提示

- `src/app/src/test/java/com/aifei/agent/service/ScreenshotCallbackTest.kt` 目前仍是未跟踪文件（`git status` 显示 `??`），派审前未执行 `git add -N`，因此不出现在 `git diff a3fbd09…` 中；若只看 diff 会漏掉这 3 个有效用例。该文件已计入 reviewed_scope 指纹且本轮已直接读取，故不判 INCOMPLETE；建议派审前补 `git add -N`。
- `captureFromScreenshot` 的 active 分支在 Robolectric 下 `Bitmap.wrapHardwareBuffer` 返回 null（仓库外探针：`PROBE_RESULT=null`，buffer 仍 `isClosed=true`），且仓库无 `androidTest`。真实 HardwareBuffer→Bitmap 的转换路径无法在现有单测环境触达，只能在 instrumented test 覆盖；这属测试基础设施限制，不作为本轮 finding。`ScreenshotCallbackTest` 的成功交付用例因此注入 fake convert，验证的是回调交付契约而非真实转换。
- 无 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / 恒真断言 / 注释掉的断言。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。取消/超时释放已由 `CaptureHandoffTest`、`CapturedBitmapHandoffTest`、`ScreenshotCallbackTest` 真实覆盖（`release` 置空 1 项红、`onCancellation` 删除可红），但服务 `AiFeiAccessibilityService.kt:220` 的 `sink::deliver` 断开后 26 项全绿，回调创建的 Bitmap 会被丢弃且无人回收；AC 描述的服务路径仍无可判红证据（f001）。
- AC-002：TICK-VOID，re_verified。交付后可编码已由 `CaptureBitmapHandoffTest.kt:88` 的 `compress` 真实证明；但「完成后回收一次」唯一实现在 `AiFeiAccessibilityService.kt:182-184`，删除后全套 26 项仍绿，`:89-90` 的回收断言是测试自身调用后的恒真式，打勾缺少生产循环回收证据（f001）。

coverage = 0 / 2

verdict: FAIL

## Round 3 (2026-12-02T12:11:47+08:00)

reviewed_scope: f72f053847723bb7

本轮基于当前工作树（`git diff a3fbd09b567602fc703281aa083e4af35cfe635c`，含已跟踪交付文件；`review_test.md` 属流程文件，不计入指纹）重算指纹 `f72f053847723bb7`。基线 `:app:testDebugUnitTest --rerun-tasks` 30/30、0 skip，连续 3 次复跑全绿（9s/8s/8s）。全部 mutation 在仓库外副本执行（`$TMPDIR/opencode/t018r3`），原工作树未改动。

### 前轮 finding 复核

- **t018_test_f001（important）— 主诉已消除，残余降级为新 f005（minor）。** 复现第 2 轮核心 mutation，全部判红：`capture_handoff.kt:131` 的 `sink::deliver` 改成 `{ }` → 2 红；`:132` 的 `?.consume(block)` 改成 `?.let { block(it) }` → 1 红；`consume`（`:115-120`）去掉 `finally` → 3 红；去掉 `onCancellation` → 5 红。即交付、恢复、超时/取消释放、消费后回收均由生产函数真实承载，不再是「删生产回收仍全绿」。残余：服务 `take` lambda 的 `screenshotCallback(active, deliver)` 参数交接仍无红证据（见 f005）。
- **t018_test_f002（minor）— 未闭环，仍 minor。** `CaptureHandoffTest.kt:44-60` 仍交付两个**不同**资源并断言 `releases == 2`；同资源重复交付未断言（仓库外探针：同一 `"same"` 交付两次，`PROBE_SAME_RESOURCE_RELEASES=2`，测试名 `released exactly once` 不成立）。`CaptureBitmapHandoffTest.kt:146-154` 名 `consume releases ... exactly once` 只断言 `isRecycled`；仓库外把 `consume` 改成 `bitmap.recycle(); bitmap.recycle()` → 30/30 全绿，无法区分 1 次与 2 次。`CaptureHandoffTest.kt:39-40` 由测试自己 `incrementAndGet()` 后断言 1，是自证式断言，不构成生产「owner releases once」的证据。维持 minor：`TakeScreenshotCallback` 契约保证单次回调，`Bitmap.recycle()` 幂等；且成功/取消所有权互斥已由 `releases == 0`、`isRecycled == false` 断言覆盖（去掉 `finished` 守卫 → 1 红，报 `Already resumed`）。progress 处置表称「已修」与实际不符，该 minor 仍须处置。
- **t018_test_f003（minor）— 已消除。** `CaptureBitmapHandoffTest.kt:96-100` 对交付 Bitmap 真实 `compress(JPEG, 75, …)` 并断言 true 后再回收，AC-002「可继续编码」有真实证据。
- **t018_test_f004（minor）— 已消除。** `CaptureHandoffTest.kt:80` 已显式 `captureWithHandoff<String>`。

### 本轮新发现

#### t018_test_f005 - 服务 take lambda 的 screenshotCallback 参数交接仍不可判红

- 严重度：minor
- 锚点：AC-001 / AC-002 的服务入口接线（残余覆盖）
- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:130-136`
- 问题：仓库外副本把 `screenshotCallback(active, deliver)` 改成 `screenshotCallback(active, { })` → `30 tests`、`BUILD SUCCESSFUL`；改成 `screenshotCallback({ true }, deliver)` → 同样 30/30 绿。前者下 `screenshotCallback.onSuccess` 仍会 `convert(...)` 创建 Bitmap 后丢弃，超时/停止共享时正是 AC-001 的泄漏路径，30 项单测无法发现。当前实现正确，故不是现存缺陷；但该行是唯一仍无红证据的生产接线，`withCapturedScreenshot` 的接线用例用手工 `deliver(frame)` 代替了真实 `screenshotCallback`。`SharingLaunchTest` 会执行 `startSharing`，但只断言 `state.sharing`，不触达交付断言。
- 建议：把 take lambda 抽成可注入 `takeScreenshot` 调用方的 internal 函数并断言 `deliver` 透传；或在 `withCapturedScreenshot` 用例中用真实 `screenshotCallback` 作为 take 参数，替代手工 `deliver(frame)`。

|finding_id|severity|锚点|位置|
|---|---|---|---|
|t018_test_f005|minor|AC-001 / AC-002 服务入口接线|`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:130-136`|

### 改测方向复核

无。diff 中 3 个测试文件（`CaptureHandoffTest.kt`、`CaptureBitmapHandoffTest.kt`、`ScreenshotCallbackTest.kt`）均为新增（`A`），无既有测试被修改或删除，不存在「迁就实现」的改测。

### 未进表的提示

- `CaptureHandoffTest.kt:39-40` 自证式断言（测试自己递增计数再断言），已并入 f002 证据，不单列。
- `awaitSink` 为 `while (!assigned()) yield()`：若生产 `start` 不调用会挂起而非失败；当前 `start` 同步调用，无风险。
- `CaptureBitmapHandoffTest.kt:47` 成功用例仍用单次 `yield()` 而非 `awaitSink`；当前调度确定，3 次复跑未见 flaky。
- `CaptureScreenshotIntoTest` 类定义在 `CaptureBitmapHandoffTest.kt` 内，类名与文件名不一致（同代码轴提示，属测试结构清理）。
- 无 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / 注释掉的断言 / 恒真 `assertTrue(true)`；无 mock 被测逻辑；`ScreenshotCallbackTest` 的反射仅用于构造系统 `ScreenshotResult`，属系统边界。
- 测试覆盖的 AC 路径：取消后交付、超时后交付、取消早于任何结果、失败交付 null、成功可编码、consume 正常/抛异常回收，均有真实断言。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`capture_handoff.kt:34-55` 以 `finished` CAS 保证所有权只移交一次、`resume(value, onCancellation = { release(value) })` 在取消/超时后释放；`CaptureHandoffTest` 的取消/超时/失败 3 例、`CaptureBitmapHandoffTest` 的取消后交付例、`CaptureScreenshotIntoTest` 的超时后交付例真实覆盖交付与释放；仓库外去掉 `onCancellation` 5 红、去掉 `consume` `finally` 3 红、`?.consume`→`?.let` 1 红、`sink::deliver`→`{ }` 2 红。服务 take lambda 的残余见 f005（minor）。
- AC-002：TICK-VALID，re_verified。成功交付走正常 resume 不触发 release；`withCapturedScreenshot`（`capture_handoff.kt:126-132`）经 `consume`（`:115-120`）在正常与异常结束都回收，`CaptureScreenshotIntoTest` 两例断言 block 执行后 `isRecycled`；`CaptureBitmapHandoffTest.kt:96-100` 断言交付后可 `compress` 再回收。仓库外去掉 `finally` 3 红、`?.consume`→`?.let` 1 红。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T12:20:01+08:00)

reviewed_scope: 980f89da4d141449

本轮基于当前工作树（`git diff a3fbd09b567602fc703281aa083e4af35cfe635c`，3 个测试文件均为 `A`，无既有测试修改或删除）重算指纹 `980f89da4d141449`。基线 `:app:testDebugUnitTest --rerun-tasks` 32 项 32 通过、0 skip（`CaptureHandoffTest` 6、`CaptureBitmapHandoffTest` 2、`CapturedBitmapHandoffTest` 2、`CaptureScreenshotIntoTest` 4、`ScreenshotCallbackTest` 4、其余既有 14）。全部 mutation 在仓库外副本 `${TMPDIR}/opencode/t018r4` 执行，原工作树未改动。

### 前轮 finding 复核

- **t018_test_f001（important）— 已消除。** 服务/回调侧生产逻辑均有可判红证据：仓库外把 `capture_handoff.kt:124` 的 `screenshotCallback(active, deliver, convert)` 改成 `screenshotCallback(active, { }, convert)` → 32 项 1 红（`ScreenshotCallbackTest :: take wiring passes the caller's active check and delivery into the callback`）；改成 `screenshotCallback({ true }, deliver, convert)` → 1 红；去掉 `convert` 实参 → 1 红；`withCapturedScreenshot` 的 `?.consume(block)` 改成 `?.let { block(it) }` → 1 红；`consume` 去掉 finally → 3 红；`resume(value, onCancellation = { release(value) })` 去掉取消释放 → 6 红。交付、恢复、取消/超时释放、消费后回收均由生产函数承载并可判红，无「删生产回收仍全绿」。
- **t018_test_f002（minor）— 未闭环，仍 minor。** 新增 `CaptureHandoffTest.kt:75-90` `delivering the same instance twice releases it twice` 在同一实例上 `deliver` 两次并断言 `releases == 2`（`:89`）。这**固化了「同一实例释放两次」**，不是前轮建议的「同一资源断言恰好 1 次」；`:43` 的取消用例名仍为 `... released exactly once` 却交付两个不同资源并断言 2（`:55-58`）。但 `CaptureSink.deliver` 文档契约是「at most once」，`TakeScreenshotCallback` 亦保证单次回调，`Bitmap.recycle()` 幂等且 `consume` 有 `isRecycled` 守卫（`capture_handoff.kt:132`），当前无用户可观察缺陷，故维持 minor、不阻断。处置表称「已修」与 diff 不符，应改为「遗留/按契约说明」。
- **t018_test_f003（minor）— 已消除。** `CaptureBitmapHandoffTest.kt:98` 对交付 Bitmap 真实 `compress(JPEG, 75, …)` 并断言 true，再回收。
- **t018_test_f004（minor）— 已消除。** `CaptureHandoffTest.kt:96` 显式 `captureWithHandoff<String>`。
- **t018_test_f005（minor）— 主诉已消除，残余转 f006。** 被 f005 点名的 `screenshotCallback(active, deliver)` 已抽入生产 `takeScreenshotInto`（`capture_handoff.kt:116-125`），其 `deliver` 丢弃、`active` 硬编码、`convert` 丢失三种 mutation 均 1 红（见 f001 复核），f005 描述的具体不可判红交接已不存在。剩余同类风险缩小到服务 lambda 自身的参数转发，按新编号 f006 跟踪。

### 本轮新发现

#### t018_test_f006 - 服务 take lambda 的 deliver/active 转发仍不可判红

- 严重度：minor
- 锚点：AC-001 服务入口覆盖（残余；当前实现正确，属回归检测缺口）
- 位置：`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:130-138`（`take = { active, deliver -> takeScreenshotInto(... active = active, deliver = deliver) }`）
- 问题：仓库外副本把 `:136` 的 `deliver = deliver` 改成 `deliver = { }` → `BUILD SUCCESSFUL`、32 项 0 失败；把 `:135` 的 `active = active,` 改成 `active = { true },` → 同样 32/32 绿。前者即 AC-001 的泄漏路径：`takeScreenshotInto` 内 `screenshotCallback.onSuccess` 仍会 `convert(...)` 创建 Bitmap，随后被丢弃，超时/停止共享时无人回收。没有任何测试实例化服务或执行该 lambda（`SharingLaunchTest` 启动共享时无 Wi-Fi，循环停在 `wifi == null` 分支，不触发取屏）。这是 f005 修复后残留的最后一行不可判红接线；因该 lambda 仅做同名参数转发、类型已约束 `active: () -> Boolean` / `deliver: (CapturedBitmap?) -> Unit`，且 `takeScreenshotInto` 本身已被 f001 复核的 3 个 mutation 判红，故为 minor 而非 blocking。
- 建议：最小化处理——在 `withCapturedScreenshot` 用例中用真实 `takeScreenshotInto` 作为 `take`（fake `takeScreenshot` + fake convert）走通服务同一调用形状；或把该 lambda 收敛为 `withCapturedScreenshot(..., take = takeScreenshotInto.curried(...))` 之类的可注入形式。

|finding_id|severity|锚点|位置|
|---|---|---|---|
|t018_test_f002|minor|AC-001「不会重复释放」证据语义|`src/app/src/test/java/com/aifei/agent/service/CaptureHandoffTest.kt:43-58`、`:75-90`|
|t018_test_f006|minor|AC-001 服务入口接线（残余）|`src/app/src/main/java/com/aifei/agent/service/AiFeiAccessibilityService.kt:130-138`|

### 改测方向复核

无既有测试被修改或删除（3 个测试文件相对 anchor 全为新增）。本轮新增 2 个用例：`take wiring passes the caller's active check and delivery into the callback` 断言运行期 `active` 透传（false 时 convert 收到 false）与 `deliver` 恰好 1 次，是对新增生产函数 `takeScreenshotInto` 的真实覆盖；`delivering the same instance twice releases it twice` 以当前实现输出（2 次释放）为预期，属「固化现状」而非「断言应有语义」，已在 f002 复核中按 minor 处置。无把既有断言改宽/改弱。

### 未进表的提示

- `src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt` 内含 3 个测试类（`CaptureBitmapHandoffTest`、`CapturedBitmapHandoffTest`、`CaptureScreenshotIntoTest`），类名与文件名不一致，属测试结构清理（Round 3 已提示，非阻断）。
- `CaptureHandoffTest.kt:38-39` 的 `releases.incrementAndGet(); assertEquals(1, releases.get())` 是测试自增后自证，不构成生产证据；同一用例的 `assertEquals(0, releases.get())`（`:36`）才是有效断言，未削弱覆盖。
- `captureFromScreenshot`（`capture_handoff.kt:76-98`）成功分支在 Robolectric 下 `Bitmap.wrapHardwareBuffer` 返回 null，真实 HardwareBuffer→Bitmap 转换与指纹路径仍不可触达，属既有测试基础设施限制，不计 finding。
- `AwaitSink` 为 `while (!assigned()) yield()`，若生产不调用 `start` 会挂起而非失败；当前 `start` 同步调用，无风险。
- 未发现 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / 注释掉的断言 / 恒真 `assertTrue(true)` / mock 被测逻辑本身；`ScreenshotCallbackTest` 的反射仅用于构造系统 `ScreenshotResult`，属系统边界。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。取消/超时/失败路径由 `CaptureHandoffTest`（取消后交付、超时后交付、同实例重复交付、取消早于结果、失败交付 null）、`CaptureBitmapHandoffTest`（取消后 Bitmap 回收）、`CaptureScreenshotIntoTest`（超时后交付释放）真实覆盖；仓库外去掉 `onCancellation` 6 红、`consume` 去 finally 3 红、`withCapturedScreenshot` 消费改 `let` 1 红、`screenshotCallback` 的 deliver/active/convert 三处各 1 红。服务 lambda 一行的残余见 f006（minor）。
- AC-002：TICK-VALID，re_verified。`CaptureBitmapHandoffTest.kt:98` 证明交付后可真实 JPEG 编码；`CaptureScreenshotIntoTest` 的 `production wiring delivers the captured frame to the caller` 断言块执行后 `isRecycled`，`consume recycles ... throws` 断言异常路径仍回收；仓库外 `consume` 去 finally 3 红、`?.consume` 改 `?.let` 1 红。

coverage = 2 / 2

verdict: PASS

## Round 5 (2026-12-02T12:29:05+08:00)

reviewed_scope: 84368bfe397b7872

本轮基于当前工作树（`git diff a3fbd09b567602fc703281aa083e4af35cfe635c`；3 个测试文件相对 anchor 全为新增 `A`，无既有测试被修改或删除；未跟踪交付文件仅评审报告本身）。基线 `:app:testDebugUnitTest --rerun-tasks` 33 项 33 通过、0 skip（`ScreenshotCallbackTest` 5、`CaptureHandoffTest` 6、`CaptureBitmapHandoffTest` 2、`CapturedBitmapHandoffTest` 2、`CaptureScreenshotIntoTest` 4、其余既有 14）。全部 mutation 在仓库外副本 `${TMPDIR}/opencode/t018r5` 执行，原工作树未改动。

### 前轮 finding 复核

- **t018_test_f001（important）— 已消除。** 生产交付/恢复/释放链路可判红：仓库外去掉 `capture_handoff.kt:56` 的取消释放 → 6 红（含 `CapturedBitmapHandoffTest :: cancelled capture recycles the produced bitmap`）；`consume` 去掉 `finally` → 3 红；`withCapturedScreenshot` 的 `?.consume(block)` 改成 `?.let { block(it) }` → 1 红；`onFailure` 不再 `deliver(null)` → 1 红。测试直接调用生产 `captureWithHandoff` / `captureBitmapWithHandoff` / `screenshotCallback` / `screenshotTaker` / `withCapturedScreenshot`，无镜像实现。
- **t018_test_f002（minor）— 已闭环。** `CaptureHandoffTest.kt:76-90` 对**同一实例** `deliver` 两次并断言 `releases == 1`；仓库外把 `capture_handoff.kt:48` 的 `value !== handedOff` 判等去掉 → 仅该用例转红（1 红），说明该断言真实约束「同实例不重复释放」。`CaptureHandoffTest.kt:43-59` 仍交付两个不同资源并断言 2，二者共同覆盖「不同实例各释放一次」。`consume` 精确次数的断言仍只有 `isRecycled`（重复 `recycle()` 幂等、无误观察差异），随 f002 记录，不计新 finding。
- **t018_test_f003（minor）— 已消除。** `CaptureBitmapHandoffTest.kt:98` 对交付 Bitmap 真实 `compress(JPEG, 75, …)` 并断言 true，再回收。
- **t018_test_f004（minor）— 已消除。** `CaptureHandoffTest.kt:96` 显式 `captureWithHandoff<String>`。
- **t018_test_f005（minor）— 已消除。** 其点名的手工转发已不存在；同类转发现由 `screenshotTaker` / `takeScreenshotInto` 承担并有红证据（见 f006）。
- **t018_test_f006（minor）— 已闭环。** 服务已不再手写 `deliver`/`active` lambda，改为 `take = screenshotTaker(take = ::takeScreenshot, executor = screenshotExecutor)`（`AiFeiAccessibilityService.kt:127-133`）。仓库外对工厂 `capture_handoff.kt:126` 逐个 mutation，均**恰好 1 红**（`ScreenshotCallbackTest :: screenshot taker forwards the active check and delivery to the default display`）：`deliver` 丢弃、`active` 硬编码 `true`、`convert` 丢失、executor 被替换。该行已不承载任何所有权/交付参数，f006 所述不可判红交接不存在。

### 本轮新发现

无。本轮 0 条新 finding。

|finding_id|severity|锚点|位置|
|---|---|---|---|
|（无）|—|—|—|

### 危险模式与可信度扫描

- 未发现 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / 注释掉的断言 / `assertTrue(true)` / 条件跳过式断言；无 mock 自有类或被测逻辑；`ScreenshotCallbackTest` 的反射只用于构造系统 `ScreenshotResult`（系统边界）。
- 断言均指向用户可观察结果：`releases` 计数、`bitmap.isRecycled`、交付实例同一性、`HardwareBuffer.isClosed`、JPEG 编码成功、`take` 收到的 display/executor 同一性。
- 异步等待统一为 `awaitSink`（`yield` 轮询），无固定 sleep、无放宽 timeout 掩盖问题；`CapturedBitmapHandoffTest`/`CaptureScreenshotIntoTest` 已改用 `awaitSink`。
- 存两处测试自证式写法：`CaptureHandoffTest.kt:38-39` 与 `CaptureBitmapHandoffTest.kt:53-54` 由测试自己递增/回收后再断言。二者紧邻有效断言（`assertEquals(0, …)`、`assertFalse(isRecycled)`），不构成覆盖假绿，维持提示、不计 finding（与前轮一致）。

### 改测方向复核

- 本轮唯一修改既有新测试处是 `CaptureHandoffTest.kt:76-90`：把「同实例释放 2 次」改为「释放 1 次」。该改动对应 AC-001 字面语义「不会重复释放」，且仓库外去掉判等即转红，属「断言应有预期」而非迁就实现。相对 anchor 无任何 task 前测试被改动或删除。

### 未进表的提示

- 仓库外把服务 `take = screenshotTaker(...)` 整体替换为 `take = { _, _ -> }` 仍 33/33 全绿：该行在测试中从未执行（`SharingLaunchTest` 的共享循环停在 `wifi == null` 分支）。但该行不含 ownership/交付参数，其失败后果是「完全不截图」而非 AC-001/002 的泄漏或双重释放，且 `takeScreenshot` 属 `AccessibilityService` 平台 API，单测环境不可真实调用，属既有基础设施边界，不计 finding。
- `captureFromScreenshot` 成功分支在 Robolectric 下 `Bitmap.wrapHardwareBuffer` 返回 null，真实 HardwareBuffer→Bitmap 转换与指纹路径仍只能由 instrumented test 覆盖（既有提示）。
- `CaptureBitmapHandoffTest.kt` 单文件承载 3 个测试类，类名与文件名不一致，属结构清理（既有提示）。
- 并发重复交付未覆盖：实现先 CAS `finished` 再写 `handedOff`（`capture_handoff.kt:47-55`），理论上并发同实例交付可在窗口内双重释放；`TakeScreenshotCallback` 契约保证单次回调，生产不可达，交 code 轴判断，测试侧不计 finding。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。取消后交付、超时后交付、取消早于任何结果、失败交付 null、同实例重复交付恰 1 次由 `CaptureHandoffTest` 6 例断言，仓库外去掉取消释放 6 红、去掉 `handedOff` 判等 1 红、`onFailure` 不交付 1 红；服务侧取屏接线经 `screenshotTaker` 工厂被 `ScreenshotCallbackTest` 的 display/executor/active 透传用例约束（4 种 mutation 各 1 红）。
- AC-002：TICK-VALID，re_verified。`CaptureBitmapHandoffTest.kt:98` 证明交付后可真实 JPEG 编码；`CaptureScreenshotIntoTest` 断言正常块与抛异常块结束后 `isRecycled`、超时后到达的帧被回收；仓库外 `consume` 去 `finally` 3 红、`withCapturedScreenshot` 消费改 `let` 1 红。

coverage = 2 / 2

verdict: PASS
