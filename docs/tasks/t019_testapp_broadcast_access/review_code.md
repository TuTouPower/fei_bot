# Task review t019（reviewer_focus: 代码）

- task：`t019_testapp_broadcast_access`
- spec：`docs/tasks/t019_testapp_broadcast_access/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- review_level：`full`
- reviewed_at：2026-12-02T12:43:45+08:00

reviewed_scope: eb6fd3b0138c0987

## 复验命令

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
ANDROID_HOME=/opt/homebrew/share/android-commandlinetools \
./src/gradlew -p src :testapp:testDebugUnitTest :testapp:processReleaseMainManifest \
  :testapp:assembleDebug :testapp:lintDebug --console=plain
# BUILD SUCCESSFUL；testDebugUnitTest 5/5 通过（test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml）

JAVA_HOME=... ANDROID_HOME=... ./src/gradlew -p src :testapp:processReleaseManifest --console=plain
# BUILD SUCCESSFUL；release 最终合并清单无 TestTextReceiver / TestUiDumpReceiver / SET_TEXT / DUMP_UI

~/.local/bin/pytest tests/unit/test_testapp_broadcast_access.py -q   # 2 passed
~/.local/bin/pytest tests/unit -q                                     # 251 passed
```

## Findings

|ID|严重度|位置|摘要|锚点|
|---|---|---|---|---|
|t019_code_f001|minor|`docs/blueprint/testing.md:11`|声称 `processReleaseMainManifest` 参与校验，但该 Gradle 任务只生成合并清单、不做断言；release 源集若再引入接收器，Python 测试与 Gradle 门禁均不会失败|文档与验证实现不一致|
|t019_code_f002|minor|`src/testapp/src/debug/AndroidManifest.xml:5-18`|debug 变体的两个接收器 `exported=true` 且无权限，`FLAG_DEBUGGABLE` 只校验构建变体、不校验调用者，意已安装应用可写入文本/触发 dump|安全残余风险（debug 构建）|

### t019_code_f001 - release 清单校验的文档表述强于实际门禁

- 严重度：minor
- 锚点：文档与实现不一致（非 AC 违反；AC-001 / AC-002 由运行时 `FLAG_DEBUGGABLE` 兜底仍成立）
- 位置：`docs/blueprint/testing.md:11`
- 问题：`docs/blueprint/testing.md` 写“release 清单不得包含这两个接收器，由 `tests/unit/test_testapp_broadcast_access.py` 与 `:testapp:processReleaseMainManifest` 共同校验”。实际 `:testapp:processReleaseMainManifest` 仅执行清单合并（本轮输出 `src/testapp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`），任务成功不读取接收器是否存在；`tests/unit/test_testapp_broadcast_access.py:30-45` 只解析 `main/` 与 `debug/` 源清单，不解析 `release/` 源集或合并产物。若日后新增 `src/testapp/src/release/AndroidManifest.xml` 并声明这两个接收器，2 个 Python 用例与 Gradle 门禁都会通过，只有运行时 `BroadcastAuthorization` 的 `FLAG_DEBUGGABLE=false` 拒绝写入（AC 行为仍守住，但门禁并非文档宣称的双重校验）。
- 建议：二选一：(a) 让测试断言 release 合并清单（例如测试读取 `processReleaseMainManifest` 产物，或在 Gradle 侧加一个校验任务）；(b) 把文档改为“由 Python 清单测试校验源清单，release 合并产物需人工/脚本 grep，运行时由 `FLAG_DEBUGGABLE` 兜底”。

### t019_code_f002 - debug 变体导出接收器只做构建类型门禁，无调用者认证

- 严重度：minor
- 锚点：安全残余风险；不违反 AC-001（AC 要求 release 拒绝未授权调用并保留 debug ADB 通道，未要求 debug 拒绝本机第三方应用）
- 位置：`src/testapp/src/debug/AndroidManifest.xml:5-18`、`src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt:12-15`
- 问题：`BroadcastAuthorization.isAuthorized` 只判断“进程可调试 + action 匹配”。debug 构建中 `FLAG_DEBUGGABLE=true`，而两个接收器 `android:exported="true"` 且无 `android:permission`，因此本机任意第三方应用都可用显式组件 intent（`-n com.aifei.testapp/.TestTextReceiver --es text ...`，action 用白名单值）写入聚焦输入框，或触发 `ui.json` dump。`lintDebug` 对两处接收器给出 `ExportedReceiver` 警告（`lint-results-debug.txt` “Exported receiver does not require permission”）。影响限于 debug 测试 App（无敏感数据，正式发布变体无入口），故不阻断。
- 建议：若威胁模型要求 debug 通道仅限 ADB，可在文档中明确记录“debug 构建信任本机调用者”的取舍；如需加固，可在 API 34+ 用 `BroadcastReceiver.getSentFromUid()` 限制为 shell/自身 UID（minSdk 30 需兼容分支），或改用仅 shell 可持有的机制。仅修文档即可满足当前 AC。

## 结论

