# Task review t019（reviewer_focus: 测试）

- task：`t019_testapp_broadcast_access`
- spec：`docs/tasks/t019_testapp_broadcast_access/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:44:21+08:00

reviewed_scope: eb6fd3b0138c0987

## 独立复验

- 门禁：`pytest tests/unit -q` → 251 passed；`:testapp:testDebugUnitTest` → 5 tests, 0 failed（`build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml`）；`:testapp:processReleaseMainManifest` → BUILD SUCCESSFUL。
- 合并清单实测：release 产物仅含 `androidx.profileinstaller.ProfileInstallReceiver`，无 `TestTextReceiver` / `TestUiDumpReceiver`；debug 产物含两者（`exported="true"`，action 匹配）。
- mutation 复核（仓库外副本，逐项还原后运行，结论与实施侧一致）：门禁恒真 → 3 红（release 文本、release dump、异 action）；仅去掉 action 校验 → 1 红；文本收包器去门禁 → 2 红；dump 收包器去门禁 → 1 红；receiver 回填 main 清单 → Python 1 红。
- 测试确实调用生产 `TestTextReceiver` / `TestUiDumpReceiver` / `BroadcastAuthorization`，未复制门禁逻辑；无 skip / only / @Ignore / 注释断言 / 恒真断言。
- 附带复核：删除测试中 `TestActivityTracker.current = WeakReference(...)`（`TestBroadcastAccessTest.kt:36`）后 5 例仍全绿，说明该行冗余，追踪状态由 `TestBaseActivity.onResume` 真实写入，未掩盖生产路径。
- `reviewed_scope` 已用 `repo_task.monitoring.review_scope_fingerprint` 按当前 worktree 重算并比对一致。

## Findings

### t019_test_f001 - Robolectric 强制 currentFocus，真实焦点获取路径未纳入验证

- 严重度：minor
- 锚点：AC-001 调试通道证据保真度；失败场景——生产端 `activity.currentFocus` 解析出现回归（焦点落在非 EditText/窗口未 attach）时，用例仍绿。
- 位置：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:35`（`Shadows.shadowOf(controller.get()).setCurrentFocus(field)`）
- 问题：`setUp` 直接把 `Activity.getCurrentFocus()` 置为 EditText。实测仅保留 `field.requestFocus()`、删除该行后 `debug build keeps the adb text channel` 失败（`ComparisonFailure` at `:80`），说明 Robolectric 下 `requestFocus()` 不会让生产代码的 `activity.currentFocus`（`src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:11`）返回该字段。该 shadow 是框架边界替身，本身合法，但被测的“写入聚焦框”只验证了「门禁通过 + 给 currentFocus 赋值后写文本」，未验证真实窗口焦点链路。
- 建议：至少保留一条用例走真实焦点解析路径（如窗口 attach 后 `decorView.findFocus()`），或在测试内注明该 shadow 用于模拟设备态，并把真机 ADB 通道回归列入验证记录。

### t019_test_f002 - 清单测试按 action 判定，漏掉无 intent-filter 的显式接收器

- 严重度：minor
- 锚点：AC-001/AC-002 的清单侧证据完整性；失败场景——main 清单回填一个无 intent-filter 的 `TestTextReceiver`，显式组件广播仍可直达，测试却全绿。
- 位置：`tests/unit/test_testapp_broadcast_access.py:31`（`test_main_manifest_does_not_ship_debug_receivers`）
- 问题：测试只断言两个 action 字符串不在 main 清单，不检查 receiver 类名或 receiver 总数。实测在 `src/testapp/src/main/AndroidManifest.xml` 追加 `<receiver android:name=".TestTextReceiver" android:exported="true" />`（无 intent-filter）后，该 Python 测试仍 2 passed，`am broadcast -n com.aifei.testapp/.TestTextReceiver -a <action>` 这类显式调用目标照旧存在。运行时门禁使 release 实际不写入，故不是当前行为缺陷，但测试名义上的「main 不携带调试接收器」并不成立。
- 建议：同时断言 main 中不存在 `TestTextReceiver` / `TestUiDumpReceiver` 的 `android:name`（或直接断言 main 的 receiver 数量为 0）。

