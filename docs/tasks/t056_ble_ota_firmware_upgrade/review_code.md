# Task review t056（reviewer_focus: 代码）

- task：`t056_ble_ota_firmware_upgrade`
- spec：`docs/tasks/t056_ble_ota_firmware_upgrade/task.md`
- diff_anchor：`d28bef4ba8d993f13227d66e071ced818e7bdf7d`
- target：`git diff d28bef4ba8d993f13227d66e071ced818e7bdf7d`
- round：1
- reviewed_at：2026-12-03T20:25:04+08:00
    reviewed_scope: 632691354fea2587

## Findings

### t056_code_f001 - `ota_end` 切换启动槽位后若在 250ms 重启宽限期内断链、超时、重鉴权或收到 `ota_abort`，固件会取消重启并导致 `otadata` 与实际运行分区不一致

- 严重度：important
- 锚点：行为缺陷（异常/断链时序状态不一致，关联 AC-002 / AC-003）
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:638-643, 763-782, 809-817`、`src/firmware/hid_bridge/ota_service.h:238-243, 300-310`、`src/firmware/hid_bridge/ota_session.h:183, 303-318`
- 问题：`BleOtaService::endOta()` 在校验通过后已经执行 `esp_ota_set_boot_partition(targetPart_)` 并将 `pending_slot`/`pending_sha` 写入 NVS，再调用 `session_.markRebooting()` 进入 `State::kRebooting`、设置 `rebootAtMs_ = millis() + 250` 并向手机返回 `ok {"slot":"...","reboot":true}`。但 `OtaSession::active()` 定义为 `state_ != State::kIdle`（`kRebooting` 仍返回 `true`），且 `blocksCommand(Kind::kOtaAbort)` 在 `kRebooting` 下仍返回 `false`。当这 250ms 宽限期内发生 BLE 断链（`hid_bridge.ino:765` `controlLink != link`）、10 秒会话空闲超时（`775`）、重新 `hello`（`810` `out.releaseRequired`）或收到 `ota_abort`（`638`）时，`ota.abortOta()` 会把 `rebootAtMs_` 清零并将 `session_` 退回 `kIdle`。结果是 ESP32 取消了已承诺的 `esp_restart()`、继续运行旧分区，而 `otadata` 与 NVS 已指向新分区；手机端回连后读到仍是旧槽位且 `rollback_detected=false`，会误判为升级未生效回滚，且板子下次冷启动会意外切入未完成确认的新分区。
- 建议：在 `BleOtaService` / `OtaSession` 中区分接收中（`kReceiving`）与已提交待重启（`kRebooting`）：断链、会话超时与 `releaseRequired` 仅中止 `kReceiving` 会话，不取消 `kRebooting` 重启；`kRebooting` 阶段收到 `ota_abort` 应返回 `err ota rebooting`。

### t056_code_f002 - `ota_end` 被固件拒收时未恢复 `BleBridgeSession.autoReconnectEnabled`，破坏当前会话后续自动重连

- 严重度：important
- 锚点：AC-001（「可恢复正常 HID 与下次升级」）及异常路径状态一致性
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:397-406`、`src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:45, 79`
- 问题：`createLiveOtaTransport().sendControl()` 在发出 `"ota_end"` 前先将 `session?.autoReconnectEnabled = false`（为避免重启竞争后台重连），再调用 `client.send(command)`。当固件因坏镜像或校验失败拒收 `ota_end`（返回 `err ota invalid image` 或 `err ota sha256 mismatch`）使 `client.send("ota_end")` 抛出 `HidLinkException` 时，流程直接进入失败分支，既不会执行 `waitRebootAndReconnect()` 也不会关闭重建会话，`session.autoReconnectEnabled` 会永久留在 `false`。同一会话后续恢复正常 HID/语音使用时一旦发生蓝牙断链，将无法自动重连。
- 建议：仅在 `client.send("ota_end")` 成功返回后再关闭 `autoReconnectEnabled`，或在 `client.send("ota_end")` 抛出异常时恢复原 `autoReconnectEnabled` 值。

