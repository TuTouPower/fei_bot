# Task review t033（reviewer_focus: 代码）

- task：`t033_esp32_dual_hid_gatt_control`
- spec：`docs/tasks/t033_esp32_dual_hid_gatt_control/task.md`
- diff_anchor：`31548127dcfd2430ad09f47ca2334630c1ba4e78`
- target：`git diff 31548127dcfd2430ad09f47ca2334630c1ba4e78`
- round：1
- reviewed_at：2026-12-02T22:27:44+08:00

reviewed_scope: b1fe683ac99148a1

## Findings

### t033_code_f001 - BLE GATT 写回调在会话长度校验前把超长帧截断，长度校验分支在真实 GATT 路径不可达

- 严重度：minor
- 锚点：AC-003（命令长度校验）——实现与文档语义不一致
- 位置：`src/firmware/hid_bridge/gatt_control.h:39-41`、`src/firmware/hid_bridge/control_session.h:36-40`、`tests/unit/test_firmware_dual_mode.py:130-142`
- 问题：`onWrite` 先把 `length` 截到 `kGattMaxFrameBytes`（=`kMaxLineBytes`=512）再 `enqueue`，因此 `GattControlSession::feed` 中 `frame.size() > kGattMaxFrameBytes` 的拒绝分支对真实 BLE GATT 入口永远不成立。现有单测直接把 600 字节帧喂给 `feed` 而得到 `"err line too long"`（`test_oversized_frame_is_rejected_and_keeps_session`），测的是被隔离的会话层，未覆盖真正会截断的上层。`README.md` 与 AC-003 声称「超过 512 字节的帧被拒绝且不产生 HID 报告」，实际代码是截断后继续解析；截断前缀若为合法指令（如 `1 type ` + 长文本）会产生 HID 报告。BLE 属性最大值为 512 字节使该缺陷在现网硬件上大概率不可达，故不列 blocking，但代码注释「an oversized frame is rejected by GattControlSession」与行为相反，属确定性语义缺陷。
- 建议：在 `onWrite` 中不做值截断，改为把「超长」标记随帧入队（或让 `enqueue` 直接投递拒绝回复），由 `GattControlSession::feed` 统一裁决；补一条覆盖 `BleGattControl` 写回调（而非仅 `feed`）的测试，并同步修正 `gatt_control.h:39` 注释。

### t033_code_f002 - GATT 帧 SPSC 环形队列跨核仅用 volatile 索引，缺少内存屏障/临界区

- 严重度：important
- 锚点：行为缺陷 —— core 0 BLE 写回调与 core 1 `loop()` 并发访问 `queue_`/`head_`/`tail_`，可导致指令丢失或错帧执行
- 位置：`src/firmware/hid_bridge/gatt_control.h:47-53`（`takeFrame`）、`:72-79`（`kQueueDepth`、`head_`/`tail_`）、`:81-87`（`enqueue`）
- 问题：注释自述 "Single-producer (BLE task) / single-consumer (main loop) ring"。ESP32 Arduino 4.0.0 默认 `ARDUINO_RUNNING_CORE=1`（`Kconfig.projbuild:31-52` 确认），BLE 协议栈回调运行在另一 FreeRTOS 任务（通常 core 0），属跨核共享。`volatile uint8_t head_/tail_` 只阻止编译器缓存，不提供 acquire/release 语义：`enqueue` 先写 `queue_[head_]`/`handles_[head_]` 再发布 `head_ = next`，消费者可能先看到 `head_` 推进而读到尚未写完（或上一帧）的槽，`feed` 因而解析到旧帧/半截帧。可复现场景：BLE 端连续快速写入多条编号指令（如连续 tap 序列或长 `type` 分片）时，主循环并发取帧出现 `err missing request id` 或执行了错误指令。该缺陷依赖真机双核时序，离线无法复现；spec「风险与回退」已明确点名并发抖动风险，且 AC-004 真机部分转 `p033`，但离线交付的这部分实现仍缺少必要同步。
- 建议：用 FreeRTOS 临界区（`taskENTER_CRITICAL`/`portMUX_TYPE` 自旋锁）包住 `enqueue`/`takeFrame` 的索引与槽读写，或改用 ESP-IDF 原生 `freertos::queue`/`xQueueCreateStatic` 替代手写 ring；补一条针对并发压测的 native/真机用例或将其列入 `p033` 的必验项。