### t019_test_f003 - release 合并清单无自动断言，blueprint 的「共同校验」表述不成立

- 严重度：minor
- 锚点：AC-002「各构建变体可访问范围明确」的证据面；失败场景——新增 release 变体清单声明接收器，测试命令全绿，发布产物重新导出调试入口。
- 位置：`docs/blueprint/testing.md:11`；`tests/unit/test_testapp_broadcast_access.py:31`
- 问题：实测新建 `src/testapp/src/release/AndroidManifest.xml` 声明两个 receiver 后，`pytest tests/unit/test_testapp_broadcast_access.py` 仍 2 passed，`:testapp:processReleaseMainManifest` BUILD SUCCESSFUL，合并产物 `src/testapp/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml` 含 `com.aifei.testapp.TestTextReceiver` 与 `com.aifei.testapp.TestUiDumpReceiver`。该 Gradle 任务只做合并，不校验内容，因此 blueprint 声称的「Python 测试与 `processReleaseMainManifest` 共同校验」高估了保护；当前仓库无 release source set，release 合并清单实为干净（已独立复核），AC 行为仍由运行时门禁兜底。
- 建议：增加对 release 合并清单产物的断言（或 Gradle 校验任务），或把 blueprint 改为只声明源清单测试 + 合并结果人工核验。

## 结论

- 前轮 finding 复核：Round 1，无。
- 改测方向复核：无。本 diff 未修改或删除任何既有测试，只新增 `src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 与 `tests/unit/test_testapp_broadcast_access.py`；无「迁就实现」的改测。
- 本轮新发现：3 条（均 minor）。
- 未进表的提示：
    - 四个新交付文件仍是未跟踪状态（`git status --short` 显示 `??`），未执行 `git add -N`，因此 `git diff 660bb1f` 不含测试与 debug 清单，仅看 diff 的 review 会漏审全部新增测试；本轮按派审说明直接读取工作树，审查完整。建议实施侧派审前补 `git add -N`。
    - `TestBroadcastAccessTest.kt:117-118` 重复定义 action 字面量而非引用生产常量；当前不会造成假绿（生产常量变更会让 debug 用例变红），仅可维护性提示。
    - `tests/e2e/e2e_agent.py:239` 仍以 `am broadcast -n .../.TestTextReceiver` 走 debug 通道，本轮无真机执行；调试通道可用性由清单声明 + Robolectric 门禁用例间接支撑，真机回归仍属 blueprint 的 e2e 范围。
- 总体判断：两条 AC 均有直接调用生产实现的、可失败的测试，5 组 mutation 全部按预期变红；仅余 3 条 minor 保真度/覆盖缺口，无 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt` 的 release 文本、debug 文本、异 action 三例直接调用生产 `TestTextReceiver.onReceive` 与 `BroadcastAuthorization`，去门禁/去 action 校验分别 2 红与 1 红；`tests/unit/test_testapp_broadcast_access.py` 锁定 debug 清单声明 exported receiver，debug 合并清单实测含两个接收器。
- AC-002：TICK-VALID，re_verified。release dump 例断言 `ui.json` 不存在（dump 去门禁后该例 1 红），debug dump 例断言文件生成且 JSON 非空；Python 测试锁定 debug 清单的 `DUMP_UI` receiver，release 合并清单经独立复核不含 `TestUiDumpReceiver`。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T12:54:16+08:00)

- round：2
- reviewed_at：2026-12-02T12:54:16+08:00

reviewed_scope: d7779341dd7c9ff1

### 独立复验

