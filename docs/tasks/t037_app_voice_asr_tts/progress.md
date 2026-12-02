---
tid: "t037"
slug: "app_voice_asr_tts"
title: "Android App 语音识别接入、本地离线 TTS 与半双工防自激"
status: "done"
branch: "t037_app_voice_asr_tts"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "4bc642c4e7364807ec8a65b3ee4bc96b2e1391a5"
spec_source_sha: "4bc642c4e7364807ec8a65b3ee4bc96b2e1391a5"
depends_on: ""
conflicts_with: ""
note: "路线3脱离Mac改造：外部ASR、系统TTS与播报静音; 用户授权移除 t034/t036 硬依赖：两者仍在其它会话 active 且占用真机，t037 按同类先例只做离线部分，从 main 起步；ASR/TTS 与 BLE 音频、中文输入接口对齐留待集成阶段核对"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:25:00+08:00：用户硬约束——魅族 20 与 ESP32 板被其他会话占用，本 task 只做离线部分；`[deploy] AC-004` 不上真机，登记 `p035`。`run-begin` 因 `depends_on=t034,t036` 均为 active 被拒；用户授权移除两条硬依赖，按 `t034` 先例从 main 起步，依赖图改动单独提交 `4bc642c`。
- 2026-12-02T22:30:00+08:00：新增 `voice/voice_codec.kt`（IMA ADPCM 解码、16kHz/16-bit 单声道 WAV 封装、序号连续性校验与溢出/超时丢弃）、`voice/asr_client.kt`（OpenAI 兼容 multipart 客户端与可区分错误）、`voice/tts_controller.kt`（离线 TTS 语言检查、半双工静音协调、ASR→TTS 会话编排）、`voice/voice_bridge.kt`（BLE 回调集成接缝）。`MuteControl` / `TtsEngine` 作为接口保留，具体 GATT 绑定待 t034/t036 合入后集成阶段核对。
- 2026-12-02T22:34:00+08:00：自查修复 ASR Base URL 已含 `/v1` 时端点重复拼接问题，补回归用例。
- 2026-12-02T22:36:00+08:00：`pytest tests/unit -q` 362 passed；`:app:testDebugUnitTest` 新增 16 条 voice 单测全通过；`assembleDebug`、`lintDebug`、`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped 均通过。黑盒真机用例按硬约束未执行，登记 `p035`。
- 2026-12-02T22:38:00+08:00：Round 1 full 双轴 review PASS，零 finding，`reviewed_scope` `e0fcd4c34a5a8a34`；严格 preflight 通过。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T22:38:00+08:00)

Round 1 零 finding。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足（离线范围）；`[deploy] AC-004` 真机联调按用户硬约束登记 `p035` 待补
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest tests/unit -q` 362 passed；`:app:testDebugUnitTest` voice 16 条新增用例全通过、`:testapp:testDebugUnitTest`、`assembleDebug`、`lintDebug` 通过；`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped
- 黑盒：`docs/blueprint/testing.md` 的真机语音往返需 N16R8 + INMP441 + 魅族 20 且设备被其他会话占用，按用户硬约束未执行；AC-004 与离线中文 TTS 语音包验证登记 `p035`，离线侧以 JVM 单测覆盖编解码、ASR 错误分支与静音状态机
- review：Round 1 独立 code/test 双轴审查 PASS（零 finding，`reviewed_scope` `e0fcd4c34a5a8a34`）；AC-001/002/003 为 `re_verified`，AC-004 为 `trust_prior`（部署态真机行为待 `p035` 补验）
- AC 判定：见 `task.md` 行内打勾；AC-004 勾选仅表示实现侧交付完成，真机联调未执行且已登记 `p035`

### 结果摘要

- 交付 App 端语音链路：BLE 音频帧重组/IMA ADPCM 解码/WAV 封装、OpenAI 兼容 ASR 客户端、系统离线 TTS 与半双工静音协调；异常路径必定恢复监听，不永久静音。
- 遗留：`p035`——AC-004 真机语音往返与离线中文 TTS 语音包补验；BLE GATT 音频/连接管理接口对齐留待集成阶段核对。

### 长期文档闭环

- `docs/blueprint/architecture.md`：补充 App 语音接收、外部 ASR、本地离线 TTS 与半双工防自激链路及集成接缝说明。
- `docs/blueprint/domain.md`：新增语音会话、音频帧、ASR 接口、半双工静音术语与边界。
- specs_index: not_applicable: `task.md` 关联 spec 为无，无长期 spec 变更。

## 真机补验记录（2026-12-02）

- 最新 App/测试 App 已安装；系统媒体确定性回归 11/11 通过；手机保留 `AI Fei Bluetooth HID` 配对记录。
- 未完成：10 轮唤醒-录音-ASR-TTS 需要 INMP441 物理输入与已配置的 ASR Key，本会话无法提供语音；离线中文 TTS 包、误唤醒与微信并发未测。AC-004 继续挂 `p035`，不销账。

## 真机补验记录（2026-12-03）

- 魅族 20 可枚举 Google 与 Qualcomm 两个 TTS 服务。离线中文语音包和实际播报尚未确认，继续挂 `p035`。
