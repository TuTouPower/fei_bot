# Task review t038（reviewer_focus: 测试）

- task：`t038_app_local_agent_orchestrator`
- spec：`docs/tasks/t038_app_local_agent_orchestrator/task.md`
- diff_anchor：`98fa73eb4309792990ea0bf183ec3424708aa734`
- target：`git diff 98fa73eb4309792990ea0bf183ec3424708aa734`
- round：1
- reviewed_at：2026-12-02T23:16:36+08:00
    reviewed_scope: 19d45b353843650d

## Findings

### t038_test_f001 - AC-003「模型标记高风险→挂起并语音提示」无运行时测试，实现忽略 decision.risk 制造假绿

- 严重度：important
- 锚点：AC-003（"模型标记为支付/删除等高风险动作时，编排器立即挂起停止任何点击与按键，语音提示用户本人操作"）
- 位置：`src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt:98-123`、`src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt:36,123,129`、`src/app/src/test/java/com/aifei/agent/agent/VlmProtocolTest.kt:69-76`、`src/app/src/test/java/com/aifei/agent/agent/LocalAgentRuntimeTest.kt:141-148`
- 问题：AC-003 已打勾，但打勾所依赖的测试没有一条触达"模型标记高风险"时的编排器行为。`ActionParser.parse` 在 `vlm_protocol.kt:129` 对 `risk=true` 返回 `Decision(risk=true, action=null)`，而 `LocalAgentRuntime.run()` 全函数从不读取 `decision.risk`：在 `local_agent_runtime.kt:122-123` 直接命中 `decision.action ?: return STATUS_BLOCKED_DECISION("模型未给出动作")`，既不返回 `BLOCKED_RISK`，也不调用 `feedback.notify`。即模型按 system prompt（`vlm_protocol.kt:49-50`）在支付/删除场景返回 `risk=true` 且不给动作时，用户收不到"请本人操作"的语音播报。测试侧：`VlmProtocolTest.risk response is parsed without an action` 只断言解析器输出（`decision.risk`、`action==null`），不触达编排器；`LocalAgentRuntimeTest` 10 个用例无任何 `Decision(risk=true)` 输入；`risk snapshot blocks before model call`（`LocalAgentRuntimeTest.kt:141-148`）只断言 `STATUS_BLOCKED_RISK` 与无动作，未断言 `feedback.messages` 含提示。结果：32 个新增单测全绿，但 AC-003 的安全关键子句既无有效测试证据、实际行为也缺语音提示。另注：`vlm_protocol.kt:20-31` 的 `AgentAction` 不含 `risk` 语义，若模型违规同时给出 `risk=true` 与 `Tap`，`textOf(Tap)` 返回空串（`local_agent_runtime.kt:178-183`），动作会被直接执行。
- 建议：`LocalAgentRuntime.run()` 在 `local_agent_runtime.kt:122` 之前按 `decision.risk` 分支，返回 `STATUS_BLOCKED_RISK` 并 `feedback.notify("检测到高风险动作，已暂停，请本人操作")`；`LocalAgentRuntimeTest` 新增 `Decision(risk=true)` 用例，断言不执行动作、`status==BLOCKED_RISK`、`feedback.messages` 含本人操作提示；同时给 `risk snapshot blocks before model call` 补 `feedback` 断言。

### t038_test_f002 - AC-001「系统加密存储」仅有委托层测试，AndroidKeystoreSecretStore 零覆盖

