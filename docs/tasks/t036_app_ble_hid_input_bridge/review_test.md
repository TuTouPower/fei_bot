# Task review t036（reviewer_focus: 测试）

- task：`t036_app_ble_hid_input_bridge`
- spec：`docs/tasks/t036_app_ble_hid_input_bridge/task.md`
- diff_anchor：`302e291e725b8edacd03cee2139cdbadd425a9d0`
- target：`git diff 302e291e725b8edacd03cee2139cdbadd425a9d0`
- round：1
- reviewed_at：2026-12-02T22:43:55+08:00

reviewed_scope: a577f835d64487d7

## Findings

本轮 0 条 finding。

## 结论

- 前轮 finding 复核：不适用（Round 1）。
- 改测方向复核：无。4 个测试文件均为 `new file mode 100644`，无既有测试被修改，不存在「让断言迁就当前实现」的改测。
- 本轮新发现：0 条。
- 未进表的提示：
    - `src/app/src/test/java/com/aifei/agent/executor/PointerExecutorTest.kt:64` 的相对移动断言用 `any { startsWith("move ") && != 归零指令 }`，配合 `:62`/`:63` 精确归零指令与 `:65` 精确 `click` 已构成有效证据，但可再加一条对分段步距的精确断言（可选覆盖扩展，minor）。
    - `emergency stop` 测试只断言 `reset` 下发，未断言 `pendingCount` 归零；队列清空的副作用可补一条公开属性断言（可选覆盖扩展，minor）。
    - `AndroidClipboardPaster` 的 `key ctrl+v` 下发与瞬态页退出后的焦点归还属 Android 框架行为，按测试策略归真机域（`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」）与 p036；JVM 侧仅覆盖路由决策，非缺口。
    - reviewer 环境无 Java Runtime、`task.py` 因 Python 3.14.7 < 3.15.2 不可用，未能重跑 `:app:testDebugUnitTest`；结论基于逐条查证测试源码断言与生产 API 路径，另核对 `src/app/build/test-results/testDebugUnitTest/` 下 4 份新增测试 XML（23 例，skipped/failures/errors 均为 0）作为辅助证据。
- 总体判断：AC-001~003 的 23 条新增 JVM 单测均通过公共 API 触达真实生产逻辑，仅对 ESP32 GATT 传输与 Android 文本 sink 等系统边界注入 fake，无恒真断言、弱化断言、删除/反转 expect、`.skip`/`.only`、`eslint-disable` 类静默、mock 被测逻辑或阈值掩盖；打勾真实。FAIL 仅由预期中的 `[deploy]` AC-004 保持未打勾（`TICK-VOID`）触发，与本轮测试质量无关。
- 系统性 follow-up：无。AC-004 真机补验已登记 `docs/pending/p036_app_ble_hid_device_verification.md`，属既有 pending 而非新增 follow-up。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`BleHidClientTest.kt:51` 错误 token 鉴权失败且 `!connected`；`:78` 传输失败后拒绝后续指令、重连触发 `reset`；`:102` 急停下发 `reset`；`:110` 重入调用被 maxPending 上限拒绝；`HidProtocolTest.kt:21` 指令编码与超限拦截。断言均为对生产 API 可观察输出，非恒真。
- AC-002：TICK-VALID，re_verified。`PointerExecutorTest.kt:51` 绝对模式精确断言 `tap 16384 8192`；`:58` 相对模式归零 + 分段 move + click；`:69` 未知模式零输入中止；`:81` 与 `:107` 步数/校准超限中止且含 `release`；`:134` 长按与滑动映射；`HidProtocolTest.kt:12` 坐标映射与钳位。
- AC-003：TICK-VALID，re_verified。`TextRouterTest.kt:31` ASCII 走 HID；`:51` 中文优先节点直填且剪贴板/HID 均未调用；`:63` 节点失败降级剪贴板；`:73` 混合文本分段路由；`:84` 无可用 sink 抛错。物理 `Ctrl+V` 与焦点归还在真机域，按测试策略不要求 JVM 覆盖。
- AC-004：TICK-VOID，trust_prior。`task.md` 中该 `[deploy]` AC 保持 `- [ ]`，真机被其他会话占用；`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」声明设备占用时不跑，`docs/pending/p036_app_ble_hid_device_verification.md` 已登记待补验；无真机实测证据，符合用户硬约束。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-02T22:48:46+08:00)

reviewed_scope: 22a7e7139d10b280

