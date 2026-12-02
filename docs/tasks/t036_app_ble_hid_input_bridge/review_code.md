# Task review t036（reviewer_focus: 代码）

- task：`t036_app_ble_hid_input_bridge`
- spec：`docs/tasks/t036_app_ble_hid_input_bridge/task.md`
- diff_anchor：`302e291e725b8edacd03cee2139cdbadd425a9d0`
- target：`git diff 302e291e725b8edacd03cee2139cdbadd425a9d0`
- round：1
- reviewed_at：2026-12-02T22:43:59+08:00

reviewed_scope: a577f835d64487d7

## Findings

### t036_code_f001 - GATT 断连回调未接至客户端，空闲断连重连不触发 reset 释放

- 严重度：important
- 锚点：AC-001（断连或超时后重连需触发释放复位）
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:83`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:99`、`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:88`
- 问题：`BleGattTransport` 暴露 `onDisconnected` 回调并在 `STATE_DISCONNECTED` 分支 `invoke()`，但全仓无任何代码给该字段赋值；`BleHidClient.onDisconnected()` 除声明外零调用。后果：ESP32 在空闲态（无在途 `send()`）断开时，`BleHidClient` 的 `authenticated` 仍为 true、`resetOnReconnect` 仍为 false、`pending` 未清、`disconnectCount` 未增。虽然 `connected` getter 会因 `transport.state()==DISCONNECTED` 拒绝后续指令，但重连后 `connect()` 只在 `resetOnReconnect==true` 时下发 `reset`，因此重连后不会发释放复位，违背 AC-001「重连后触发释放复位」。仅在断连恰好表现为 `send()` 抛非协议异常时才会经 `markDisconnected()` 间接触发，空闲断连路径完全缺失。
- 建议：在组装处补接线 `transport.onDisconnected = { client.onDisconnected() }`（或让 `BleHidClient` 直接构造时接收 transport 并注册），并新增一条「空闲态断连 → 重连 → 断言写出 `reset`」的用例覆盖该状态迁移。

### t036_code_f002 - 剪贴板粘贴在瞬态页关闭前即发 Ctrl+V，且缺上下文约定的焦点回补点击

- 严重度：minor
- 锚点：AC-003（通用粘贴路径：写入结束归还焦点、不遮挡原界面）+ 上下文区已批准决策「若节点直填不可用则补一次原坐标聚焦点击后再发物理 Ctrl+V」
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:44-48`
- 问题：`AndroidClipboardPaster.paste()` 先 `setPrimaryClip`，随后同步 `startActivity(TransientClipboardActivity)` 并立刻 `hidSender("key ctrl+v")`。`startActivity()` 异步提交事务，`TransientClipboardActivity.onCreate` 中的 `finish()` 尚未执行、原输入框焦点尚未交还时 Ctrl+V 已下发，粘贴目标窗口不确定。该路径正是「节点直填不可用」的回落分支，但代码未实现上下文区约定的「补一次原坐标聚焦点击」；焦点恢复时机按上下文区归口 p036 真机补验。
- 建议：把 `hidSender("key ctrl+v")` 移到瞬态页 `onDestroy`/焦点回补确认之后（如经回调驱动），或在无节点直填时按上下文区补一次原坐标聚焦点击再发物理 Ctrl+V；真机时序验证继续由 p036 承接。

### t036_code_f003 - startScan 无停止机制，BLE 扫描一旦启动无法终止

- 严重度：minor
- 锚点：范围「设备发现/绑定记忆」的资源释放边界
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:45-55`
- 问题：`BleDeviceDiscovery.startScan()` 调用 `scanner.startScan(...)` 后没有对应的 `stopScan()` 方法，也没有扫描超时或命中首台设备后自动停止的逻辑。调用方一旦发起发现，扫描持续运行，造成电量消耗且该类无法被安全复用。当前该类无生产调用点，故按 minor 计。
- 建议：返回可关闭的句柄或暴露 `stopScan()`，并在 `onFound` 命中目标后（或固定超时后）调用 `scanner.stopScan(callback)`。