- 严重度：minor
- 锚点：AC-001（"API Key 使用系统加密存储保存（不写入明文日志或普通 SharedPreferences）"）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/LocalAgentStoreTest.kt:16-20,23-43`、`src/app/src/main/java/com/aifei/agent/agent/secret_store.kt:22-64`
- 问题：`config survives reload while api keys stay in the secret store` 用 `FakeSecrets`（内存 `mutableMapOf`）完全替换 `AndroidKeystoreSecretStore`。该用例只能证明 `LocalAgentStore.saveConfig` 把密钥委托给 `SecretStore.write`、且未写入 `local_agent` 明文 SharedPreferences；无法证明 `AndroidKeystoreSecretStore.write` 真的用 AES-GCM/Keystore 把密文写入 `local_agent_secrets`。若真实实现把明文写进该 prefs，全部单测仍通过。`AndroidKeystoreSecretStore` 无任何测试覆盖。按边界 mock 规则，AC-001 的可观察失败模式（密钥不落明文 prefs）已被测试，故为覆盖扩展而非 AC 完全无测试。
- 建议：补一个 Robolectric 下 `AndroidKeystoreSecretStore` 的 round-trip 用例（write 后 prefs 内为 Base64 密文且不等于明文、read 还原明文）；若 Robolectric 不支持 AndroidKeyStore provider，在 `progress.md` 登记该测试性缺口。

### t038_test_f003 - HardStopTest 冻结时钟下的 elapsed==0 为空洞断言

- 严重度：minor
- 锚点：AC-003（"触发硬急停时 1 秒内取消任务队列、断开本次请求并下发 HID 全键释放"）
- 位置：`src/app/src/test/java/com/aifei/agent/agent/HardStopTest.kt:11-18`
- 问题：`val clock = AtomicLong(1_000L)` 注入 `nowMs` 后永不推进，`HardStopController.trigger()` 内 `nowMs() - started` 恒等于 0，`assertEquals(0L, elapsed)` 对任意实现都成立，无法发现"取消回调耗时超过 1 秒"的失败。该计时断言空洞。AC-003 的 1 秒预算实际由 `LocalAgentRuntimeTest.kt:184-190` 的真实时钟用例（`System.currentTimeMillis`，`elapsed < 1_000L`）覆盖，故不构成 AC 无证据。
- 建议：把 fake clock 改为可推进的 `AtomicLong`，在 cancel 回调内 `clock.addAndGet(1_500)`，让 `elapsed` 断言真正区分超预算；或删除该恒真断言，将计时验证集中在唯一真实时钟用例。

## 结论

- 前轮 finding 复核：无（Round 1）
- 改测方向复核：无。`git diff` 显示 7 个测试文件均为新增（状态 `A`），未修改任何既有测试，不存在"迁就实现"的改测。
- 本轮新发现：3 条（1 important / 2 minor）
- 未进表的提示：
    - `org.json` 处理正确：触及 `org.json` 的 `VlmClientTest`、`VlmProtocolTest`、`LocalAgentStoreTest` 均标注 `@RunWith(RobolectricTestRunner::class)`，纯 JVM 测试类不引用 `org.json`；`src/app/build.gradle.kts:38` 开启 `isIncludeAndroidResources`，org.json 在 Robolectric 下为真实实现而非 Android stub。
    - AC-004 契约区 drift（由真机端到端改写为离线准备就绪 + p037）经上下文区"依赖与约束"记载"经用户授权移除 t036 硬依赖"，AC 文本自述"本打勾仅确认离线准备就绪，不代表真机结果"，`docs/pending/p037_t038_offline_mac_free_agent_verify.md` 已如实登记，判为用户确认的变更，不出 finding。
    - 前台切换复核（`local_agent_runtime.kt:112-115`）无对应用例（`FakeObserver` 始终返回同一快照）；`VlmProtocolTest` 未覆盖 `swipe`/`wait`/`back`/`home` 等 action；均属"可再加 case"，minor 级，不进表。
    - 环境无 Java Runtime，无法重跑 `:app:testDebugUnitTest`；已只读核对 `src/app/build/test-results/testDebugUnitTest/` 既有结果 23 文件 / 98 项 / 0 失败 / 0 跳过，属实施侧既往产物。测试代码本身已逐文件静态复核。
    - `git status --porcelain --untracked-files=all` 无 reviewer 不可见的未跟踪交付文件。
- 总体判断：AC-003 关键安全子句（模型标记支付/删除→挂起并语音提示）无有效测试且运行时不读 `decision.risk`、无语音播报，构成未解决 important blocker 与 TICK-VOID，判 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`LocalAgentStoreTest` 4 用例覆盖配置/历史/记忆持久化、按天数与条数清理、密钥不落入 `local_agent` 明文 prefs；`LocalAgentConfigTest` 覆盖边界与清理逻辑；加密实现零覆盖已列 f002（minor，非 blocking）。
- AC-002：TICK-VALID，re_verified。`LocalAgentRuntimeTest` 10 用例覆盖第 0 层直达、finish/ask_user 收敛、步数上限、连续无变化、旧帧与执行后缺新帧拒绝（BLOCKED_STALE）；`VlmClientTest`/`VlmProtocolTest` 覆盖 OpenAI 兼容请求、Bearer 鉴权、解析容错与错误码；均触达生产逻辑、断言用户可观察状态与副作用。
- AC-003：TICK-VOID，re_verified。锁屏/FLAG_SECURE/密码框/高风险文本由 `RiskGuard.evaluate` 与运行时覆盖，硬急停由 `HardStopTest`+`VlmClientTest`+运行时真实时钟覆盖；但"模型标记支付/删除等高风险→挂起并语音提示"无任何用例，且运行时忽略 `decision.risk`（`local_agent_runtime.kt:122-123` 无 `feedback.notify`），见 f001（important）。
- AC-004：TICK-VALID，trust_prior。`[deploy]` AC 的真机部分按可测试性声明不可离线复验；已静态复核 7 个新增单测文件与 Robolectric 配置、既有 98 项 0 失败结果，真机全链路如实登记 `p037`；环境无 Java 未能重跑。

coverage = 3 / 4

verdict: FAIL

## Round 2 (2026-12-02T23:21:34+08:00)

reviewed_scope: 5369fd4d7cd45aef

- 本轮范围：`git diff 98fa73eb4309792990ea0bf183ec3424708aa734` 当前完整 worktree（含 `git add -N` 新增的 `AesGcmCodecTest.kt`），逐文件重读，不沿用 Round 1 快照。指纹由 `19d45b353843650d` 变为 `5369fd4d7cd45aef`；`git status --porcelain --untracked-files=all` 无 reviewer 不可见的未跟踪交付文件（`review_code.md` / `review_test.md` 为流程文件，不计入指纹）。

### 前轮 finding 复核

- **t038_test_f001（important）：已消除**。`local_agent_runtime.kt:112-115` 新增 `if (decision.risk)` → `STATUS_BLOCKED_RISK` / `blockedReason="模型标记高风险"` / `feedback.notify("检测到高风险，已暂停，请本人操作")`；`:170-174` 的 `runFastPath` 在动作前新增 `RiskGuard.reason(observer.snapshot().copy(suspiciousText = goal))` 检查。测试侧 `LocalAgentRuntimeTest.kt:152-159` 的 `model risk flag stops the loop and speaks a prompt` 用 `Decision(risk=true, frameSeq=null)` 真实触达该分支，断言 `BLOCKED_RISK` + `blockedReason` 精确值 + 无动作 + feedback 含"请本人操作"；`:162-169` 的 `fast path is blocked on a locked device` 证明第 0 层直达在锁屏下不再下发动作；`:142-149` 的既有 risk 用例补了 feedback 断言。三条断言均绑定生产分支与用户可观察提示，非恒真、未 mock 被测逻辑。
- **t038_test_f002（minor）：已消除**。`secret_store.kt:21-48` 把 AES-GCM 帧格式抽为纯 `AesGcmCodec`，`:51-68` 的 `AndroidKeystoreSecretStore.read/write` 改为调用该 codec（测试不再用平行实现冒充覆盖）。新增 `AesGcmCodecTest.kt` 3 用例：round-trip 密文不等于明文且可还原、异密钥解密返回 null、篡改末字节被 GCM 认证拒绝，均为真实加解密断言。`progress.md:34` 已如实登记 Robolectric 无 `AndroidKeyStore` provider、Keystore 取密钥包装层留待 `p037` 真机核对，缺口有归属。
- **t038_test_f003（minor）：已消除**。`HardStopTest.kt:10-17` 在 cancel 回调内 `clock.addAndGet(1_500L)`，断言 `elapsed==1500`；该断言在 `trigger()` 不调用回调（elapsed=0）或多调用一次（elapsed=3000）时均失败，恒真性消除，且覆盖 AC-003 的 1 秒预算测量语义。

### 改测方向复核

- 本轮三处既有测试改动（`LocalAgentRuntimeTest` 两条 risk 用例、`HardStopTest` 计时用例）均由前轮 finding 驱动，方向是**增强断言**（补 feedback 精确断言、补风险分支、把恒真计时改为可失败计时），不是让断言迁就当前实现。无"实现驱动测试"。

### 本轮新发现

#### t038_test_f004 - HardStopTest 改写丢失「多注册请求全部取消一次」的断言

- 严重度：minor
- 锚点：AC-003（"1 秒内取消任务队列、断开本次请求并下发 HID 全键释放"）；归属「改测审查 / 删 expect」
- 位置：`src/app/src/test/java/com/aifei/agent/agent/HardStopTest.kt:10-17`
- 问题：Round 1 的 `trigger cancels every registered request exactly once` 同时注册两个取消回调并断言 `first==1`、`second==1`；Round 2 改写为 `trigger elapsed reflects time spent in cancel callbacks` 后仅注册一个回调，两条"每个已注册请求均被取消且仅一次"的断言未在任何用例中补回。当前 `HardStopController.trigger()` 用 `cancellables.forEach { ... }`（`hard_stop.kt:33-35`）遍历全部请求；若实现退化为"只取消第一个回调"，本轮测试仍会通过（单个回调推进时钟 1500ms、`elapsed==1500` 成立），AC-003 的"取消任务队列"缺少回归保护。`VlmClientTest` 仅覆盖单个 `call.cancel()` 的注册/注销，不构成等价替代。属覆盖扩展，非 AC 完全无测试。
- 建议：在 `HardStopTest` 增加一条注册两个回调、各自断言调用次数为 1 的用例，或在计时用例中同时注册第二个回调并断言其被调用一次。

### 未进表的提示

- 验证事实：只读核对 `src/app/build/test-results/testDebugUnitTest/` 当前结果（全部 2026-12-02T23:19 重跑），8 个 agent 测试类共 38 项 / 0 失败 / 0 跳过；app 全量 104 项 / 0 失败 / 0 跳过。派审自述的 102 passed 与 XML 的 104 项存在 2 项差异，但不影响 ANY AC 判定（0 失败）；环境仍无 Java Runtime，未能独立重跑 Gradle，测试代码按静态复核判定。
- `org.json` 处理仍正确：新增 `AesGcmCodecTest` 为纯 JVM 加密测试，不触及 `org.json`；原有三个 Robolectric 标注类不变。
- AC-004 的 p037 声明与契约区 drift 判定同 Round 1，未变；`progress.md:34` 新增的 Keystore 包装层缺口有 `p037` 归属，符合"遗留须指向 pNNN"。
- Round 1 结论段列出的前台切换复核、`swipe`/`wait`/`back`/`home` action 覆盖扩展仍为可加 case 级，未进表。

### 总体判断

- 前轮唯一 blocking finding（f001/AC-003）及两条 minor 均经当前文件与生产代码独立复核确认修复；本轮无新增 critical/important，仅一条 minor（f004）。全部 AC 测试轴判定为 TICK-VALID，判 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。f002 已修：`AesGcmCodec` 为生产真实调用路径，3 个 JVM 用例覆盖 round-trip/异密钥/篡改拒绝；`LocalAgentStoreTest` 继续覆盖配置/历史/记忆持久化、按天数与条数清理、密钥不落明文 prefs；Keystore 包装层缺口已登记 `p037`。
- AC-002：TICK-VALID，re_verified。`LocalAgentRuntimeTest` 现 12 用例覆盖第 0 层直达、finish/ask_user 收敛、步数上限、连续无变化、旧帧与执行后缺新帧拒绝（BLOCKED_STALE）；`VlmClientTest`/`VlmProtocolTest` 覆盖 OpenAI 兼容请求、Bearer 鉴权、解析容错与错误码；均触达生产逻辑，断言用户可观察状态与副作用。
- AC-003：TICK-VALID，re_verified。f001 已修：`local_agent_runtime.kt:112-115` 消费 `decision.risk` 返回 `BLOCKED_RISK` 并播报本人操作，`:170-174` 第 0 层直达前跑 `RiskGuard`；`LocalAgentRuntimeTest.kt:142-169` 三条用例以精确 status/reason/feedback 断言锁定这些分支；硬急停由 `HardStopTest`+真实时钟用例覆盖（f004 为非阻断的多回调覆盖扩展）。
- AC-004：TICK-VALID，trust_prior。`[deploy]` AC 的真机部分按可测试性声明不可离线复验；已静态复核 8 个新增单测文件、Robolectric 配置与当前 104 项 0 失败结果，真机全链路如实登记 `p037`。

coverage = 3 / 4

verdict: PASS