### t056_code_f003 - `BleGattTransport.close()` 紧随 `interruptWaiters()` 清空 `otaNotifyQueue` 可致 `pollOtaNotify()` 干等 12s 超时；且 OTA 通知 CCCD 订阅失败未清理服务可用状态

- 严重度：important
- 锚点：行为缺陷（并发/断链唤醒失效与失败状态不一致）
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:216-220, 234-244, 419-424, 465-466`
- 问题：(1) `close()` 第 465 行调用 `interruptWaiters()` 向 `otaNotifyQueue` 放入 `""` 哨兵唤醒等待线程，但第 466 行紧接着执行 `otaNotifyQueue.clear()`；而 `pollOtaNotify()` 在轮询前后均未检查 `connected.get()`。若 `close()` 在等待线程消费 `""` 前清空了队列，或 `pollOtaNotify()` 在 `close()` 后进入，`pollOtaNotify()` 会阻塞满 12,000 ms `ACK_TIMEOUT_MS` 并抛出 `"OTA 确认超时"`，而非立即失败返回 `"GATT 链路已断开"`。(2) `subscribeOtaIfPresent()` 在 `setCharacteristicNotification` 和 `writeDescriptorCompat` 成功之前就写入了 `otaDataCharacteristic` 和 `otaNotifyCharacteristic`，且 `onDescriptorWrite()` 处理 `BleOtaGatt.NOTIFY_UUID` 时未检查 `status == BluetoothGatt.GATT_SUCCESS`。若开启 OTA 通知 CCCD 失败，`hasOtaService()` 仍返回 `true`，导致升级发出 `ota_begin` 与首窗分块后在 `pollOtaNotify()` 阻塞等待永远不会到来的通知。
- 建议：(1) 在 `pollOtaNotify()` 入口及超时后检查 `!connected.get()` 立即抛断链异常，并将 `otaNotifyQueue.clear()` 移到新连接 `connect()` 初始化阶段而非 `close()` 尾部；(2) 在 `subscribeOtaIfPresent()` 失败或 `onDescriptorWrite` 收到非 `GATT_SUCCESS` 时将 `otaDataCharacteristic` 与 `otaNotifyCharacteristic` 置 `null`。

### t056_code_f004 - `StandaloneAgentHost` 中 OTA 升级与本地 AI 任务的互斥存在检查-置位竞态（TOCTOU）

- 严重度：important
- 锚点：行为缺陷（并发时序竞态，违反 OTA 与本地任务互斥边界）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:231-235, 549-558`
- 问题：`startOtaUpgrade()` 先判断 `taskRunning.get()` 再执行 `otaRunning.compareAndSet(false, true)`；`runManagedGoal()` 先判断 `otaRunning.get()` 再执行 `taskRunning.compareAndSet(false, true)`。两者既未共用 `lock` 保护，也未在 CAS 成功后复核对方标志。若语音唤醒触发 `runManagedGoal()`（IO 线程）与用户在设置页点击「开始无线升级」（主线程）并发到达，两个调用都可能先读到对方为 `false` 后各自 CAS 成功，导致 AI 任务与 OTA 同时运行，引发 HID 指令被 `err ota in progress` 拒绝以及 `waitRebootAndReconnect()` 关闭正在使用的会话。
- 建议：使用同一 `synchronized(lock)` 保护「检查对方运行态 + 置位己方运行态」临界区，或在各自 CAS 成功后复核对方标志并在冲突时回退释放。

### t056_code_f005 - `BleOtaService::endOta()` 在 `ringMux_` 临界区外读取环形缓冲状态标志

- 严重度：minor
- 锚点：并发时序（跨核共享成员未加互斥保护）
- 位置：`src/firmware/hid_bridge/ota_service.h:198-203`
- 问题：`enqueuePacket()` 与 `pollTransfer()` 均在 `taskENTER_CRITICAL(&ringMux_)` 内读写 `activeLink_`、`ringOverflow_`、`malformedPacket_`、`head_` 与 `tail_`，而 `endOta()` 第 198、200 行在未持 `ringMux_` 的情况下直接读取这些字段。若对端在 Core 0 BLE 回调仍有写包到达时并发发送 `ota_end`，存在跨核内存可见性/竞态读取风险。
- 建议：在 `endOta()` 中对上述字段的快照检查纳入 `taskENTER_CRITICAL(&ringMux_)` 临界区。

