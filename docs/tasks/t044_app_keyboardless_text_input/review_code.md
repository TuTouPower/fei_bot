# Task review t044（reviewer_focus: 代码）

- task：`t044_app_keyboardless_text_input`
- spec：`docs/tasks/t044_app_keyboardless_text_input/task.md`
- diff_anchor：`9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79`
- target：`git diff 9a4a63505bf4c3b2e500ed1c7fce5b6d572ead79`
- round：1
- reviewed_at：2026-12-03T07:18:03+08:00

reviewed_scope: 49acd986acdf8920

## Findings

### t044_code_f001 - 第 1 级无障碍直填忽略显式 `target.point`，切框时覆盖旧输入框且未聚焦原生框误走剪贴板粘贴

- 严重度：important
- 锚点：AC-001；行为缺陷：调用方传入 `TextInputTarget(point = targetBox, ensureFocusTap = true)` 时，若先前另一原生输入框持有焦点则覆盖旧框数据，若尚无聚焦框则跳过第 1 级直填而改写系统剪贴板。
- 位置：`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:159-168`
- 问题：`TextInputRouter.dispatch(text, target)` 在调用 `nodeWriter.available()` 与 `nodeWriter.write(text)` 前完全忽略了 `target.point` 与 `target.ensureFocusTap`，而 `AccessibilityNodeTextWriter.editableNode()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:312-322`）只作用于当前 `service.findFocus(FOCUS_INPUT)` 节点。由此引发两类可复现故障：(1) 表单含两个原生 `EditText`（`etName` 已聚焦并有值），调用 `dispatch("备注", TextInputTarget(etNotePoint, ensureFocusTap = true))`（与 `BleHidDebugReceiver.kt:155-158` `exec:text <x> <y> <text>` 一致）时，第 1 级直接把 `"备注"` 写进仍在聚焦的 `etName` 并返回 `NODE_SET_TEXT`，导致旧字段数据被覆盖而目标框为空；(2) 当目标控件支持 `ACTION_SET_TEXT` 但尚未获焦时，直接跳过第 1 级落入第 2 级 `clipboardPaster.paste`，触发瞬态页并改写系统剪贴板，违反 AC-001「目标控件支持直填时不改写系统剪贴板」。
- 建议：在 `dispatch()` 进入第 1 级前，若 `nodeWriter != null && pointer != null && target.point != null && target.ensureFocusTap`，先判断当前聚焦框是否已在目标位置附近（或显式点击 `target.point` 并等待短时聚焦稳定），再执行 `nodeWriter.available()` / `nodeWriter.write(text)`。

### t044_code_f002 - 粘贴菜单定位未校验 `clickable`/`!editable` 且在活跃窗口匹配「剪贴板」等标签，未弹菜单时误点无关节点并假报成功