- 前轮 finding 复核：Round 1 为 0 finding，无项可复核。
- 改测方向复核：无。本轮相对 Round 1 只新增 1 条测试（`BleHidClientTest` 的 `idle disconnect then reconnect sends release reset`），既有测试与断言均未修改，不存在「让断言迁就当前实现」。
- 本轮新发现：0 条 finding。

### 新增用例与接线核实

- `src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:110` `idle disconnect then reconnect sends release reset`：`:113` 记录 `before = writes.size`，`:115` 调生产 `BleHidClient.onDisconnected()`，`:116` 断言 `!connected`，`:117` 断言断连当次零写入，`:120` 重连后断言写出 `reset`，`:121` 断言可继续发指令。逐行对照 `ble_hid_client.kt` 的 `markDisconnected()`（置 `authenticated=false` / `resetOnReconnect=true`）与 `connect()`（鉴权后优先 `send("reset")`），断言全部成立且真实触达生产状态迁移，非恒真、非 mock 掉被测逻辑。
- 独立复跑：`JAVA_HOME=...openjdk@17 ... ./src/gradlew -p src :app:testDebugUnitTest --console=plain --offline --rerun-tasks` → `BUILD SUCCESSFUL`（30 tasks executed）；`src/app/build/test-results/testDebugUnitTest/TEST-*.xml` 17 份套件合计 74 例，skipped / failures / errors 全为 0，新增用例在 `TEST-com.aifei.agent.bridge.BleHidClientTest.xml:8` 可见。
- `src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt` 的断连接线无 JVM 用例：边界归属可接受。`init` 中的 `transport.onDisconnected = { client.onDisconnected(); ... }` 除回调注册外无独立状态机；该回调触发的 `BleHidClient` 状态迁移已由上述新增用例直接覆盖。`BleGattTransport` 为 Android 框架绑定类（`BluetoothAdapter` / `BluetoothDevice` / `Context`），JVM 侧不可直接注入；测试策略明确「使用模拟 GATT 传输层」，GATT 回调送达本身归真机域与 p036。
- `android_text_sinks.kt` 的 `TransientClipboardActivity.onClosed`（焦点归还后下发 `key ctrl+v`）与 `ble_gatt_transport.kt` 的扫描/重连计时同属 Android 框架与系统边界，JVM 侧以 `FakeClipboardPaster` / `FakeTransport` 在接口边界替代，不另出覆盖缺口 finding。

### 未进表的提示

- `BleHidClientTest.kt:120` 用 `any { endsWith(" reset") }` 而非精确下标断言；可加一条「reset 为重连后首条指令」的精确断言（可选扩展，minor）。
- Round 1 列出的两条可选扩展（相对移动分段步距精确断言、急停 `pendingCount` 归零断言）仍适用，均不阻断。
- AC-004 为 `trust_prior`，占比 1/4 ≤ 30%，不触发强制抽查行；真机复验仍按 `docs/pending/p036_app_ble_hid_device_verification.md` 待设备空闲执行。

### 总体判断

AC-001~003 的测试覆盖与断言可信度在 Round 2 保持成立，新增空闲断连用例补足了重连释放复位的状态迁移证据；AC-004 依同仓 t035 既定处理，`TICK-VALID + trust_prior`，不再因未上真机触发 FAIL。