### t056_code_f006 - `otaMaxPayloadBytes()` 在极小 MTU 下限钳位大于实际链路可用载荷

- 严重度：minor
- 锚点：边界条件（`mtu < 27` 时载荷上限计算不一致）
- 位置：`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:411-413, 430-431`、`src/app/src/main/java/com/aifei/agent/bridge/ble_ota_gatt.kt:150-154`
- 问题：`otaMaxPayloadBytes()` 计算 `(mtu - ATT_HEADER_BYTES - PACKET_HEADER_BYTES).coerceIn(20, MAX_CHUNK_PAYLOAD)`，当 `mtu < 27`（如默认 `mtu = 23`）时会把 `16` 向上钳位到 `20`（`BleOtaClient.upgrade()` 也强制 `.coerceAtLeast(16)`），使得 `packet.size`（24）超过 `writeOtaChunk()` 的 `mtu - 3`（20）检查而必然报错，而非退化或提示 MTU 不足。
- 建议：仅设置上界 `coerceAtMost(BleOtaGatt.MAX_CHUNK_PAYLOAD)`，若 `mtu - ATT_HEADER_BYTES - PACKET_HEADER_BYTES < 24`（不足首包 ESP32-S3 24 字节头）则在起传前明确拒绝。

### t056_code_f007 - `importOtaFirmware()` 打开文件流失败时回退空流导致错误提示误导

- 严重度：minor
- 锚点：健壮性（错误原因掩盖）
- 位置：`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:423-426`
- 问题：`contentResolver.openInputStream(uri)` 抛异常或返回 `null` 时，`runCatching { ... }.getOrNull()` 吞掉真实异常并传入空 `ByteArrayInputStream`，界面提示 `"固件文件为空"` 而非 `"无法读取所选固件文件"`。
- 建议：保留打开流失败的异常分支，在 `otaState` 明确报告文件读取失败原因。

### t056_code_f008 - 若干新增及修改函数的圈复杂度达到或超过 15

- 严重度：minor
- 锚点：圈复杂度标准（`CC ≥ 15` 且本 task 新增或继续增加分支）
- 位置：`src/firmware/hid_bridge/protocol.h:217-397`（`parseCommand`，新增 `ota_begin` 内联解析后 CC > 80）、`src/firmware/hid_bridge/hid_bridge.ino:754-892`（`loop`，新增 OTA 分支后 CC > 25）、`src/firmware/hid_bridge/ota_service.h:35-78`（`initBootState`，CC ≈ 17）、`src/firmware/hid_bridge/ota_session.h:225-264`（`feedChunk`，计入参数/边界判断 CC ≈ 15+）、`src/app/src/main/java/com/aifei/agent/bridge/ble_ota_gatt.kt:120-217`（`BleOtaClient.upgrade`，CC ≈ 16）、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:107-348`（`onCreate`，新增 OTA 绑定后 CC > 25）
- 问题：上述函数均达到 `CC ≥ 15` 阈值，长分支链与嵌套错误处理提升了阅读与维护成本（如 `parseCommand` 把 `ota_begin` 的空格分段、十六进制校验、窗口范围解析全数内联）。
- 建议：将 `parseOtaBegin()` 从 `parseCommand()` 拆出，把 `initBootState()` 中的 NVS 对账、以及 `BleOtaClient.upgrade()` 的预检/分块循环/重启后校验拆分为单一职责私有辅助函数。

## 结论

- 本轮新发现：8 条（4 条 important，4 条 minor）
- 未进表的提示：
    - 文件物理行数命中 `文件过大标准`（仅提示不进表）：`src/firmware/hid_bridge/hid_bridge.ino`（892 行，本 task 净增 118 行，达 800 行阈值；建议将主循环外围的 OTA/GATT 状态分派进一步下沉到头文件）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`（759 行，净增 311 行，达 400 行阈值；建议将 OTA 宿主协调逻辑抽离至独立类）、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt`（469 行，净增 75 行，达 400 行阈值）、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt`（461 行，净增 99 行，达 400 行阈值）、`src/firmware/hid_bridge/protocol.h`（436 行，净增 55 行，达 400 行阈值）、`src/firmware/hid_bridge/ota_service.h`（419 行，新建即超 400 行阈值）。
    - 圈复杂度 `10 ≤ CC < 15` 提示：`src/firmware/hid_bridge/hid_bridge.ino:603-652`（`runGattCommand`，CC ≈ 12-14）、`src/firmware/hid_bridge/ota_service.h:147-194`（`beginOta`，CC ≈ 11）与 `246-298`（`pollTransfer`，CC ≈ 12）。
    - 未见突破既有长期规格边界（无物理键盘 HID 描述符、无无障碍手势权限、`nvs` 与 `model` 分区未遭擦写），但 `VoiceService` 暂停恢复未调用 `state.current.reset()` 属于极低概率边界，暂不单列 finding。