- 严重度：important
- 锚点：AC-002；行为缺陷：长按后未弹出系统「粘贴」气泡时，活跃窗口中存在非可点静态文本、可编辑框或业务按钮（标签为「粘贴」「剪贴板」等）会被误点并立即返回 `PasteAttemptResult.Pasted`，既盲点无关区域又未降级或报错。
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:71-93`
- 问题：`findPasteMenuPoint()` 将活跃应用窗口（`TYPE_APPLICATION && isActive`）作为第 3 候选窗口，并在匹配节点时仅检查 `node.enabled && node.label.trim().lowercase() in labels`，既未要求 `node.clickable`，也未排除 `node.editable` 节点，且允许 `SECONDARY_PASTE_LABELS`（`剪贴板` / `粘贴板` / `clipboard`）命中活跃应用窗口内的普通控件。尽管 `captureWindowSnapshots()`（`android_text_sinks.kt:228`）专门向上聚合了 `node.parent?.isClickable` 且 `d004` 实证真实「粘贴」菜单节点均为 `clickable=true`，此处却未消费 `clickable`。若页面长按未弹出菜单，但当前页存在标题文本「粘贴」、内容恰为「粘贴」的 `EditText` 或名为「剪贴板」的工具按钮，就会误点击并向 `MouseMenuClipboardPaster`（`text_input_router.kt:118-121`）返回 `Pasted`，中止后续降级与错误诊断。另外点击输入法工具栏的「剪贴板」图标通常只是展开面板而非直接上屏，立即返回 `Pasted` 也会造成假成功。
- 建议：所有候选节点必须满足 `node.clickable && !node.editable`；对活跃应用窗口（`isActive == true`）限制仅允许高置信度浮层/动作菜单语义且不匹配 `SECONDARY_PASTE_LABELS`，并将非直接上屏的「剪贴板」面板入口从一步直点 `Pasted` 列表中移除或改为仅在 IME 浮窗中匹配明确可直贴项。

### t044_code_f003 - `ChineseInputRouter` 的 `segmented_ime` 路径在循环中途校验 `ascii_sender`，混合文本失败前已产生半截落屏

- 严重度：important
- 锚点：行为缺陷：当 `strategy="auto"`、`ime_sender` 已配置且 `ascii_sender=None`（纯鼠标模式）时，调用 `dispatch("你好abc")` 会先通过 `ime_sender("你好")` 写入前半段中文，随后处理 `"abc"` 时才抛出 `ChineseInputError`，导致输入框残留半截脏文本（失败状态不一致）。
- 位置：`scripts/chinese_input.py:257-266`
- 问题：本次 diff 在 `segmented_ime` 分支的 `for seg in segments:` 循环内部新增了 `if self.ascii_sender is None: raise ChineseInputError(...)` 校验。由于校验晚于前置非 ASCII 分段的 `self.ime_sender(seg.text)` 执行，任何以非 ASCII 开头的混合文本在失败时都会先产生不可回滚的外部副作用。
- 建议：在进入 `for seg in segments:` 循环前先检查 `if self.ascii_sender is None and any(seg.kind == "ascii" for seg in segments): raise ChineseInputError(...)`，保证失败时零写入。

### t044_code_f004 - `AndroidClipboardWriter` 与 `TransientClipboardActivity` 存在异常/超时静态映射泄漏及窗口焦点竞态

- 严重度：minor
- 锚点：行为缺陷：`startActivity` 异常或 `await` 中断会永久泄漏 `PasteCallbackRegistry` 与 `stagedTexts` 中的明文；超时清理后延迟触发的 `commitAndFinish()` 会向 `writeResults` 写入永不回收的 `true`；`onResume` 立即 `decorView.post` 可能抢先于 `onWindowFocusChanged(true)` 执行写剪贴板。
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:389-460`
- 问题：(1) `AndroidClipboardWriter.writeAndReturnFocus()`（394-407 行）在 `register` 和 `stageText` 后直接调用 `context.startActivity(intent)` 与 `completed.await(...)`，未用 `try/catch` 或 `finally` 兜底清理，一旦启动异常或线程中断，静态 `ConcurrentHashMap` 中的回调与用户明文不会释放。(2) 若 `await` 超时并调用 `clearText(requestId)`，而 `TransientClipboardActivity` 随后执行 `commitAndFinish()`（447-459 行），`stagedTexts.remove(requestId)` 返回 `null` 后仍将 `writeResults[requestId] = true` 写入静态 map，且无人再调用 `consumeResult(requestId)`。(3) `onResume()`（425-430 行）无延迟 `decorView.post { commitAndFinish() }` 往往早于 `onWindowFocusChanged(true)` 触发，在严格校验窗口焦点的系统版本或 ROM 上可能静默写剪贴板失败却返回 `true`。
- 建议：`writeAndReturnFocus()` 用 `try` 包裹 `startActivity` 与 `await`，异常或超时统一清理；`commitAndFinish()` 在 `stagedTexts.remove(requestId) == null` 时直接 `finish()` 而不写入 `writeResults`；`onResume()` 改为取消式延迟兜底（如 `postDelayed(..., 250)` 并在 `onWindowFocusChanged(true)`/`onDestroy()` 移除回调），优先等待真正获取窗口焦点后写入。

