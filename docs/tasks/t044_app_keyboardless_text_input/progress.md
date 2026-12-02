---
tid: "t044"
slug: "app_keyboardless_text_input"
title: "免实体键盘文字输入链路：直填优先、鼠标粘贴菜单与屏幕按键兜底"
status: "done"
branch: "t044_app_keyboardless_text_input"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79"
spec_source_sha: "9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79"
depends_on: "t043"
conflicts_with: ""
note: "去键盘化输入改造：直填优先、剪贴板配合鼠标点粘贴菜单、页面数字盘与短文本软键盘兜底"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-03T06:44:00+08:00 接管 `t044` attempt#1（替换已停止的原 Codex owner），在魅族 20 真机完成 `UNVERIFIED-SPIKE` 验证并沉淀发现 [`docs/findings/d004_meizu_floating_paste_menu_a11y_window.md`](../../findings/d004_meizu_floating_paste_menu_a11y_window.md)：开启 `canRetrieveWindowContent="true"` 与 `flagRetrieveInteractiveWindows|flagReportViewIds`（继续严禁 `canPerformGestures`）后，`AccessibilityService.windows` 在原生 `TestFormActivity`、WebView `TestWebActivity` 及 Flyme 系统设置搜索框长按后的非活跃 `TYPE_APPLICATION` 浮窗中均能毫秒级读出 `粘贴` 节点屏幕坐标，经纯鼠标 BLE HID 点击中心点可直接上屏。回填 `task.md` 后 `preflight --require-verified` PASS。
- 2026-12-03T06:55:00+08:00 TDD 先红后绿重构手机端文字输入与开发期回归脚本：
    - 整体删除旧 `src/app/src/test/java/com/aifei/agent/input/TextRouterTest.kt`（理由：`t044` 契约明确移除默认外设 `type` ASCII 键入与 `Ctrl+V` 组合键依赖，原测试断言纯 ASCII 走 HID 键盘与混合文本拆段发 HID 语义已完全失效），新增 `KeyboardlessTextRouterTest.kt` 与 `AndroidTextSinksTest.kt` 覆盖免实体键盘四级路由（直填优先 → 剪贴板 + 软键盘稳定重读坐标长按 + 粘贴浮窗点击 → 页面自带数字盘直点 → 短文本屏幕软键盘兜底与超长安全中止）、页面/软键盘右下角动作键提交与无障碍配置防手势红线。
    - 真机首轮实测 `TestFormActivity` 与 `TestWebActivity` 连续暴露两处真实边界并当场补测修复：(1) 切换输入框时 `MouseMenuClipboardPaster` 须优先点击调用方显式指定的 `target.point` 再重读聚焦框，防止焦点留在旧框；(2) WebView 场景下 `findFocus(FOCUS_INPUT)` 可能返回非可编辑外层 `WebView` 容器，修复 `AccessibilityNodeTextWriter.focusedInputCenter()` 严格校验可编辑输入框节点并在活跃窗口子树查找真实聚焦 `EditText`。
    - 更新 `scripts/chinese_input.py`、`tests/e2e/e2e_agent.py`、`tests/e2e/mock_hid_bridge.py` 适配 `status.keyboard=false` 纯鼠标模式（支持 `abs/rel/usb_abs/ble_abs/ble_rel`，零外设键盘指令），保留旧单模测试兼容并新增纯鼠标单测。
- 2026-12-03T07:01:00+08:00 魅族 20 真机 `AC-004` 三场景实测通过（纯鼠标 BLE HID + 搜狗软键盘常开，`-keyb/v/h` 无外接实体键盘提示条）：
    - `TestFormActivity`：`etName` 经 `NODE_SET_TEXT` 填入「你好，原生表单」，`etNote` 经 `MOUSE_PASTE_MENU` 粘贴「PureMouse-2026」，`submit` 命中 `PAGE_SUBMIT_BUTTON`，页面回显 `提交成功：姓名=你好，原生表单，备注=PureMouse-2026`。
    - `TestWebActivity`：搜狗软键盘保持弹出（`mCurId=com.sohu.inputmethod.sogou.meizu/.SogouIME`、`mInputShown=true`、`mImeWindowVis=3`），`<input id="name">` 经 `MOUSE_PASTE_MENU` 粘贴「你好，网页粘贴2026」，`submit` 命中 `PAGE_SUBMIT_BUTTON`，页面回显 `网页提交成功：你好，网页粘贴2026`。
    - Flyme 系统设置搜索框：搜狗软键盘保持弹出（`mInputShown=true`、`mImeWindowVis=3`），`mc_search_edit` 经 `MOUSE_PASTE_MENU` 粘贴「蓝牙Bluetooth」，`submit` 命中 `SOFT_KEYBOARD_ACTION_KEY`。