### t033_code_f003 - GATT 命令处理复制 runCommand 分支且未写入 recent 缓存，`result` 语义未跨通道复用

- 严重度：minor
- 锚点：范围「复用现有命令与回复语义」——编号指令的 `result` 查询只对 Wi-Fi 通道生效
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:643-663`（`runGattCommand`）、`:605-612`（`keepReply` 调用仅存在于 `processLine`）
- 问题：`runGattCommand` 重新实现 `ping`/`result`/`status`/`reset`/输入指令分支，与 `runCommand` 重复，但不调用 `keepReply`。Wi-Fi 客户端执行 `1 tap 100 200` 后 `2 result 1` 可取回回复；GATT 客户端执行同样序列得到 `err unknown id`。编号指令的「回复语义」在两条控制通道间不一致，且重复分支为后续语义分叉埋点。当前无 AC 直接约束 GATT `result`，不阻断。
- 建议：抽出公共的「命令执行 + 回复缓存」函数由两通道共用，或在 `runGattCommand` 调用 `keepReply`（注意与 Wi-Fi 共用 `recent[8]` 时的并发/覆盖语义），使 `result` 在 GATT 通道可用。

## 结论

- 前轮 finding 复核：Round 1，无前轮。
- 本轮新发现：3 条（important 1，minor 2）。
- 未进表的提示：文件过大无（最大改动文件 `hid_bridge.ino` 约 795 行，但未达实现源码 important 阈值，且本轮为集中新增功能非持续堆大，按降级规则不进表）；圈复杂度无（`feed`/`runInputCommand` 未达阈值）；范围外观察无。`runInputCommand` 中 `pressCombo` 的 `}  combo += '+';` 为排版瑕疵，不单独出 finding。
- 契约 drift：已核对。AC-004 由「真机实测」改写为「离线准备就绪 + 真机转 p033」并打勾，`progress.md` 记录「按用户硬约束，真机被其它会话占用」，注入上下文亦声明来源为用户需求；判定为经用户确认的变更，不计 blocking finding。AC-001/002/003 仅由未勾选改为勾选，属实施验证动作。
- 总体判断：f002 为未解决的 important（跨核队列同步缺失），阻塞；AC 打勾逐条复验均成立。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 `./src/firmware/build.sh` 编译通过（flash 1365328 B / 43%，RAM 86352 B / 26%）；`DUAL_MODE=1` 默认构建同时纳入 USB 绝对 HID（`dual_hid.h`）、BLE 相对 HID 与 GATT 服务（`gatt_control.h`）；`pytest tests/unit -q` 383 passed。
- AC-002：TICK-VALID，re_verified。`routing.h` 的 `choosePath`/`commandAllowed` 与 `dual_hid.h` 代理、`hid_bridge.ino:319-322,505` 的门控一致；native probe 实测 `usb=1→usb_abs`、`usb=0,ble=1→ble_rel`，`abs/tap/hold/swipe` 仅在 `usb_abs` 放行、相对移动与按键在 `ble_rel` 放行。
- AC-003：TICK-VALID，re_verified。`control_session.h` 的 `feed` 实现鉴权/长度/参数校验与断链/超时/接管释放，`loop()` 对应 `consumeRelease`/`timedOut`/`onDisconnect` 接线；native 单测覆盖未鉴权拒绝（无 Command）、错误/正确 `hello`、参数校验、超时、重接管、断链释放并全部通过。f001 为传输层截断的 minor 语义缺口，不影响该 AC 打勾成立。
- AC-004：TICK-VALID，re_verified。按改写后语义仅验离线准备：重跑构建通过；`loop()` 与 `setup()` 保留 `esp_task_wdt_reset()`/`esp_task_wdt_add()`/8s 超时喂狗；未改动 VID/PID 故保留 Espressif `0x303A` 默认标识；FQBN 维持 `USBMode=default,CDCOnBoot=cdc` 双口兼容；真机部分按改写文本不在本 task 验收并已登记 `p033`。
    coverage = 4 / 4

verdict: FAIL

## Round 2 (2026-12-02T22:34:20+08:00)

reviewed_scope: 8312deaa2368f3d0

### 前轮 finding 复核（以当前 diff/代码为准）

- t033_code_f001：已消除。`gatt_control.h:85` 队列帧上限改为 `kGattMaxFrameBytes + 1`（513），`onWrite` 不再把入队帧截成 512；`feed` 的 `frame.size() > 512` 拒绝分支真实可达。513 字节前缀进会话层后被拒为 `err line too long`，不会作为合法 `type` 指令产生 HID 报告。注释也与行为一致。
- t033_code_f002：核心缺陷已消除。`gatt_control.h` 引入 `portMUX_TYPE queueMux_`，`enqueue`/`takeFrame` 的 `head_`/`tail_` 与槽读写均包在 `taskENTER_CRITICAL`/`taskEXIT_CRITICAL` 内，`volatile` 索引移除，队列改为定长 `char` 缓冲；跨核无同步的 race 不再成立。真机并发压测已列入 `docs/pending/p033_t033_dual_mode_device_verify.md:9` 第 (5) 项。修复过程引入一条新的 minor（f004）。
- t033_code_f003：已消除。`hid_bridge.ino:492-498` 抽出 `runCommonCommand` 处理 `ping`/`result`/`status`，`runCommand` 与 `runGattCommand` 共用；`runGattCommand` 在 `hid_bridge.ino:669` 调用 `keepReply(request_id, reply)`，`result` 现可跨 Wi-Fi/GATT 回放。空 `String` 作哨兵安全（三分支返回值均非空）。

### 本轮新发现

#### t033_code_f004 - takeFrame 在 portMUX 临界区内执行 std::string::assign，长帧触发堆分配

- 严重度：minor

- 锚点：健壮性/性能 —— 临界区内做堆分配，抬升跨核持锁时间

- 位置：`src/firmware/hid_bridge/gatt_control.h:50-62`

- 问题：`takeFrame` 把 `frame->assign(queue_[tail_], lengths_[tail_])` 放在 `taskENTER_CRITICAL(&queueMux_)` 内。`assign` 对超过 SSO 容量（约 15 字节）的帧会调用堆分配；f001 修复后 513 字节超长帧正是会走到该分配的路径。临界区内的堆分配会延长 `queueMux_` 持锁时间，使 core 0 的 BLE 写回调在自旋锁上等待更久，属 ESP-IDF 不推荐的临界区用法。portMUX 变体不关中断、分配自身使用独立锁，故不构成确定死锁，但属应避免的临界区用法。

- 建议：把拷贝移出临界区——临界区内只把 `queue_[tail_]` 的字节与 `lengths_[tail_]` 拷到栈上定长缓冲并推进 `tail_`，退出临界区后再 `frame->assign(buf, len)`；或在 `loop()` 取帧前对 `frame` 做一次 `reserve(kQueueFrameBytes)` 使 `assign` 不分配。真机并发压测（p033 第 5 项）一并观察该路径延迟。

## 结论

- 前轮 finding 复核：f001 / f002 / f003 三项均以当前代码复核确认已消除，不采信 `progress.md` 自述。
- 本轮新发现：1 条 minor（f004），无 critical / important。
- 未进表的提示：`f004` 已进表（minor）；文件过大、圈复杂度、范围外观察均无；`kQueueFrameBytes=513` 使 RAM 由 86352 增至 88336 B（仍 26%），属预期开销不单独报告。
- 总体判断：前轮 blocker 全部修复，本轮仅 minor，移交实现侧处置后不构成阻塞。
- 系统性 follow-up：无（跨核并发真机压测已在既有 `p033` 第 (5) 项，不重复开 tid）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。本轮重跑 `./src/firmware/build.sh` 通过（flash 1365392 B / 43%，RAM 88336 B / 26%），`pytest tests/unit -q` 383 passed，`git diff --check` 无输出；`DUAL_MODE=1` 单镜像仍含三栈。
- AC-002：TICK-VALID，re_verified。`routing.h`/`dual_hid.h` 与 `hid_bridge.ino` 的路径门控未回退，native probe 仍验证 `usb_abs` 放行绝对指令、`ble_rel` 仅放行相对移动与按键。
- AC-003：TICK-VALID，re_verified。本轮复核 f001 修复后，超长帧在 GATT 入口保持 513 字节进入 `feed` 并被长度校验拒绝；鉴权/参数校验/断链/超时/接管释放实现与单测未变且仍全绿。f004 为临界区内分配的 minor 性能隐患，不影响该 AC 打勾。
- AC-004：TICK-VALID，re_verified。本轮重跑构建通过；喂狗、VID 默认保留、双口 FQBN 维持，真机部分按改写语义仍登记 `p033`（新增第 (5) 项并发压测），打勾仅限离线准备。
    coverage = 4 / 4

verdict: PASS