### t044_code_f005 - 第 4 级软键盘按键匹配无视大小写折叠且无法匹配空格字符

- 严重度：minor
- 锚点：行为缺陷：短文本含大写字母（如 `"Ab1"`）而软键盘当前暴露小写键标（`'a'`、`'b'`）时，`findSoftKeyboardKeyPoints()` 回退 `lowerMap` 直接点击小写 `'a'` 且未按 Shift，导致静默输错大小写；含空格短文本因 `trim()` 永远无法匹配。
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:127-143`
- 问题：`isShortSoftKeyboardEligible()`（`text_input_router.kt:234-235`）允许 ASCII `32..126`（含大小写与空格），但 `findSoftKeyboardKeyPoints()` 对所有字符使用 `exactMap[ch] ?: lowerMap[ch.lowercaseChar()]`，当输入为大写 `'A'` 而软键盘节点实际为小写 `'a'` 时会错误点击小写键；此外 `node.label.trim()` 会把空格键标签裁空，导致空格键无法匹配。
- 建议：仅在键盘键标全大写而输入为小写（或明确仅大小写无关场景）时允许回退，遇到输入大写字母但键盘暴露小写标签且未处理 Shift 时返回 `null` 安全中止；按需单独识别空格键（`" "` / `"空格"` / `"space"`）。

### t044_code_f006 - `MouseMenuClipboardPaster.paste()` 在无输入框锚点时仍先写剪贴板并闪现瞬态页

- 严重度：minor
- 锚点：行为缺陷：当 `target.point == null` 且 `inputAnchorProvider() == null`（例如仅含页面自带数字盘的界面）时，第 2 级仍先改写系统剪贴板、拉起 `TransientClipboardActivity` 抢占焦点并等待 450 ms，随后才发现无坐标可长按，可能顺带关闭焦点敏感的页面数字盘弹窗。
- 位置：`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:98-114`
- 问题：`paste()` 在检查是否存在有效目标坐标前就执行了 `clipboardWriter.writeAndReturnFocus(text)` 与 `sleeper(postFocusSettleMs)`。在进入第 3 级页面数字盘前不仅产生无意义的剪贴板污染和 450 ms 空等，还可能因瞬态 Activity 抢焦点导致 `PopupWindow` 型自定义数字键盘收起。
- 建议：在调用 `clipboardWriter.writeAndReturnFocus(text)` 前增加快速失败守卫：若 `target.point == null && inputAnchorProvider() == null`，直接返回 `PasteAttemptResult.NotPasted("无法定位目标输入框坐标")`。

### t044_code_f007 - `captureWindowSnapshots()` 读取 `node.parent` 未回收 `AccessibilityNodeInfo`

- 严重度：minor
- 锚点：行为缺陷：Android 11–12（API 30–32）下每次粘贴菜单轮询遍历窗口树时，`node.parent` 返回的节点副本均未回收，造成无障碍对象池泄漏与额外 GC 压力。
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:228`
- 问题：文件其余位置（243、274、289、305、318 行）均显式调用了 `safeRecycle()`，但 228 行 `node.parent?.isClickable == true` 获取了新的 `AccessibilityNodeInfo` 实例后直接丢弃未回收。
- 建议：将 `node.parent` 存入局部变量并在 `try / finally` 中调用 `parent?.safeRecycle()`。

### t044_code_f008 - 路由分发函数圈复杂度超过阈值（CC ≥ 15）

- 严重度：minor
- 锚点：代码质量（圈复杂度标准）：本 task 重写/新增分支后，`TextInputRouter.dispatch()`（近似 CC ≈ 22）与 `ChineseInputRouter.dispatch()`（近似 CC ≈ 22）均达到 CC ≥ 15。
- 位置：`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:159-214`、`scripts/chinese_input.py:226-270`
- 问题：两个 `dispatch()` 方法将四级路由或策略判定、前置校验与执行细节全部内联在同一函数体中，分支密集（其中 `segmented_ime` 与第 1 级聚焦遗漏均发生在高分支密度区）。
- 建议：按级拆分为职责单一的私有辅助函数（如 `tryDirectFill`、`tryPageKeypad`、`trySoftKeyboard` 与 `_dispatch_segmented_ime`），将单函数圈复杂度压至 10 以下。

