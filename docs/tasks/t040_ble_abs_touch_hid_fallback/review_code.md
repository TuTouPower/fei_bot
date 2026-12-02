# Task review t040（reviewer_focus: 代码）

- task：`t040_ble_abs_touch_hid_fallback`
- spec：`docs/tasks/t040_ble_abs_touch_hid_fallback/task.md`
- diff_anchor：`0d6cf2e0e398dde664dba36a4b6164f3432470a7`
- target：`git diff 0d6cf2e0e398dde664dba36a4b6164f3432470a7`
- round：1
- reviewed_at：2026-12-03T05:59:10+08:00

reviewed_scope: 413c6bb82070f6ba

## Findings

### t040_code_f001 - 触控未订阅时，相对鼠标也无法执行

- 严重度：important
- 锚点：AC-002。不支持无线绝对触控的手机需要仍可使用蓝牙相对鼠标。
- 位置：`src/firmware/hid_bridge/ble_hid.h:260`、`src/firmware/hid_bridge/ble_hid.h:335`、`src/firmware/hid_bridge/hid_bridge.ino:199`、`src/firmware/hid_bridge/hid_bridge.ino:692`
- 问题：当手机订阅 Mouse 和 Consumer，却未订阅 Touch 时，`canRelease()` 和 `ready()` 均为 false，`release()` 也因 Touch 缺少订阅无法完成。App 探测失败后发送 `ble_mode rel` 会收到 ok，首个 `move` 却被 `hidReady()` 拒绝并返回 `err hid unavailable`。即使同连接上仍有鼠标订阅，Touch 订阅取消后也无法通过该就绪条件重新发送鼠标释放。
- 建议：独立核对基础鼠标链路与 Touch 就绪。允许仅订阅原有报告的连接完成鼠标释放和相对动作，Touch 订阅就绪且已中和后才允许绝对触控。覆盖部分报告订阅场景。

### t040_code_f002 - 默认蓝牙绝对模式让相对移动与按键分属两个输入设备

- 严重度：important
- 锚点：行为缺陷。现有 BLE 协议支持在鼠标按住时相对移动。
- 位置：`src/firmware/hid_bridge/dual_hid.h:46`、`src/firmware/hid_bridge/dual_hid.h:54`、`src/firmware/hid_bridge/hid_bridge.ino:524`、`src/firmware/hid_bridge/README.md:92`
- 问题：默认 `ble_abs` 下，`flick 100 0` 的按下与抬起走 Touch，位移走 Mouse。其回复为 ok，手机收到上一个绝对坐标处的原地触碰及未按住按钮的鼠标位移，板刚启动时绝对坐标为 (0, 0)。`move` 后执行 `click` 同样可能在光标之外触发点击。
- 建议：明确 BLE 原始相对动作与带坐标的触控动作各用哪类报告，保证 `flick` 和相对动作序列的按键与位移来自同一设备，并核对支持的 `abs` 搭配按键语义。

### t040_code_f003 - 插线窗口内状态与实际报告路径可分叉

