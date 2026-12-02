# Task review t025（reviewer_focus: 代码）

- task：`t025_android_unit_test_gate`
- spec：`docs/tasks/t025_android_unit_test_gate/task.md`
- diff_anchor：`663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- target：`git diff 663d76f581eb7bff805dd2b6f1aacc07c4fe1f35`
- round：1
- reviewed_at：2026-12-02T13:30:30+08:00

reviewed_scope: 9bdab60ef9935302

## Findings

### t025_code_f001 - 门禁类别清单把非 Robolectric 用例描述为 Robolectric 用例

- 严重度：minor
- 锚点：文档与规格一致性；`docs/blueprint/testing.md` 对 JVM 单测构成的描述与 `src/app/src/test` 实际不符
- 位置：`docs/blueprint/testing.md:62`
- 问题：该行写「`:app:testDebugUnitTest` 覆盖取屏 App 的帧节流、重连退避与状态格式化等 Robolectric 用例」，但被点名的三个用例是纯 JVM 单测，未使用 Robolectric：`src/app/src/test/java/com/aifei/agent/service/FrameThrottlePolicyTest.kt:8`、`src/app/src/test/java/com/aifei/agent/net/ReconnectBackoffPolicyTest.kt:7`、`src/app/src/test/java/com/aifei/agent/service/SharingStatusFormatterTest.kt:9` 均无 `@RunWith(RobolectricTestRunner::class)`，只依赖 `org.junit`。模块内确有三个 Robolectric 用例（`ui/SharingLaunchTest.kt:41`、`service/ScreenshotCallbackTest.kt:18`、`service/CaptureBitmapHandoffTest.kt:19`），因此「等 Robolectric 用例」会被读成三个举例项也是 Robolectric，读者按此定位环境依赖会误判（Robolectric 需要 android-all 构件下载，纯 JVM 用例不需要）。
- 建议：改为「`:app:testDebugUnitTest` 覆盖取屏 App 的帧节流、重连退避与状态格式化等 JVM 用例（含 Robolectric 场景）」或直接删除「Robolectric」限定。

### t025_code_f002 - test_cmd 单块多行命令未声明失败中断，文档新增的「门禁失败」结论依赖执行方式

- 严重度：minor
- 锚点：AC-002 语义强度；`docs/blueprint/testing.md:30` 断言（「JVM 单测失败……门禁失败」）与 `:32-37` 命令块结构不完全匹配
- 位置：`docs/blueprint/testing.md:30`、`docs/blueprint/testing.md:32-37`
- 问题：`test_cmd` 是四行顺序命令，没有任何脚本或 hook 负责执行它（`grep -rn test_cmd` 只命中 `.repo_template/scripts/repo_task/validation.py` 的解析校验，未见执行器；`pre-commit` / `pre-merge-commit` 也不跑它）。因此命令块被整体交给一个 shell 调用时（如 `bash -c "$block"`），中间行失败不会改变整体退出码——第 35 行 Gradle 失败后仍会继续执行第 36 行，最终退出码取最后一条 `pytest .repo_template/tests`。我已实测：`:app:testDebugUnitTest --tests <不存在的用例>` 返回 `BUILD FAILED`、退出码 1（`src/app/build.gradle.kts:36-41` 未配置 `ignoreFailures`），说明单个 Gradle 调用确实失败；但「整块退出码非零」只有在执行方按行判读或使用 `set -e`/`&&` 时才成立。这是多行门禁块的既有形态，本 diff 未引入，但新增的第 30 行把该结论写成无条件事实。
- 建议：要么在文档中写明执行方式（逐行执行或 `set -euo pipefail` 包裹），要么把 Gradle 行改为 `... && pytest .repo_template/tests -q -m contract` 之类保证失败传播的串联写法；不改结构时把第 30 行限定为「Gradle 返回非零，执行门禁时按非零退出判定失败」。

## 结论

- 前轮 finding 复核：Round 1，无前轮 finding。
- 本轮新发现：2 条（均为 minor）。
- 未进表的提示：
    - 文件过大：无。本次触及文件 `docs/blueprint/testing.md` 66 行、`docs/tasks/t025_android_unit_test_gate/task.md` 73 行，均远低于阈值；`progress.md` 为流程文件，不评。
    - 圈复杂度：本 diff 无函数级代码逻辑，不适用。
    - 范围外观察 1：`src/testapp/src/test/java/com/aifei/testapp/advanced_list_test.kt` 仍不在日常门禁（spec 范围只限取屏 App `:app`，本次不判缺陷）；如需纳入建议 follow-up：`testapp_unit_test_gate`。
    - 范围外观察 2：`docs/tasks/t025_android_unit_test_gate/task.md:41` 指向的 `docs/pending/p021_android_unit_test_gate.md` 在 anchor 提交即不存在（`git ls-tree 663d76f docs/pending/` 只有 `p001`、`p027`、`p028`），`依赖与约束`「来源 pending 文件按用户要求保留原内容和状态」已无从核对；非本 task diff 引入，建议由 create/integrate 侧修正来源链接。
- 总体判断：交付范围与 spec 一致，门禁命令真实执行了取屏 App JVM 单测（9 个测试类、33 项、0 失败 0 跳过，含节流/退避/状态格式化三个既有用例），失败传播由 Gradle 默认行为与「未配置 ignoreFailures」支撑，`test_cmd` 全量实跑退出码 0；仅 2 条 minor 文档/健壮性问题，不阻断。
- 系统性 follow-up：建议 `testapp_unit_test_gate`（非阻断）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`docs/blueprint/testing.md:35` 的 Gradle 行已追加 `:app:testDebugUnitTest`；实跑该行 BUILD SUCCESSFUL、退出码 0，`src/app/build/test-results/testDebugUnitTest/` 生成 9 个 testsuite、33 项 0 失败 0 跳过，含 `FrameThrottlePolicyTest`(5)、`ReconnectBackoffPolicyTest`(3)、`SharingStatusFormatterTest`(2)。
- AC-002：TICK-VALID，re_verified。`src/app/build.gradle.kts:36-41` 未设置 `ignoreFailures`，全仓 grep 无 `ignoreFailures`；`:app:testDebugUnitTest` 失败路径实测 BUILD FAILED、退出码 1；`docs/blueprint/testing.md:33-36` 仍保留 `py_compile`、`pytest tests/unit`、`assembleDebug lintDebug`、contract 测试，整块实跑退出码 0。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T13:42:08+08:00)

reviewed_scope: 160ad0df0cb4a000

### Findings

本轮无新增 finding。

### 结论

- 前轮 finding 复核（以相对 `663d76f581eb7bff805dd2b6f1aacc07c4fe1f35` 的 diff 与实跑为准）：
    - t025_code_f001：已消除。`docs/blueprint/testing.md:62` 现写「`:app:testDebugUnitTest` 覆盖取屏 App 的帧节流、重连退避与状态格式化等 JVM 用例（含 Robolectric 场景）」，不再把三个纯 JVM 用例称作 Robolectric 用例；同模块 `ui/SharingLaunchTest`、`service/ScreenshotCallbackTest`、`service/CaptureBitmapHandoffTest` 确在 `testDebugUnitTest` 结果目录内，括号补充与事实一致。
    - t025_code_f002：已消除。`docs/blueprint/testing.md:33-36` 前三行均以 `&&` 结尾串联为单一命令链，Gradle 非零会短路第 36 行 contract 测试并使整块退出非零；第 30 行「JVM 单测失败令 Gradle 返回非零并中断后续命令」与命令块结构匹配。实测 `:app:testDebugUnitTest --tests com.aifei.agent.service.NoSuchCaseProbe` 返回 BUILD FAILED、退出码 1，说明失败源成立；按新 `test_cmd` 全块执行退出码 0。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：无。本轮触及 `docs/blueprint/testing.md` 66 行、`docs/tasks/t025_android_unit_test_gate/task.md` 73 行，均远低于阈值；`progress.md` 为流程文件，不评。
    - 圈复杂度：本 diff 无函数级代码逻辑，不适用。
    - 范围外观察 1（沿用 Round 1）：`src/testapp/src/test/java/com/aifei/testapp/advanced_list_test.kt` 仍不在日常门禁；spec 范围只含取屏 App `:app`，不判缺陷，建议 follow-up `testapp_unit_test_gate`。
    - 范围外观察 2（沿用 Round 1）：`docs/tasks/t025_android_unit_test_gate/task.md:41` 引用的 `docs/pending/p021_android_unit_test_gate.md` 在 anchor 与当前 worktree 均不存在（仅 `p001`、`p027`、`p028`），非本 task diff 引入，建议 create/integrate 侧修正来源链接。
    - 观察：整块 `test_cmd` 依赖执行方一次性交给一个 shell（`bash -c "$block"` 或整段粘贴）。工具链仅解析不执行（`.repo_template/scripts/repo_task/validation.py:84-98`），故 `&&` 串联是正确的失败传播写法；若按行在独立 shell 执行会因行尾 `&&` 报语法错误，此属既有执行约定，不在本 task 出 finding。
- 总体判断：Round 1 两条 minor 均已按建议修复，无回归；AC-001 与 AC-002 在实现层均成立，本轮 0 finding，不阻断。
- 系统性 follow-up：建议 `testapp_unit_test_gate`（非阻断，沿用 Round 1）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`docs/blueprint/testing.md:28,35` 的日常入口已含 `:app:testDebugUnitTest`；`--rerun` 强制重跑 BUILD SUCCESSFUL，`src/app/build/test-results/testDebugUnitTest/` 生成 9 个 testsuite、33 项 0 失败 0 跳过，含 `FrameThrottlePolicyTest`(5)、`ReconnectBackoffPolicyTest`(3)、`SharingStatusFormatterTest`(2)。
- AC-002：TICK-VALID，re_verified。`src/app/build.gradle.kts` 无 `ignoreFailures`（全 `src/` grep 零命中），实测 `:app:testDebugUnitTest --tests <不存在用例>` BUILD FAILED、退出码 1；`docs/blueprint/testing.md:33-36` 以 `&&` 串联，`py_compile`、`pytest tests/unit`、`assembleDebug lintDebug` 与 contract 测试仍在同一入口，整块实跑退出码 0。

coverage = 2 / 2

verdict: PASS