### t036_code_f004 - editableNode 返回的 AccessibilityNodeInfo 未 recycle

- 严重度：minor
- 锚点：健壮性·资源释放（memory）
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:19-33`
- 问题：`AccessibilityNodeTextWriter.available()` 与 `write()` 各自调用 `editableNode()`，其中 `service.findFocus(...)` 返回的 `AccessibilityNodeInfo` 在使用后未 `recycle()`。Android 无障碍节点包装 native 对象，未回收会累积 native 内存占用；`available()` + `write()` 对同一节点还重复查询一次。
- 建议：`write()` 内取到节点后在使用完毕 `finally { node.recycle() }`；`available()` 改为不取节点或复用同一次查询结果。

## 结论

- 前轮 finding 复核：无（Round 1）
- 本轮新发现：4 条（1 important、3 minor）
- 未进表的提示：新增生产类（`BleHidClient` / `BleGattTransport` / `BleDeviceDiscovery` / `PointerExecutor` / `TextInputRouter` / `AndroidClipboardPaster` / `TransientClipboardActivity`）在 `src/app` 内仅被测试与 Manifest 引用，无任何生产调用点，运行链路尚未装配（heuristic，不 blocking，接线责任方应与 f001 一并明确）；文件过大未命中，最大新文件 `pointer_executor.kt` 201 行，均低于实现源码 400 行阈值；圈复杂度均未达 10，无提示项。
- 总体判断：f001 使已打勾的 AC-001 缺失关键状态迁移，AC-001 判 `TICK-VOID`，verdict FAIL；f002–f004 为 minor，须在 implementer 处置表登记。
- 系统性 follow-up：真机补验已有 `p036_app_ble_hid_device_verification`（覆盖 AC-004 与两项真机契约），无新增建议。
- 工具备注：`task.py review-status` 因本机 Python 3.14.7 < 工具要求 3.15.2 无法重算指纹，本报告 `reviewed_scope` 行按 prompt 给定值照抄；未发现 `??` 未跟踪交付文件，diff 包含全部新增文件。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。`grep -rn onDisconnected src/app/src` 确认 `ble_gatt_transport.kt:83` 字段从未被赋值、`ble_hid_client.kt:88` 零调用；空闲断连后重连不会执行 `reset`（f001）。
- AC-002：TICK-VALID，re_verified。`PointerExecutor.withMode` 按 `client.status()` 分发，`usb_abs` 经 `HidProtocol.axis` 直接映射，相对模式执行 `home()` + 分段 `moveAxis`/`moveDiagonal` + `click`/`press`/`release`，`sendMove` 设 `maxSteps` 上限、`calibrate` 设偏差上限，异常均走 `safeRelease()`。
- AC-003：TICK-VALID，re_verified。`TextInputRouter.dispatch` 按 ASCII 边界分段：ASCII 走 `hidSender`，中文优先 `NodeTextWriter.write`（`ACTION_SET_TEXT`），失败回落 `ClipboardPaster.paste`，无路径则抛异常；换行被拒。f002 为时序 minor，不推翻打勾。
- AC-004：TICK-VOID，trust_prior。task.md 未打勾（`- [ ]`）；用户硬约束真机（魅族 20 与 ESP32 板）被其他会话占用、本 task 禁上真机，已登记 p036，无真机实测证据。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-02T22:48:35+08:00)

reviewed_scope: 22a7e7139d10b280

前轮 finding 复核（逐条以 diff/代码核实，不采信实施方自称）：

- f001（important）：**已消除**。`ble_bridge_session.kt:20-23` 在 `init` 中给 `transport.onDisconnected` 赋值，回调内调用 `client.onDisconnected()`；`markDisconnected()` 置 `resetOnReconnect=true`，`autoReconnect()` 成功重连后经 `client.connect()` 下发 `reset`（`ble_bridge_session.kt:52`）。`BleHidClientTest` 新增 `idle disconnect then reconnect sends release reset`：调 `onDisconnected()` 后断言不写指令，`connect()` 后断言写出以 ` reset` 结尾。空闲断连→重连发 `reset` 路径成立。
- f002（minor）：**主体已消除，但修复引入 f005**。`android_text_sinks.kt:54-59` 把 `key ctrl+v` 移入 `TransientClipboardActivity.onClosed`，由 `onDestroy()`（`:74-75`）在焦点归还后触发，并提供可选 `focusClick` 钩子；Ctrl+V 早于瞬态页关闭的竞态已消除。
- f003（minor）：**已消除**。`ble_gatt_transport.kt:56-72` 新增 `stopScan()`，命中首台匹配设备即停，`scanHandler.postDelayed` 提供 10 秒超时，重复启动先 `stopScan()`。
- f004（minor）：**主体已消除，残留 f006**。`available()` / `write()` 取到节点后用后 `recycle()`（`:18`、`:33`），`write()` 用 `finally` 保证回收。

### Findings

### t036_code_f005 - 瞬态页全局 onClosed 回调致混合文本多段中文仅粘贴最后一段

- 严重度：important
- 锚点：AC-003（按字符集切换路径；中文走「瞬态焦点页写剪贴板 + HID 物理 Ctrl+V」通用粘贴）
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:53-60`、`:74-75`、`:80`
- 问题：`TransientClipboardActivity.onClosed` 是 `companion object` 全局单例，`AndroidClipboardPaster.paste()` 每次调用直接覆盖它。输入含两段及以上非 ASCII 且中间夹 ASCII 时（如「中a文」），`TextInputRouter.dispatch` 连续调用两次 `paste()`：第一段写剪贴板并启动 Activity A，第二段覆盖 `onClosed` 且把剪贴板改为第二段、启动 Activity B。A 的 `onDestroy()` 执行已指向第二段剪贴板内容，随后把 `onClosed` 置 null；B 的 `onDestroy()` 无回调可触发。结果只有最后一段中文被 Ctrl+V 上屏，前面中文段静默丢失。该缺陷由 f002 修复引入（Round 1 的同步 `hidSender("key ctrl+v")` 每段各自下发，不存在回调覆盖）。
- 建议：去除全局静态回调，改为每次 paste 携带独立一次性回调（如经 intent extra 传 token，paster 以 token→callback 登记/注销），并在上一次 `onClosed` 真正触发前串行化后续 paste，保证剪贴板内容与 Ctrl+V 一一对应。