- 严重度：important
- 锚点：AC-003。USB/BLE 热切换时绝对动作不得落到未校准相对光标。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:365`、`src/firmware/hid_bridge/hid_bridge.ino:404`、`src/firmware/hid_bridge/hid_bridge.ino:964`、`src/firmware/hid_bridge/hid_bridge.ino:990`、`src/firmware/hid_bridge/dual_hid.h:36`
- 问题：`loop()` 在取 GATT 帧之前只更新一次 `DualMouse` 路径，但状态、就绪和绝对指令门控各自重新读取 USB 挂载位。若取帧过程中插入 USB，留在 `ble_rel` 的对象可在门控已认定 `usb_abs` 时执行 `tap`。坐标更新在相对后端为空操作，随后却照常在相对光标位置按下和释放。反向切换以及长手势执行期间也缺少对原执行路径的持续检查。
- 建议：每条命令在进入前应用同一条已同步路径到报告后端与门控。长手势执行期间检查该执行路径是否仍可用，失效立即中止并释放。对跨多条命令的相对回退动作验证切换时会停下或重新定位。

### t040_code_f004 - 进行中的蓝牙触控手势阻塞急停

- 严重度：important
- 锚点：AC-001。急停需要立即释放按下状态。
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:385`、`src/firmware/hid_bridge/hid_bridge.ino:454`、`src/firmware/hid_bridge/hid_bridge.ino:990`、`src/firmware/hid_bridge/gatt_control.h:43`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:226`
- 问题：在 BLE 上执行合法的 `hold 12000 12000 5000`，已鉴权会话后续收到 `reset` 也只能排队。运行中的 `waitWhileControlling()` 只检查链路与 HID 可用性，直到长按自然结束才继续出队，触控可继续按住近 5 秒。Android 同一传输的同步写入等待还会令急停延后进入固件。
- 建议：让 BLE 长按与滑动可被已鉴权的复位中断，并验证手机控制链路能在等候手势时传递急停。增加手势期间注入复位，断言其在正常时长结束前发送抬起报告。

### t040_code_f005 - 已处于相对模式时仍反复丢弃光标位置

- 严重度：minor
- 锚点：行为缺陷。连续相对动作失去原有步进记忆。
- 位置：`src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt:175`、`src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt:200`
- 问题：选择强制相对或已缓存不兼容时，`switchToBleRel()` 每个动作都清除光标位置，已经在 `BLE_REL` 也会重新执行两次归零移动。按默认步距和节奏，每次多约 332 ms，光标也会先跳回左上角。
- 建议：只在实际模式或链路变化时失效光标记忆。同一路径的后续动作继续使用已定位状态。

## 结论

- 本轮新发现：5 条（4 条 important，1 条 minor）。
- 未进表的提示：`hid_bridge.ino` 1073 行，`ble_hid.h` 460 行。安全与协议审查覆盖已配对加密会话、现有 hello 边界、报告分发以及仅 debug 广播，未见新增手势权限。
- 总体判断：魅族 20 的正常蓝牙绝对触控完成实机验收。相对回退、切换一致性及急停仍有可观察缺陷。
- 系统性 follow-up：`t041` 负责生产入口装配，本次复核聚焦已交付指针执行器及固件行为。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。复核坐标校验和触控报告路径，确认运行中长按会阻塞复位出队，见 t040_code_f004。
- AC-002：TICK-VOID，re_verified。复核已缓存降级到首个相对动作的整条链路，发现 Touch 未订阅仍会阻断鼠标，见 t040_code_f001。
- AC-003：TICK-VOID，re_verified。复核 GATT 取帧循环和后端状态，确认 USB 挂载位可在命令门控与后端选路之间产生分叉，见 t040_code_f003。
- AC-004：TICK-VALID，trust_prior。Neon 实机回执 796、802 显示纯 BLE 直驱 TOUCHSCREEN/FINGER、三处直点、水平划线、画板和表单命中及 WebView 弹窗，网页复验日志另记录双向滚动导致按钮 Y 轴位置从 448 到 845 再回到 448。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-03T06:18:11+08:00)

reviewed_scope: 83059d960c33e3da

### t040_code_f006 - 急停前已接纳的动作可在急停完成后进入发送路径

- 严重度：important
- 锚点：AC-001。急停释放后，先前待发动作不能重新按下鼠标。
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:62`、`src/app/src/main/java/com/aifei/agent/bridge/ble_hid_client.kt:102`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:250`、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:301`
- 问题：线程 A 接纳 `press` 并分配请求 ID，释放客户端状态锁后在调用 `transport.write()` 前暂停。线程 B 清空待发、增加传输 epoch、收到急停成功回复并返回。A 随后进入传输，读取到急停后的新 epoch，旧请求仍会通过写入检查并重新按住鼠标。
- 建议：在客户端接纳请求时固定发送代次，将代次传到 ATT 发出前的检验点。补充在接纳和送达之间插入完整急停的并发用例。

## 结论

- 前轮 finding 复核：
    - t040_code_f001 已消除。Mouse/Consumer 就绪与 Touch 订阅分开，基础报告可独立中和与启用。
    - t040_code_f002 已消除。相对移动、按下和释放均走同一鼠标报告。带坐标的手势显式使用触控按下与抬起。
    - t040_code_f003 修不彻底。固件每帧刷新并在单条长手势中核对路由，原帧内分叉已修。App 相对手势依然由多条普通命令组成。若最后一条定位移动回复后插入 USB，下一帧 `click` 或 `press` 会直接在 USB 指针原位置执行，未验证相对定位仍属当前路径。见 `src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt:49`、`src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt:58`、`src/firmware/hid_bridge/hid_bridge.ino:657` 与 `src/firmware/hid_bridge/hid_bridge.ino:890`。建议让相对动作帧携带预期路径，由固件在发报告前核对。
    - t040_code_f004 已消除。ATT 写入锁在确认后释放，仍等待手势应答时可发出急停。固件鉴权复位可中断正在执行的手势。真机 5000 ms 长按被中断，按下至抬起 204 ms。
    - t040_code_f005 已消除。同一路径且连接未变化时保留相对光标记忆。
