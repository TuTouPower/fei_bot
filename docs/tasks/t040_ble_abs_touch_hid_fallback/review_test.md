# Task review t040（reviewer_focus: 测试）

- task：`t040_ble_abs_touch_hid_fallback`
- spec：`docs/tasks/t040_ble_abs_touch_hid_fallback/task.md`
- diff_anchor：`0d6cf2e0e398dde664dba36a4b6164f3432470a7`
- target：`git diff 0d6cf2e0e398dde664dba36a4b6164f3432470a7`
- round：1
- reviewed_at：2026-12-03T05:59:13+08:00

reviewed_scope: 413c6bb82070f6ba

## Findings

### t040_test_f001 - 自动降级测试绕开触控报告未订阅的主机场景

- 严重度：important
- 锚点：AC-002
- 位置：`tests/unit/hid_session/session_cases.cpp:73`、`src/app/src/test/java/com/aifei/agent/executor/BleAbsFallbackExecutorTest.kt:110`、`src/firmware/hid_bridge/ble_hid.h:335`
- 问题：原生测试要求订阅 Touch 后才允许输入，随后在 Touch 已订阅的环境验相对模式。JVM transport 接受相对动作，覆盖手机端分支。使用同一原生 harness 模拟主机只订阅 Mouse 和 Consumer 时，`ble_mode rel` 返回 `ok`，但 `move 12 -8` 与 `click` 均返回 `err hid unavailable`。此状态下触控订阅门槛会阻断整个回退链。
- 建议：以 Mouse 与 Consumer 就绪、Touch 未订阅为起点，测试相对切换、鼠标移动与点击实际发报。保留触控模式订阅和安全释报测试。

### t040_test_f002 - 删除双模无线相对按住时的断链覆盖

- 严重度：important
- 锚点：三路径共享断链释放契约
- 位置：`tests/unit/hid_session/session_cases.cpp:137`、`tests/unit/test_hid_session_firmware.py:82`
- 问题：基线 `dual_mouse_only_no_keyboard_descriptor` 在无线相对模式按下左键后断连，验证释放状态并重连。新测试保留相对急停，删除按住后断连。新增无线触控断连、有线断连和相对按住时的 USB 插入各走不同条件，无法证明相对鼠标按住后断连再恢复的行为。
- 建议：恢复双模相对按住后断连的用例。记录 Mouse 报告，在重连后首个新动作前验证中立报告，并核实新移动未携带旧按键状态。

### t040_test_f003 - 越界后零发报断言未经过输入入口

- 严重度：important
- 锚点：AC-001
- 位置：`tests/unit/hid_session/session_cases.cpp:199`
- 问题：采集报告计数后只调用纯解析函数，再断言报告计数未变。即使 GATT 执行入口错误地将被拒请求提交给 HID，此计数断言也恒过。现有解析用例能验证拒绝语义，不能替代此处声称的无 HID 副作用检查。
- 建议：把实际超范围编号帧喂给已鉴权的 GATT 入口，断言拒绝回包及报告计数。若只测解析层，则去掉恒真计数断言，明确与既有 GATT 会话拒绝用例共同提供越界证据。

## 结论

- 改测方向复核：两项旧 descriptor 用例因报告结构新增而整体更换有依据。新套件保留了默认关闭键盘和 USB/BLE 动作检查，原无线相对按住断连断言及触控未订阅时的相对可用性需补回。
- 本轮新发现：3 条。
- 未进表的提示：按 Prompt 扫描跳过、独占、容差放宽、屏蔽异常、模拟副作用和 UI 赋值替代。新 Android 偏好用例驱动真实视图绑定和 SharedPreferences，传输替身用于协议边界。
- 总体判断：本轮独立复跑原生三组共 93 项，Android 三个相关测试类通过。额外原生复验复现自动降级阻断，越界零发报计数断言及相对断链回归需修补。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。原生宿主机验证触点按下抬起、长按时间、滑动报告和断链重连释报，现有真实 GATT 会话拒绝用例及 parser 复跑确认坐标边界。
- AC-002：TICK-VOID，re_verified。原生复验中 Touch 未订阅时相对切换获确认，随后移动和点击被拒。已通过的 JVM 分支与偏好测试无法消除此失败。
- AC-003：TICK-VALID，re_verified。原生场景实际切换模式并核对状态及按住释放，Android 路由测试验证离开绝对模式后相对归零。
- AC-004：TICK-VALID，trust_prior。采用前序真机原始回执 796、802 核对纯 BLE 原生触点、表单按键、画板和网页结果，并核对 `.scratch/t040_verify/web_swipe.log` 中网页按钮随双向滑动移动 397 px 后返回原位。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T06:18:23+08:00)