### t036_code_f006 - editableNode 丢弃非可编辑节点时未 recycle

- 严重度：minor
- 锚点：健壮性·资源释放（memory）
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:37-40`
- 问题：`editableNode()` 中 `node.takeIf { it.isEditable }` 在节点不可编辑时返回 null，但 `findFocus()` 返回的 `AccessibilityNodeInfo` 未 `recycle()`。f004 的回收只覆盖最终返回节点，非可编辑分支仍泄漏 native 节点对象。
- 建议：改为 `if (node.isEditable) node else { node.recycle(); null }`。

## 结论

- 前轮 finding 复核：f001 已消除、f002 主体已消除（引入 f005）、f003 已消除、f004 主体已消除（残留 f006）。
- 本轮新发现：2 条（1 important、1 minor）
- 未进表的提示：`BleBridgeSession` 在 `src/app` 内仍无生产调用点（与 Round 1 同，运行链路装配归 t038）；`autoReconnect` 用裸 `Thread`、`reconnecting` 仅防并发不防陈旧断连回调再次触发，属启发式提示，未观察到具体坏结果，不进表；文件过大与圈复杂度均未命中。
- 总体判断：f005 使 AC-003 打勾语义不成立（混合中文段丢失），AC-003 判 `TICK-VOID`，verdict FAIL；f006 为 minor，须登记处置。
- 系统性 follow-up：真机补验已有 `p036_app_ble_hid_device_verification`，无新增。
- 工具备注：`python` 默认 3.14.7 不满足工具要求，改用 `/Users/karson/.local/share/mise/shims/python3.15`（3.15.2）执行 `task.py review-status` 成功；`reviewed_scope` 按 CLI 同一 `current_scope_fingerprint` 代码路径重算得 `22a7e7139d10b280`。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`ble_bridge_session.kt:20-23` 把 GATT 断连回调接至 `client.onDisconnected()`，`markDisconnected()` 置位后重连经 `client.connect()` 发 `reset`（`:52`）；新增 JVM 用例 `idle disconnect then reconnect sends release reset` 断言空闲断连→重连写出 `reset`。
- AC-002：TICK-VALID，re_verified。`PointerExecutor.withMode` 按 `client.status()` 分发，`usb_abs` 走 `HidProtocol.axis`，`ble_rel` 走 home + 分段 move + click/hold/swipe，步数/校准偏差设上限、异常 `safeRelease()`；本轮未改动。
- AC-003：TICK-VOID，re_verified。三层路由本身成立，但 f005 的真实 `AndroidClipboardPaster` 使用全局静态 `onClosed`，混合文本多段中文仅最后一段上屏，打勾语义不成立。
- AC-004：TICK-VALID，trust_prior。task.md 已打勾 `[x]` 且上下文区新增「交付与真机补验边界」：勾选仅表示离线实现交付完成；按同仓 t035 处理，依赖离线交付证据与 `p036` 登记，真机复验待设备空闲，无法独立复验。

coverage = 3 / 4

verdict: FAIL

## Round 3 (2026-12-02T22:51:28+08:00)

reviewed_scope: ceda0a003509d5c6

前轮 finding 复核（逐条以 diff/代码核实，不采信实施方自称）：

- f005（important）：**回调覆盖缺陷已消除，但用户可见症状残留为 f007**。`paste_callback_registry.kt:11-19` 改为按 request id 索引的一次性回调，`AndroidClipboardPaster.paste()`（`:54-58`）每次 `register` 拿到独立 id 并经 intent extra 传入，`TransientClipboardActivity.onDestroy()`（`:74-76`）按 id `fire` 并 `remove`，不会再出现「A 的 onDestroy 执行 B 的回调 / B 无回调」。新增 `PasteCallbackRegistryTest` 两例覆盖多回调不覆盖与只触发一次。但混合文本多段粘贴仍丢失前段，根因转为剪贴板内容与回调未按 request 配对，见 f007。
- f006（minor）：**已消除**。`editableNode()`（`:37-43`）在 `!node.isEditable` 分支先 `node.recycle()` 再返回 null，`available()` / `write()` 的回收路径保持。
- f001~f004 快速复核**未回归**：`ble_bridge_session.kt:20-23` 的断连接线与 `:52` 重连 `reset`、`ble_gatt_transport.kt:56-72` 的 `stopScan`/10 秒超时、`ble_hid_client.kt` 队列上限与急停、`pointer_executor.kt` 双模分发/上限/`safeRelease` 均与 Round 2 一致。

### Findings

### t036_code_f007 - 剪贴板内容未按 request id 配对，混合文本多段中文仍丢失前段并重复粘贴末段

- 严重度：important
- 锚点：AC-003（按字符集切换路径；中文走「瞬态焦点页写剪贴板 + HID 物理 Ctrl+V」通用粘贴）
- 位置：`src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:50-58`、`:73-76`；`src/app/src/main/java/com/aifei/agent/input/paste_callback_registry.kt:13-19`
- 问题：Round 2 的 f005 只修掉了回调覆盖，未修掉「剪贴板是全局单一槽位」这一根因。`AndroidClipboardPaster.paste()` 在注册回调时把文本写入全局剪贴板（`:53`），但 `PasteCallbackRegistry.register` 登记的闭包（`:54-56`）只捕获 `focusClick` 与 `hidSender`，不捕获对应文本，也不在 `fire` 时重写剪贴板。输入「中a文」时 `TextInputRouter.dispatch` 连续两次 `paste()`：第一次写剪贴板「中」并登记 id=1、启动 Activity A；第二次把剪贴板覆盖为「文」并登记 id=2、启动 Activity B。两次 `startActivity` 与两次 `setPrimaryClip` 都在 `dispatch()` 内同步完成，而 A/B 的 `onDestroy()` 由主线程 looper 在 `dispatch()` 返回后才执行，因此 `fire(1)` 与 `fire(2)` 触发的两次 `key ctrl+v` 读到的剪贴板内容都是「文」。结果上屏为「文文」而非「中文」——前段中文丢失、末段重复，f005 的用户可见症状仍在。
- 建议：把待粘贴文本随 request id 一起纳入 registry（如 `register(text) -> id`，`fire` 时先 `clipboard.setPrimaryClip(text)` 再发 Ctrl+V），或将连续非 ASCII 段合并为一次 paste； JVM 侧补一条「两段非 ASCII 中段夹 ASCII」的端到端用例断言 HID 键序与每段剪贴板文本一一对应。

## 结论

- 前轮 finding 复核：f005 回调覆盖已消除但残留 f007；f006 已消除；f001~f004 未回归。
- 本轮新发现：1 条（1 important、0 minor）
- 未进表的提示：`PasteCallbackRegistry` 中 `register` 后若 `startActivity` 抛出异常或 Activity 未走到 `onDestroy`，已登记回调会长期滞留（无超时清理），属边缘资源泄漏，未观察到可复现坏结果，仅提示；`BleBridgeSession` 仍无生产调用点（运行链路装配归 t038），与 Round 1/2 同；文件过大与圈复杂度均未命中。
- 验证：`JAVA_HOME=openjdk@17 ANDROID_HOME=android-commandlinetools ./src/gradlew -p src :app:testDebugUnitTest --offline` 返回 `BUILD SUCCESSFUL`（含新增 `PasteCallbackRegistryTest`），测试绿不构成 f007 的反向证据——现有用例只覆盖 registry 本身，未覆盖「多段 paste + 全局剪贴板」的组合。
- 总体判断：f007 仍使 AC-003 打勾语义不成立（混合中文段丢失/重复），AC-003 维持 `TICK-VOID`，verdict FAIL。
- 系统性 follow-up：真机补验已有 `p036_app_ble_hid_device_verification`，无新增。
- 工具备注：`python` 默认 3.14.7 不满足工具要求，改用 `/Users/karson/.local/share/mise/shims/python3.15`（3.15.2）执行 `task.py review-status`；`reviewed_scope` 按 CLI 同一 `current_scope_fingerprint` 代码路径重算得 `ceda0a003509d5c6`。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`ble_bridge_session.kt:20-23` 把 GATT 断连回调接至 `client.onDisconnected()`，重连经 `client.connect()` 发 `reset`（`:52`）；JVM 用例 `idle disconnect then reconnect sends release reset` 覆盖空闲断连→重连，本轮未回归。
- AC-002：TICK-VALID，re_verified。`PointerExecutor.withMode` 按 `client.status()` 分发，`usb_abs` 走 `HidProtocol.axis`，`ble_rel` 走 home + 分段 move + click/hold/swipe，步数/校准偏差设上限、异常 `safeRelease()`；本轮未改动。
- AC-003：TICK-VOID，re_verified。三层路由与 registry 回调配对本身成立，但 f007 的真实 `AndroidClipboardPaster` 把文本写进全局剪贴板而回调不携带文本，多段中文连续粘贴时前段丢失、末段重复，打勾语义不成立。
- AC-004：TICK-VALID，trust_prior。task.md 已打勾 `[x]` 且上下文区「交付与真机补验边界」限定勾选仅表示离线实现交付完成；按同仓 t035 处理，依赖离线交付证据与 `p036` 登记，真机复验待设备空闲，无法独立复验。

coverage = 3 / 4

verdict: FAIL

## Round 4 (2026-12-02T22:52:53+08:00)

reviewed_scope: 2ff11b6b8f9ff4e2

前轮 finding 复核（逐条以 diff/代码核实，不采信实施方自称）：

- f007（important）：**已消除**。`paste_sequence.kt:10-25` 用 `ArrayDeque` + `active` 串行化：`submit` 仅首段触发 `drain`，其余入队；`done()` 回调（由 `AndroidClipboardPaster.startPaste` 在 registry 回调末尾调用，`android_text_sinks.kt:67-70`）才取下一段。`startPaste`（`:64-75`）在每段真正开始时写剪贴板、登记该段回调、启动瞬态页。重放「中a文」：首段「中」写剪贴板并启动 Activity A；次段「文」入队不写剪贴板；A.onDestroy → `fire(1)` → Ctrl+V 上屏「中」→ `done()` → drain 才写剪贴板「文」并启动 B → B.onDestroy → Ctrl+V 上屏「文」。前段丢失、末段重复的症状消失，全局剪贴板单槽位与回调时序严格串行。新增 `PasteSequenceTest` 断言第二段写入发生在第一段 `done()` 之后。
- f001~f006 快速复核**未回归**：`ble_bridge_session.kt:20-23`断连接线与 `:52`重连 `reset`、`ble_gatt_transport.kt:56-72` `stopScan`/10 秒超时、`ble_hid_client.kt`队列上限与急停、`pointer_executor.kt`双模分发/上限/`safeRelease`、`editableNode()`非可编辑分支 `recycle()`、`PasteCallbackRegistry`按 id 索引并 `remove`，均与 Round 3 一致。

### Findings

### t036_code_f008 - 非 ASCII 段之后的 ASCII 段先于前段粘贴下发，混合文本顺序错乱

- 严重度：important
- 锚点：AC-003（按字符集自动切换路径后的文本输入正确性）
- 位置：`src/app/src/main/java/com/aifei/agent/input/text_input_router.kt:32-35`、`:41-43`；`src/app/src/main/java/com/aifei/agent/input/paste_sequence.kt:10-25`
- 问题：`PasteSequence` 只串行化「剪贴板段之间」，未串行化剪贴板段与 HID 段。`TextInputRouter.dispatch` 对 ASCII 段同步调用 `hidSender(segment.text)`（`:33`），对非 ASCII 段只做 `clipboardPaster.paste()` 入队（`:41`），实际粘贴要等瞬态页 `onDestroy` 才异步发生。输入「中a文」的执行序为：`paste("中")` 写剪贴板并启动 Activity A → `hidSender("a")` 立即下发 → `paste("文")` 入队；随后 A.onDestroy 才发 Ctrl+V 上屏「中」，B.onDestroy 上屏「文」。最终上屏为「a中文」而非「中a文」，非 ASCII 段之后的 ASCII 段被提前。且 `hidSender("a")` 下发时 Activity A 可能已取得焦点，该 ASCII 段可能打进 1px 瞬态页而丢失。现有 `TextRouterTest` 的 mixed 用例是「hi，你好」（ASCII 在前），无法覆盖该顺序缺陷。
- 建议：让 `TextInputRouter` 的全部段都经同一条有序队列下发——ASCII 段也作为 `PasteSequence` 的一种任务（或在 `hidSender` 前先 `await` 当前 paste 序列 drain 完成），保证 HID 键入与剪贴板粘贴严格按原文顺序；并补一条「中a文」端到端用例断言 HID 与粘贴的事件顺序。

## 结论

- 前轮 finding 复核：f007 已消除（前段丢失/末段重复症状消失，剪贴板与回调严格串行）；f001~f006 未回归。
- 本轮新发现：1 条（1 important、0 minor）
- 未进表的提示：`PasteSequence` 的 `pending`/`active` 非线程安全（普通 `ArrayDeque` + 裸 Boolean），若 `submit` 被并发调用可能双 drain，当前 `dispatch` 单线程调用，未观察到坏结果；`startPaste` 中 `context.startActivity` 抛异常时 `active` 停留 true、后续粘贴永久滞留队列，属边缘健壮性风险；`BleBridgeSession` 仍无生产调用点（运行链路装配归 t038）；文件过大与圈复杂度均未命中。
- 验证：`JAVA_HOME=openjdk@17 ANDROID_HOME=android-commandlinetools ./src/gradlew -p src :app:testDebugUnitTest --offline` 返回 `BUILD SUCCESSFUL`（含 `PasteSequenceTest`）。测试绿不构成 f008 反向证据——新增用例只覆盖 paste 之间的串行，未覆盖 paste 与 HID 段之间的顺序。
- 总体判断：f008 使混合文本输入顺序错乱，AC-003 判 `TICK-VOID`，verdict FAIL。
- 系统性 follow-up：真机补验已有 `p036_app_ble_hid_device_verification`，无新增。
- 工具备注：`python` 默认 3.14.7 不满足工具要求，改用 `/Users/karson/.local/share/mise/shims/python3.15`（3.15.2）执行 `task.py review-status`；`reviewed_scope` 按 CLI 同一 `current_scope_fingerprint` 代码路径重算得 `2ff11b6b8f9ff4e2`。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`ble_bridge_session.kt:20-23` 把 GATT 断连回调接至 `client.onDisconnected()`，重连经 `client.connect()` 发 `reset`（`:52`）；JVM 用例 `idle disconnect then reconnect sends release reset` 覆盖空闲断连→重连，本轮未回归。
- AC-002：TICK-VALID，re_verified。`PointerExecutor.withMode` 按 `client.status()` 分发，`usb_abs` 走 `HidProtocol.axis`，`ble_rel` 走 home + 分段 move + click/hold/swipe，步数/校准偏差设上限、异常 `safeRelease()`；本轮未改动。
- AC-003：TICK-VOID，re_verified。`PasteSequence` 消除了 paste 之间的剪贴板竞争，但 f008 的 ASCII 段同步下发先于前段异步粘贴，混合文本「中a文」上屏为「a中文」，打勾语义不成立。
- AC-004：TICK-VALID，trust_prior。task.md 已打勾 `[x]` 且上下文区「交付与真机补验边界」限定勾选仅表示离线实现交付完成；按同仓 t035 处理，依赖离线交付证据与 `p036` 登记，真机复验待设备空闲，无法独立复验。

coverage = 3 / 4

verdict: FAIL

## Round 5 (2026-12-02T22:55:18+08:00)

reviewed_scope: 1c4e88df544a6509

前轮 finding 复核（逐条以 diff/代码核实，不采信实施方自称）：

- f008（important）：**已消除**。`AndroidClipboardPaster.paste()`（android_text_sinks.kt:59-82）改为同步边界：`check(Looper.myLooper() != Looper.getMainLooper())` 防主线程死锁；`PasteCallbackRegistry.register` 登记按 requestId 索引的一次性回调（`:67-71`），回调内先 `focusClick`、再 `hidSender("key ctrl+v")`、最后 `completed.countDown()`；`:72` 写剪贴板、`:76` 启动瞬态页、`:77` `await(3s)`，超时则 `cancel(requestId)` 返回 false。`fire` 由 `TransientClipboardActivity.onDestroy` 按 intent extra 的 requestId 触发，因此 Ctrl+V 在 `paste()` 返回前已下发。重放「中a文」：`paste("中")` 阻塞至「中」上屏后返回 → `hidSender("a")` → `paste("文")` 阻塞至「文」上屏后返回，全局顺序为 `paste:中 → hid:a → paste:文`，ASCII 段不再早于前段中文粘贴。三段均串行，全局剪贴板单槽位无并发覆盖。新增 `TextRouterTest.mixed text keeps global order across hid and clipboard segments` 直接断言该顺序。
- f001~f007 **未回归**：`ble_bridge_session.kt:20-23` 断连接线与 `:52` 重连 `reset`、`ble_gatt_transport.kt:56-72` `stopScan`/10 秒超时、`ble_hid_client.kt` 队列上限与急停、`pointer_executor.kt` 双模分发/上限/`safeRelease`、`editableNode()` 非可编辑分支 `recycle()`（f004/f006）、`PasteCallbackRegistry` 按 id 索引且 `fire` 后 `remove`（f005）、每段 paste 在自身同步区间内写剪贴板（f007），均保持；`paste_sequence.kt` 已从交付中删除，无残留引用。

### Findings

本轮 0 条 finding。

## 结论

- 前轮 finding 复核：f008 已消除；f001~f007 未回归。累计 8 条 finding（f001~f008）全部消除。
- 本轮新发现：0 条
- 未进表的提示：`paste()` 的 registry 回调在 `TransientClipboardActivity.onDestroy`（主线程）内调用 `hidSender("key ctrl+v")`，若其底层 `client.send()` 走 GATT 阻塞等待，最坏情况可能占用主线程，属主线程 IO 健壮性提示；`paste()` 要求后台线程调用（`check` 断言），该约束由接口实现侧保证，当前无生产调用点（运行链路装配归 t038），两者均为集成约束提示，未观察到可复现坏结果，不进表；文件过大与圈复杂度均未命中。
- 验证：`JAVA_HOME=openjdk@17 ANDROID_HOME=android-commandlinetools ./src/gradlew -p src :app:testDebugUnitTest --offline` 返回 `BUILD SUCCESSFUL`，含新增全局顺序用例。
- 总体判断：无未解决 critical / important，全部 AC 均为 `TICK-VALID`，verdict PASS。
- 系统性 follow-up：真机补验已有 `p036_app_ble_hid_device_verification`，无新增。
- 工具备注：`python` 默认 3.14.7 不满足工具要求，改用 `/Users/karson/.local/share/mise/shims/python3.15`（3.15.2）执行 `task.py review-status`；`reviewed_scope` 按 CLI 同一 `current_scope_fingerprint` 代码路径重算得 `1c4e88df544a6509`。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`ble_bridge_session.kt:20-23` 把 GATT 断连回调接至 `client.onDisconnected()`，重连经 `client.connect()` 发 `reset`（`:52`）；JVM 用例 `idle disconnect then reconnect sends release reset` 覆盖空闲断连→重连，五轮未回归。
- AC-002：TICK-VALID，re_verified。`PointerExecutor.withMode` 按 `client.status()` 分发，`usb_abs` 走 `HidProtocol.axis`，`ble_rel` 走 home + 分段 move + click/hold/swipe，步数/校准偏差设上限、异常 `safeRelease()`；五轮未改动。
- AC-003：TICK-VALID，re_verified。`TextInputRouter.dispatch` 三段路由按序推进；`AndroidClipboardPaster.paste()` 以 `CountDownLatch` 把每次粘贴变为同步边界，回调在返回前完成 Ctrl+V，消除 f005 回调覆盖、f007 剪贴板竞争与 f008 跨段乱序；新增用例断言「中a文」全局顺序 `paste:中 → hid:a → paste:文`。
- AC-004：TICK-VALID，trust_prior。task.md 已打勾 `[x]` 且上下文区「交付与真机补验边界」限定勾选仅表示离线实现交付完成；按同仓 t035 处理，依赖离线交付证据与 `p036` 登记，真机复验待设备空闲，无法独立复验。

coverage = 3 / 4

verdict: PASS