- 前轮 finding 复核：本轮为首轮，无前轮 finding。
- 本轮新发现：2 条，均为 minor（无 critical / important）。
- 未进表的提示：
    - 文件规模均远低于阈值：`src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt` 16 行、`src/testapp/src/debug/AndroidManifest.xml` 20 行、`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 120 行、`tests/unit/test_testapp_broadcast_access.py` 45 行；`TestUiDumpReceiver.kt` 66 行、`TestTextReceiver.kt` 21 行。
    - 圈复杂度：`BroadcastAuthorization.isAuthorized` CC≈2，两个 receiver 的 `onReceive` 仅新增单个提前返回，未达提示阈值。
    - 范围外观察：spec 引用的 `docs/pending/p015_testapp_broadcast_access.md` 在仓库与 Git 历史中均不存在（本 diff 未触及该链接，不据此判缺陷）；`DUMP_UI` 在 Python 侧自 t010 起已无使用方，本 task 按 spec 范围仍保留为 debug 通道，无行为影响。
    - 回归核对：`tests/e2e/e2e_agent.py:237-243` 与 `tests/e2e/mock_hid_bridge.py:70-77` 均安装/使用 debug 变体并带 `-a` + `-n` 显式组件，debug 清单仍声明这两个接收器，E2E 广播通道无回归；`tests/e2e/e2e_agent.py:150` 明确要求 `:testapp:installDebug`。
    - release 最终合并清单（`src/testapp/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`）无 `android:debuggable`，且无两个测试接收器/action；组件未声明时显式 intent 也无法解析到接收器。debug 合并清单含两者（`merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml:26` 起）。
    - `FLAG_DEBUGGABLE` 取自接收方自身的 `ApplicationInfo`（`BroadcastAuthorization.kt:13`），调用方无法伪造；action 校验为等值比较，显式 intent 携错误 action 或 `null` action 均被拒（`Intent(action)` 构造的异 action 用例已实测）。残余风险仅是 debug 构建下“正确 action + 本机任意调用者”被接受，见 f002。
- 总体判断：实现与 AC 一致，release 无广播入口、debug 通道保留且运行时双重门禁生效；仅 2 条 minor 文档/安全残余项，不阻断 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/main/AndroidManifest.xml` 已无文本接收器，release 合并清单无 `TestTextReceiver`/`SET_TEXT` 且无 `debuggable`；`TestTextReceiver.kt:10` 先过 `BroadcastAuthorization.isAuthorized`，Robolectric 5 项中 release 模拟写入被拒、debug 写入成功、异 action 被拒，均实测通过。
- AC-002：TICK-VALID，re_verified。release 合并清单无 `TestUiDumpReceiver`/`DUMP_UI`；`TestUiDumpReceiver.kt:17` 收包前校验，Robolectric `release build cannot trigger a ui dump` 断言无 `ui.json` 生成、`debug build keeps the adb ui dump channel` 断言 dump 成功；变体范围已写入 `docs/blueprint/testing.md:11`。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T12:54:00+08:00)

- round：2
- reviewed_at：2026-12-02T12:54:00+08:00
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`（4 个新交付文件仍为未跟踪，按派审说明直接读工作树）

reviewed_scope: d7779341dd7c9ff1

### 复验命令（本轮全部实跑，不采信处置表）

- `:testapp:testDebugUnitTest --rerun` → BUILD SUCCESSFUL，5 tests / 0 failures（`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml`，testsuite timestamp 2026-12-02T04:49:03Z）。
- `:testapp:processReleaseMainManifest :testapp:assembleDebug :testapp:lintDebug` → BUILD SUCCESSFUL；lint 汇总 `0 errors, 143 warnings`，其中 `src/testapp/src/debug/AndroidManifest.xml:5` 与 `:12` 各 1 条 `ExportedReceiver` 警告（`src/testapp/build/reports/lint-results-debug.txt:64,67`）。
- `:testapp:processReleaseManifest` → BUILD SUCCESSFUL；最终 release 合并清单（`src/testapp/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`）仅含依赖注入的 `androidx.profileinstaller.ProfileInstallReceiver`（带 `android:permission="android.permission.DUMP"`，`:109-127`），无 `TestTextReceiver` / `TestUiDumpReceiver` / `SET_TEXT` / `DUMP_UI` / `android:debuggable`。
- debug 打包清单（`src/testapp/build/intermediates/packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml`）：`android:debuggable="true"`，两个 receiver 各出现 1 次、action 与 `src/testapp/src/debug/AndroidManifest.xml:5-18` 一致。
- `pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed；`pytest tests/unit -q` → 251 passed。
- `:app:testDebugUnitTest` → BUILD SUCCESSFUL（blueprint `test_cmd` 新增条目可执行）。
- `reviewed_scope` 用 `repo_task.monitoring.review_scope_fingerprint` 按当前 worktree（含未跟踪交付文件）重算，与本轮写入值一致。

### Findings

|ID|严重度|位置|摘要|锚点|
|---|---|---|---|---|
|—|—|—|本轮无新 finding（前轮 2 条已闭环/撤回，修复未引入新缺陷）|—|

本轮新发现 0 条，finding 编号 `t019_code_f003` 未占用。

### 前轮 finding 复核

- `t019_code_f001`（blueprint 表述强于门禁）→ **已消除**。`docs/blueprint/testing.md:11` 现为「`tests/unit/test_testapp_broadcast_access.py` 断言 `main` 与 `release` 源集清单不含任何 receiver、`debug` 源集声明这两个入口；`:testapp:processReleaseMainManifest` 生成合并清单供核对」，不再声称 Gradle 任务参与校验，并补「debug APK 是测试专用产物，同机应用也可向其发广播，不随发布分发」。门禁侧同步到位：`tests/unit/test_testapp_broadcast_access.py:30` 遍历 `("main", "release")`，`:34` 断言 `not list(manifest(source_set).iter("receiver"))`——按 receiver 元素计数，不再依赖 action 字符串，故 Round 1 指出的「无 intent-filter 的显式接收器」和「新增 `src/release` 源集」两个漏口都被同一断言覆盖。诚实边界：仓库当前无 `src/testapp/src/release/AndroidManifest.xml`，`:32-33` 会跳过该源集（此时无 receiver 本就成立），该分支是「一旦出现即判红」，不是当下的实跑证据。
- `t019_code_f002`（debug 下本机应用可发广播）→ **同意撤回**，但属「已披露并接受」而非「风险消失」。核心理由逐条成立：(a) `adb shell` 运行于 uid 2000，不是可被授予应用自定义权限的安装包，`pm grant` 只对声明该权限的包授运行时权限，故「自定义权限限定 ADB」不可实现；(b) `BroadcastReceiver.getSentFromUid()` 为 API 34 引入，`minSdk = 30`（`src/testapp/build.gradle.kts:12`）覆盖不到，无调用者身份可用；(c) 影响面确实限于 debug 产物，本轮实测 release 最终合并清单无任何测试 receiver 且无 `android:debuggable`，运行时 `BroadcastAuthorization.kt:12-15` 仍以接收方自身 `FLAG_DEBUGGABLE` 兜底；(d) 风险已写入长期文档 `docs/blueprint/testing.md:11`，lint 也持续暴露 2 条 `ExportedReceiver` 警告而非被抑制。残余条件（不需本 task 处理）：若 debug APK 今后分发到非测试设备，或 testapp 承载真实数据，该取舍需重开；真正 ADB-only 的可行方向是 `android:permission="android.permission.DUMP"`（shell 持有 DUMP），代价是同时放行特权应用。