- 总体判断：BLE OTA 协议设计、分块流控与延迟启动自检回滚主路径扎实，但存在 4 个并发/异常/断链时序状态不一致的 `important` 缺陷（`t056_code_f001`–`t056_code_f004`），须修复并重审后方可合入。
- 系统性 follow-up：无（`BleGattTransport.onDescriptorWrite` 既有 `AUDIO_UUID` 分支未判 `status` 属同类习惯但当前由 `t056_code_f003` 在 OTA 分支局部修补即可）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/ota_service.h`、`ota_session.h`、`hid_bridge.ino`、`control_session.h`、`ble_hid.h` 及 `protocol.h` 并重跑 `pytest tests/unit -q`（含 `test_firmware_ota.py` 与 `test_firmware_sketch.py`），确认未鉴权/未加密拒收、起传释放并阻断 HID 输入、断链/越界/错序/`ota_abort`/SHA-256 失败中止且保留原启动槽位并恢复 HID（手机端失败路径 `autoReconnectEnabled` 恢复问题已另记 `t056_code_f002`）。
- AC-002：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/ota_service.h`、`hid_bridge.ino`、`partitions.csv` 与本机 Arduino-ESP32 4.0.0 `esp32-hal-misc.c` 源码并重跑宿主单测，确认仅写入非活跃 `app0`/`app1` 且整包 SHA-256 与 `esp_ota_end()` 通过后才写 `otadata`，未擦写 `nvs`/`model`，并通过 `verifyRollbackLater()` + `pollBootConfirm()` 实现延迟自检确认与失败回滚（250ms 宽限期断链竞态已记 `t056_code_f001`）。
- AC-003：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/bridge/ble_ota_image.kt`、`ble_ota_gatt.kt`、`ble_gatt_transport.kt`、`agent/standalone_agent_host.kt`、`ui/AgentSettingsActivity.kt`、`res/layout/activity_agent_settings.xml` 并重跑 `:app:testDebugUnitTest --rerun-tasks`，确认本地选包校验（体积、ESP32-S3 头、应用描述魔数、SHA-256）、进度展示、安全中止、回连自检等待及回滚提示均已落地（`t056_code_f003`、`t056_code_f004` 为待修并发/断链时序问题）。
- AC-004：TICK-VALID，re_verified。独立执行 `./src/firmware/build.sh`（真实 `arduino-cli` 编译 ESP32-S3 合一固件 `1,202,824 B` 通过）、`py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（476 passed）、`./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks`（222 passed, 0 failed, 0 skipped）、`:testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug` 与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）全部通过。
- AC-005：TICK-VALID，trust_prior。真机部署与实测依赖魅族 20 + ESP32-S3 N16R8 物理硬件与真实 Bootloader Flash 切换，离线代码评审无法直接复验；依据实施侧在 `docs/tasks/t056_ble_ota_firmware_upgrade/progress.md` 记录的 2026-12-03 真机无线 OTA 切换（`app0 <-> app1`、13 套唤醒词与配对保留）、吞吐对照、坏包拒收、`ota_abort` 中止与自检失败自动回滚实测记录。