- 系统性 follow-up：无（AC-004 真机补验已登记 p036，非新增 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`BleHidClientTest.kt:51` 错误 token 鉴权失败且 `!connected`；`:78` 传输失败后拒绝后续指令、重连触发 `reset`；`:102` 急停下发 `reset`；`:110` 空闲断连零写入、重连后写出 `reset` 并可继续发指令；`:125` 重入调用被队列上限拒绝；`HidProtocolTest.kt:21` 指令编码与超限拦截。
- AC-002：TICK-VALID，re_verified。`PointerExecutorTest.kt:51` 绝对模式精确断言 `tap 16384 8192`；`:58` 相对模式归零 + 分段 move + click；`:69` 未知模式零输入中止；`:81` 与 `:107` 步数/校准超限中止且含 `release`；`:134` 长按与滑动映射；`HidProtocolTest.kt:12` 坐标映射与钳位。
- AC-003：TICK-VALID，re_verified。`TextRouterTest.kt:31` ASCII 走 HID；`:51` 中文优先节点直填且剪贴板/HID 均未调用；`:63` 节点失败降级剪贴板；`:73` 混合文本分段路由；`:84` 无可用 sink 抛错。物理 `Ctrl+V` 与焦点归还在 Android 框架/真机域，按测试策略不要求 JVM 覆盖。
- AC-004：TICK-VALID，trust_prior。`task.md:38` 已打勾，`:55`「交付与真机补验边界」明确勾选仅表示离线实现交付完成；`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」与 `docs/pending/p036_app_ble_hid_device_verification.md` 登记设备空闲后补验；按同仓 t035 `review_test.md:24` 既定处理，未上真机不构成 TICK-VOID。

coverage = 3 / 4

verdict: PASS

## Round 3 (2026-12-02T22:50:35+08:00)

reviewed_scope: ceda0a003509d5c6

- 前轮 finding 复核：Round 1、Round 2 均为 0 finding，无项可复核。
- 改测方向复核：无。本轮相对 Round 2 只新增 `PasteCallbackRegistryTest`，其余 5 个测试文件与全部既有断言未修改，不存在「让断言迁就当前实现」。
- 本轮新发现：0 条 finding。

### 新增用例核实

- `src/app/src/test/java/com/aifei/agent/input/PasteCallbackRegistryTest.kt:9` `callbacks are keyed by request id and do not overwrite each other`：`:10` 先 `fire(-1)` 验证无注册时不触发，`:11` 断言 `pendingCount()==0`；`:14`、`:15` 注册两个回调并拿回各自 id，`:16` 断言计数 2；`:18` fire 第一个后 `:19` 断言仅 `first` 被触发、`:20` 断言计数降到 1；`:22` fire 第二个后 `:23` 断言触发序列为 `first, second`、`:24` 断言计数归零。逐行对照 `paste_callback_registry.kt:13` `register`（`nextId.getAndIncrement` 后按 id 入表）与 `:18` `fire`（`remove(id)?.invoke()`），断言全部成立，真实触达生产逻辑，非恒真、非 mock 掉被测对象。
- `PasteCallbackRegistryTest.kt:28` `fired callback is removed and cannot fire twice`：`:30` 注册，`:31`/`:32` 对同一 id 连续 fire 两次，`:33` 断言回调只执行 1 次、`:34` 断言注册表为空。覆盖重复触发与清理，断言为精确值。
- 两例共用全局 `object` 状态但各自注册后全部 fire 清空，执行顺序无关，无跨例污染；无 `.skip` / `.only` / 恒真断言 / 弱化断言。
- 边界归属：`AndroidClipboardPaster.paste` 按请求号 `register` 并把 id 写入 Intent extra、`TransientClipboardActivity.onDestroy` 按 id `fire`，属 Android `Context` / `ClipboardManager` / `Activity` 生命周期胶水，JVM 侧不可直接注入；本次新增的纯逻辑（按 id 索引、不覆盖、触发即移除）已由上述用例直接覆盖，胶水部分仍归真机域与 p036，不出覆盖缺口 finding。
- 独立复跑：`JAVA_HOME=...openjdk@17 ... ./src/gradlew -p src :app:testDebugUnitTest --console=plain --offline --rerun-tasks` → `BUILD SUCCESSFUL`（30 tasks executed）；`src/app/build/test-results/testDebugUnitTest/TEST-*.xml` 18 份套件合计 76 例，skipped / failures / errors 全为 0，新增 2 例在 `TEST-com.aifei.agent.input.PasteCallbackRegistryTest.xml:4` 与 `:5` 可见。

### 未进表的提示

- 新增 registry 用例直接测纯逻辑对象，未从 `TextInputRouter.dispatch("中文中文")` 穿过 `AndroidClipboardPaster` 验证端到端两段粘贴顺序；受 Android 框架边界限制，属可选扩展，不阻断。
- Round 1/2 列出的三条可选扩展（相对移动分段步距精确断言、急停 `pendingCount` 归零断言、重连 `reset` 首条指令精确断言）仍适用，均不阻断。
- AC-004 为 `trust_prior`，占比 1/4 ≤ 30%，不触发强制抽查行；真机复验仍按 `docs/pending/p036_app_ble_hid_device_verification.md` 待设备空闲执行。

### 总体判断

AC-001~003 测试覆盖与断言可信度在 Round 3 保持成立，新增 registry 用例补足了多段中文连续粘贴回调互不覆盖与触发即移除的可验证证据；AC-004 依同仓 t035 既定处理为 `TICK-VALID + trust_prior`，测试轴无未解决 blocking finding。

- 系统性 follow-up：无（AC-004 真机补验已登记 p036，非新增 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`BleHidClientTest.kt:51` 错误 token 鉴权失败且 `!connected`；`:78` 传输失败后拒绝后续指令、重连触发 `reset`；`:102` 急停下发 `reset`；`:110` 空闲断连零写入、重连后写出 `reset` 并可继续发指令；`:125` 重入调用被队列上限拒绝；`HidProtocolTest.kt:21` 指令编码与超限拦截。
- AC-002：TICK-VALID，re_verified。`PointerExecutorTest.kt:51` 绝对模式精确断言 `tap 16384 8192`；`:58` 相对模式归零 + 分段 move + click；`:69` 未知模式零输入中止；`:81` 与 `:107` 步数/校准超限中止且含 `release`；`:134` 长按与滑动映射；`HidProtocolTest.kt:12` 坐标映射与钳位。
- AC-003：TICK-VALID，re_verified。`TextRouterTest.kt:31` ASCII 走 HID；`:51` 中文优先节点直填且剪贴板/HID 均未调用；`:63` 节点失败降级剪贴板；`:73` 混合文本分段路由；`:84` 无可用 sink 抛错；`PasteCallbackRegistryTest.kt:9` 与 `:28` 验证多段中文连续粘贴按 request id 注册/触发、互不覆盖且不重复执行。物理 `Ctrl+V` 与焦点归还在 Android 框架/真机域，按测试策略不要求 JVM 覆盖。
- AC-004：TICK-VALID，trust_prior。`task.md:38` 已打勾，`:55`「交付与真机补验边界」明确勾选仅表示离线实现交付完成；`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」与 `docs/pending/p036_app_ble_hid_device_verification.md` 登记设备空闲后补验；按同仓 t035 `review_test.md:24` 既定处理，未上真机不构成 TICK-VOID。