### 结论

- 本轮新发现：0 条（无 critical / important / minor）。
- 未进表的提示：
    - 文件规模全部远低于阈值：`src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt` 16 行、`src/testapp/src/debug/AndroidManifest.xml` 20 行、`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt` 21 行、`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt` 66 行、`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 120 行、`tests/unit/test_testapp_broadcast_access.py` 47 行。
    - 圈复杂度：`BroadcastAuthorization.isAuthorized` CC≈3（`&&` 计 1 分支），两个 `onReceive` 本轮各只新增 1 行提前返回，未达提示阈值。
    - 派审流程：4 个交付文件仍未 `git add -N`（`git status --short` 为 `??`：`src/testapp/src/debug/`、`src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt`、`src/testapp/src/test/`、`tests/unit/test_testapp_broadcast_access.py`），单纯 `git diff <anchor>` 看不到它们。本轮已按派审说明逐文件读工作树，且它们计入 review scope 指纹（`ls-files --others`），审查无盲区；但派审前应补 `git add -N`，否则其他只读 diff 的入口会漏审。
    - 门禁可移植性：`docs/blueprint/testing.md:33` 新增 `:testapp:testDebugUnitTest` 与 `:app:testDebugUnitTest`，Robolectric 首次运行需联网下载 `android-all-instrumented`（本机命中 `~/.m2` 缓存，本轮全绿）；冷环境离线执行会失败，blueprint 未标注该前置条件。属提示，不阻断。
    - 文档精度：`docs/blueprint/testing.md:11` 只写「校验进程可调试」，未写 `BroadcastAuthorization.kt:14` 的 action 白名单；照此文档新增调试通道会因 action 不匹配被静默跳过。表述不完整但未写错，不进 finding。
    - 强约束提示：`tests/unit/test_testapp_broadcast_access.py:34` 对 `main` 断言零 receiver，未来任何非测试用途的合法 receiver 也会判红，届时须同步改测试；这是本 task 有意的强约束，非缺陷。
    - 范围外观察：两个 receiver 类仍在 `main` 源集、因而编译进 release APK（仅类存在，无组件入口且有运行时门禁）；是否下沉到 `debug` 源集留待后续 task，不影响 AC。
    - 范围外观察（沿 Round 1）：`docs/pending/p015_testapp_broadcast_access.md` 在仓库与 Git 历史中仍不存在，spec「来源」链接不可核对；本 diff 未触及该链接，不据此判缺陷。
    - 回归核对：`tests/e2e/e2e_agent.py:239` 与 `tests/e2e/mock_hid_bridge.py:74` 均带 `-a com.aifei.testapp.action.SET_TEXT` + `-n .../.TestTextReceiver`，与本轮 action 白名单一致，debug 通道无回归；真机 E2E 仍未执行（无 ADB 设备），属 blueprint 黑盒范围。
- 总体判断：两条 AC 的实现证据本轮实跑复现（release 无入口、debug 通道保留、运行时「可调试 + action 等值」双条件生效），前轮 2 条 minor 分别已消除与撤回成立，修复未引入新缺陷，可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/main/AndroidManifest.xml` 无 receiver，`src/testapp/src/debug/AndroidManifest.xml:12-18` 是唯一声明处；`:testapp:processReleaseManifest` 产物无 `TestTextReceiver`/`SET_TEXT` 且无 `android:debuggable`，debug 打包清单反向确认 `debuggable="true"` + 该 receiver；`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:10` 先过 `BroadcastAuthorization.isAuthorized`（`BroadcastAuthorization.kt:12-15`：`FLAG_DEBUGGABLE` + action 等值），`:testapp:testDebugUnitTest --rerun` 实跑 5 例中 release 写入被拒、debug 写入成功且光标在末尾、异 action 被拒。
- AC-002：TICK-VALID，re_verified。`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17` 在创建 `ui.json` 前校验；`release build cannot trigger a ui dump` 断言文件不存在、`debug build keeps the adb ui dump channel` 断言文件存在且 JSON 非空（本轮 `--rerun` 实跑通过）；debug 打包清单声明 `DUMP_UI`，release 最终合并清单无 `DUMP_UI`；变体范围（debug-only + 同机应用可发）已写入 `docs/blueprint/testing.md:11`。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T12:58:42+08:00)

- round：3
- reviewed_at：2026-12-02T12:58:42+08:00
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- 本轮变化：`TestBroadcastAccessTest.setUp` 去掉手工注入 `TestActivityTracker`，改由 `TestBaseActivity.onResume`（`src/testapp/src/main/java/com/aifei/testapp/TestBaseActivity.kt:6-9`，anchor 已存在、非本 diff 内容）注册；生产代码相较 Round 2 未变。4 个新交付文件本轮已 `git add -N`，`git diff <anchor>` 现覆盖全部 11 个文件（`git status --short` 显示 `A`），无审阅盲区。

reviewed_scope: 39835218561201ae

### 复验命令（本轮实跑）