## 结论

- 本轮新发现：8 条（important 3 条，minor 5 条）
- 未进表的提示：
    - 文件过大提示（降级不进表）：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 共 482 行（本 task 净增 386 行，达实现源码 400 行建议拆分阈值，建议按窗口快照/节点匹配与瞬态剪贴板 Activity 拆分为两个文件）；`tests/e2e/e2e_agent.py` 共 773 行（本 task 净增 21 行，超 600 行建议拆分阈值）。
    - 圈复杂度 ≥ 10 提示（不进表）：`MouseMenuClipboardPaster.paste()`（`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:98-125`，CC ≈ 11）、`captureWindowSnapshots()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:209-249`，CC ≈ 12）、`BleHidDebugReceiver.onReceive()`（`src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt:30-178`，含调试命令分发与蓝牙连接逻辑，建议拆出命令分发 helper）。
    - 七视角全扫确认：安全（无障碍配置确认未声明 `canPerformGestures`、`TransientClipboardActivity` `exported="false"`、Python 仍保持 `shlex.quote` 与包名围栏）、正确性（见 f001–f006）、契约/Breaking（`TextInputRouter` 与 `mock_hid_bridge.py` / `e2e_agent.py` 协同一致，`task.md` 未知契约清单已核实清零）、性能/资源（见 f004、f007）、架构/可维护性（见 f008 与文件/复杂度提示）、健壮性/可观测（异常信息清晰，未发现吞错空 catch）、文档/规格一致性（`standalone_voice_assistant.md`、`blueprint/*`、`d004`、`p036`、`handoff.md` 同步一致）。
- 总体判断：存在 3 条未解决 important 阻塞缺陷（第 1 级忽略 `target.point` 导致切框误写/污染剪贴板、第 2 级粘贴菜单定位未检 `clickable`/`!editable` 可能盲点活跃窗口无关控件、Python `segmented_ime` 失败前部分写入），判 FAIL。
- 系统性 follow-up：无（端侧 `LocalAgentController` 与 `TextInputRouter` 的生产总装接线已在 `t041` 规划覆盖）。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。实现已移除外设 `type`/`Ctrl+V` 依赖，但 `TextInputRouter.dispatch()` 在第 1 级直填前忽略 `target.point`（见 `t044_code_f001`），当目标可直填控件未聚焦时会跳过直填并改写系统剪贴板、切框时会误覆写旧聚焦框，不满足 AC-001 语义。
- AC-002：TICK-VOID，re_verified。`MouseMenuClipboardPaster` 实现了写剪贴板、重读锚点、长按与轮询点击链路，但 `findPasteMenuPoint()` 未校验 `clickable`/`!editable` 且在活跃窗口匹配「粘贴」「剪贴板」标签（见 `t044_code_f002`），未弹出粘贴菜单时可能盲点无关区域并假报成功，不满足 AC-002 语义。
- AC-003：TICK-VALID，re_verified。核查 `text_input_router.kt`、`android_text_sinks.kt`、`vlm_protocol.kt` 并重跑 `:app:testDebugUnitTest` 与 `pytest tests/unit/test_chinese_input.py tests/unit/test_e2e_agent.py`（80 passed），页面自带数字盘直点、短文本软键盘兜底、超长/非短文本安全中止提示及页面/软键盘右下角动作键提交逻辑完整落地。
- AC-004：TICK-VALID，trust_prior。依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 记录的 2026-12-03 魅族 20 真机（`TestFormActivity`、`TestWebActivity` 与 Flyme 系统设置搜索框，纯鼠标 `-keyb/v/h` + 搜狗软键盘常开）实测证据；本轮代码修改修复阻塞项后建议复查受影响路径。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T07:37:33+08:00)

