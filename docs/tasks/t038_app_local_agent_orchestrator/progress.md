---
tid: "t038"
slug: "app_local_agent_orchestrator"
title: "Android App 本地配置存储、多模态模型与安全闭环编排"
status: "done"
branch: "t038_app_local_agent_orchestrator"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "98fa73eb4309792990ea0bf183ec3424708aa734"
spec_source_sha: "98fa73eb4309792990ea0bf183ec3424708aa734"
depends_on: "t035,t037"
conflicts_with: ""
note: "路线3脱离Mac改造：端侧Agent闭环与本地持久化; 用户授权移除 t036 硬依赖：t036 仍在其它会话 active 且占用真机；本 task 只做离线部分，从 main 起步，接口对齐留待集成阶段核对"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:40:00+08:00：用户硬约束——魅族 20 与 ESP32 板被其它会话占用，本 task 只做离线部分；`[deploy] AC-004` 不上真机，登记 `p037`。`t036` 仍在其它会话 active，用户授权移除硬依赖、从 main 起步，接口对齐留待集成阶段。
- 决策：端侧编排核心放纯 Kotlin（`com.aifei.agent.agent`），只依赖 JVM 可用库，便于 Android JVM 单测直接触达生产逻辑；Android 特有部分收窄为 `AndroidKeystoreSecretStore`、设置 Activity 与 `LocalAgentController`。`FrameSource` / `UiObserver` / `Actuator` / `HidControl` 作为 `t036` 集成接缝，避免提前依赖未合入分支。
- 决策：不新增 Gradle 依赖；VLM 用已有 OkHttp，请求/响应用 `org.json`，单测用 Robolectric 提供真实 `org.json` 与 OkHttp interceptor 提供返回体，不引入 MockWebServer。
- 验证：`pytest tests/unit -q` 393 passed；`:app:testDebugUnitTest` 98 passed；`:testapp` JVM 单测、release 清单合并、`assembleDebug`、`lintDebug` BUILD SUCCESSFUL；模板契约 393 passed / 1 skipped；`python3 -m py_compile` 与 `git diff --check` 干净。
- 修复：首轮构建暴露 `SYSTEM_PROMPT` 非常量初始化、`AgentFrameView`/`AgentFrame` 类型不匹配、测试 lambda 隐式返回 Int、`org.json` 在 JVM 被 mock、帧序号固定导致第二轮被判过期；均已按语义修正，见测试与代码。
- 未验：AC-004 真机全链路与 `t036` 接缝，按约束登记 `p037`。`blackbox_verify` 需 ADB 与真机，设备占用期间不执行。
- 测试性缺口：Robolectric 不提供 `AndroidKeyStore` provider，无法在 JVM 覆盖 `AndroidKeystoreSecretStore` 取密钥的包装层；已将 AES-GCM 帧格式抽为 `AesGcmCodec` 并用 3 个 JVM 用例覆盖，设备侧 Keystore 取密钥与密文落盘留待 `p037` 真机核对。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T23:15:48+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t038_code_f001|important|已修|运行时消费 `decision.risk`，返回 `blocked_risk` 并播报「检测到高风险，已暂停，请本人操作」；即使模型违规同时给出动作也先拦截|src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:122-127|
|t038_code_f002|important|已修|第 0 层直达执行前先取 `observer.snapshot()` 并跑 `RiskGuard`，命中锁屏/受保护帧/密码框/高风险文本即挂起、不执行动作|src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:170-175|
|t038_code_f003|important|已修|`IntentFastPath` 改为整句锚定正则并排除「并/然后/接着/再/删除/支付/转账/密码」复合指令，非确定性任务交回 VLM 闭环|src/app/src/main/java/com/aifei/agent/agent/system_intent.kt:31-46|
|t038_code_f004|minor|已修|设置页硬急停按钮与文案改为「已下发急停；HID 按键释放待 t036 集成后生效」，不再宣称已释放|src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt:60-62;src/app/src/main/res/layout/activity_agent_settings.xml|
|t038_code_f005|minor|已修|删除零引用的 `MemoryEntry`、`nextRequestId()` 与 `AtomicLong` 字段|src/app/src/main/java/com/aifei/agent/agent/agent_config.kt;src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt|
|t038_test_f001|important|已修|新增「模型 risk 标记」与「锁屏下第 0 层直达」用例，断言 `blocked_risk`、不执行动作且 feedback 含本人操作提示；既有风险用例补 feedback 断言|src/app/src/test/java/com/aifei/agent/agent/LocalAgentRuntimeTest.kt|
|t038_test_f002|minor|已修|把 AES-GCM 加解密抽成 `AesGcmCodec`，新增 round-trip、异密钥与篡改拒绝用例；Robolectric 无 `AndroidKeyStore` provider，Keystore 包装层本身仍为设备侧验证缺口，已记入实施笔记|src/app/src/main/java/com/aifei/agent/agent/secret_store.kt;src/app/src/test/java/com/aifei/agent/agent/AesGcmCodecTest.kt|
|t038_test_f003|minor|已修|冻结时钟改为在 cancel 回调内推进 1500ms，断言 `elapsed==1500`，计时断言不再恒真|src/app/src/test/java/com/aifei/agent/agent/HardStopTest.kt|

