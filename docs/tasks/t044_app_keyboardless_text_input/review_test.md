# Task review t044（reviewer_focus: 测试）

- task：`t044_app_keyboardless_text_input`
- spec：`docs/tasks/t044_app_keyboardless_text_input/task.md`
- diff_anchor：`9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79`
- target：`git diff 9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79`
- round：1
- reviewed_at：2026-12-03T07:17:09+08:00

reviewed_scope: 49acd986acdf8920

## Findings

### t044_test_f001 - 软键盘逐键定位与显式 IME 动作键匹配缺少单测覆盖

- 严重度：minor
- 锚点：AC-003 覆盖扩展（第 4 级短文本软键盘按键定位与提交动作键显式匹配分支）
- 位置：`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:107-135`（对应生产代码 `src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:118-144`、`169-177`）
- 问题：`AndroidTextSinksTest.kt` 已覆盖 `findPasteMenuPoint`、`findPageKeypadPoints`、`findPageSubmitButtonPoint`、`findFocusedEditablePoint` 及 `findSoftKeyboardActionKeyPoint` 在 IME 无子节点时的右下角坐标兜底，但未调用 `findSoftKeyboardKeyPoints`（第 4 级短文本软键盘按键定位），也未覆盖 `findSoftKeyboardActionKeyPoint` 优先返回显式 IME 动作键节点（如「搜索」「发送」）的分支；若 IME 窗口过滤、大小写匹配或缺键返回 `null` 发生回归，单测无法直接拦截。
- 建议：在 `AndroidTextSinksTest.kt` 补充 `findSoftKeyboardKeyPoints` 的正常顺序映射、非 IME 窗口隔离与缺键返回 `null` 用例，以及 `findSoftKeyboardActionKeyPoint` 命中显式动作键节点（优先于右下角几何估算）的用例。

### t044_test_f002 - `TransientClipboardActivity` 生命周期写入与剪贴板写入失败短路路径缺少单测

- 严重度：minor
- 锚点：AC-002 覆盖扩展（剪贴板写入并交还焦点失败及生命周期防重入边界）
- 位置：`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt`、`src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:125-259`（对应生产代码 `src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:385-482`、`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:99-101`）
- 问题：本次改动将 `TransientClipboardActivity` 重构为通过 `stagedTexts` 在 `onResume`/`onWindowFocusChanged` 写 `ClipboardManager` 并由 `AtomicBoolean` 防重入后回传 `writeResults`，`AndroidClipboardWriter` 增加了主线程校验与超时清理，`MouseMenuClipboardPaster` 也在剪贴板写入返回 `false` 时立即返回 `NotPasted`；但已启用 Robolectric 的 `AndroidTextSinksTest.kt` 未覆盖 `TransientClipboardActivity`/`AndroidClipboardWriter` 生命周期，`KeyboardlessTextRouterTest.kt` 也未测 `ClipboardWriter.writeAndReturnFocus` 返回 `false` 时零指针点击短路。
- 建议：在 `AndroidTextSinksTest.kt` 增加 Robolectric 驱动 `TransientClipboardActivity` 写入剪贴板并回传结果的用例，并在 `KeyboardlessTextRouterTest.kt` 补充 `FakeClipboardWriter(succeeds = false)` 时不执行 `tap`/`longPress` 且进入下一级或报可诊断失败的用例。

## 结论