- round：2
- reviewed_at：2026-12-03T07:37:33+08:00

reviewed_scope: 076543e5a9d0afc4

### Findings

#### t044_code_f009 - 第 1 级直填聚焦点击失败回退至第 2 级时，复用过期 `target.point` 再次点击可能误点已弹出软键盘区域

- 严重度：important
- 锚点：AC-002（绝不盲点无关区域）与 spec「风险与回退」（软键盘顶起导致输入框位置上移，不得按软键盘弹出前的旧坐标误点）；行为缺陷：在同时配置 `nodeWriter` 与 `clipboardPaster` 的生产链路下，针对屏幕下半区非直填输入框（如网页输入框、底部聊天输入栏）调用 `dispatch(text, TextInputTarget(point, ensureFocusTap = true))` 时，第 1 级直填先点击 `target.point` 唤出软键盘并顶起输入框，回退至第 2 级后又按旧 `target.point` 再点一次，直接落点在已弹出的软键盘按键上导致误输杂字符或触发软键盘功能键。
- 位置：`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:172-175`、`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:210-218`、`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:98-115`
- 问题：Round 2 修复 `t044_code_f001` 时在 `tryDirectFill()` 内新增了 `pointer.tap(targetPoint.x, targetPoint.y)` 以确保目标框获焦，但 `dispatch()` 在 `tryDirectFill(text, target)` 返回 `false` 后，将未经更新的原 `target`（仍为 `ensureFocusTap = true` 且保留软键盘弹出前坐标 `target.point`）直接透传给 `tryMousePaste(text, target)`。当生产路由器同时装配 `nodeWriter` 与 `clipboardPaster`（如 `src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt:98-104`），面对屏幕下半区（例如 `y = 780`）的 WebView 或自绘输入框时：(1) `tryDirectFill()` 点击 `(500, 780)` 聚焦输入框，搜狗软键盘弹出占据屏幕下半区并将输入框顶起至 `(500, 380)`，随后因不支持 `ACTION_SET_TEXT` 返回 `false`；(2) `MouseMenuClipboardPaster.paste()` 写入剪贴板并交还焦点后，原输入框仍保持聚焦且软键盘处于弹出态，第 108-111 行却因 `target.ensureFocusTap == true` 再次无条件调用 `pointer.tap(preCheckAnchor.x, preCheckAnchor.y)`（即旧坐标 `(500, 780)`），实际点击落在软键盘区域内（产生杂字符、误触退格/完成/收起键盘），随后第 114 行才读取 `freshAnchor = inputAnchorProvider()`。该问题未被现有单测暴露是因为 `KeyboardlessTextRouterTest.kt` 中所有第 2 级用例均传入 `nodeWriter = null`（186、231、259 行），且真机 `TestWebActivity` 输入框位于屏幕上端（`y ≈ 268`）未与软键盘重叠。
- 建议：在 `tryDirectFill()` 中返回或记录是否已对 `target.point` 执行过聚焦点击；若第 1 级已执行过聚焦点击并回退第 2 级，则向 `tryMousePaste()` 传入 `target.copy(ensureFocusTap = false)`，让 `MouseMenuClipboardPaster.paste()` 在剪贴板交还焦点后直接通过 `inputAnchorProvider() ?: target.point` 读取最新聚焦框坐标执行长按，避免对软键盘弹出前的旧坐标重复点击。

### 结论