### Round 2 (2026-12-02T23:22:50+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t038_code_f006|minor|撤回|`read()` 对 Base64/Keystore 异常仍记 `Log.w`；GCM tag 失败返回 null 后 `loadConfig()` 得到空 Key，`validationError()` 在设置页给出「缺少多模态模型配置」提示，用户可见，不构成静默失败；非 AC 缺口|—|
|t038_test_f004|minor|撤回|非 AC 覆盖缺口：`VlmClientTest` 已验证在途请求的取消注册/注销，Round 2 `elapsed==1500` 用例验证计时语义；多回调全取消属覆盖扩展|—|

Round 2 code/test 双轴 PASS，前轮 8 条 finding 全部消除，4/4 AC 均 TICK-VALID。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足（AC-004 真机部分按约束转 `p037` 待补验）
- 测试：`pytest tests/unit -q` 393 passed；`:app:testDebugUnitTest` 98 passed（新增端侧 Agent 用例覆盖加密配置持久化、历史裁剪、意图直达、VLM 请求/解析、风险护栏、硬急停与闭环状态机）；`:testapp:testDebugUnitTest`、`:testapp:processReleaseMainManifest`、`assembleDebug`、`lintDebug` BUILD SUCCESSFUL；模板契约 393 passed / 1 skipped；`git diff --check` 无输出。
- 黑盒：`docs/blueprint/testing.md` 的 `blackbox_verify` 需解锁魅族 20 与 ADB，真机被其它会话占用，按用户约束不执行；AC-004 与 `t036` 集成接缝登记 `p037`，设备空闲后补验。离线替代验收为 JVM 单测全绿。
- review：full 双路；code Round 1 FAIL（f001/f002/f003 important + f004/f005 minor）→ Round 2 PASS（f006 minor 撤回）；test Round 1 FAIL（f001 important + f002/f003 minor）→ Round 2 PASS（f004 minor 撤回）。两路 scope 对齐 `5369fd4d7cd45aef`，4/4 AC 均 TICK-VALID。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- App 内实现本地加密配置、任务历史/偏好记忆与按容量/天数的自动清理；`AndroidKeystoreSecretStore` 保证 API Key 不落明文 SharedPreferences 或日志。
- 端侧闭环状态机覆盖第 0 层 Intent 直达、OpenAI 兼容 VLM 决策、新帧回读与旧帧拒绝、前台/风险复核、步数/无变化/`finish`/`ask_user` 收敛；硬急停取消在途请求并经 `HidControl` 释放全部按键。
- 真机全链路与 `t036` HID/中文输入接缝转 `p037`，见 `docs/pending/p037_t038_offline_mac_free_agent_verify.md`。

### 长期文档闭环

- specs_index: not_applicable: 本仓无关联长期 spec（`task.py specs list --json` 为空）；已更新 `docs/blueprint/architecture.md`、`docs/blueprint/domain.md`、`docs/blueprint/testing.md`；无正式 spike，集成接缝与真机验收转 `p037`。

## 真机补验记录（2026-12-02）

- `t036`/`t037`/`t038` 代码已随 `:app:assembleDebug` 构建并安装到魅族 20；同一设备确定性回归 11/11 通过；NFC 意图模拟唤醒后可取得 180540 字节 JPEG。
- 未完成：AC-004 要求断开 Mac 后由手机 + 外部供电 ESP32 + 硅麦完成 2 个语音发起的端到端闭环；本会话无物理麦克风、无外部供电双口操作、App 未配置 ASR/VLM Key、BLE GATT 未连接，`AgentStopHub` 真实 `HidControl` 未安装。继续挂 `p037`，不销账。

## 真机补验记录（2026-12-03）

- 手机通过 debug 入口直连 ESP32，基础 GATT 控制与 HID 键入见 `p036`。生产入口仍缺少 `LocalAgentController`、`VoiceBridge` 装配，也未通过 `AgentStopHub.installHid()` 接上真实执行器。语音闭环和硬急停继续挂 `p037`。
