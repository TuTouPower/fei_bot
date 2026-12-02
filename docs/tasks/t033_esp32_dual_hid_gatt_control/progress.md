---
tid: "t033"
slug: "esp32_dual_hid_gatt_control"
title: "ESP32-S3 USB+BLE 双模热切换与 BLE GATT 控制通道"
status: "done"
branch: "t033_esp32_dual_hid_gatt_control"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "31548127dcfd2430ad09f47ca2334630c1ba4e78"
spec_source_sha: "31548127dcfd2430ad09f47ca2334630c1ba4e78"
depends_on: ""
conflicts_with: ""
note: "路线3脱离Mac改造：ESP32双模HID与BLE控制通道"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:22:24+08:00：按用户硬约束，真机（魅族 20 / ESP32 N16R8）被其它会话占用，本 task 只做离线部分，AC-004 真机验收转 `p033`。
- 决策：新增 `DUAL_MODE=1` 单镜像构建，USB 绝对 HID 与 BLE 相对 HID 同时启用，以 OTG 挂载就绪态为唯一路由判据；保留 `DUAL_MODE=0` 单模构建供 Mac 编排继续使用 `status.mode=abs|rel`，避免旧执行器把 `usb_abs`/`ble_rel` 判为未知模式。
- 决策：把模式路由与 GATT 会话状态机放进纯 C++ 头 `routing.h` / `control_session.h`，由 sketch 与 native probe 共同 include，使 AC-002/AC-003 的决策逻辑可离线触达生产代码；BLE 设备 wiring 放 `dual_hid.h` / `gatt_control.h`，仅由真机构建编译，GATT 写回调只入队、命令在 loop 执行。
- 验证：`./src/firmware/build.sh` 默认双模固件经 `esp32:esp32@4.0.0` 编译通过（flash 1365328 B / 43%，RAM 86352 B / 26%）；`pytest tests/unit -q` 383 passed；Gradle `:app`/`:testapp` Debug 构建、lint、JVM 单测与 release 清单合并通过；`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped；`git diff --check` 干净。
- 修复：新增纯头 include 后 `test_hid_session_firmware.py` 的临时目录缺少 `routing.h`/`control_session.h`，已在复制清单补齐，30 个 session probe 恢复通过。
- 未验：AC-004 真机插拔/枚举不串扰、GATT 手机侧闭环，按约束登记 `p033`，待设备空闲补验。`blackbox_verify` 需 `adb get-state`，设备占用期间不执行。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T22:27:44+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t033_code_f001|minor|已修|入队上限从 512 改为 513（`kGattMaxFrameBytes + 1`），超长帧不再被截断成合法前缀，完整/超长帧交由 `GattControlSession::feed` 统一裁决并返回 `err line too long`|src/firmware/hid_bridge/gatt_control.h:76-90|
|t033_code_f002|important|已修|手写 SPSC ring 改用 `portMUX_TYPE` 临界区包裹 `enqueue`/`takeFrame` 的索引与槽读写，消除跨核可见性竞态；并发压测列入 `p033` 真机必验|src/firmware/hid_bridge/gatt_control.h:47-61,81-97;docs/pending/p033_t033_dual_mode_device_verify.md|
|t033_code_f003|minor|已修|抽出 `runCommonCommand` 供 Wi-Fi/GATT 共用 `ping`/`result`/`status` 语义；`runGattCommand` 与 Wi-Fi 一样调用 `keepReply`，`result` 跨通道可回放|src/firmware/hid_bridge/hid_bridge.ino:490-497,645-665|

### Round 1 测试轴 (2026-12-02T22:32:00+08:00)

Round 1 零 finding。`tests/unit/test_hid_session_firmware.py` 仅补拷两个新头，未弱化断言；AC-001/002/003/004 均 TICK-VALID。

### Round 2 (2026-12-02T22:34:20+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t033_code_f004|minor|遗留|临界区内 `std::string::assign` 的长帧堆分配只抬升持锁时间、非确定死锁；离线不可复现真机双核时序，并入 `p033` 并发压测时一并评估与优化|p033|

Round 2 code/test 双轴 PASS，前轮 f001/f002/f003 已消除，4/4 AC 均 TICK-VALID。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足（AC-004 真机部分按约束转 `p033` 待补验）
- 测试：固件双模 `./src/firmware/build.sh` 经 arduino-cli `esp32:esp32@4.0.0` 编译通过（flash 43% / RAM 26%）；`pytest tests/unit -q` 383 passed（含新增 31 项双模逻辑测试）；Gradle `:app`/`:testapp` Debug 构建、lint、JVM 单测与 release 清单合并 BUILD SUCCESSFUL；`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped；`git diff --check` 无输出。
- 黑盒：`docs/blueprint/testing.md` 的 `blackbox_verify` 需解锁魅族 20 与 ADB，真机被其它会话占用，按用户约束不执行；AC-004 与 USB/BLE 同机枚举验收登记 `p033`，设备空闲后补验。离线替代验收为双模固件编译、native 路由/GATT 会话单测与既有协议边界测试全绿。
- review：full 双路；code Round 1 FAIL（f002 important + f001/f003 minor），修复后 Round 2 PASS（f004 minor 遗留 `p033`）；test Round 1 PASS 零 finding。两路 scope 对齐 `8312deaa2368f3d0`，4/4 AC 均 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 单份 `DUAL_MODE=1` 固件同时包含 USB 绝对 HID、BLE 相对 HID 与 BLE GATT 控制服务，按 OTG 挂载态在运行时切换 `usb_abs` / `ble_rel`，绝对跳转只在 USB 路径放行。
- GATT 控制通道强制 `hello <HID_TOKEN>` 加密会话、512 字节帧上限与参数校验，断链/超时/接管释放全部 HID 按键；Mac 编排继续用 `DUAL_MODE=0` 单模构建。
- 真机插拔与手机侧枚举不串扰转 `p033`，待设备空闲补验；见 `docs/pending/p033_t033_dual_mode_device_verify.md`。

### 长期文档闭环

- specs_index: not_applicable: 本仓无关联长期 spec（`task.py specs list --json` 为空）；已更新 `docs/blueprint/architecture.md`、`docs/blueprint/testing.md` 与 `src/firmware/hid_bridge/README.md`；无正式 spike，原 `UNVERIFIED-SPIKE` 已按离线结论改写并转 `p033`。

## 真机补验记录（2026-12-02）

- `DUAL_MODE=1` 单份固件重新编译并通过 `arduino-cli upload` 烧录到 N16R8（各段 Hash verified）；最新 App/测试 App 已安装，真机确定性回归 11/11 通过。
- 未完成：OTG 插拔需物理线缆无法远程执行；已定位「不广播」根因为 NVS 旧配对状态，`erase_flash` 重刷后 `AI Fei Bluetooth HID` 已实测广播，但 Mac `BleakClient.connect()` 卡在需人工确认的配对弹窗、App GATT 客户端无 shell 入口，GATT 控制通道、断链释放与跨核并发压测仍未验。AC-004 仍按 `p033` 挂账，不销账。

## 真机补验记录（2026-12-03）

- `90bdcad` 修复私有服务注册、写特征权限、MTU 与双模 HID 初始化。魅族 20 App 直接连接 ESP32 后，错误 token 拒绝、正确 token 鉴权、重复建立 GATT 会话、串行编号指令 13/13 及连续 `ping` 50/50 均通过。OTG 插拔、断链/超时释放、跨核并发写入继续挂 `p033`。