- 前轮 finding 复核（Round 1 共 8 条，全部核实已消除）：
    - `t044_code_f001`：已消除。`TextInputRouter.tryDirectFill()`（`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:210-224`）在执行 `writer.available()` / `write()` 前已核对 `isAlreadyFocusedAt()` 并在未聚焦或切框时先点击 `target.point` 等待聚焦稳定，切框与未聚焦原生框均走 `NODE_SET_TEXT` 且零剪贴板改写（但该修复引发了第 1 级回退第 2 级重复点击旧坐标的新回归，另记为 `t044_code_f009`）。
    - `t044_code_f002`：已消除。`findPasteMenuPoint()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:73-104`）已移除活跃应用窗口匹配及泛「剪贴板」标签，仅在非活跃应用浮窗（`PRIMARY_PASTE_LABELS`）与 IME 浮窗（`IME_PASTE_LABELS`）中严格匹配 `enabled && clickable && !editable` 节点。
    - `t044_code_f003`：已消除。`ChineseInputRouter._dispatch_segmented_ime()`（`scripts/chinese_input.py:275-285`）已在循环下发前先检查 `self.ascii_sender is None and any(seg.kind == "ascii" for seg in segments)`，失败时零半截落屏。
    - `t044_code_f004`：已消除。`AndroidClipboardWriter.writeAndReturnFocus()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:405-434`）对 `startActivity`/`await` 异常与超时统一清理 `PasteCallbackRegistry` 与 `TransientClipboardActivity` 静态表；`TransientClipboardActivity`（437-512 行）改为 `onResume` 150 ms 可取消延迟兜底、`onWindowFocusChanged(true)` 优先提交并在 `onDestroy` 移除回调，且 `stagedTexts.remove(requestId) == null` 时不再写入 `writeResults`。
    - `t044_code_f005`：已消除。`findSoftKeyboardKeyPoints()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:129-153`）移除大小写折叠 `lowerMap` 改为精确大小写匹配，并支持 `" "` 与 `SPACE_KEY_LABELS` 空格键匹配。
    - `t044_code_f006`：已消除。`MouseMenuClipboardPaster.paste()`（`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:99-100`）已在调用 `clipboardWriter.writeAndReturnFocus()` 前校验 `target.point ?: inputAnchorProvider()`，无锚点时立即返回 `NotPasted` 且零剪贴板污染。
    - `t044_code_f007`：已消除。`captureWindowSnapshots()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:238, 261-269`）提取 `isSelfOrParentClickable()` 并在 `finally` 中回收 `node.parent`。
    - `t044_code_f008`：已消除。`TextInputRouter.dispatch()`（CC = 9）与 `ChineseInputRouter.dispatch()`（CC = 13）均已拆出辅助方法并降至 CC < 15。
- 本轮新发现：1 条（important 1 条：`t044_code_f009`）
- 未进表的提示：
    - 文件过大提示（降级不进表）：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 共 512 行（本 task 净增 416 行，超实现源码 400 行建议拆分阈值，建议将窗口快照/匹配函数与 `TransientClipboardActivity` 拆分）；`tests/e2e/e2e_agent.py` 共 773 行（本 task 净增 21 行，超 600 行建议拆分阈值）。
    - 圈复杂度 ≥ 10 提示（不进表）：`ChineseInputRouter.dispatch()`（`scripts/chinese_input.py:226-251`，CC = 13）、`captureWindowSnapshots()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:219-259`，CC ≈ 12）、`BleHidDebugReceiver.onReceive()`（`src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt:30-178`，CC ≥ 15 但为 debug 调试命令分发入口）。
    - 七视角全扫确认：安全（无障碍配置确认未声明 `canPerformGestures`、`TransientClipboardActivity` `exported="false"`、Python 保持参数安全与包名围栏）、正确性（Round 1 f001–f006 均已修，新检出 f009 级联回退重复点击旧坐标回归）、契约/Breaking（接口与 `mock_hid_bridge.py`/`e2e_agent.py` 协同一致，`task.md` 未知契约清零）、性能/资源（Round 1 f004/f007 泄漏已清）、架构/可维护性（见文件与复杂度提示）、健壮性/可观测（`AndroidClipboardWriter` 异常路径已收敛，可在后续顺手补 `InterruptedException` 恢复线程中断标志）、文档/规格一致性（`standalone_voice_assistant.md`、`blueprint/*`、`d004`、`p036`、`handoff.md` 与当前实现一致）。