- 门禁重跑（当前工作树）：`pytest tests/unit -q` → 251 passed；`pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed；`:testapp:testDebugUnitTest` → 5 tests / 0 failed（`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml`）。
- 合并清单（仓库外副本重跑 `:testapp:processReleaseMainManifest` / `:testapp:processDebugMainManifest`）：release 只含 `androidx.profileinstaller.ProfileInstallReceiver`，`TestTextReceiver` / `TestUiDumpReceiver` 出现 0 次；debug 含 3 个 receiver，其中两个测试入口均 `exported="true"`。
- mutation 矩阵（仓库外副本，每项改后 `--no-build-cache --rerun-tasks` 运行，运行完还原）：
    - `BroadcastAuthorization` 恒返回 true → 3 红（release 文本 `:72`、release dump `:102`、异 action `:91`）。
    - 去掉 action 校验只留 debuggable → 1 红（异 action `:91`）。
    - `TestTextReceiver` 去门禁 → 2 红（release 文本 `:72`、异 action `:91`）。
    - `TestUiDumpReceiver` 去门禁 → 1 红（release dump `:102`）。
    - main 清单回填无 intent-filter 的 `<receiver android:name=".TestTextReceiver">` → Python 1 红（`tests/unit/test_testapp_broadcast_access.py:34`）。
    - 新建 `src/release/AndroidManifest.xml` 声明 `TestTextReceiver` → Python 1 红（`:34`）；同一文件只写无 receiver 的 `<application>` → 2 passed（无错红）。
    - debug 清单去掉 `android:exported="true"` → Python 1 红（`:42`）。
- 未见 `.skip` / `.only` / `@Ignore` / 注释断言 / 恒真断言；`tests/unit/test_testapp_broadcast_access.py:32-33` 的 `continue` 只跳过不存在的源清单，该情形下「清单不含 receiver」按定义成立，判定合法。测试直接调用生产 `TestTextReceiver` / `TestUiDumpReceiver` / `BroadcastAuthorization`，未复制门禁逻辑。
- `reviewed_scope` 按当前完整 worktree（含未跟踪交付文件）重算为 `d7779341dd7c9ff1`，与 `task.py review-status` 的当前指纹一致。

### Findings

|finding_id|severity|锚点|位置|
|---|---|---|---|
|t019_test_f004|minor|AC-001 调试通道证据保真度|`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:36`|

#### t019_test_f004 - setUp 直接注入 ActivityTracker，掩盖 onResume 注册回归

- 严重度：minor
- 锚点：AC-001「调试构建保留经授权的 ADB 测试通道」的自动化证据保真度；失败场景——`TestBaseActivity.onResume` 不再写 `TestActivityTracker.current` 时，真机调试通道失效（`TestTextReceiver.kt:12` 取不到 activity 直接 return），5 个单测仍全绿。
- 位置：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:36`（`TestActivityTracker.current = WeakReference(controller.get())`）
- 问题：仓库外副本实测——删掉 `TestBaseActivity.onResume` 的注册行、保留该 setUp 行 → `:testapp:testDebugUnitTest` 5 tests / 0 failed；再把 setUp 行一并删掉 → 2 红（`:80`、`:112`）。即唯一自动化门禁在真实注册链路断裂时仍绿，只能靠不在 `test_cmd` 内的真机 e2e 发现。当前生产实现正确，且单独删该 setUp 行 5 例仍全绿，属冗余注入而非当前缺陷。
- 建议：删除 `TestBroadcastAccessTest.kt:36`，让 `controller.setup()` 触发的 `onResume` 注册成为调试通道用例的真实前置。

### 前轮 finding 复核

- t019_test_f001：同意撤回。反编译 `shadows-framework-4.14.1.jar` 确认 `ShadowActivity.getCurrentFocus()` 带 `@Implementation`，替代的是平台 API `Activity.getCurrentFocus()` 的返回值；生产 `TestTextReceiver.kt:13` 仍调用该 API 并对结果做 `as? EditText`。测试只在框架边界做替身，未 mock 应用自身逻辑，符合 mock 边界规则；真实焦点解析由 `tests/e2e/e2e_agent.py:237-242` 的 `am broadcast ... SET_TEXT` 与 `tests/e2e/test_testapp.py:127` 的输入断言覆盖（本轮无设备未执行）。撤回成立，无需替代验证方案。
- t019_test_f002：已消除。`tests/unit/test_testapp_broadcast_access.py:29-34` 改为遍历 `main` / `release` 源清单的全部 `<receiver>`；无 intent-filter 回填 main 的 mutation 实测 1 红（`:34`）。
- t019_test_f003：已消除。新增 release 源集分支；仓库外新建 `src/release/AndroidManifest.xml` 声明 receiver 实测 1 红（`:34`），无 receiver 的 release 清单不误红；`docs/blueprint/testing.md:11` 已改为「源集断言 + `processReleaseMainManifest` 生成合并清单供核对」，不再声称自动化共同校验。

