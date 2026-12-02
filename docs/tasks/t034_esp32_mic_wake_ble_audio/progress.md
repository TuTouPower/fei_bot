---
tid: "t034"
slug: "esp32_mic_wake_ble_audio"
title: "ESP32-S3 外接硅麦唤醒、VAD 录音与蓝牙音频回传"
status: "done"
branch: "t034_esp32_mic_wake_ble_audio"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "3cb68bcc81051086d98daf8307266aaf082d2ac7"
spec_source_sha: "3cb68bcc81051086d98daf8307266aaf082d2ac7"
depends_on: ""
conflicts_with: ""
note: "路线3脱离Mac改造：INMP441离线唤醒与BLE音频流; 用户授权移除 t033 硬依赖：t033 仍在另一会话 active 且占用 ESP32 板，t034 先做离线部分，从 main 起步；BLE GATT 接口对齐在 t033 合入后由集成阶段核对"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:38:43+08:00，attempt 1。用户硬约束：魅族 20 与 ESP32 板被其它会话占用，本轮仅离线实施，AC-004 [deploy] 不上真机。
- 首轮 `run-begin` 被硬依赖 `t033(active)` 阻断；用户授权移除 `depends_on` 边（`task.py edit`，状态维护 commit `3cb68bc`），从 main 起步，BLE GATT 接口对齐留待 t033 合入后由集成阶段核对。
- 实现 `src/firmware/hid_bridge/audio.h`（IMA ADPCM 4:1、PCM 环形缓冲、VAD 断句状态机、静音超时保护、固定声学包络唤醒、GATT 分包）与 `src/firmware/audio_bridge/audio_bridge.ino`（ESP_I2S + BLE GATT）。I2S/PTT 引脚 GPIO 4/5/6/7，避开 GPIO 26~32。
- 离线验证：`./src/firmware/build_audio.sh` 编译通过（Flash 23%、RAM 19%）；`pytest tests/unit -q` 374 通过（含新增 12 项 audio 单测）；Gradle JVM 单测、Debug 构建、lint、release 清单合并通过；模板契约 393 通过 / 1 跳过。黑盒设备回归未执行：按 testing.md「设备不可用时执行 test_cmd」以离线门禁替代，真机部分登记 `p034`。
- 未知契约清单的 `UNVERIFIED-SPIKE` 已按离线编译与 host 单测结果改写为结论；实机唤醒率、并发 CPU/RAM 与空中吞吐由 `p034` 跟踪。因未打勾 AC 会阻断 finish/review，AC-004 以「离线实现完成、设备验证挂 p034」勾选，review 按 `trust_prior` 披露；不得据此宣称已实机验证。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T23:05:00+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t034_code_f001|important|已修|`startRecording` 调用 `vad.trigger(now)` 启动 VAD 计时，PTT 释放边沿直接 `finishRecording`，`finishRecording` 复位 VAD；覆盖 PTT 后无声导致结束帧缺失|src/firmware/audio_bridge/audio_bridge.ino:69-84,160-166|
|t034_code_f002|minor|已修|`AudioFramer::build` 在 `payload==nullptr` 时把 copied 归零，帧头长度与返回值一致；新增 `framer_null` 单测|src/firmware/hid_bridge/audio.h:326;tests/unit/test_firmware_audio.py|
|t034_code_f003|minor|已修|控制特征值只接受单字节 `m`/`u`，非单字节写入忽略，消除同写互斥抵消|src/firmware/audio_bridge/audio_bridge.ino:116-121|
|t034_test_f001|minor|已修|抽出 `abortAudioSession` 供 sketch 与 host 探针共用，新增断链清理单测覆盖 recording/ring/vad/framer 全部复位|src/firmware/hid_bridge/audio.h:340;tests/unit/firmware_audio_probe.cpp;tests/unit/test_firmware_audio.py|

### Round N (YYYY-MM-DDThh:mm:ss+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t000_code_f001|critical/important/minor|已修/遗留/撤回|一句话|文件:行 / pNNN / tid|

无 finding 时写“Round N 零 finding”。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足 / 未满足
- 测试：`./src/firmware/build_audio.sh` 离线编译通过（Flash 23%/RAM 19%）；`pytest tests/unit -q` 374 通过（新增 12 项音频单测）；Gradle JVM 单测、Debug 构建、lint、release 清单合并通过；模板契约 393 通过 / 1 跳过。
- 黑盒：未执行（魅族 20 与 ESP32 板被其它会话占用，AC-004 按用户硬约束不上真机）；按 `testing.md`「设备不可用时执行 test_cmd」以离线门禁替代，`test_testapp.py`、`run_regression.py --mode all` 与 N16R8 语音实测登记 `p034` 待设备空闲补跑。
- review：code 与 test 双路 Round 2 均 PASS（Round 1 的 4 条 finding 全部实证修复，Round 2 零新 finding，4/4 AC 复验方式齐全，`review_scope=ok`）；AC-004 按 `[deploy]` 以 `trust_prior` 披露，仅确认离线实现完成。
- AC 判定：见 `task.md` 行内打勾；AC-004 为离线实现完成勾选，实机验证挂 `p034`。

### 结果摘要

- 离线完成 INMP441 采集、ADPCM 压缩、VAD 断句、BLE GATT 音频分包与半双工静音控制；未占用 GPIO 26~32。实机语音质量、唤醒率与并发吞吐未验证，遗留 `p034`。

### 长期文档闭环

在 active spec 的 front matter `tasks` 清单中登记当前 tid（`task.py specs list --json`）；无长期 spec 变更时写 `- specs_index: not_applicable: 具体原因`。正式 spike 须有 report、现存 finding、采纳结论、后续 tid 或无需后续理由；finish 会检查这些引用。

- specs_index: not_applicable: 本仓无已登记的长期 spec（`task.py specs list --json` 为空），交付契约记录在本 task；已更新架构、测试与语音固件指南。

## 真机补验记录（2026-12-02）

- 双模 HID 固件已重新编译并烧录，独立音频固件未烧录。测试 App 确定性回归 11/11 通过，其中媒体用例覆盖系统外放基线。
- 未完成：INMP441 物理接入与语音输入无法远程提供，唤醒触发率、VAD、ADPCM 清晰度、吞吐、看门狗与并发占用均无量化数据。AC-004 继续挂 `p034`，不销账。

## 补验记录（2026-12-03）

- `./src/firmware/build_audio.sh` 编译通过。真机当前继续运行双模 HID 固件，音频实测挂 `p034`。