- 总体判断：Round 1 全部 8 条 finding 均已真修消除，但修复 `t044_code_f001` 时引入了 1 条新的 important 级联回退缺陷（`t044_code_f009`：第 1 级聚焦点击后回退第 2 级仍按软键盘弹出前的旧坐标重复点击），判 FAIL。
- 系统性 follow-up：无（端侧 `LocalAgentController` 与 `TextInputRouter` 生产总装已在 `t041` 规划覆盖）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `text_input_router.kt`、`android_text_sinks.kt`、`chinese_input.py`、`e2e_agent.py`、`mock_hid_bridge.py` 并重跑 `:app:testDebugUnitTest --rerun` 与 `pytest tests/unit/test_chinese_input.py tests/unit/test_e2e_agent.py`（81 passed），全链路零外设 `type`/`Ctrl+V` 键盘指令，第 1 级直填已支持先聚焦 `target.point` 再直填中英文与混合文本且零剪贴板改写。
- AC-002：TICK-VOID，re_verified。`findPasteMenuPoint()` 已收紧至非活跃浮窗与 IME 可点非编辑粘贴节点，但 `TextInputRouter.dispatch()` 在第 1 级执行聚焦点击并回退第 2 级时仍透传 `ensureFocusTap = true`（见 `t044_code_f009`），导致屏幕下半区非直填框被软键盘顶起后再次盲点旧坐标（落入软键盘区域），不满足 AC-002「绝不盲点无关区域」要求。
- AC-003：TICK-VALID，re_verified。核查 `text_input_router.kt`、`android_text_sinks.kt`（含严格大小写与空格键匹配）与 `vlm_protocol.kt` 并重跑 `:app:testDebugUnitTest --rerun` 及 Python 单测（81 passed），页面内建数字盘直点、短文本软键盘点击、超长/非短文本安全中止提示及页面/软键盘右下角动作键提交实现完整。
- AC-004：TICK-VALID，trust_prior。依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 记录的 2026-12-03 魅族 20 真机（`TestFormActivity`、`TestWebActivity` 及 Flyme 系统设置搜索框，纯鼠标 `-keyb/v/h` + 搜狗软键盘常开）实测证据；修复 `t044_code_f009` 后建议补核一次第 1 级回退第 2 级的非直填场景。

coverage = 3 / 4

verdict: FAIL

## Round 3 (2026-12-03T07:51:42+08:00)

- round：3
- reviewed_at：2026-12-03T07:51:42+08:00

reviewed_scope: e0dc742551db4000

### Findings

无（本轮未发现新的 critical / important / minor 问题）。

### 结论