- 2026-12-03T07:10:00+08:00 全量门禁与确定性黑盒回归全绿：`py_compile` 通过；`pytest tests/unit -q` 454/454 通过；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约测试 393 passed / 1 skipped；魅族 20 `tests/e2e/test_testapp.py` 11/11 通过。同步更新 `docs/specs/standalone_voice_assistant.md`、`docs/blueprint/{architecture,domain,testing}.md`、`docs/pending/p036_app_ble_hid_device_verification.md` 与 `docs/handoff.md`。
- 2026-12-03T07:20:00+08:00 Round 1 复审后撤回全部 AC 打勾并全量修复 3 项 important + 7 项 minor（详见下方 Review 处置表），补齐切框直填、浮窗防误点、原子校验、软键盘精确键位、瞬态页超时清理与单测。复跑全量门禁：`py_compile` 通过；`pytest tests/unit -q` 455/455 通过；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped。魅族 20 重装实测 `AC-004` 三场景全绿（`TestFormActivity`：`etName` 直填「你好，原生R2」+ `etNote` 鼠标粘贴「PureMouse-R2」+ 页面提交成功；`TestWebActivity`：搜狗软键盘弹出且 `-keyb/v/h`，`<input id="name">` 鼠标粘贴「你好，网页R2」+ 页面提交成功；Flyme 系统设置搜索框：搜狗软键盘弹出，鼠标粘贴「蓝牙R2」+ `SOFT_KEYBOARD_ACTION_KEY` 提交）且 `tests/e2e/test_testapp.py` 11/11 通过。
- 2026-12-03T07:40:00+08:00 Round 2 复审后撤回全部 AC 打勾并修复 `t044_code_f009`：`tryDirectFill` 执行聚焦点击后若直填失败回退第 2 级，刷新聚焦框锚点并置 `ensureFocusTap = false`，避免在软键盘已弹起时重复点击旧坐标；补单测覆盖该回归。全量门禁与真机复验再绿：`py_compile` 通过、`pytest tests/unit -q` 455/455、Gradle 测试/构建/lint 全绿、模板契约 393 passed / 1 skipped；魅族 20 重装实测三场景全绿（`TestFormActivity` 直填「你好，原生R3」+ 鼠标粘贴「PureMouse-R3」+ 页面提交；`TestWebActivity` 搜狗软键盘弹出且 `-keyb/v/h`，`exec:text` 直填「你好，网页R3」+ 页面提交；Flyme 系统设置搜索框搜狗弹出，鼠标粘贴「蓝牙R3」+ 软键盘右下角动作键提交）且 `tests/e2e/test_testapp.py` 11/11 通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T07:19:03+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t044_code_f001|important|已修|`TextInputRouter.tryDirectFill` 在第 1 级直填前核对并聚焦 `target.point`，切框或未聚焦原生框均先聚焦再直填且不污染剪贴板|`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:210`|
|t044_code_f002|important|已修|`findPasteMenuPoint` 严格限定仅在非活跃浮窗与 IME 窗口匹配 `clickable && !editable` 的粘贴节点，不再匹配活跃页面正文或通用「剪贴板」按钮|`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:67`|
|t044_code_f003|important|已修|`ChineseInputRouter._dispatch_segmented_ime` 在循环下发前先校验 `ascii_sender`，避免已发中文段后抛异常留下脏文本|`scripts/chinese_input.py:276`|
|t044_code_f004|minor|已修|`AndroidClipboardWriter` 对 `startActivity`/`await` 异常统一清理状态，`TransientClipboardActivity` 改用延迟兜底并在 `onDestroy` 取消回调且避免超时后泄漏 `writeResults`|`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:381`|
|t044_code_f005|minor|已修|`findSoftKeyboardKeyPoints` 改为严格大小写匹配（不静默折小写）并支持显式空格键标签|`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:116`|
|t044_code_f006|minor|已修|`MouseMenuClipboardPaster.paste` 先核验有效输入框锚点，缺失时零剪贴板改写、零瞬态页闪烁立即返回失败|`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:94`|
|t044_code_f007|minor|已修|`captureWindowSnapshots` 提取 `isSelfOrParentClickable` 并在 `finally` 回收 `node.parent`|`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:248`|
|t044_code_f008|minor|已修|拆分 `TextInputRouter` 与 `ChineseInputRouter` 分发辅助方法，单函数圈复杂度降至阈值以内|`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:163`|
|t044_test_f001|minor|已修|`AndroidTextSinksTest` 补齐 `findSoftKeyboardKeyPoints` 与 `findSoftKeyboardActionKeyPoint` 显式 IME 节点分支用例|`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:116`|
|t044_test_f002|minor|已修|补齐 `TransientClipboardActivity`/`AndroidClipboardWriter` 焦点写入与超时清理 Robolectric 用例及 `MouseMenuClipboardPaster` 剪贴板失败短路单测|`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:200`|