reviewed_scope: 83059d960c33e3da

- `t040_test_f001` 已消除。原生用例先让手机只订阅 Mouse 和 Consumer，再从 GATT 写入认证、切换相对模式、移动与按下指令。服务确认相对路由，发出左键报告，Touch 报告保持为零。Android 测试另覆盖枚举已知但触控订阅未就绪时继续走相对指针且不落盘误判。
- `t040_test_f002` 已消除。双模相对用例在报告已按下时断开，确认不可用，再在 Touch 未订阅下重连并核实恢复可用及释放状态，补回此前删减的独立相对断链场景。
- `t040_test_f003` 已消除。已认证 GATT 入口收到三类实际超界帧，进入固件处理循环，拒绝响应和 HID 报告计数均有断言。
- 本轮新发现：0 条。重新检查断言、跳过、输入替身及超时门槛。新增急停覆盖真实应用客户端、原生 GATT 控制入口及魅族 20 真机触控事件。
- 复审验证：独立复跑两组原生测试 59 项通过。完整项目日志记录 Python 445 项通过，Android 构建和测试门禁通过，模板契约 393 通过、1 跳过，真机 TestApp 回归 11 项通过。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。实际 GATT 越界帧无发报，原生验证点击、长按和滑动，触控长按中注入急停后及时收到中断与中立报告。
- AC-002：TICK-VALID，re_verified。原生复跑确认未订阅绝对触控仍可执行相对动作，核对 JVM 报告与断言确认自动和手动路径、有效模式复读及偏好持久化。
- AC-003：TICK-VALID，re_verified。原生复跑验证 USB 插拔、动作中途切换与派发前刷新路径，宿主机捕获新路径状态、HID 坐标及旧状态释放。
- AC-004：TICK-VALID，trust_prior。采用最终真机回执 `.scratch/t040_verify/device_recheck.log` 与 `.scratch/t040_verify/device_web_pass.log`，纯 BLE 原生触点、画板、表单、网页弹窗实际命中，网页滚动有 397 px 位移。

coverage = 3 / 4

verdict: PASS

## Round 3 (2026-12-03T06:29:02+08:00)

reviewed_scope: 87987b69e486c8bc

- `t040_test_f001`、`t040_test_f002`、`t040_test_f003` 复核仍已修复。宿主机保留未订阅 Touch 的相对按键报告、按住后断连再接入及 GATT 越界零发报三组检查。
- 新回归验证热插拔后的指令保护。原生 GATT 输入先执行无线相对移动，插入 USB 后提交原相对点击，核对拒绝回复及 USB 按下计数不增，再用匹配模式的坐标点击核对正向发报。Android 用例同时核对发出的模式约束和点击未落到 USB。
- 新回归验证急停后旧作业中止。Android 用例在指令进入队列后阻塞至急停结束，再确认只有 reset 上线。另一用例在相对归零两步之间急停，确认无后续移动及点击。
- 本轮新发现：0 条。四个新增回归有针对旧实现的失败回执。独立复跑原生两组测试 60 项通过，核对 Android 两个测试类 17 项实际执行通过。
- 最终验证证据：项目门禁记录 Python 446 项通过、Android 与构建检查通过、模板契约 393 项通过且 1 跳过。真机回归 11/11 通过，合一固件刷写校验通过。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。原生回归验证点按、长按、滑动、越界零发报、断链与实时急停。真机补验 5000 ms 长按被急停中断，原生触点从按下至抬起为 209 ms。
- AC-002：TICK-VALID，re_verified。查证原生与 Android 用例覆盖无触控订阅时相对路径真实发报，以及自动、手动选择与跨实例偏好持久化。
- AC-003：TICK-VALID，re_verified。原生回归实际接入 USB 后拒绝旧相对点击，正向绝对点击出报，Android 复核工作路径重新读取、守卫和相对位置重置。
- AC-004：TICK-VALID，trust_prior。采用最终固件和 APK 设备回执 `.scratch/t040_verify/device_round3.log`，核对纯 BLE 原生触点、自检、画板和表单命中、网页位移与实际弹窗出现及关闭。

coverage = 3 / 4

verdict: PASS