- 前轮 finding 复核：
    - `t044_code_f009`：已消除。核查 `src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:172-186` 与 `211-227`：`tryDirectFill()` 返回 `Pair<Boolean, TextInputTarget>`，记录 `didFocusTap`；当第 1 级已点击 `target.point` 聚焦（可能已弹起软键盘并顶起输入框）但直填失败回退时，立即经 `writer.focusedInputCenter() ?: targetPoint` 刷新锚点并将 `ensureFocusTap = false` 随 `fallbackTarget` 透传给 `tryMousePaste()` 与 `trySoftKeyboard()`。由此 `MouseMenuClipboardPaster.paste()`（`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:98-119`）在写剪贴板并交还焦点后跳过对过期坐标的二次点击，直接通过 `inputAnchorProvider() ?: target.point` 读取最新聚焦框位置执行长按；若第 1 级因已聚焦（`isAlreadyFocusedAt()` 为真）而未点击，则仍保留原 `target` 正常走第 2 级聚焦与重读流程，无状态错位。
    - Round 1 其余 8 条 finding（`t044_code_f001`–`t044_code_f008`）在当前 diff 中均保持已消除状态，无回退。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件过大提示（降级不进表）：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt` 共 512 行（本 task 净增 416 行，达实现源码 400 行建议拆分阈值，建议后续按窗口快照/节点定位与瞬态剪贴板 Activity 拆分）；`tests/e2e/e2e_agent.py` 共 773 行（本 task 净增 21 行，超 600 行建议拆分阈值）。
    - 圈复杂度 ≥ 10 提示（不进表）：`TextInputRouter.tryDirectFill()`（`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:211-227`，CC ≈ 11）、`ChineseInputRouter.dispatch()`（`scripts/chinese_input.py:226-251`，CC = 13）、`captureWindowSnapshots()`（`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:219-259`，CC ≈ 12）、`BleHidDebugReceiver.onReceive()`（`src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt:30-178`，debug 调试命令分发入口）。
    - 七视角全扫确认：安全（`accessibility_service_config.xml` 未声明 `canPerformGestures`、`AndroidManifest.xml` 中 `TransientClipboardActivity` 为 `exported="false"`、Python 保持参数安全与包名围栏）、正确性（`t044_code_f009` 级联回退坐标复用已消除，四级降级与提交路由控制流完整）、契约/Breaking（端侧 `TextInputRouter` 与 `e2e_agent.py`/`chinese_input.py`/`mock_hid_bridge.py` 协同一致，`task.md` 未知契约清单已清零）、性能/资源（`AccessibilityNodeInfo` 与静态剪贴板表均无泄漏）、架构/可维护性（见文件与复杂度提示）、健壮性/可观测（错误诊断清晰，无吞错空 catch）、文档/规格一致性（`standalone_voice_assistant.md`、`docs/blueprint/*`、`d004`、`p036`、`docs/handoff.md` 与当前代码实现一致）。
- 总体判断：Round 2 阻塞缺陷 `t044_code_f009` 已彻底修复且未引入新问题，4 条 AC 全部复验成立，判 PASS。
- 系统性 follow-up：无（端侧 `LocalAgentController` 与 `TextInputRouter` 生产总装已在 `t041` 规划覆盖）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/input/text_input_router.kt`、`android_text_sinks.kt`、`scripts/chinese_input.py`、`tests/e2e/e2e_agent.py`、`tests/e2e/mock_hid_bridge.py` 并重跑 `:app:testDebugUnitTest --rerun` 与 `pytest tests/unit/test_chinese_input.py tests/unit/test_e2e_agent.py`（81 passed），全链路零外设 `type`/`Ctrl+V` 指令，第 1 级直填支持先聚焦目标框再直填中英文与混合文本且零剪贴板改写。
- AC-002：TICK-VALID，re_verified。核查 `text_input_router.kt:98-132,172-186,211-227` 与 `android_text_sinks.kt:73-104,405-512` 并重跑 `:app:testDebugUnitTest --rerun`，`findPasteMenuPoint()` 仅在非活跃应用浮窗与 IME 浮窗中匹配 `enabled && clickable && !editable` 粘贴节点，第 1 级聚焦失败回退第 2 级时刷新坐标且置 `ensureFocusTap = false` 不再重复点击旧坐标，长按前重读最新聚焦框位置，未出现粘贴菜单时明确降级或返回可诊断失败，绝不盲点。
- AC-003：TICK-VALID，re_verified。核查 `text_input_router.kt:178-209,244-278`、`android_text_sinks.kt:106-203`、`vlm_protocol.kt:48` 并重跑 `:app:testDebugUnitTest --rerun` 及 Python 单测（81 passed），页面内建数字盘直点、短文本精确大小写与空格软键盘点击、超长/非短文本安全中止提示及页面/软键盘右下角动作键提交逻辑完整。
- AC-004：TICK-VALID，trust_prior。依赖 `docs/findings/d004_meizu_floating_paste_menu_a11y_window.md` 与 `docs/tasks/t044_app_keyboardless_text_input/progress.md` 记录的 2026-12-03 魅族 20 真机（`TestFormActivity`、`TestWebActivity` 及 Flyme 系统设置搜索框，纯鼠标 `-keyb/v/h` + 搜狗软键盘常开）实测证据。

coverage = 3 / 4

verdict: PASS