### Round 2 (2026-12-03T07:39:13+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t044_code_f009|important|已修|`TextInputRouter.tryDirectFill` 记录聚焦点击并刷新软键盘弹起后的最新锚点，回退第 2/4 级时传 `ensureFocusTap=false`，杜绝二次盲点旧坐标并补齐回归单测|`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:211`|

### Round 3 (2026-12-03T07:53:04+08:00)

Round 3 零 finding

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`py_compile` 通过；`pytest tests/unit -q` 455/455 通过；Gradle `:app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 通过；模板契约 393 passed / 1 skipped
- 黑盒：魅族 20 真机 `tests/e2e/test_testapp.py` 11/11 通过；`AC-004` 纯鼠标 BLE HID + 搜狗软键盘常开（`-keyb/v/h`）三场景实测通过（原生表单直填 + 鼠标粘贴 + 页面提交、WebView 直填/鼠标粘贴 + 搜狗共存 + 页面提交、Flyme 设置搜索框鼠标粘贴 + 软键盘右下角动作键提交）
- review：full 双轴 Round 3 PASS（code PASS 零 finding，test PASS 零 finding，`reviewed_scope=e0dc742551db4000`，4/4 AC `TICK-VALID`；Round 1–2 全部 11 项 finding 均已修复并复核消除）
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 手机端 `TextInputRouter` 与 Android 适配层重构为免实体键盘四级输入链路（直填优先 → 剪贴板瞬态页 + 软键盘稳定重读坐标长按 + 跨窗口无障碍定位「粘贴」浮窗鼠标点击 → 页面自带数字盘直点 → 短文本屏幕软键盘兜底与超长安全中止），补充页面按钮/软键盘右下角动作键提交策略，彻底移除默认纯鼠标外设 `type` 与 `Ctrl+V` 依赖。
- 无障碍配置启用 `canRetrieveWindowContent="true"` 与 `flagRetrieveInteractiveWindows|flagReportViewIds`（继续严禁 `canPerformGestures`），沉淀真机跨窗口浮窗发现 `d004`。
- 开发期回归脚本（`scripts/chinese_input.py`、`tests/e2e/e2e_agent.py`、`tests/e2e/mock_hid_bridge.py`）适配 `status.keyboard=false` 纯鼠标模式，自动化用例不发送外设键盘指令。
- 遗留真机跨模块抽查统一收敛至 `p036`（USB/BLE 对比、第三方输入框抽查、指针加速曲线与截图指针核验）。

### 长期文档闭环

- specs_index：已在 [`docs/specs/standalone_voice_assistant.md`](../../specs/standalone_voice_assistant.md) front matter `tasks` 清单登记 `t044`。
- blueprint：已同步更新 `docs/blueprint/architecture.md`、`docs/blueprint/domain.md`、`docs/blueprint/testing.md` 与 `docs/handoff.md`。
- findings：已沉淀 [`docs/findings/d004_meizu_floating_paste_menu_a11y_window.md`](../../findings/d004_meizu_floating_paste_menu_a11y_window.md)（非正式 spike，一次性真机采样验证结论已回填 `task.md` 未知契约清单）。