coverage = 3 / 4

verdict: PASS

## Round 4 (2026-12-02T22:53:02+08:00)

reviewed_scope: 2ff11b6b8f9ff4e2

- 前轮 finding 复核：Round 1~3 均为 0 finding，无项可复核。
- 改测方向复核：无。本轮相对 Round 3 只新增 `PasteSequenceTest`，其余 6 个测试文件与全部既有断言未修改，不存在「让断言迁就当前实现」。
- 本轮新发现：0 条 finding。

### 新增用例核实

- `src/app/src/test/java/com/aifei/agent/input/PasteSequenceTest.kt:9` `next clipboard write waits for previous paste completion`：`:12` 以构造参数注入 `start` 探针（记录 `write:$text` 并保存 `done`），`:17`/`:18` 连续提交两段中文，`:19` 断言此时只发生第一段写入、`:20` 断言待处理队列为 1；`:22` 触发第一段 `done` 后 `:23` 断言两段写入按顺序出现、`:24` 断言队列清空；`:26` 触发第二段 `done` 后 `:27` 断言写入列表不再变化。逐行对照 `paste_sequence.kt:10` `submit`（入队后仅首个启动 `drain`）、`:20` `removeFirstOrNull`、`:22` `active=false`、`:25` `start(text) { drain() }`，以及 `android_text_sinks.kt:64` `startPaste` 在 `:70` 回调末尾调 `done`，断言全部成立，真实触达生产串行化逻辑；`start` 探针只是被注入的 Android 剪贴板边界，非 mock 被测对象。
- 无恒真断言、弱化断言、`.skip`/`.only`；三处 `assertEquals` 均为精确值，且覆盖「第二段写入不得早于第一段粘贴完成回调」这一失败路径。
- 独立复跑：`JAVA_HOME=...openjdk@17 ... ./src/gradlew -p src :app:testDebugUnitTest --console=plain --offline --rerun-tasks` → `BUILD SUCCESSFUL`（30 tasks executed）；`src/app/build/test-results/testDebugUnitTest/TEST-*.xml` 19 份套件合计 77 例，skipped / failures / errors 全为 0，新增 1 例在 `TEST-com.aifei.agent.input.PasteSequenceTest.xml:4` 可见。
- 边界归属：`AndroidClipboardPaster` 经 `PasteSequence` 提交剪贴板写入、`TransientClipboardActivity.onDestroy` 经 `PasteCallbackRegistry.fire` 回调 `done`，涉及 `Context` / `ClipboardManager` / `Activity` 生命周期，JVM 侧不可直接注入；本轮新增的纯逻辑（队列串行、完成才推进）已由用例直接覆盖，胶水部分仍归真机域与 p036，不出覆盖缺口 finding。