- 指定组合命令 `:testapp:testDebugUnitTest :testapp:processReleaseMainManifest :testapp:assembleDebug :testapp:lintDebug` → BUILD SUCCESSFUL（61 tasks；`testDebugUnitTest` 命中缓存为 UP-TO-DATE，故另起强制重跑）。
- `:testapp:testDebugUnitTest --rerun-tasks` → BUILD SUCCESSFUL，30 tasks 全执行；`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml` 记录 `tests=5 failures=0 errors=0 skipped=0`，testsuite timestamp `2026-12-02T04:57:45Z`（5 例全列出，无过滤）。
- `pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed。
- release 合并清单 `src/testapp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`：仅 `:109-127` 一个 `androidx.profileinstaller.ProfileInstallReceiver`（带 `android.permission.DUMP`），全文件无 `SET_TEXT` / `DUMP_UI` / `TestTextReceiver` / `TestUiDumpReceiver` / `android:debuggable`；`merged_manifests/release/processReleaseManifest/` 产物一致。
- debug 打包清单 `src/testapp/build/intermediates/packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml:26,31-44`：`android:debuggable="true"` + 两个接收器与各自 action 各 1 次。
- `:testapp:lintDebug` → `src/testapp/build/reports/lint-results-debug.txt:540` `0 errors, 143 warnings`；`:64`、`:67` 仍各有一条 `ExportedReceiver` 警告（debug 清单 `:5`、`:12`），未被抑制。
- `reviewed_scope` 用 `repo_task.monitoring.review_scope_fingerprint` 按当前 worktree（含未跟踪交付文件、排除过程文件）重算，与本小节写入值一致；`task.py review-status` 上一轮 `d7779341dd7c9ff1` 已判 `stale`，本轮值即当前真值。

### Findings

|ID|严重度|位置|摘要|锚点|
|---|---|---|---|---|
|—|—|—|本轮无新 finding（前轮 2 条维持闭环，Round 2 修复未引入代码层缺陷）|—|

本轮新发现 0 条，`t019_code_f003` 未占用。

### 前轮 finding 复核（以本轮 diff 与实跑为准）

- `t019_code_f001`（blueprint 表述强于门禁）→ **仍已消除**。`docs/blueprint/testing.md:11` 保持「`tests/unit/test_testapp_broadcast_access.py` 断言 `main` 与 `release` 源集清单不含任何 receiver、`debug` 源集声明这两个入口；`:testapp:processReleaseMainManifest` 生成合并清单供核对」，未再声称 Gradle 任务参与断言；`tests/unit/test_testapp_broadcast_access.py:30-34` 仍按 `("main", "release")` 遍历并 `assert not list(manifest(source_set).iter("receiver"))`，按 receiver 元素计数而非 action 字符串，Round 1 指出的无 intent-filter 显式接收器与新增 release 源集两个漏口仍被覆盖。本轮实跑 2 passed，与表述一致。
- `t019_code_f002`（debug 下本机应用可发广播，Round 2 撤回）→ **撤回结论仍成立，风险仍是「已披露并接受」**。本轮实测 release 合并清单无任何测试 receiver、无 `android:debuggable`，入口只在 debug；运行时 `src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt:12-15` 以接收方自身 `context.applicationInfo` 的 `FLAG_DEBUGGABLE` + action 等值兜底，调用方不可伪造；lint 仍暴露 2 条 `ExportedReceiver`（未抑制），`docs/blueprint/testing.md:11` 仍明示「同机应用也可向其发广播，不随发布分发」。原撤回理由（ADB shell 无安装包身份不能持自定义权限、`getSentFromUid()` 为 API 34 而 `minSdk 30`）本轮未发现反证。

### 本轮变更影响核对

- 删除 setUp 的手工注入后，5 例仍全绿，说明 `TestBaseActivity.onResume` 的真实注册链路足以提供 `TestActivityTracker.current`；`tearDown` 的显式置 null 属冗余防御，无行为影响。
- 该修复实际收紧了证据强度：`debug build keeps the adb text channel` 与 `debug build keeps the adb ui dump channel` 的通过依赖生产注册路径。按代码路径推演，若删除 `TestBaseActivity.kt:9` 的注册：`TestTextReceiver.kt:12` 的 `?: return` 使文本框保持空、文本用例红；`TestUiDumpReceiver.kt:18-21` 写 `[]` 使 `JSONArray(...).length() > 0` 不成立、dump 用例红，恰为 2 红，与派审说明一致（未采信自述，按实现链路核对）。
- 生产代码本轮无改动，Round 2 对授权实现、清单变体、E2E 广播参数（`tests/e2e/e2e_agent.py:239`、`tests/e2e/mock_hid_bridge.py:74` 的 `-a` + `-n` 与白名单一致）的证据继续有效。

### 结论

- 前轮 finding 复核：`t019_code_f001` 仍已消除；`t019_code_f002` 撤回仍成立。两条均无复发。
- 本轮新发现：0 条（无 critical / important / minor）。
- 未进表的提示：
    - 文件规模全部远低于阈值：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 118 行、`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt` 66 行、`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt` 21 行、`BroadcastAuthorization.kt` 16 行、`src/testapp/src/debug/AndroidManifest.xml` 20 行、`tests/unit/test_testapp_broadcast_access.py` 47 行、`src/testapp/build.gradle.kts` 60 行；实现源、测试源、配置三类均未达 400/600/400 阈值。
    - 圈复杂度：`BroadcastAuthorization.isAuthorized` CC≈3，两个 `onReceive` 各新增 1 个提前返回，均未达提示阈值；`TestUiDumpReceiver.dump` 的递归遍历为既有代码、本 diff 仅加首行门禁。
    - action 字面量三处并存（`TestTextReceiver.kt:19` / `TestUiDumpReceiver.kt:64` 常量、`src/debug/AndroidManifest.xml` intent-filter、测试侧常量），存在漂移风险；当前 Python 清单测试与 Kotlin 行为测试会在任一处改动时判红，不构成可观测缺陷，不进 finding。
    - `docs/blueprint/testing.md:11` 仍只写「校验进程可调试」，未写 action 白名单（Round 2 已提示，表述不完整但未写错），不进 finding。
    - 范围外观察（沿前轮）：两个 receiver 类仍在 `main` 源集、被编译进 release APK，但无组件入口且有运行时门禁；是否下沉到 `debug` 源集留待后续 task。
    - 回归核对：debug 打包清单与 E2E 参数一致，广播通道无回归；真机黑盒仍未执行（无 ADB 设备），属 blueprint `blackbox_verify` 范围。
- 总体判断：两条 AC 的实现在当前 worktree 上被实跑与清单产物双重印证，Round 2 的测试修复未改动生产代码且未引入新缺陷，无未解决 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/main/AndroidManifest.xml` 无 receiver，唯一声明处为 `src/testapp/src/debug/AndroidManifest.xml:5-18`；本轮 release 合并清单（`src/testapp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`）无 `TestTextReceiver`/`SET_TEXT` 且无 `android:debuggable`，debug 打包清单反向确认 `debuggable="true"` + 该 receiver；`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:10` 先过 `BroadcastAuthorization.isAuthorized`（`BroadcastAuthorization.kt:12-15`：接收方 `FLAG_DEBUGGABLE` + action 等值）；`--rerun-tasks` 实跑 5 例中 release 写入被拒、debug 写入成功且光标在末尾、异 action 被拒。
- AC-002：TICK-VALID，re_verified。`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17` 在写 `ui.json` 前校验；`release build cannot trigger a ui dump` 断言文件不存在、`debug build keeps the adb ui dump channel` 断言文件存在且 JSON 非空（本轮强制重跑 5/5 通过）；release 合并清单无 `DUMP_UI`、debug 打包清单声明 `DUMP_UI`；debug-only 与同机应用可发的范围已写入 `docs/blueprint/testing.md:11`。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T13:13:06+08:00)

