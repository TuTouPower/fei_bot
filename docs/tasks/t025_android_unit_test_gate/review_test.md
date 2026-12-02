# Task review t025（reviewer_focus: 测试）

- task：`t025_android_unit_test_gate`
- spec：`docs/tasks/t025_android_unit_test_gate/task.md`
- diff_anchor：`663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- target：`git diff 663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- round：1
- reviewed_at：2026-12-02T13:29:48+08:00
    reviewed_scope: 9bdab60ef9935302

## Findings

无。

本轮 diff 只动 `docs/blueprint/testing.md`、`docs/tasks/t025_android_unit_test_gate/task.md`、`docs/tasks/t025_android_unit_test_gate/progress.md`，无测试文件新增 / 修改 / 删除，无既有测试断言改写，危险模式（恒真断言、删 / 反转 expect、`.skip` / `.only` / `@Ignore`、`@SuppressWarnings`、mock 被测逻辑、阈值掩盖）在本轮 diff 内未命中。已核对既有 App 单测源码（`src/app/src/test/java/com/aifei/agent/` 下 9 个测试类）无跳过标记、断言为 `assertEquals` / `assertTrue` / `assertFalse` 等具体值断言，`src/app/build.gradle.kts:37-42` 未设 `ignoreFailures`。

独立复验记录：

- `./src/gradlew -p src assembleDebug lintDebug :app:testDebugUnitTest --dry-run` → 任务图含 `:app:assembleDebug`、`:app:lintDebug`、`:app:testDebugUnitTest`，`BUILD SUCCESSFUL`。
- `./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks` → 退出码 0，`30 actionable tasks: 30 executed`；`src/app/build/test-results/testDebugUnitTest/` 生成 9 个 `TEST-*.xml`，合计 `tests=33 skipped=0 failures=0 errors=0`，其中 `FrameThrottlePolicyTest` 5、`ReconnectBackoffPolicyTest` 3、`SharingStatusFormatterTest` 2。
- `./src/gradlew -p src :app:testDebugUnitTest --tests 'com.aifei.agent.NoSuchTest'` → `BUILD FAILED`，退出码 1（Test 任务失败未被吞掉，无 `ignoreFailures`）。
- `pytest .repo_template/tests -q -m contract` → `389 passed, 1 skipped`，修改后的 `docs/blueprint/testing.md` 通过模板契约校验。

## 结论

- 前轮 finding 复核：Round 1，无前轮。
- 改测方向复核：无。本轮未改任何测试文件或断言。
- 本轮新发现：0 条。
- 未进表的提示：
    - `docs/blueprint/testing.md:35` 的门禁行把 JVM 单测与 `assembleDebug` / `lintDebug` 放在同一次 Gradle 调用，任一失败即整条命令非零，符合 AC-002；但该行未固定 Gradle 版本之外的缓存 / 网络前提，Robolectric 首次运行需拉取 android-all 依赖，冷机首跑会延长门禁耗时（上下文区「风险与回退」已列延长 Gradle 检查，不另立 finding）。
    - 门禁只跑 `:app:testDebugUnitTest`，未纳入 `:testapp` 的 JVM 单测（`src/testapp/src/test/java/com/aifei/testapp/advanced_list_test.kt`）。属范围外（spec 范围为「取屏 App」），仅作可选扩展提示。
    - 未新增断言 `testing.md` 文本内容的文档测试，实施方在 `progress.md` 说明理由为不以测试固定文档文本；AC-001 / AC-002 以真实命令执行验证，覆盖成立。
- 总体判断：无 critical / important；门禁行真实执行既有节流、退避、状态格式化用例，失败可传播为门禁非零，其余门禁仍在同一入口，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`docs/blueprint/testing.md:35` 门禁行含 `:app:testDebugUnitTest`；`--rerun-tasks` 实跑后 `test-results/testDebugUnitTest/` 生成 33 项 0 失败，含 `FrameThrottlePolicyTest` 5、`ReconnectBackoffPolicyTest` 3、`SharingStatusFormatterTest` 2。
- AC-002：TICK-VALID，re_verified。`docs/blueprint/testing.md:35` 同一次 Gradle 调用保留 `assembleDebug lintDebug` 并在其后追加 `:app:testDebugUnitTest`；Test 任务失败时 `gradlew` 退出码 1，`src/app/build.gradle.kts:37-42` 未设 `ignoreFailures`，其余门禁行（`py_compile`、`pytest tests/unit`、contract）未删除。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T13:41:40+08:00)