- 改测方向复核：无「迁就实现」的改测。`tests/unit/test_chinese_input.py` 与 `tests/unit/test_e2e_agent.py` 均原样保留全部既有测试，仅末尾追加纯鼠标模式新用例；整体删除旧 `src/app/src/test/java/com/aifei/agent/input/TextRouterTest.kt` 属合法删除——原测试断言纯 ASCII 与混合文本拆分走外设 HID 键盘，已被本 task AC-001 明确废弃，其仍有效的空文本、换行拒绝、优先直填、直填失败降级与无可用路径报错语义已在 `KeyboardlessTextRouterTest.kt` 与 `AndroidTextSinksTest.kt` 等价并扩展补回，且删除理由已在 `progress.md` 记录。危险模式扫描（恒真断言、删/反转/注释/弱化断言、`.skip`/`.only`、静默错误、mock 误用、阈值掩盖、条件跳过）均无 blocking 命中。
- 本轮新发现：2 条（均为 minor，0 条 critical/important）。
- 未进表的提示：`scripts/chinese_input.py:233-239` 中 `strategy="auto"` 且 `ascii_sender=None` 命中 `testapp_broadcast` 的分支，以及 `src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:48` 新增的纯鼠标提示词约束，后续可视需要分别在 `tests/unit/test_chinese_input.py` 与 `src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt` 补一条针对性断言。
- 总体判断：无未解决 critical / important finding，全部 AC 复验均为 `TICK-VALID`，准予 PASS。
- 系统性 follow-up：无（端侧独立助手总装与完整 `Actuator` 接线已在现有 `t041` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立重跑 `:app:testDebugUnitTest --tests 'com.aifei.agent.input.*'` 与 `pytest tests/unit -q`（454 passed）全绿；`KeyboardlessTextRouterTest.kt:84-107` 实测纯 ASCII、中文、混合文本均走 `NODE_SET_TEXT` 且零剪贴板改写、零指针/键盘指令，`tests/unit/test_e2e_agent.py:1027-1061` 与 `tests/unit/test_chinese_input.py:93-115` 验证纯鼠标五模式下零外设键盘指令且 `MockBridge` 默认拒绝 `type`/`key`。
- AC-002：TICK-VALID，re_verified。独立复验 `KeyboardlessTextRouterTest.kt:125-259` 覆盖直填不可用时写剪贴板、切换焦点重读最新输入框坐标、长按唤出菜单、轮询定位并点击「粘贴」，以及未检出「粘贴」菜单时零盲点并抛出含「粘贴」「安全中止」诊断异常或转入下一级；`AndroidTextSinksTest.kt:31-71,138-167` 验证非活跃浮窗「粘贴」优先级、无入口返回 `null` 与忽略外层非可编辑容器定位真实 `EditText`。
- AC-003：TICK-VALID，re_verified。独立复验 `KeyboardlessTextRouterTest.kt:262-399` 覆盖页面数字盘按序点击（`PAGE_KEYPAD_TAP`）、短 ASCII 唤起软键盘按序点击（`SOFT_KEYBOARD_TAP`）、超长非直填文本安全中止且零软键盘点击，以及提交优先页面按钮、次选软键盘右下角动作键、缺失时拒绝盲点；`AndroidTextSinksTest.kt:74-135` 验证页面数字盘门限与有序坐标映射及可见 IME 窗口动作键定位。
- AC-004：TICK-VALID，trust_prior。属于 `[deploy]` 且「可测试性声明」明确为真机人工/联测验证项；依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 跨窗口粘贴气泡采样证据与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 魅族 20 真机 `TestFormActivity`、`TestWebActivity` 及 Flyme 系统设置搜索框三场景实测记录（含搜狗软键盘常开、`mInputShown=true`、`-keyb/v/h` 无外接实体键盘提示）。

coverage = 3/4

verdict: PASS

## Round 2 (2026-12-03T07:34:41+08:00)

reviewed_scope: 076543e5a9d0afc4

### Findings

本轮无新增 finding。

### 结论

- 前轮 finding 复核：
    - `t044_test_f001`：已消除。`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:116-137` 已补充 `findSoftKeyboardKeyPoints` 用例，覆盖有序映射（含 `"空格"` 键）与缺失大写键返回 `null`（不静默折小写）；`AndroidTextSinksTest.kt:154-165` 已补充 `findSoftKeyboardActionKeyPoint` 命中显式 IME 动作键节点（`"搜索"`，与 `167-171` 几何兜底坐标可区分）的精确断言。
    - `t044_test_f002`：已消除。`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:209-243` 已通过 Robolectric 实测 `TransientClipboardActivity` 从 `create/resume/onWindowFocusChanged(true)` 到 `isFinishing/destroy` 写入 `ClipboardManager`、触发回调并清空暂存/结果表，同时在后台线程验证 `AndroidClipboardWriter` 超时返回 `false` 且零静态表泄漏；`src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:275-301` 已补充 `FakeClipboardWriter(succeeds = false)` 与无输入框锚点时零指针点击、零剪贴板污染的短路断言。
