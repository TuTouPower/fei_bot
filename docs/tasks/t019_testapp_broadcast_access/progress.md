---
tid: "t019"
slug: "testapp_broadcast_access"
title: "测试 App 广播访问控制"
status: "done"
branch: "t019_testapp_broadcast_access"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
spec_source_sha: "660bb1fca37d35af0d376fc8b437ccc80ed95dfe"
depends_on: ""
conflicts_with: ""
note: "来源 p015"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 先红：`:testapp:testDebugUnitTest` 5 项中 3 项失败（release 文本写入、release dump、debug 下非本 action；后补 dump 异 action 负例，现 6 项）；`tests/unit/test_testapp_broadcast_access.py` 2 项失败（main 清单仍含接收器、debug 清单缺失）。
- 实现：两个 receiver 从 `main` 清单移到新增的 `debug` 清单；新增 `BroadcastAuthorization.isAuthorized`，要求进程 `FLAG_DEBUGGABLE` 且 action 匹配，文本与 dump 收包器进入前先校验。
- 变体证据：`processReleaseMainManifest` 合并结果中两个 receiver 出现 0 次，debug 合并结果各 1 次。
- mutation：门禁恒真（3 红）、去掉 action 校验（1 红）、文本收包器去掉门禁（2 红）、dump 收包器去掉门禁（1 红）、receiver 回填 main 清单（Python 清单测试 1 红）。
- 门禁：`pytest tests/unit` 251 项、`:app:testDebugUnitTest`、`:testapp:testDebugUnitTest` 6 项、`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug`、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 第 1 轮 review minor：清单测试改为「`main`/`release` 源集零 receiver」，新增 release 源集用例；blueprint 表述与门禁对齐并明示 debug 产物残余风险；焦点 seam 与 debug 任意应用可发广播两点按平台边界撤回。
- 第 2 轮测试 minor：去掉手工注入 `TestActivityTracker`，由 `TestBaseActivity.onResume` 注册链路提供当前 Activity；删除注册后 2 红。
- 第 3 轮测试 minor：补 debug 下 dump 异 action 负例（现 6 项单测）；去掉 action 校验后 2 红。
- 第 4 轮代码 minor：删除误拷贝产生的无扩展名文件 `src/testapp/src/main/java/com/aifei/agent`（不参与编译，但会污染交付提交）。
- 真机黑盒未执行：无 ADB 设备；调试通道沿用 `am broadcast`，由单元测试与清单合并结果覆盖。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T21:05:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t019_code_f001|minor|已修|blueprint 改为与门禁一致的表述：pytest 断言 `main`/`release` 源集无 receiver，`processReleaseMainManifest` 只生成合并清单供核对|docs/blueprint/testing.md|
|t019_code_f002|minor|撤回|ADB shell 无法持有自定义权限，minSdk 30 的广播也没有可用的调用者身份；debug APK 是测试专用产物，同机应用可发广播的残余风险已在 blueprint 明示，发布构建不携带入口|docs/blueprint/testing.md|
|t019_test_f001|minor|撤回|`ShadowActivity.setCurrentFocus` 只是 Robolectric 的窗口焦点替身，生产仍读取 `activity.currentFocus`；真实平台的焦点解析属系统实现，不在本 task 交付面|src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt|
|t019_test_f002|minor|已修|清单测试改为断言 `main`/`release` 源集不存在任何 `<receiver>`，不再只按 action 判断；无 intent-filter 回填已判红|tests/unit/test_testapp_broadcast_access.py|
|t019_test_f003|minor|已修|新增 release 源集清单断言；`src/release` 声明 receiver 的变体已判红|tests/unit/test_testapp_broadcast_access.py|
|t019_test_f004|minor|已修|setUp 不再手工注入 `TestActivityTracker`，改由 `TestBaseActivity.onResume` 真实注册；删除该注册后文本与 dump 用例 2 红|src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt|
|t019_test_f005|minor|已修|新增 debug 下 dump 异 action 负例；去掉 action 校验后文本与 dump 负例 2 红|src/testapp/src/test/java/com/aifei/testapp/TestBroadcastAccessTest.kt|
|t019_code_f003|minor|已修|删除 mutation 备份时误拷贝出的无扩展名文件 `src/testapp/src/main/java/com/aifei/agent`；该文件不参与编译，已从工作树移除|src/testapp/src/main/java/com/aifei/agent|

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`pytest tests/unit` 251 项（新增 2 项清单变体）、`:testapp:testDebugUnitTest` 6 项（新增 6 项广播授权）、`:app:testDebugUnitTest`、`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug`、模板契约 389 通过 / 1 跳过、Markdown 与 diff 检查通过。
- 黑盒：真机 `tests/e2e/test_testapp.py` 未执行（ADB 无设备）；debug 广播通道由 Robolectric 授权用例与合并清单校验覆盖。
- 黑盒补跑（2026-12-02，魅族 20 / Awake / commit `2dc0aa4`，debug 构建）：显式组件广播 `SET_TEXT` 写入聚焦 EditText、`DUMP_UI` 生成 `ui.json`（run-as 读取 1023 B）均成功；异 action 显式发往两个 receiver 均被拒绝（输入不变、`ui.json` 不生成）。release 无 receiver 由合并清单与 Robolectric 覆盖，未安装 release 包。
- review：独立代码与测试 review 待执行。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 测试 App 的 `SET_TEXT` / `DUMP_UI` 接收器只在 debug 变体声明；release 合并清单不再包含任何测试广播入口。运行时再以 `FLAG_DEBUGGABLE` + action 白名单兜底。
- 遗留：无。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无长期 spec；调试广播变体约束已写入 `docs/blueprint/testing.md`。