### 结论

- 改测方向复核：无。本轮 diff 未修改既有测试；新增测试的断言预期来自 AC 行为，未见迁就实现。
- 本轮新发现：1 条（minor，t019_test_f004）。
- 未进表的提示：
    - 四个交付文件仍为未跟踪（`git status --short` 的 `??`），`git diff 660bb1f` 不含新测试与 debug 清单；本轮按完整工作树审查，`reviewed_scope` 已把未跟踪文件计入。建议派审前 `git add -N`。
    - `TestBroadcastAccessTest.kt:117-118` 与 Python 的 `TEXT_ACTION` / `DUMP_ACTION` 各自重复字面量；生产常量与清单同时漂移时 Kotlin 用例会红，不构成假绿，仅可维护性提示。
    - AC-001 的「经授权」在本实现中等价于「进程可调试 + action 匹配」，无调用者身份判定，单测无法区分 ADB 与同机第三方应用；与 Round 1 code review `t019_code_f002` 的撤回结论一致，属 debug 产物自担风险，blueprint 已明示。
- 总体判断：两条 AC 均有触达生产实现且可判红的证据（6 项应红 mutation 均红、1 项应绿仍绿），前轮 f002 / f003 真修、f001 撤回成立；仅余 1 条 minor 保真度缺口，无 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。release 文本用例断言聚焦框仍为空（去门禁 2 红、门禁恒真 3 红）；debug 文本用例断言写入内容与光标位置；Python 测试锁定 debug 清单两个 exported 入口且 main / release 源清单零 receiver（回填 main 或新增 release 声明均判红）。
- AC-002：TICK-VALID，re_verified。release dump 用例断言 `ui.json` 未生成（去门禁 1 红）；debug dump 用例断言文件存在且 JSON 非空；release 合并清单独立复核 `TestUiDumpReceiver` 出现 0 次，debug 合并清单含 `exported="true"` 的 dump 入口。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T13:02:34+08:00)

- round：3
- reviewed_at：2026-12-02T13:02:34+08:00

reviewed_scope: 39835218561201ae

### 独立复验