- 改测方向复核：无「迁就实现」的改测。Round 1 代码修复对应的新增回归测试均严格锚定规格预期与可观察行为：`KeyboardlessTextRouterTest.kt:108-155` 验证第 1 级切框直填先点目标框且不污染剪贴板（对应 `t044_code_f001`）；`AndroidTextSinksTest.kt:38-82` 加强断言验证非活跃浮窗「粘贴」优先、拒绝活跃窗口「粘贴/剪贴板」及非可点/可编辑节点（对应 `t044_code_f002`）；`tests/unit/test_chinese_input.py:118-127` 验证 `segmented_ime` 在缺 `ascii_sender` 时原子抛错且 `sent_ime == []`（对应 `t044_code_f003`）；`AndroidTextSinksTest.kt:116-137` 与 `209-243`、`KeyboardlessTextRouterTest.kt:289-301` 分别覆盖 `t044_code_f005`/`f004`/`f006`。全量危险模式扫描（恒真断言、删/反转/注释/弱化断言、`.skip`/`.only`、静默错误、mock 误用、阈值掩盖、条件跳过）零命中。
- 本轮新发现：0 条。
- 未进表的提示：可选扩展（非阻塞）：`KeyboardlessTextRouterTest.kt:108-155` 的用例名提及初始未聚焦场景，当前主体测了由 `fieldA` 切至 `fieldB`，后续可按需补一条 `activeField = ""` 初始未聚焦与已在目标框内免重复点击的断言；`AndroidTextSinksTest.kt:116-137` 可按需补一条向 `findSoftKeyboardKeyPoints` 传入非 IME 活跃窗口返回 `null` 的隔离断言。
- 总体判断：前轮 2 条 finding 均已消除，Round 1 代码修复回归测试扎实且零危险模式，全部 AC 复验均为 `TICK-VALID`，准予 PASS。
- 系统性 follow-up：无（端侧独立助手总装与完整 `Actuator` 接线已在现有 `t041` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立重跑 `pytest tests/unit -q`（455 passed）与 `:app:testDebugUnitTest --tests 'com.aifei.agent.input.*'`（`AndroidTextSinksTest` 8/8、`KeyboardlessTextRouterTest` 12/12、`PasteCallbackRegistryTest` 2/2 全绿）；`KeyboardlessTextRouterTest.kt:82-155` 验证纯 ASCII、中文、混合文本与切框直填均走 `NODE_SET_TEXT` 且零剪贴板改写、零键盘指令，`tests/unit/test_chinese_input.py:93-127` 与 `tests/unit/test_e2e_agent.py:1027-1061` 验证纯鼠标五模式零外设键盘指令、原子失败保护及 `MockBridge` 默认拒绝 `type`/`key`。
- AC-002：TICK-VALID，re_verified。独立复验 `KeyboardlessTextRouterTest.kt:173-331` 覆盖直填不可用时写剪贴板、聚焦重读软键盘顶起后坐标、长按唤出菜单并轮询点击「粘贴」，以及剪贴板失败/无锚点零盲点短路、未检出菜单抛出含「粘贴」「安全中止」诊断异常；`AndroidTextSinksTest.kt:38-82,177-243` 验证仅在非活跃浮窗匹配可点击非编辑「粘贴」节点（拒绝活跃正文「粘贴/剪贴板」与不可点/可编辑节点）、WebView 容器过滤及 `TransientClipboardActivity`/`AndroidClipboardWriter` 生命周期写入与超时清理。
- AC-003：TICK-VALID，re_verified。独立复验 `KeyboardlessTextRouterTest.kt:334-471` 覆盖页面数字盘按序点击（`PAGE_KEYPAD_TAP`）、短 ASCII 唤起软键盘按序点击（`SOFT_KEYBOARD_TAP`）、超长非直填文本安全中止且零软键盘点击，以及提交优先页面按钮、次选软键盘动作键、缺失时拒绝盲点；`AndroidTextSinksTest.kt:85-174` 验证页面数字盘门限与坐标映射、`findSoftKeyboardKeyPoints` 精确大小写与空格键匹配，以及 `findSoftKeyboardActionKeyPoint` 显式 IME 动作键优先与几何兜底。
- AC-004：TICK-VALID，trust_prior。属于 `[deploy]` 且「可测试性声明」明确为真机实测项；依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 跨窗口粘贴气泡证据与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 记录的 Round 2 魅族 20 重装实测结果（`TestFormActivity` 原生直填与鼠标粘贴、`TestWebActivity` 搜狗软键盘常开下鼠标粘贴、Flyme 系统设置搜索框鼠标粘贴与软键盘动作键提交，全程 `-keyb/v/h` 无外接实体键盘提示）。

coverage = 3/4

verdict: PASS

## Round 3 (2026-12-03T07:51:18+08:00)

reviewed_scope: e0dc742551db4000

### Findings

本轮无新增 finding。

### 结论