reviewed_scope: 160ad0df0cb4a000

## Findings

无。相对 anchor 仍无测试文件新增 / 修改 / 删除（`git diff 663d76f581eb7bff805dd2b6f1aacc07c4fe1f35 --name-only -- src/app/src/test src/testapp/src/test src/**/build.gradle.kts` 输出为空），无既有断言改写；`src/app` 与 `src/testapp` 内 `grep` 无 `ignoreFailures` / `@Ignore` / `assumeTrue`。相对 Round 1 审阅内容的变化只在 `docs/blueprint/testing.md`：`test_cmd` 四行改为 `&&` 串联、测试类别行补「（含 Robolectric 场景）」、新增第 30 行失败传播说明，均为文档改动，危险模式（恒真断言 / 删改 expect / `.skip` / `@SuppressWarnings` / mock 被测逻辑 / 阈值掩盖）未命中。

### 结论

- 前轮 finding 复核：Round 1 有 0 条 finding，无 blocker 需要核实，结论仍成立。
- 改测方向复核：无。全 diff 未改任何测试文件或断言，既有 9 个测试类（33 项）原样保留。
- 本轮新发现：0 条。
- 未进表的提示：
    - `:app:testDebugUnitTest` 现一并执行 3 个 Robolectric 用例（`src/app/src/test/java/com/aifei/agent/ui/SharingLaunchTest.kt:39`、`src/app/src/test/java/com/aifei/agent/service/ScreenshotCallbackTest.kt:17`、`src/app/src/test/java/com/aifei/agent/service/CaptureBitmapHandoffTest.kt:18`），Robolectric 冷启动需联网拉取 `android-all` 构件，离线门禁会因下载失败而红。该前提由 `src/app/build.gradle.kts:36-41` 既有 `testOptions` 决定，非本 diff 引入；如需离线可重复，建议后续预置 Robolectric 依赖缓存。
    - `&&` 串联后 JVM 单测失败会跳过末尾 contract 测试，属 fail-fast；AC-002 的「其余门禁继续纳入」仍成立，若要求失败后仍汇总全部门禁结论可另行评估（不阻断）。
    - `src/testapp/src/test/java/com/aifei/testapp/advanced_list_test.kt` 仍不在日常门禁，超出 spec 范围（仅取屏 App `:app`）。
- 总体判断：门禁入口真实执行取屏 App JVM 单测（9 个测试类、33 项、0 失败 0 跳过，含节流 / 退避 / 状态格式化），失败传播由 `&&` 串联 + 未配置 `ignoreFailures` 保证，构建、lint 与其余门禁同入口保留；无 critical / important，PASS。
- 系统性 follow-up：无（可选 `testapp_unit_test_gate`，非阻断，沿用 Round 1 提示）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`docs/blueprint/testing.md:35` 的 Gradle 行含 `:app:testDebugUnitTest`；`./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks` 实跑 `BUILD SUCCESSFUL`、`30 actionable tasks: 30 executed`，`src/app/build/test-results/testDebugUnitTest/` 生成 9 个 testsuite 共 33 项 0 失败 0 跳过，含 `FrameThrottlePolicyTest`(5)、`ReconnectBackoffPolicyTest`(3)、`SharingStatusFormatterTest`(2)；`docs/blueprint/testing.md:32-38` 整块实跑退出码 0。
- AC-002：TICK-VALID，re_verified。`src/app/build.gradle.kts:36-41` 未设 `ignoreFailures`，全仓无该配置；`:app:testDebugUnitTest --tests 'com.aifei.agent.NoSuchTest'` 实测 `BUILD FAILED`、退出码 1；`docs/blueprint/testing.md:32-38` 四行以 `&&` 串联，Gradle 非零即整块失败；同一次调用内保留 `assembleDebug lintDebug`（实跑见 `:app:assembleDebug`、`:app:lintDebug`），`py_compile`、`pytest tests/unit`、contract 测试仍在同一入口。

coverage = 2 / 2

verdict: PASS