- 本轮新发现：1 条 important。
- 未进表的提示：`hid_bridge.ino` 1123 行，`ble_hid.h` 469 行。新增急停走原加密所有者链路及会话解析，未见新增无障碍手势权限。
- 总体判断：部分订阅下的鼠标回退与已发出手势的急停成立，跨帧切换可能误点，急停前已接纳的动作仍可能在复位后发出。
- 系统性 follow-up：`t041` 负责独立助手生产入口装配。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。正常触控与进行中手势的急停已有实机证据，复核客户端接纳与传输写入的边界发现待发动作有机会跨越急停，见 t040_code_f006。
- AC-002：TICK-VALID，re_verified。复核基础报告独立启用、Touch 未订阅时回报相对模式、App 探测与手动降级、持久化及同路径相对步进。
- AC-003：TICK-VOID，re_verified。单帧分发和长手势热切换已修，App 多帧相对定位完成后插线仍可把下一条按下动作送往未定位的 USB，见 t040_code_f003。
- AC-004：TICK-VALID，trust_prior。最终固件和 APK 的 device_recheck 记录无线三处直点、长按、Y 漂移 0.00 px 的水平划动、画板画线清空与表单命中，device_web_pass 证实真实网页弹窗、无线点按关闭及网页按钮随滑动移动 397 px。

coverage = 3 / 4

verdict: FAIL

## Round 3 (2026-12-03T06:29:22+08:00)

reviewed_scope: 87987b69e486c8bc

## 结论

- 前轮 finding 复核：
    - t040_code_f001 保持已修。相对模式可独立启用鼠标与功能键，Touch 订阅仅影响绝对触控。
    - t040_code_f002 保持已修。相对位移与鼠标按钮同路径，带定位坐标的手势单独发送触控按下和抬起。
    - t040_code_f003 已消除。App 在支持此能力的固件上为多帧定位、点击、按下、释放都写入同一个预期路径。固件在每帧刷新路径后核对，路径不符时拒绝分发该指令。旧固件保留旧协议兼容。主机测试覆盖相对定位后插线，魅族 20 复验路径不符的绝对命令也未产生触控事件。
    - t040_code_f004 保持已修。同一 GATT 传输可在手势应答前发送急停，固件在原鉴权会话内停止动作并释放。当前固件与 APK 实测 5000 ms 长按急停，急停调用在 67 ms 内应答，触摸从按下到抬起 209 ms。
    - t040_code_f005 保持已修。相对模式后续动作复用光标记忆，模式或连接变化才重新定位。
    - t040_code_f006 已消除。急停清空待发身份后，之前接纳的命令在 ATT 锁内重新核验身份，旧身份无法发出。组合手势以起始停止代次约束后续命令，跨过休眠恢复也不会继续发出原手势动作。
- 本轮新发现：0 条。
- 未进表的提示：`hid_bridge.ino` 1129 行，`ble_hid.h` 469 行。复核范围包括路径预期值校验、加密会话鉴权、断链与迟到请求处理、报告分发、协议兼容与资源使用，新增路径未申请无障碍手势权限。
- 总体判断：相对回退、USB/BLE 路径一致性和急停均达到契约，最终实机证据覆盖魅族 20 靶场验收。
- 系统性 follow-up：`t041` 负责独立助手生产入口装配。执行器当前由单个工作线程依次调用，接入新入口后仍应保证同一执行器每次只有一个手势在途，急停可独立发起。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。复核边界校验、报告序列、断链释放、进行中手势可被复位中断，以及旧待发身份和组合手势代次检查。
- AC-002：TICK-VALID，re_verified。复核自动探测、偏好持久化、手动模式切换和 Touch 未订阅时相对动作仍可分发。
- AC-003：TICK-VALID，re_verified。复核固件每帧路径校验与切换释放，并核对定位后插线、按下为零的回归断言及真机路径不符拒绝证据。
- AC-004：TICK-VALID，trust_prior。当前 device_round3 实测纯 BLE 三处直点、长按和水平滑动 Y 漂移 0.00 px，画板画线清空、表单打开提交、网页按钮随滑动移动 397 px 并点击弹窗命中与关闭。

coverage = 3 / 4

verdict: PASS