- 前轮 finding 复核：Round 1 全部 2 条测试 finding（`t044_test_f001`、`t044_test_f002`）已在 Round 2 核实消除，Round 2 无新增测试 finding，本轮未出现回归。
- 改测方向复核：无「迁就实现」的改测。本轮唯一测试改动为在 `src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:275-321` 新增回归用例 `fallback from tier 1 to tier 2 does not re-tap stale pre-IME coordinate after focus shift`，针对 Round 2 代码 finding `t044_code_f009` 构造同时装配 `nodeWriter`（不可直填）与真实 `MouseMenuClipboardPaster` 的生产级路由组合：模拟首次聚焦点击 `(500, 700)` 触发软键盘弹出并将输入框顶起至 `(500, 320)`，严格断言全链路指针序列为 `["tap:500,700", "hold:500,320,650", "tap:138,268"]` 且返回 `InputRoute.MOUSE_PASTE_MENU`——修复前该断言必红（会多出第二次 `tap:500,700`），直达生产逻辑、仅在接口边界使用 fake、无弱化或恒真断言。全量测试 diff 危险模式扫描（恒真断言、删/反转/注释/弱化断言、`.skip`/`.only`/`@Ignore`、静默错误、mock 误用、阈值掩盖、条件跳过）零命中。
- 本轮新发现：0 条。
- 未进表的提示：可选覆盖扩展（非阻塞）：`KeyboardlessTextRouterTest.kt:275-321` 可按需补一行 `assertEquals(listOf("你好，底部框"), clipboard.written)`，以及继续按需扩展第 1 级回退第 2 级失败后再落入第 4 级软键盘时使用刷新后 `fallbackTarget` 唤醒软键盘的组合用例。
- 总体判断：无未解决 critical / important / minor finding，`t044_code_f009` 回归测试有效且全量单测独立复跑通过，全部 AC 复验均为 `TICK-VALID`，准予 PASS。
- 系统性 follow-up：无（端侧独立助手总装与完整 `Actuator` 接线已在现有 `t041` 跟踪）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立重跑 `pytest tests/unit -q`（455 passed）与 `./src/gradlew -p src :app:testDebugUnitTest --tests 'com.aifei.agent.input.*' --rerun`（`AndroidTextSinksTest` 8/8、`KeyboardlessTextRouterTest` 13/13、`PasteCallbackRegistryTest` 2/2 全绿）；`src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:82-155` 验证纯 ASCII、中文、混合文本与切框直填均走 `NODE_SET_TEXT` 且零剪贴板改写、零键盘指令，`tests/unit/test_chinese_input.py:93-127` 与 `tests/unit/test_e2e_agent.py:1027-1061` 验证纯鼠标五模式零外设键盘指令、原子失败保护及 `MockBridge` 默认拒绝 `type`/`key`。
- AC-002：TICK-VALID，re_verified。独立复验 `src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:173-380` 覆盖直填不可用时写剪贴板、聚焦重读软键盘顶起后最新坐标、第 1 级聚焦点击回退第 2 级时不二次盲点软键盘弹出前旧坐标（`275-321` 行新增回归测试）、长按唤出菜单并轮询点击「粘贴」，以及剪贴板失败/无锚点零盲点短路与未检出菜单抛出含「粘贴」「安全中止」诊断异常；`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:38-82,177-243` 验证仅在非活跃浮窗匹配可点击非编辑「粘贴」节点、WebView 容器过滤及 `TransientClipboardActivity`/`AndroidClipboardWriter` 焦点写入与超时清理。
- AC-003：TICK-VALID，re_verified。独立复验 `src/app/src/test/java/com/aifei/agent/input/KeyboardlessTextRouterTest.kt:383-520` 覆盖页面数字盘按序点击（`PAGE_KEYPAD_TAP`）、短 ASCII 唤起软键盘按序点击（`SOFT_KEYBOARD_TAP`）、超长非直填文本安全中止且零软键盘点击，以及提交优先页面按钮、次选软键盘动作键、缺失时拒绝盲点；`src/app/src/test/java/com/aifei/agent/input/AndroidTextSinksTest.kt:85-174` 验证页面数字盘门限与坐标映射、`findSoftKeyboardKeyPoints` 精确大小写与空格键匹配，以及 `findSoftKeyboardActionKeyPoint` 显式 IME 动作键优先与几何兜底。
- AC-004：TICK-VALID，trust_prior。属于 `[deploy]` 且「可测试性声明」明确为真机实测项；依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 跨窗口粘贴气泡证据与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 记录的魅族 20 真机实测结果（Round 1–3 重装覆盖 `TestFormActivity` 原生直填与鼠标粘贴、`TestWebActivity` 搜狗软键盘常开下直填/鼠标粘贴、Flyme 系统设置搜索框鼠标粘贴与软键盘右下角动作键提交，全程 `-keyb/v/h` 无外接实体键盘提示且 `tests/e2e/test_testapp.py` 11/11 通过）。

coverage = 3/4

verdict: PASS