### 未进表的提示

- `PasteSequenceTest` 未断言「两段都完成后再次 `submit` 能重新触发写入」（`active` 复位后的可复用性），属可选扩展，minor。
- Round 1~3 列出的可选扩展仍适用，均不阻断。
- AC-004 为 `trust_prior`，占比 1/4 ≤ 30%，不触发强制抽查行；真机复验仍按 `docs/pending/p036_app_ble_hid_device_verification.md` 待设备空闲执行。

### 总体判断

AC-001~003 测试覆盖与断言可信度在 Round 4 保持成立，新增串行化用例补足了全局剪贴板单槽位下多段中文连续粘贴的顺序证据；AC-004 依同仓 t035 既定处理为 `TICK-VALID + trust_prior`，测试轴无未解决 blocking finding。

- 系统性 follow-up：无（AC-004 真机补验已登记 p036，非新增 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`BleHidClientTest.kt:51` 错误 token 鉴权失败且 `!connected`；`:78` 传输失败后拒绝后续指令、重连触发 `reset`；`:102` 急停下发 `reset`；`:110` 空闲断连零写入、重连后写出 `reset` 并可继续发指令；`:125` 重入调用被队列上限拒绝；`HidProtocolTest.kt:21` 指令编码与超限拦截。
- AC-002：TICK-VALID，re_verified。`PointerExecutorTest.kt:51` 绝对模式精确断言 `tap 16384 8192`；`:58` 相对模式归零 + 分段 move + click；`:69` 未知模式零输入中止；`:81` 与 `:107` 步数/校准超限中止且含 `release`；`:134` 长按与滑动映射；`HidProtocolTest.kt:12` 坐标映射与钳位。
- AC-003：TICK-VALID，re_verified。`TextRouterTest.kt:31` ASCII 走 HID；`:51` 中文优先节点直填且剪贴板/HID 均未调用；`:63` 节点失败降级剪贴板；`:73` 混合文本分段路由；`:84` 无可用 sink 抛错；`PasteCallbackRegistryTest.kt:9` 与 `:28` 验证多段中文连续粘贴按 request id 注册/触发、互不覆盖且不重复执行；`PasteSequenceTest.kt:9` 验证全局剪贴板单槽位下第二段写入等待第一段粘贴完成回调。物理 `Ctrl+V` 与焦点归还在 Android 框架/真机域，按测试策略不要求 JVM 覆盖。
- AC-004：TICK-VALID，trust_prior。`task.md:38` 已打勾，`:55`「交付与真机补验边界」明确勾选仅表示离线实现交付完成；`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」与 `docs/pending/p036_app_ble_hid_device_verification.md` 登记设备空闲后补验；按同仓 t035 `review_test.md:24` 既定处理，未上真机不构成 TICK-VOID。

coverage = 3 / 4

verdict: PASS

## Round 5 (2026-12-02T22:55:33+08:00)

reviewed_scope: 1c4e88df544a6509

- 前轮 finding 复核：Round 1~4 测试轴均为 0 finding；code 轴 f008（非 ASCII 段之后的 ASCII 段被提前）本轮由「同步 paste + 全局顺序用例」修复，测试侧核实见下。
- 改测方向复核：无「迁就实现」改测。本轮删除 `PasteSequenceTest`（对应生产 `PasteSequence` 同轮移除）、新增 `TextRouterTest` 1 例；既有断言未就地把预期改成当前实现的输出。
- 本轮新发现：0 条 finding。

### 删除与新增用例核实

- 合法删除：`paste_sequence.kt` 与 `PasteSequenceTest.kt` 同轮移除。`android_text_sinks.kt:59` `paste` 改为 `:66` `CountDownLatch` + `:77` `await(PASTE_TIMEOUT_MS)` 同步等待 `:70` `done()` 回调，前段粘贴完成前 `paste()` 不返回，`TextInputRouter` 的逐段循环天然保持全局顺序；原「剪贴板段之间串行」的生产逻辑已不存在，其覆盖由同步契约与全局顺序用例取代，不属降低覆盖的删测试。
- `src/app/src/test/java/com/aifei/agent/input/TextRouterTest.kt:84` `mixed text keeps global order across hid and clipboard segments`：`:86` 匿名 `ClipboardPaster` 记录 `paste:$text`，`:93` `hid:$it` 记录 HID 段，`:94` 关闭节点直填以走兜底，`:97` 对原文「中a文」执行 `dispatch`，`:98` 精确断言事件序列 `["paste:中","hid:a","paste:文"]`。逐行对照 `text_input_router.kt:30-43` 的逐段循环（非 ASCII 段先 `clipboardPaster.paste`、ASCII 段 `hidSender`）与同步 `ClipboardPaster` 契约，断言成立且真实触达生产路由；直接覆盖 code 轴 f008 所述「非 ASCII 段之后 ASCII 段被提前」失败路径（旧用例「hi，你好」为 ASCII 在前，确实无法覆盖）。无恒真断言、弱化断言、`.skip`/`.only`。
- `PasteCallbackRegistry.cancel`（`paste_callback_registry.kt:23`）对应 `android_text_sinks.kt:78` 的超时分支，为单行 `callbacks.remove(requestId)`；触发需 3s 超时 + Android `Context`/`Activity` 生命周期，属框架边界，不单独出覆盖缺口 finding。
- 独立复跑：`JAVA_HOME=...openjdk@17 ... ./src/gradlew -p src :app:testDebugUnitTest --console=plain --offline --rerun-tasks` → `BUILD SUCCESSFUL`（30 tasks executed）；`src/app/build/test-results/testDebugUnitTest/TEST-*.xml` 18 份套件合计 77 例，skipped / failures / errors 全为 0；新用例在 `TEST-com.aifei.agent.input.TextRouterTest.xml:10` 可见，`TEST-*PasteSequenceTest*` 已不存在（与删除一致）。

### 未进表的提示

- `PasteCallbackRegistry.cancel` 可补纯 registry 级用例（取消后 `fire` 不触发、`pendingCount` 归零），属可选扩展，minor。
- Round 1~4 其余可选扩展仍适用，均不阻断。
- AC-004 为 `trust_prior`，占比 1/4 ≤ 30%，不触发强制抽查行；真机复验仍按 `docs/pending/p036_app_ble_hid_device_verification.md` 待设备空闲执行。

### 总体判断

AC-001~003 测试覆盖与断言可信度在最终轮保持成立；同步 paste 契约下的全局顺序用例直接覆盖 f008，删除的 `PasteSequenceTest` 随生产类移除而失去被测对象；AC-004 依同仓 t035 既定处理为 `TICK-VALID + trust_prior`，测试轴无未解决 blocking finding，达到 `review_limit=5` 的终态。

- 系统性 follow-up：无（AC-004 真机补验已登记 p036，非新增 follow-up）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`BleHidClientTest.kt:51` 错误 token 鉴权失败且 `!connected`；`:78` 传输失败后拒绝后续指令、重连触发 `reset`；`:102` 急停下发 `reset`；`:110` 空闲断连零写入、重连后写出 `reset` 并可继续发指令；`:125` 重入调用被队列上限拒绝；`HidProtocolTest.kt:21` 指令编码与超限拦截。
- AC-002：TICK-VALID，re_verified。`PointerExecutorTest.kt:51` 绝对模式精确断言 `tap 16384 8192`；`:58` 相对模式归零 + 分段 move + click；`:69` 未知模式零输入中止；`:81` 与 `:107` 步数/校准超限中止且含 `release`；`:134` 长按与滑动映射；`HidProtocolTest.kt:12` 坐标映射与钳位。
- AC-003：TICK-VALID，re_verified。`TextRouterTest.kt:31` ASCII 走 HID；`:51` 中文优先节点直填且剪贴板/HID 均未调用；`:63` 节点失败降级剪贴板；`:73` 混合文本分段路由；`:102` 无可用 sink 抛错；`:84` 新增全局顺序用例「中a文」断言 `["paste:中","hid:a","paste:文"]`，覆盖 f008；`PasteCallbackRegistryTest.kt:9` 与 `:28` 验证多段中文连续粘贴按 request id 注册/触发、互不覆盖且不重复执行。物理 `Ctrl+V` 与焦点归还在 Android 框架/真机域，按测试策略不要求 JVM 覆盖。
- AC-004：TICK-VALID，trust_prior。`task.md:38` 已打勾，`:55`「交付与真机补验边界」明确勾选仅表示离线实现交付完成；`docs/blueprint/testing.md`「BLE 桥接与中文输入真机验收」与 `docs/pending/p036_app_ble_hid_device_verification.md` 登记设备空闲后补验；按同仓 t035 `review_test.md:24` 既定处理，未上真机不构成 TICK-VOID。

coverage = 3 / 4

verdict: PASS