- 门禁重跑（当前工作树，非缓存）：`:testapp:testDebugUnitTest --rerun-tasks` → 5 tests / 0 failures；`pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed；`pytest tests/unit -q` → 251 passed。
- 交付文件已从 `??` 变为 index 意图添加（`git status --short` 显示 `A`），`git diff 660bb1f` 已含两个测试文件与 debug 清单；仅 review 报告本身仍为 `??`（流程文件）。
- 合并清单（仓库外副本重跑 `:testapp:processReleaseMainManifest` / `:testapp:processDebugMainManifest`）：release 合并清单仅 1 个 `androidx.profileinstaller.ProfileInstallReceiver`，`TestTextReceiver` / `TestUiDumpReceiver` 出现 0 次；debug 合并清单含 3 个 receiver，两个测试入口均 `android:exported="true"` 且 action 匹配。
- tracker 注册链路：全仓 `TestActivityTracker.current =` 仅发生于 `src/testapp/src/main/java/com/aifei/testapp/TestBaseActivity.kt:9`（onResume）与 `:14`（onPause 清空）；测试 `setUp`（`TestBroadcastAccessTest.kt:29-36`）已无手工注入，追踪状态完全由 `controller.setup()` 触发的生产 `onResume` 提供。
- mutation 矩阵（仓库外副本，每项改后 `--rerun-tasks` 运行，运行后从工作树还原）：
    - 删除 `TestBaseActivity.onResume` 注册行 → 2 红（debug 文本 `TestBroadcastAccessTest.kt:79` 的 `expected:<injected> but was:<>`；debug dump `:111` 的 `assertTrue`）。
    - `BroadcastAuthorization` 恒返回 true → 3 红（release 文本 `:70`、release dump `:100`、异 action `:89`）。
    - 去掉 action 校验只留 debuggable → 1 红（异 action `:89`）。
    - `TestTextReceiver` 去门禁 → 2 红（release 文本、异 action）。
    - `TestUiDumpReceiver` 去门禁 → 1 红（release dump）。
    - 仅把 dump 收包器 action 校验改为 `intent.action ?: ACTION_DUMP_UI`（即放行任意 action）→ 5 tests / 0 failures（本轮新 finding 证据）。
    - Python：main 回填无 intent-filter 的显式 `<receiver>` → 1 红（`:34`）；新建 `src/release/AndroidManifest.xml` 声明 receiver → 1 红（`:34`）；同一 release 清单无 receiver → 2 passed；debug 去掉 `android:exported="true"` → 1 红（`:42`）。
- 危险模式扫描：两个测试文件无 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / 注释断言 / 恒真断言；Kotlin 测试直接调用生产 `TestTextReceiver` / `TestUiDumpReceiver` / `BroadcastAuthorization`，未复制门禁逻辑；Python 测试直接解析真实清单文件。
- `reviewed_scope` 按当前完整 worktree（含未跟踪与意图添加文件，排除流程文件）重算为 `39835218561201ae`，与 `task.py review-status` 的当前指纹、派审模板注入值一致。

### Findings

|finding_id|severity|锚点|位置|
|---|---|---|---|
|t019_test_f005|minor|AC-002「未授权调用不会触发 dump」的 action 维度无负例|`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:60`、`:103-112`|

#### t019_test_f005 - dump 通道缺少异 action 负例，action 校验退化不会被发现

- 严重度：minor
- 锚点：AC-002「未授权调用不会触发 dump」；失败场景——`TestUiDumpReceiver` 的 action 校验被改成放行任意 action 后，显式广播 `am broadcast -n com.aifei.testapp/.TestUiDumpReceiver -a com.example.OTHER`（exported receiver 对显式组件广播不按 intent-filter 路由）仍会写出 `ui.json`，5 个单测全绿。
- 位置：`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:60-62`（`dump()` 无 action 参数）与 `:103-112`（debug dump 用例只传默认 action）；生产校验在 `src/testapp/src/main/java/com/aifei/testapp/TestUiDumpReceiver.kt:17`。
- 问题：文本通道有 `debug build ignores broadcasts with a foreign action`（`:84-90`），dump 通道没有对称负例。仓库外副本把 `:17` 改为 `isAuthorized(context, intent, intent.action ?: ACTION_DUMP_UI)` 后实测 5 tests / 0 failures，说明 release 与 debug 的 dump 用例都只验证 action 正确时的行为，无法捕获 action 校验丢失。当前生产实现正确，属覆盖缺口而非当前缺陷。
- 建议：`dump()` helper 增加 `action` 参数（默认 `DUMP_UI_ACTION`），新增用例 `debug build ignores ui dump broadcasts with a foreign action`，先删除 `ui.json` 再以异 action 调用并断言文件不存在。

### 前轮 finding 复核

- t019_test_f001：维持撤回。`Shadows.shadowOf(controller.get()).setCurrentFocus(field)`（`TestBroadcastAccessTest.kt:34`）仍是 Robolectric 平台 API 边界替身，生产 `TestTextReceiver.kt:13` 真实读取 `activity.currentFocus`；未新增证据推翻 Round 2 的反编译结论。
- t019_test_f002：已消除。`tests/unit/test_testapp_broadcast_access.py:29-34` 遍历 `main` / `release` 源集全部 `<receiver>` 并断言为空；本轮实测回填显式 receiver 1 红（`:34`），无 intent-filter 也判红。
- t019_test_f003：已消除。release 源集分支仍在且有效（新建 release 清单声明 receiver → 1 红，无 receiver → 2 passed）；`docs/blueprint/testing.md:11` 表述与门禁一致（源集断言 + `processReleaseMainManifest` 生成合并清单供核对），本轮 release 合并清单独立复核无测试 receiver。
- t019_test_f004：已消除。`setUp`（`TestBroadcastAccessTest.kt:29-36`）不再写入 `TestActivityTracker.current`；删除生产 `TestBaseActivity.onResume` 注册后文本与 dump 用例 2 红（`:79`、`:111`），调试通道用例已真实依赖生产注册链路，非换形式弱化。

### 结论

- 改测方向复核：无。本轮相对 Round 2 仅删除测试 `setUp` 中的手工 tracker 注入，未改任何断言预期，方向是让前置条件回归生产链路，不是迁就实现。
- 本轮新发现：1 条（minor，t019_test_f005）。
- 未进表的提示：
    - Python 清单测试按 action 建索引并断言两个 action 的接收器列表，但不校验 debug receiver 的 intent-filter 是否只含该 action；在同一 receiver 追加多余 action 时仍会绿（生产门禁仍会拒绝，属可维护性提示）。
    - 真机 `tests/e2e/test_testapp.py` 本轮未执行（无 ADB 设备）；debug ADB 通道由 Robolectric 用例 + 合并清单声明支撑。
    - `TestBroadcastAccessTest.kt` 与 Python 各自重复 action 字面量，未引用生产常量；不构成假绿，仅供后续清理。
- 总体判断：两条 AC 均有触达生产实现的判红证据（本轮 8 项应红 mutation 全红、2 项应绿全绿），f002 / f003 / f004 真修、f001 撤回成立；仅余 1 条 minor 覆盖缺口，无 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。release 文本用例断言聚焦框为空（门禁恒真 3 红、文本收包器去门禁 2 红）；debug 文本用例断言写入内容与光标位置、异 action 用例断言不写入；tracker 由生产 `TestBaseActivity.onResume` 注册（删除注册 2 红）；Python 测试锁定 debug 清单两个 exported 入口且 main / release 源集零 receiver。
- AC-002：TICK-VALID，re_verified。release dump 用例断言 `ui.json` 未生成（dump 去门禁 1 红）；debug dump 用例断言文件存在且 JSON 非空；release 合并清单独立复核无测试 receiver，debug 合并清单含 exported dump 入口；仅余 f005 的异 action 负例缺口（minor，不改变可判红结论）。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T13:29:00+08:00)

- round：4
- reviewed_at：2026-12-02T13:29:00+08:00

reviewed_scope: a3781f12e9497bea

### 独立复验

- 门禁重跑（当前工作树，`--rerun-tasks`）：`:testapp:testDebugUnitTest` → 6 tests / 0 failures（`src/testapp/build/test-results/testDebugUnitTest/TEST-com.aifei.testapp.TestBroadcastAccessTest.xml`，13:28 重跑）；`pytest tests/unit/test_testapp_broadcast_access.py -q` → 2 passed；`pytest tests/unit -q` → 251 passed。
- 用例清单实读：`release build ignores unauthorized text broadcast`、`debug build keeps the adb text channel`、`debug build ignores broadcasts with a foreign action`、`debug build ignores ui dump broadcasts with a foreign action`、`release build cannot trigger a ui dump`、`debug build keeps the adb ui dump channel`，6 项全部存在且逐项单独运行（`--tests` 过滤 × 6）均 0 失败，无用例顺序依赖。
- 合并清单（仓库外副本重跑 `:testapp:processReleaseMainManifest` / `:testapp:processDebugMainManifest`）：release 仅 `androidx.profileinstaller.ProfileInstallReceiver`，`TestTextReceiver` / `TestUiDumpReceiver` 各出现 0 次；debug 中两者各 1 次且 `android:exported="true"`。
- Kotlin mutation 矩阵（仓库外副本，每项改后 `--rerun-tasks` 执行，执行后还原）：
    - `BroadcastAuthorization` 恒返回 true → 4 红（release 文本 `:70`、release dump `:111`、文本异 action `:89`、dump 异 action `:100`）。比 Round 3 多出的第 4 红来自本轮新增的 dump 负例，证明该负例确实可判红。
    - 去掉 action 校验只留 debuggable → 2 红（文本异 action `:89`、dump 异 action `:100`），即实施侧自述的「2/6 failed」，复现一致。
    - 仅 dump 收包器 action 校验退化为 `intent.action ?: ACTION_DUMP_UI` → 1 红（dump 异 action `:100`），与 f005 场景对称。
    - 仅文本收包器 action 校验退化 → 1 红（文本异 action `:89`）。
    - `TestTextReceiver` 去门禁 → 2 红（release 文本、文本异 action）；`TestUiDumpReceiver` 去门禁 → 2 红（release dump、dump 异 action）。两通道对称。
    - 删除 `TestBaseActivity.onResume` 注册行 → 2 红（debug 文本 `:79`、debug dump `:121`）。
- Python mutation 矩阵（仓库外副本）：
    - main 回填无 intent-filter 的显式 `<receiver>` → 1 failed（`:34`）；新建 `src/release/AndroidManifest.xml` 声明 receiver → 1 failed（`:34`）；同文件只写空 `<application />` → 2 passed（无错红）。
    - debug 清单删除 DUMP receiver → 1 failed（`:45` 的 action 索引 KeyError / 数量断言）；debug 清单整体删除 → 1 failed；debug 文本 receiver 改名 → 1 failed；`android:exported="false"` → 1 failed（`:42`）。
    - debug 文本 receiver 追加多余 action → 2 passed（已知局限，见结论提示；运行时 action 白名单仍拒绝该 action，不构成 AC 缺口）。
- 危险模式扫描：两个测试文件无 `.skip` / `.only` / `@Ignore` / `@SuppressWarnings` / `eslint-disable` / 注释断言 / 恒真断言；负例均为真断言（`assertEquals("", …)`、`assertFalse(file.exists())`），正例断言用户可观察产物（文本内容 + 光标位置、`ui.json` 存在且 JSON 数组非空）。Kotlin 测试直接调用生产 `TestTextReceiver` / `TestUiDumpReceiver` / `BroadcastAuthorization`，Python 测试直接解析真实清单，无平行实现。
- 交付面异常（非 finding，须披露）：派审注入的指纹为 `2d260b9b97147fa4`，review 期间未跟踪路径 `src/testapp/src/main/java/com/aifei/agent`（620 字节，`BroadcastAuthorization` 整段内容的重复副本，非 `.kt` 扩展、不参与编译）被移除，`review_scope_fingerprint` 复算变为 `a3781f12e9497bea`。已逐项核对：其余交付文件内容与本轮所读、所测版本一致，删除物从未进入编译产物；本轮以复算值 `a3781f12e9497bea` 作为 reviewed_scope。
- `reviewed_scope` 与 `task.py review-status` 的当前指纹比对一致（`round=4`）。

### Findings

|finding_id|severity|锚点|位置|
|---|---|---|---|
|无|—|—|本轮零新增 finding|

### 前轮 finding 复核

- t019_test_f001：维持撤回（Rounds 2-3 已按平台边界撤回）。`Shadows.shadowOf(controller.get()).setCurrentFocus(field)`（`src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt:34`）仍是 Robolectric 平台 API 替身，生产 `src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt:13` 真实读取 `activity.currentFocus`；本轮无新证据推翻。
- t019_test_f002：已消除。`tests/unit/test_testapp_broadcast_access.py:29-34` 遍历 `main` / `release` 源集全部 `<receiver>` 并断言为空；本轮实测 main 回填显式 receiver 1 failed。
- t019_test_f003：已消除。`tests/unit/test_testapp_broadcast_access.py:30` 含 `release` 源集分支，新建 release 清单声明 receiver 1 failed、空 `<application />` 不误红；`docs/blueprint/testing.md` 表述为「源集断言 + `processReleaseMainManifest` 生成合并清单供核对」，与本轮独立核对的合并结果一致，未再声称自动共同校验。
- t019_test_f004：已消除。`setUp`（`TestBroadcastAccessTest.kt:29-36`）无 `TestActivityTracker` 手工注入，追踪状态全部来自 `controller.setup()` 触发的生产 `TestBaseActivity.onResume`；删除该注册行后 2 红，非换形式弱化。
- t019_test_f005：已消除。新增 `debug build ignores ui dump broadcasts with a foreign action`（`TestBroadcastAccessTest.kt:93-101`），`dump()` helper 带 `action` 参数（`:60`）；实测 dump 侧 action 校验退化 1 红、`BroadcastAuthorization` 丢 action 校验 2 红，与文本通道 `debug build ignores broadcasts with a foreign action`（`:84-90`）对称。文本与 dump 现各「1 正例 + 2 负例（release / 异 action）」。

### 结论

- 改测方向复核：本轮相对 Round 3 仅新增一条 dump 异 action 负例并给 `dump()` 加默认参数；未修改既有断言的预期值，未出现「迁就实现」的改测。
- 本轮新发现：0 条。
- 未进表的提示：
    - 未跟踪的 `src/testapp/src/main/java/com/aifei/agent` 在 review 期间被删除，导致 scope 从 `2d260b9b97147fa4` 变为 `a3781f12e9497bea`；该文件是误放置的重复源码副本（无 `.kt` 扩展、不编译），删除无功能影响。派审前若需保持指纹稳定，应先清理此类残留再渲染模板。
    - 因该删除发生在代码 review（`review_code.md` Round 4 绑定 `2d260b9b97147fa4`）之后，`task.py review-status` 现报 `review_scope=stale`、`overall=INCOMPLETE`；本报告绑定当前树 `a3781f12e9497bea`。要转 PASS 需对当前树复跑 code review（或重新渲染后重派），不应把本报告改回旧指纹。
    - `tests/unit/test_testapp_broadcast_access.py:40-47` 只校验 debug receiver 的 action 映射，额外追加 action 仍绿（实测 2 passed）。运行时 action 白名单仍拒绝该 action，属可维护性提示。
    - 两条通道都未区分「聚焦框」与「固定 id 的 EditText」：把生产 `activity.currentFocus as? EditText` 改为 `findViewById(R.id.etName)` 后用例仍绿。AC-001 的可观察承诺（未授权不写入、授权可写入）不受影响，属可选覆盖扩展。
    - `docs/tasks/t019_testapp_broadcast_access/progress.md` 收尾「测试」行仍写 `:testapp:testDebugUnitTest` 5 项，与实测 6 项不符（同文件实施笔记已写「现 6 项单测」）；实施侧自述文件，不入 finding。
    - 真机 `tests/e2e/test_testapp.py` 本轮未执行（无 ADB 设备）；debug 通道由 Robolectric 授权用例 + 合并清单声明支撑。
- 总体判断：两条 AC 的全部判红路径在本轮 7 项 Kotlin mutation（4/2/1/1/2/2/2 红）与 8 项 Python mutation / 控制（应红 6、应绿 2）中均按预期变红或保持绿，无错红与假绿；f002–f005 真修、f001 撤回成立，无 blocking。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。release 文本用例断言聚焦框仍为空（门禁恒真 4 红中的 1 项、文本收包器去门禁 2 红中的 1 项）；debug 文本用例断言写入内容与光标位置（删除 tracker 注册 1 红）；文本异 action 用例断言不写入（action 校验退化 1 红）；Python 测试锁定 debug 清单两个 exported 入口且 main / release 源集零 receiver。
- AC-002：TICK-VALID，re_verified。release dump 用例断言 `ui.json` 未生成（dump 去门禁 2 红中的 1 项）；debug dump 用例断言文件存在且 JSON 非空（删除 tracker 注册 1 红）；新增 dump 异 action 用例断言不生成文件（dump 侧 action 校验退化 1 红、公共门禁丢 action 2 红）；release 合并清单独立复核无测试 receiver，debug 合并清单两个入口均 exported。

coverage = 2 / 2

verdict: PASS