- round：4
- reviewed_at：2026-12-02T13:13:06+08:00
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- 本轮变化：新增 `src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:92-101` 的 `debug build ignores ui dump broadcasts with a foreign action`（单测 5 → 6 项）；生产代码（`BroadcastAuthorization.kt`、两个 receiver、`src/debug/AndroidManifest.xml`、`src/main/AndroidManifest.xml`、`build.gradle.kts`）内容与 Round 3 一致。工作树另新增**未跟踪**文件 `src/testapp/src/main/java/com/aifei/agent`（620 B，与 `BroadcastAuthorization.kt` 逐字节相同），派审说明未提，见 f003。

reviewed_scope: 2d260b9b97147fa4

### 复验命令（本轮实跑）

- 指定组合命令 `:testapp:testDebugUnitTest :testapp:processReleaseMainManifest :testapp:assembleDebug :testapp:lintDebug` → BUILD SUCCESSFUL（61 tasks；`testDebugUnitTest` 命中缓存为 UP-TO-DATE，故另起强制重跑）。
- `:testapp:testDebugUnitTest --rerun-tasks` → BUILD SUCCESSFUL，30 tasks 全执行；`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml` 记录 `tests=6 failures=0 errors=0 skipped=0`，timestamp `2026-12-02T05:10:23`，6 例逐个列出（含两条异 action 负例），无过滤。
- `pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed；`pytest tests/unit -q` → 251 passed。
- release 合并清单两份（`src/testapp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`、`src/testapp/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`）对 `TestTextReceiver|TestUiDumpReceiver|SET_TEXT|DUMP_UI|android:debuggable` 的匹配数均为 **0**。
- debug 打包清单 `src/testapp/build/intermediates/packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml:26` 为 `android:debuggable="true"`，`:31-44` 两个 receiver 与各自 action 各 1 次。
- `:testapp:lintDebug` → `src/testapp/build/reports/lint-results-debug.txt:540` `0 errors, 143 warnings`；`:64`、`:67` 仍各有一条 `ExportedReceiver`（debug 清单 `:5`、`:12`），未被抑制。
- `reviewed_scope` 按当前 worktree（含未跟踪交付文件、排除过程文件）重算得 `2d260b9b97147fa4`，与派审注入值一致；Round 3 的 `39835218561201ae` 已失效（测试文件内容变化 + 新增未跟踪 `agent` 文件）。

### Findings

|ID|严重度|位置|摘要|锚点|
|---|---|---|---|---|
|t019_code_f003|minor|`src/testapp/src/main/java/com/aifei/agent`|未跟踪的残留文件，与 `BroadcastAuthorization.kt` 逐字节相同；不进编译但不该交付，`git add -A` 会入库|交付卫生 / 死代码重复（无 AC 违反）|

#### t019_code_f003 - 源码树内多出一份未跟踪的 `BroadcastAuthorization` 副本

- 严重度：minor
- 锚点：交付卫生与死代码重复；不违反 AC-001 / AC-002（无 `.kt` 后缀，不在 Kotlin 源集编译范围，构建、lint、运行时行为均不受影响）
- 位置：`src/testapp/src/main/java/com/aifei/agent`
- 问题：该路径是**文件**（不是目录），内容与 `src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt` 完全一致（`diff` 无输出，均 620 B，mtime 同为 2026-12-02 13:03:48），`git status --short` 为 `??`。它不在 `**/*.kt` 编译范围、也不被任何 Gradle/lint 任务消费，因此本轮 `assembleDebug`/`lintDebug`/单测全绿并不能发现它。风险有两条：(a) 收尾若用 `git add -A`，这份重复副本会直接入库成为死代码，且后续修改生产文件不会同步改到它（无任何引用，编译不报错），属「改错文件」类静默陷阱；(b) 它已被计入本轮 review scope 指纹（`2d260b9b97147fa4` 含此路径），若交付前删除，本轮 PASS 的指纹立即失效。
- 建议：删除该文件，且把删除纳入一次完整重审（删除会改变 `reviewed_scope`，不能在删除后沿用本报告 PASS）；不要用 `git add` 把它带进 commit。同时排查产生路径（疑似写文件时目标路径手误为 `com/aifei/agent`），确认没有第二份同类残留（本轮 `git status --short` 仅此一条非过程文件的 `??`）。

### 前轮 finding 复核（f001–f002）

- `t019_code_f001`（blueprint 表述强于门禁）→ **仍已消除**。`docs/blueprint/testing.md:11` 保持「`tests/unit/test_testapp_broadcast_access.py` 断言 `main` 与 `release` 源集清单不含任何 receiver、`debug` 源集声明这两个入口；`:testapp:processReleaseMainManifest` 生成合并清单供核对」，未再声称 Gradle 任务参与断言；`tests/unit/test_testapp_broadcast_access.py:30-34` 仍按 `("main", "release")` 遍历并 `assert not list(manifest(source_set).iter("receiver"))`，按 receiver 元素计数而非 action 字符串，Round 1 指出的两个漏口仍被覆盖；本轮实跑 2 passed，与表述一致。
- `t019_code_f002`（debug 下本机应用可发广播，Round 2 撤回）→ **撤回仍成立，风险仍为「已披露并接受」**。本轮实测 release 两份合并清单均无测试 receiver、无 `android:debuggable`；入口只在 `src/testapp/src/debug/AndroidManifest.xml:5-18`；运行时 `src/testapp/src/main/java/com/aifei/testapp/BroadcastAuthorization.kt:12-15` 以接收方自身 `context.applicationInfo` 的 `FLAG_DEBUGGABLE` + action 等值兜底，调用方不可伪造；lint 仍暴露 2 条 `ExportedReceiver`（未抑制），`docs/blueprint/testing.md:11` 仍明示「同机应用也可向其发广播，不随发布分发」。原撤回理由（ADB shell 无安装包身份不能持自定义权限、`getSentFromUid()` 为 API 34 而 `minSdk 30`）本轮未发现反证。

### 本轮变更影响核对

- 新负例 `TestBroadcastAccessTest.kt:92-101` 在 `debuggable(true)` 下先删 `ui.json`，再以异 action 调用 `dump`，断文件不存在；与 `:103-112` 的 release 负例、`:114-123` 的 debug 正例构成对照，只有 action 门禁被移除时该例才红（`release build cannot trigger a ui dump` 覆盖 debuggable 门禁，`debug build keeps the adb ui dump channel` 覆盖放行路径），非恒真断言。
- 生产代码未变，Round 3 对授权实现、清单变体、E2E 广播参数（`tests/e2e/e2e_agent.py:239`、`tests/e2e/mock_hid_bridge.py:74` 的 `-a` + `-n` 与白名单一致）的证据继续有效；`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17` 的门禁仍在写文件之前。

### 结论

- 前轮 finding 复核：`t019_code_f001` 仍已消除；`t019_code_f002` 撤回仍成立。两条均无复发。
- 本轮新发现：1 条（`t019_code_f003`，minor；无 critical / important）。
- 未进表的提示：
    - 文件规模均远低于阈值：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 129 行、`TestUiDumpReceiver.kt` 66 行、`TestTextReceiver.kt` 21 行、`BroadcastAuthorization.kt` 16 行、`src/testapp/src/debug/AndroidManifest.xml` 20 行、`tests/unit/test_testapp_broadcast_access.py` 47 行、`src/testapp/build.gradle.kts` 60 行；实现源 / 测试源 / 配置三类均未达 400 / 600 / 400 阈值（重复副本 `src/testapp/src/main/java/com/aifei/agent` 16 行已作为 f003，不另计）。
    - 圈复杂度：`BroadcastAuthorization.isAuthorized` CC≈3，两个 `onReceive` 各只多 1 个提前返回，均未达提示阈值；`TestUiDumpReceiver.dump` 为既有递归遍历，本 diff 仅加首行门禁。
    - action 字面量三处并存（`TestTextReceiver.kt:19` / `TestUiDumpReceiver.kt:64` 常量、`src/testapp/src/debug/AndroidManifest.xml` intent-filter、测试侧 `TestBroadcastAccessTest.kt:126-127`），存在漂移风险；当前 Python 清单测试与 Kotlin 行为测试会在任一处改动时判红，无行为分叉，不进 finding。
    - 派审描述与实际工作树不一致：派审说明称「仅新增一个测试用例，生产代码未变」，但工作树另新增未跟踪 `src/testapp/src/main/java/com/aifei/agent`（f003）；建议派审前以 `git status --short` 确认除交付文件与本轮 diff 外无其他非过程文件残留。
    - 范围外观察（沿前轮）：两个 receiver 类仍在 `main` 源集、被编译进 release APK，但无组件入口且有运行时门禁；`docs/pending/p015_testapp_broadcast_access.md` 在仓库与 Git 历史中仍不存在，spec「来源」链接不可核对，本 diff 未触及该链接，不据此判缺陷。
    - 回归核对：debug 打包清单与 E2E 参数一致，广播通道无回归；真机黑盒仍未执行（无 ADB 设备），属 blueprint `blackbox_verify` 范围。
- 总体判断：两条 AC 的实现在当前 worktree 上被 6 项 Robolectric 用例与两份 release 合并清单实跑印证，唯一新问题是未跟踪的重复副本（不影响行为、不阻断），无未解决 blocking，可 PASS；删除该副本后须重算指纹并重审。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/main/AndroidManifest.xml` 无 receiver，唯一声明处为 `src/testapp/src/debug/AndroidManifest.xml:5-18`；本轮两份 release 合并清单无 `TestTextReceiver`/`SET_TEXT` 且无 `android:debuggable`，debug 打包清单反向确认 `debuggable="true"` + 该 receiver；`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:10` 先过 `BroadcastAuthorization.isAuthorized`（`BroadcastAuthorization.kt:12-15`：接收方 `FLAG_DEBUGGABLE` + action 等值）；`--rerun-tasks` 实跑 6 例中 release 写入被拒、debug 写入成功且光标在末尾、文本异 action 被拒。
- AC-002：TICK-VALID，re_verified。`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17` 在写 `ui.json` 前校验；`release build cannot trigger a ui dump` 断言文件不存在、`debug build keeps the adb ui dump channel` 断言文件存在且 JSON 非空、新增 `debug build ignores ui dump broadcasts with a foreign action`（`TestBroadcastAccessTest.kt:92-101`）断言 debug 下异 action 不落文件，本轮 6/6 实跑通过；release 合并清单 `DUMP_UI` 匹配数为 0，debug 打包清单声明 `DUMP_UI`；debug-only 与同机应用可发的范围已写入 `docs/blueprint/testing.md:11`。

coverage = 2 / 2

verdict: PASS

## Round 5 (2026-12-02T13:37:11+08:00)

- round：5（`review_limit=5` 内最后一轮）
- reviewed_at：2026-12-02T13:37:11+08:00
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- 本轮变化：仅删除 Round 4 的 `t019_code_f003` 残留文件 `src/testapp/src/main/java/com/aifei/agent`（620 B，无 `.kt` 后缀，不进 Kotlin 源集）。生产代码（`BroadcastAuthorization.kt`、`TestTextReceiver.kt`、`TestUiDumpReceiver.kt`、`src/main/AndroidManifest.xml`、`src/debug/AndroidManifest.xml`、`build.gradle.kts`）与测试源码（`TestBroadcastAccessTest.kt` 6 例、`tests/unit/test_testapp_broadcast_access.py` 2 例）逐行与 Round 4 一致。

reviewed_scope: a3781f12e9497bea

### 复验命令（本轮实跑，不采信自述）

- 指定组合命令 `:testapp:testDebugUnitTest :testapp:processReleaseMainManifest :testapp:assembleDebug :testapp:lintDebug` → BUILD SUCCESSFUL（61 tasks：3 executed / 1 from cache / 57 up-to-date）。`testDebugUnitTest` 为 UP-TO-DATE，故另起强制重跑。
- `:testapp:testDebugUnitTest --rerun-tasks` → BUILD SUCCESSFUL，30 tasks 全执行；`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml` 记录 `tests="6" skipped="0" failures="0" errors="0"`，timestamp `2026-12-02T05:35:27`，6 例逐个列出（含两条异 action 负例），无过滤/跳过。
- `pytest tests/unit/test_testapp_broadcast_access.py -q` → **2 passed**（`~/.local/bin/pytest`；系统 `python3` 无 pytest 模块，属环境差异非仓库缺陷）。
- release 合并清单两份（`merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`、`merged_manifests/release/processReleaseManifest/AndroidManifest.xml`）对 `TestTextReceiver|TestUiDumpReceiver|SET_TEXT|DUMP_UI|android:debuggable` 的匹配数均为 **0**。
- debug 打包清单 `packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml`：`:26` `android:debuggable="true"`，`:32`/`:39` 两个 receiver，`:35`/`:42` 两个 action 各 1 次。
- `:testapp:lintDebug` → `src/testapp/build/reports/lint-results-debug.txt` 末行 `0 errors, 143 warnings`；`:64`、`:67` 仍各有一条 `ExportedReceiver`（`src/debug/AndroidManifest.xml:5`、`:12`），未被抑制。
- `git status --short` 除过程文件（`docs/tasks/.../progress.md`、`task.md`、两份 review 报告）外，仅剩 task 的 11 个交付项，**无其他非过程未跟踪文件**；`a3781f12e9497bea` 在全部命令跑完后重算不变，与派审注入值一致（Round 4 的 `2d260b9b97147fa4` 因删除 `agent` 已失效）。

### Findings

|ID|严重度|位置|摘要|锚点|
|---|---|---|---|---|
|—|—|—|本轮无新 finding|—|

本轮新发现 0 条；finding 编号 `t019_code_f004` 未占用。

### 前轮 finding 复核（f001–f003，以 diff 与实跑为准）

- `t019_code_f001`（blueprint 表述强于门禁，Round 1 提出 / Round 2 已修）→ **仍已消除**。`docs/blueprint/testing.md:11` 明确「`tests/unit/test_testapp_broadcast_access.py` 断言 `main` 与 `release` 源集清单不含任何 receiver；`:testapp:processReleaseMainManifest` 生成合并清单供核对」，未再把 Gradle 任务写成断言方。门禁实现同步：`tests/unit/test_testapp_broadcast_access.py:28-32` 遍历 `("main", "release")` 并按 `<receiver>` 元素计数断言为空（不依赖 action 字符串），本轮 2 passed。
- `t019_code_f002`（debug 下本机任意应用可发广播，Round 2 撤回）→ **撤回仍成立，风险定位为「已披露并接受」**。本轮实测入口只在 `src/debug/AndroidManifest.xml:5-18`，release 两份合并清单无任何测试 receiver 且无 `android:debuggable`；运行时兜底在 `BroadcastAuthorization.kt:12-15`（接收方自身 `context.applicationInfo` 的 `FLAG_DEBUGGABLE` + action 等值），调用方不可伪造；lint 仍以 2 条 `ExportedReceiver` 警告暴露该取舍（未抑制），`docs/blueprint/testing.md:11` 仍写「debug APK 是测试专用产物，同机应用也可向其发广播，不随发布分发」。原撤回理由（ADB shell uid 2000 无安装包身份不能持自定义权限；`getSentFromUid()` 自 API 34 起而 `minSdk 30`）本轮无新反证。
- `t019_code_f003`（未跟踪的重复副本 `src/testapp/src/main/java/com/aifei/agent`，Round 4 提出）→ **已消除且核实**。该路径现已不存在：`ls src/testapp/src/main/java/com/aifei/` 仅剩 `testapp/` 目录；`git status --short` 中不再出现该 `??` 项；`git diff <anchor> --stat` 仍为 11 个交付文件、`270 insertions(+), 35 deletions(-)`，说明它本就未被跟踪、删除不改变交付 diff 内容。删除后指纹由 `2d260b9b97147fa4` 变为 `a3781f12e9497bea`，本轮已按新指纹完整重审，未沿用 Round 4 的 PASS。

### 本轮变更影响核对

- 删除的是无扩展名文件，不在 `src/testapp/src/**/*.kt` 编译范围，也不被 Gradle/lint/pytest 消费；本轮 `assembleDebug`、`lintDebug`、6 例单测与 2 例清单测试结果与 Round 4 一致，符合「删除无行为影响」的预期，非自述推断。
- 独立重扫 7 视角（规格合规 / 正确性 / 安全 / 契约·Breaking / 性能·资源 / 架构·可维护性 / 健壮性·可观测 / 测试·文档·规格），本轮无新增命中：
    - 注入与越权：两个 `onReceive` 均以 `BroadcastAuthorization.isAuthorized` 为首个语句（`TestTextReceiver.kt:10`、`TestUiDumpReceiver.kt:17`），门禁在读取 `text` extra 与创建 `ui.json` **之前**；action 为等值比较，`null` action 亦被拒。
    - 空值/边界：`intent.getStringExtra("text").orEmpty()`（`:11`）、`TestActivityTracker.current?.get() ?: return`（`:12`）、`currentFocus as? EditText ?: return`（`:13`）三重空安全，无 NPE 路径。
    - 契约/Breaking：action 常量新增为 companion `const`（`TestTextReceiver.kt:19`、`TestUiDumpReceiver.kt:64`），值与 `src/debug/AndroidManifest.xml`、E2E（`tests/e2e/e2e_agent.py:239-240`、`tests/e2e/mock_hid_bridge.py:74-75` 的 `-a` + `-n`）完全一致，无公开面变更。
    - 性能/资源：diff 未引入查询、循环、IO 扩张；`TestUiDumpReceiver` 递归遍历为既有实现。
    - 可观测：无空 catch、无吞错、无敏感信息落日志（两个 receiver 不输出日志）。
- 全量单测旁证（非本轮必跑项）：`pytest tests/unit -q` 本轮出现 1 例 `tests/unit/test_screen_receiver.py::test_handshake_slot_limit_rejects_stalled_connections` 失败，单文件重跑 15 passed；该文件不在本 diff 内、与 testapp 广播无关，判定为并发负载下的时间敏感 flaky，不进 finding（见「未进表的提示」）。

### 结论

- 前轮 finding 复核：`t019_code_f001` 仍已消除；`t019_code_f002` 撤回仍成立；`t019_code_f003` 已消除（文件确已删除，指纹已重算）。
- 本轮新发现：0 条（无 critical / important / minor）。
- 未进表的提示：
    - 文件规模均远低于阈值：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 129 行、`TestUiDumpReceiver.kt` 66 行、`TestTextReceiver.kt` 21 行、`BroadcastAuthorization.kt` 16 行、`src/testapp/src/debug/AndroidManifest.xml` 20 行、`tests/unit/test_testapp_broadcast_access.py` 47 行、`src/testapp/build.gradle.kts` 60 行；实现源 / 测试源 / 配置三类均未达 400 / 600 / 400 阈值。
    - 圈复杂度：`BroadcastAuthorization.isAuthorized` CC≈3（`&&` 计 1 分支），两个 `onReceive` 各仅 1 个提前返回，`TestUiDumpReceiver.dump` 为既有递归遍历、本 diff 只加首行门禁，均未达提示阈值。
    - action 字面量四处并存（`TestTextReceiver.kt:19`、`TestUiDumpReceiver.kt:64`、`src/testapp/src/debug/AndroidManifest.xml` intent-filter、`TestBroadcastAccessTest.kt:126-127`），存在漂移风险；Kotlin 行为测试与 Python 清单测试会在任一处改动时判红，当前无行为分叉，不进 finding。
    - `tests/unit/test_screen_receiver.py::test_handshake_slot_limit_rejects_stalled_connections` 在全量并发跑时失败、单跑通过，属既有时间敏感用例的 flaky，与本 diff 无关；建议后续单独 task 收口（不改本 task verdict）。
    - 范围外观察（沿前轮）：两个 receiver 类仍在 `main` 源集、被编译 release APK，但无组件入口且有运行时门禁；是否下沉到 `debug` 源集留待后续 task。`docs/pending/p015_testapp_broadcast_access.md` 在仓库与 Git 历史中仍不存在，spec「来源」链接不可核对，本 diff 未触及该链接，不据此判缺陷。
    - 回归核对：debug 打包清单与 E2E 广播参数一致，广播通道无回归；真机黑盒 `tests/e2e/test_testapp.py` 仍未执行（无 ADB 设备），属 blueprint `blackbox_verify` 范围。
- 总体判断：两条 AC 的实现在当前 worktree（`a3781f12e9497bea`）上由 6 例 Robolectric 行为测试、2 例清单变体测试与两份 release 合并清单实跑共同印证；前轮 3 条 finding 全部闭环（2 已消除 + 1 撤回成立），本轮无新问题，可 PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/main/AndroidManifest.xml` 无 receiver，唯一声明处为 `src/testapp/src/debug/AndroidManifest.xml:5-18`；本轮两份 release 合并清单对 `TestTextReceiver|SET_TEXT|android:debuggable` 匹配数均为 0，debug 打包清单 `:26` 反向确认 `debuggable="true"` 且 `:39-42` 声明该 receiver 与 action；`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:10` 首行过 `BroadcastAuthorization.isAuthorized`（`BroadcastAuthorization.kt:12-15`：接收方 `FLAG_DEBUGGABLE` + action 等值），`--rerun-tasks` 实跑 6 例中 release 写入被拒、debug 写入成功且光标在末尾、文本异 action 被拒。
- AC-002：TICK-VALID，re_verified。`src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17` 在创建 `ui.json`（`:18`）前校验；`release build cannot trigger a ui dump` 断言文件不存在、`debug build keeps the adb ui dump channel` 断言文件存在且 JSON 非空、`debug build ignores ui dump broadcasts with a foreign action` 断言 debug 下异 action 不落文件，本轮强制重跑 6/6 通过；release 合并清单 `DUMP_UI` 匹配数为 0，debug 打包清单 `:35` 声明 `DUMP_UI`；debug-only 与同机应用可发的范围已写入 `docs/blueprint/testing.md:11`。

coverage = 2 / 2

verdict: PASS