coverage = 4 / 5

verdict: FAIL

## Round 2 (2026-12-03T21:38:00+08:00)

- round：2
- reviewed_at：2026-12-03T21:38:00+08:00

reviewed_scope: 124293847707e1b5

### 本轮新发现

无新发现（0 条）。

### 结论

- 前轮 finding 复核：
    - `t056_code_f001`（important）：**已消除**。`src/firmware/hid_bridge/ota_session.h:183-185, 279-294` 区分 `receiving()`（`State::kReceiving`）与 `rebooting()`（`State::kRebooting`），`blocksCommand()` 放行 `Kind::kOtaAbort` 与 `Kind::kOtaEnd`；`src/firmware/hid_bridge/ota_service.h:174-176, 228-234` 在 `session_.rebooting()` 时令 `endOta()` 返回 `"err ota rebooting"`、`abortOta()` 直接早退不清除 `rebootAtMs_`；`src/firmware/hid_bridge/hid_bridge.ino:638-647, 758-764, 773-776, 813-822` 通过 `abortReceivingOta()` 仅在 `ota.receiving()` 时中止接收态，从而在 250 ms 重启宽限期内屏蔽断链、10 s 空闲超时与重鉴权对 `kRebooting` 的取消，并在收到 `ota_abort` 时返回 `"err ota rebooting"`。
    - `t056_code_f002`（important）：**已消除**。`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:430-440` 在发送 `ota_end` 前保存 `prevAutoReconnect` 再置为 `false`，当 `client.send("ota_end")` 抛出异常时在 `catch` 分支恢复原 `autoReconnectEnabled` 后重抛，保障失败后当前会话仍可正常恢复自动重连。
    - `t056_code_f003`（important）：**已消除**。`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:329-330, 461-470, 498-513` 将 `otaNotifyQueue.clear()` 从 `close()` 移至 `connect()` 初始阶段，并在 `pollOtaNotify()` 入口、超时后及队列返回值检查 `!connected.get() || msg.isEmpty()` 立即抛 `"GATT 链路已断开"`；`ble_gatt_transport.kt:225-237, 252-280` 在 `subscribeOtaIfPresent()` 先行清零 OTA 特征并在 `onDescriptorWrite(BleOtaGatt.NOTIFY_UUID)` 校验 `status == BluetoothGatt.GATT_SUCCESS` 后才发布 `otaDataCharacteristic` 与 `otaNotifyCharacteristic`。此外，针对新增的 `refreshGattCache()`（`ble_gatt_transport.kt:184-191, 282-284`）核查确认：通过 `serviceCacheRefreshed.compareAndSet(false, true)` 限定每次 `connect()` 仅在缺少 OTA 服务时单次反射调用 `gatt.refresh()` 并重探服务，异常安全兜底回退 `false`，不影响未带 OTA 服务的旧固件正常建立 HID/语音连接，无新缺陷。
    - `t056_code_f004`（important）：**已消除**。`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:62, 245-260, 337-339, 585-598, 624-626` 新增共用 `executionLock` 同步块，原子保护 `startOtaUpgrade()` 与 `runManagedGoal()` 对 `taskRunning`/`otaRunning` 的互斥检查、置位与 `finally` 复位，消除了检查-置位 TOCTOU 竞态。
    - `t056_code_f005`（minor）：**已消除**。`src/firmware/hid_bridge/ota_service.h:178-187` 在 `endOta()` 中将 `activeLink_`、`ringOverflow_`、`malformedPacket_` 与 `(head_ != tail_)` 的快照读取纳入 `taskENTER_CRITICAL(&ringMux_) ... taskEXIT_CRITICAL(&ringMux_)` 临界区，消除与 Core 0 BLE `enqueuePacket()` 的跨核可见性竞态。
    - `t056_code_f006`（minor）：**已消除**。`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:453-455` 移除 `20` 字节下限钳位（仅保留 `.coerceAtMost(BleOtaGatt.MAX_CHUNK_PAYLOAD)`），`src/app/src/main/java/com/aifei/agent/bridge/ble_ota_gatt.kt:135-143` 移除 `.coerceAtLeast(16)` 并在 `chunkSize < 24` 时调用 `bestEffortAbort()` 后明确以 MTU 不足错误中止起传。
    - `t056_code_f007`（minor）：**已消除**。`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:441-450` 与 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:217-228` 显式区分 `contentResolver.openInputStream(uri)` 失败或返回 `null`，调用 `reportOtaSelectionError("无法读取所选固件文件（$displayName：$detail）")` 而不再回退空字节流。
    - `t056_code_f008`（minor）：**部分消除（4/6 已降级，剩余 2 处及 `runManagedGoal` 属非阻断 minor）**。`ota_service.h:35-56`（`initBootState` 拆出 `reconcilePendingNvs`，CC = 8）、`ota_session.h:227-240`（`feedChunk` 拆出 `validateChunkPreconditions`，CC = 7；新 helper CC = 13）、`ble_ota_gatt.kt:120-168`（`BleOtaClient.upgrade` 拆出 `prepareUpgrade`/`streamImageAndEnd`/`awaitBootVerificationResult`/`evaluatePostBoot`，CC = 6）与 `hid_bridge.ino:804-890`（`loop` 拆出 `processGattControlFrames` 与 `abortReceivingOta`，`t056` 在 `loop` 净增分支数为 0）已降至阈值以下；`protocol.h:257-404`（`parseCommand` 虽拆出 `parseOtaBeginArgs`，但自身仍于 309–318 行新增 4 处单行 OTA 命令分发且总 CC > 80）、`AgentSettingsActivity.kt:107-336`（`onCreate` 虽拆出 `bindOtaControls`，但局部函数 `renderPeripheral`/`renderOta` 仍内联于 `onCreate`，总 CC ≈ 39）及 `standalone_agent_host.kt:569-628`（`runManagedGoal` 因互斥 `when` 分支增至 CC ≈ 16）仍达 `CC ≥ 15`，按圈复杂度标准属非阻断 `minor`。
- 本轮新发现：0 条
- 未进表的提示：
    - 文件物理行数命中 `文件过大标准`（仅提示不进表）：`src/firmware/hid_bridge/hid_bridge.ino`（890 行，本 task 净增 116 行，≥ 800 行阈值）、`src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt`（801 行，本 task 净增 353 行，达到 800 行阈值）、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt`（514 行，本 task 净增 120 行，≥ 400 行阈值）、`src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt`（481 行，本 task 净增 119 行，≥ 400 行阈值）、`src/firmware/hid_bridge/protocol.h`（443 行，本 task 净增 62 行，≥ 400 行阈值）、`src/firmware/hid_bridge/ota_service.h`（429 行，新建 ≥ 400 行阈值）。
    - 圈复杂度 `10 ≤ CC < 15` 提示：`src/firmware/hid_bridge/protocol.h:218-255`（`parseOtaBeginArgs`，CC = 14）、`src/firmware/hid_bridge/hid_bridge.ino:603-656`（`runGattCommand`，CC = 14）与 `766-802`（`processGattControlFrames`，CC = 12）、`src/firmware/hid_bridge/ota_session.h:193-225`（`begin`，CC = 13）与 `297-319`（`validateChunkPreconditions`，CC = 13）、`src/firmware/hid_bridge/ota_service.h:125-172`（`beginOta`，CC = 11）、`174-226`（`endOta`，CC = 12）、`237-289`（`pollTransfer`，CC = 12）与 `310-325`（`reconcilePendingNvs`，CC = 10）、`src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:178-203`（`onServicesDiscovered`，CC = 11）与 `205-239`（`onDescriptorWrite`，CC = 10）。
    - 实现层细节观察：`src/firmware/hid_bridge/hid_bridge.ino:631-637` 处理 `kOtaEnd` 时若在 250 ms `kRebooting` 宽限期内收到重复 `ota_end`，`ota.endOta()` 返回 `"err ota rebooting"` 会因 `!reply.startsWith("ok")` 执行 `voice.setOtaBusy(false)`（对比紧邻 `kOtaAbort` 的 `if (ota.rebooting())` 保护），但重启窗口 < 250 ms 且随后立即 `disconnectOwner()` + `esp_restart()`，不损坏 `otadata`/NVS 或触发坏行为。
    - 长期不变量核查：未注册任何实体键盘 HID 描述符（`status.keyboard` 固定 `false`），未声明 `canPerformGestures`，`nvs`（配对/`ble_hid` 与唤醒词/`voice`）与 `model` 分区零擦写，且 `docs/specs/standalone_voice_assistant.md` 未被修改。
