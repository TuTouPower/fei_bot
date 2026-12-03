---
tid: "t054"
slug: "app_readiness_checkup_and_quick_fix"
title: "主界面四灯状态卡与一键体检修复向导"
status: "done"
branch: "t054_app_readiness_checkup_and_quick_fix"
worktree: ""
review_level: "single"
review_limit: "5"
verify_limit: "5"
diff_anchor: "d2114f26f61f03b4ec16ccecb0045cc713fcb6b2"
spec_source_sha: "d2114f26f61f03b4ec16ccecb0045cc713fcb6b2"
depends_on: "t050"
conflicts_with: "t053"
note: "借鉴竞品经验：直观展示看屏、外设、语音与模型四项状态灯，异常项置顶提供一键修复入口"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 纯诊断域模型：新增 `src/app/src/main/java/com/aifei/agent/ui/readiness_checkup.kt`（`ReadinessInput`、`ReadinessDiagnostics.evaluate`、`CheckupReport`、`CheckupItem`、`QuickFixAction`），聚合「看屏与通知」「蓝牙外设」「语音唤醒与播报」「大模型接口」四项就绪灯，消费 `t050` 配对窗开关与剩余秒数状态，按「未就绪（`ERROR` -> `WARNING`）置顶、已就绪殿后」稳定排序，并映射一键修复与受阻启动定位 `firstBlockerForLaunch`。
- 探测、渲染与安全跳转：复用 `OfflineTtsEngine` 新增 `isReady()` / `onInitChanged` / `shutdown()`（置 `released = true` 并清空监听）构造 `AndroidTtsHealthProbe` 与无分配只读替身 `DisabledTtsHealthProbe`（`src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt`）；`ReadinessCollector` 复用 `AccessibilitySelfHeal.snapshot.notificationsEnabled` 并隔离消费 `AgentConfig.vlmValidationError()`；`ReadinessRenderer` 与 `ReadinessNavigator` 完成四灯绑定、异常置顶清单渲染及多级 `Intent` 回退。
- 主界面与设置联动：扩展 `activity_main.xml`、`colors.xml`、`MainActivity.kt`（加入 `activityDestroyed` 销毁哨兵防止异步回调重建/泄漏、`onResume` 自动清除已修复项高亮与阻断提示、折叠态跳过隐藏行重绘、`POST_NOTIFICATIONS` / `BLUETOOTH_CONNECT` 永久拒绝跳系统设置兜底、抽取 `attemptAccessibilityRebind` 统一捕获异常并跳转无障碍设置、提供 `peripheralReconnectRunner` 轻量注入点）与 `AgentSettingsActivity.kt`（支持 `EXTRA_FOCUS_SECTION` 聚焦到 ASR/VLM/外设/备份恢复入口）；`ReadinessCheckupTest.kt` 扩展至 14 个离线单测。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-04T01:21:26+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t054_gen_f001|important|已修|`OfflineTtsEngine.shutdown()` 重置 `initialized` 并屏蔽迟到 init；`AndroidTtsHealthProbe` 增加 `closed` 守卫与 `removeCallbacksAndMessages(null)`；`MainActivity` 增加 `activityDestroyed` 守卫并用 `DisabledTtsHealthProbe` 禁止销毁期重建|`src/app/src/main/java/com/aifei/agent/voice/offline_tts_engine.kt:17`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:39`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:277`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:461`|
|t054_gen_f002|important|已修|在 `POST_NOTIFICATIONS` 与 `BLUETOOTH_CONNECT` 拒绝回调检测 `!shouldShowRequestPermissionRationale(...)`，永久拒绝时引导并拉起应用通知/权限设置兜底|`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:79`, `src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:105`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:184`|
|t054_gen_f003|important|已修|消除 `ReadinessCheckupTest.kt` 条件断言，补全混合排序、`RECONNECT_PERIPHERAL`、断连回落、SDK 33 通知权限/永久拒绝/总开关跳转、蓝牙永久拒绝、自愈限流与异常兜底、`AgentSettingsActivity` 聚焦及 `OfflineTtsEngine`/销毁防泄漏 13 项单测|`src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:173`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:421`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:485`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:658`|
|t054_gen_f004|minor|已修|`AgentConfig` 拆分出 `vlmValidationError()` 专用于多模态配置校检，`ReadinessCollector` 不再把无效 ASR URL 错归因到 `MODEL_API`|`src/app/src/main/java/com/aifei/agent/agent/agent_config.kt:27`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:396`|
|t054_gen_f005|minor|已修|抽取 `attemptAccessibilityRebind` 并加 `runCatching` 回退；`onResume` 清理已修复高亮/阻断提示；折叠态跳过隐藏行重绘；`ReadinessCollector` 直接复用 `a11ySnapshot.notificationsEnabled`|`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:602`, `src/app/src/main/java/com/aifei/agent/ui/readiness_actions.kt:129`|

### Round 2 (2026-12-04T01:56:13+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t054_gen_f006|important|已修|`MainActivity` 新增 `peripheralReconnectRunner` 注入点；`ReadinessCheckupTest` 先断言点击前状态为「未待命」，通过 `CountDownLatch` 确定性验证点击「立即重连外设」后立即切换「正在连接外设并核对配对状态…」并传入 `hid-tok` 回填结果文案|`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:651`, `src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:484`|
|t054_gen_f007|minor|已修|新增直接构建 `AndroidTtsHealthProbe` 与 `ShadowTextToSpeech.addVoice` 的单测，验证 `speakTestPhrase` 主线程 `onDone` 回调转发及 `shutdown()` 后屏蔽延迟回调|`src/app/src/test/java/com/aifei/agent/ui/ReadinessCheckupTest.kt:743`|

### Round 3 (2026-12-04T02:15:11+08:00)

Round 3 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`pytest tests/unit -q`（513 passed in 187.91s）；Android `./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain` 通过（`BUILD SUCCESSFUL in 44s`，`ReadinessCheckupTest` 14 项与既有套件全过、零 lint 阻断）；`python3 -m py_compile scripts/*.py tests/e2e/*.py` 与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped in 28.08s）通过
- 黑盒：`adb get-state` 与 `python3 tests/e2e/test_testapp.py` 选中 11 项、执行 11 项、通过 11 项、失败 0 项；魅族 20 安装复测 `app-debug.apk` 后经 `uiautomator dump` 实屏核验「看屏与通知」「蓝牙外设」「语音唤醒与播报」「大模型接口」四灯与置顶体检清单正常渲染
- review：Round 3（`single` 通用 review）PASS，零 finding，Round 1（`t054_gen_f001..f005`）与 Round 2（`t054_gen_f006..f007`）全部 `已修`，AC-001..AC-003 全部 `TICK-VALID（re_verified）`
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 完成 `t054` 主界面「看屏与通知」「蓝牙外设」「语音唤醒与播报」「大模型接口」四项实时状态灯与异常置顶的一键体检/修复向导，联动 `t050` 配对窗提示与 `OfflineTtsEngine` 试播并保持待命/任务入口阻断定位。

### 长期文档闭环

- specs_index：`docs/specs/standalone_voice_assistant.md` front matter `tasks` 已登记 `t054` 并补充四灯状态卡与一键体检修复条款；同步更新 `docs/blueprint/architecture.md`。