- 总体判断：Round 1 全部 4 个阻断性 `important` 缺陷（`t056_code_f001`–`t056_code_f004`）及 `t056_code_f005`–`t056_code_f007` 均已真实消除，新增 `refreshGattCache()` 与 `kRebooting` 保护逻辑无回归，全部编译与离线单测独立复跑通过；仅存 `t056_code_f008` 部分函数圈复杂度达 `CC ≥ 15` 属非阻断 `minor`，当前无未解决 `critical` / `important`，满足合并条件。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/ota_service.h`、`ota_session.h`、`hid_bridge.ino`、`control_session.h`、`ble_hid.h`、`protocol.h` 及 `src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt:430-440` 并独立重跑 `pytest tests/unit -q`（480 passed），确认仅加密已鉴权 `ownerLink` 可执行 OTA、起传先释放并阻断 HID 输入、断链/越界/错序/`ota_abort`/SHA-256 失败中止升级且保留原启动分区与恢复 `autoReconnectEnabled`/HID/后续升级。
- AC-002：TICK-VALID，re_verified。核查 `src/firmware/hid_bridge/ota_service.h`、`ota_session.h`、`hid_bridge.ino`、`partitions.csv` 与 `esp_ota_ops` 调用逻辑并独立重跑 `pytest tests/unit -q`，确认仅写入非活跃 `app0`/`app1`、通过镜像头与整包 SHA-256 及 `esp_ota_end()` 后才切换 `otadata` 并守住 `kRebooting` 宽限期防取消，全程未擦写 `nvs`/`model` 分区，并通过 `verifyRollbackLater()` + `pollBootConfirm()` 实现延迟自检确认与失败自动回滚。
- AC-003：TICK-VALID，re_verified。核查 `src/app/src/main/java/com/aifei/agent/bridge/ble_ota_image.kt`、`ble_ota_gatt.kt`、`ble_gatt_transport.kt`、`agent/standalone_agent_host.kt`、`ui/AgentSettingsActivity.kt`、`res/layout/activity_agent_settings.xml` 并独立重跑 `./src/gradlew -p src :app:testDebugUnitTest --rerun-tasks`（225 passed），确认本地镜像体积/芯片/应用描述校验与摘要计算、GATT 缓存单次刷新及 CCCD 成功门控、进度与错误反馈、任务/OTA 互斥锁、安全中止与重启回连版本/回滚状态展示均已完整落地。
- AC-004：TICK-VALID，re_verified。独立执行 `./src/firmware/build.sh`（真实 `arduino-cli` 编译 ESP32-S3 合一固件 `1,202,628 B` 并打包模型镜像）、`python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（480 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain` 及 `--rerun-tasks`（`app` 225 passed、`testapp` 19 passed，0 failed / 0 errors / 0 skipped）、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）全部通过。
- AC-005：TICK-VALID，trust_prior。真机部署与无线 OTA 实测依赖魅族 20 + ESP32-S3 N16R8 物理硬件与真实 Bootloader Flash 槽位切换，离线代码评审无法直接复验；依据实施侧在 `docs/tasks/t056_ble_ota_firmware_upgrade/progress.md` 记录的 2026-12-03 真机全场景实测及 Round 1 修复后双向无线 OTA（`app0 <-> app1`、13 套唤醒词与配对保留、坏包拒收、`ota_abort` 中止及自检失败回滚 `last_invalid=app0`）实测结果。

coverage = 4 / 5

verdict: PASS
