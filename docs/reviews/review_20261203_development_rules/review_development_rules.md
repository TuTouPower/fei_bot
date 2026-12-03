# 开发铁律全仓审阅

审阅基线为 `52460396a643ebb8b70a680ab88021efe43ab498`，含本仓 [开发铁律](../../../AGENTS.md#%E5%BC%80%E5%8F%91%E9%93%81%E5%BE%8B)。开工时 `main` 指向 `24df71c7bc2a1d69bf839985911c29d5a1399d49`，工作区与暂存区均干净，领先本地 `origin/main` 记录 17 个提交。

审阅覆盖基线 674 个 Git 跟踪条目。671 个文本条目共 84,869 行，包含 31 个符号链接记录、项目源码、构建配置、测试、模板工具链及现行与历史文档。另 3 个二进制条目为 Gradle Wrapper JAR、测试 WAV 和测试 MP4，通过对应入口及消费路径核对。审阅按固定 Git 快照盘点，对全部文本应用六条规则对应的检索，再对命中点追查调用方、源码、测试、契约和历史决策。Git 忽略的本地数据、凭据、构建产物及仓库外模板源均在快照范围之外。

判定以可定位证据为准。一次性数据迁移按「数据安全」核对，持续承担旧协议、旧入口或旧行为按「零兼容性负担」核对。Android 11+ 支持、外部接口与 ROM 差异回退属于明确产品需求。已注明时点的历史决策以当时语义读取。另外使用隔离目录验证同步回滚失败，用内存替身验证 HID 状态解析。五个 Mac 编排、HID、中文输入与文档一致性单测文件共 150 项通过。真机、刷写与外部服务行为采用仓内现有证据。

## 架构至上

01. **日常模式与模型约束互相抵消。** 端侧运行时按日常模式允许当前常规 App，VLM 系统提示仍要求对测试 App 和系统界面以外的前台一律标记风险，提示构造未按 `scopeMode` 切换。模型遵从提示时，已通过本地策略的日常任务也会被阻断。同一执行边界因此由两个规则来源给出不同结论。 [VLM 提示与请求](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt#L43)、[模式放行](../../../src/app/src/main/java/com/aifei/agent/agent/system_intent.kt#L26)、[总装传入模式](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L278)、[架构契约](../../blueprint/architecture.md#L57)。

02. **HID 状态协议随客户端分裂。** 同一固件为合一模式输出 `usb_abs`、`ble_abs`、`ble_rel`，为单模输出 `abs`、`rel`。Mac 实体 HID CLI 只认后两项，E2E 自有映射却接受五项，手机端又维护一份映射。合一固件启用调试 TCP 后，CLI 的绝对手势仍会拒绝其状态，回归入口却能识别。内存替身实测确认两边结果不同，CLI 未触发手势。 [固件状态生成](../../../src/firmware/hid_bridge/hid_bridge.ino#L419)、[HID CLI 分派](../../../scripts/hid_client.py#L405)、[E2E 模式解析](../../../tests/e2e/e2e_agent.py#L383)、[手机模式解析](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L32)。

03. **模式被当成连接级常量。** Mac e2e `HidGestures` 在构造时记录模式，后续所有手势沿用。合一固件公开有线优先与热切换，绝对路径和相对路径语义会在连接存续期间变化。手机端每个复合手势读取当前状态并可要求固件校验路径，Mac 同协议消费者没有同一不变量。 [E2E 缓存和分派](../../../tests/e2e/e2e_agent.py#L407)、[手机执行器状态边界](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L92)、[热切换契约](../../../src/firmware/hid_bridge/README.md#L50)。

04. **视觉帧数据结构在客户端断开。** 请求模型明示宽高，生产 VLM 客户端每次都把实际截图包装成宽高均为 0 的帧。请求构造器据此向模型发出 `尺寸：0x0`。帧元数据在采集和决策间未形成可信契约。 [VLM 客户端包装](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_client.kt#L18)、[模型上下文尺寸](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt#L54)。

05. **输入探测未绑定当前外设。** `verifyBleAbs(client)` 收到当前客户端却未使用，在系统全局 InputDevice 中按 `AI Fei` 名称前缀匹配，第一台有触控坐标范围的同名前缀设备即可成为结果。偏好又以手机厂商/型号为键，缺少被探测外设身份，换板后仍可沿用原结果。 [偏好键与探测](../../../src/app/src/main/java/com/aifei/agent/executor/ble_pointer_preference.kt#L84)、[执行器绑定](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L325)。

06. **语音和界面任务占用两套启动边界。** 手动入口在有口令且未连接时尝试建立外设会话，语音入口单独复制配置校验、占用和急停重置后直接运行。两条路径共享同一执行器和状态，连接前置条件由调用来源决定。 [手动入口](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L130)、[语音入口](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L243)。

07. **固件已提交选择与手机配置分两次更新。** `wakeSet` 成功意味着板上 NVS 已持久化，手机随后读出整套配置、覆盖唤醒词并重写全部密钥与设置。后一步异常会留下板上新词与手机旧配置，且没有明确提交状态。 [唤醒词选择](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L117)、[固件确认语义](../../../src/firmware/hid_bridge/README.md#L54)、[配置写入](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L38)。

08. **总览把开发拓扑当成唯一现状。** 架构首段称手机只采集与传输，端侧编排仅是最终目标，同文端侧章节却列出生产总装与本机执行入口，README 也把独立助手列为主要形态。两个拓扑缺少一致的边界与生效说明。 [架构首段](../../blueprint/architecture.md#L3)、[端侧生产总装](../../blueprint/architecture.md#L49)、[README 产品入口](../../../README.md#L3)。

09. **架构将 Mac 取屏角色误作整个 App 边界。** 「回归只操作测试 App 与系统界面」有效，但同节「取屏 App 不执行点击、输入或启动应用」把 Mac 取屏角色扩展到了整个 App。生产 `PeripheralActuator` 调用硬件点按，路由文字，并由手机拉起许可目标。 [架构边界](../../blueprint/architecture.md#L28)、[执行器分派](../../../src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt#L115)、[总装注入 launcher](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L283)。

10. **架构对语音会话所有权给出相反状态。** 语音条目把 BLE GATT 绑定写成等待合入，端侧章节同时声称生产连接已订阅该语音服务。当前总装实际把 `onAudioPacket` 接到端侧语音运行时。 [待绑定表述](../../blueprint/architecture.md#L34)、[端侧闭环表述](../../blueprint/architecture.md#L58)、[生产接线](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L79)。

11. **根 README 给出过期的无线运行拓扑。** 固件段只描述独立供电时的蓝牙相对鼠标。固件 README 明示同一默认合一镜像可按订阅进入 BLE 直驱绝对触控，蓝牙相对鼠标是回退。读根入口无法理解默认无线执行路径。 [根 README 固件说明](../../../README.md#L122)、[固件模式定义](../../../src/firmware/hid_bridge/README.md#L52)。

12. **领域模型与长期规格对持久化边界表达不一致。** 领域文档只确认 API Key 加密和历史清理，长期规格规定配置、历史与偏好均加密。实际存储按字段决定明文或密文，领域定义未明确当前差异，读者无法从领域条目确定哪些数据落在保护边界内。 [领域数据边界](../../blueprint/domain.md#L40)、[长期规格](../../specs/standalone_voice_assistant.md#L40)、[实际存储](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L38)。

13. **帧序号作为可选字段进入执行边界。** 现行架构要求决策带当前帧序号。解析器将缺失序号转为 null，运行时仅比较非空序号，因此无序号的动作可继续流向执行器。 [解析](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt#L118)、[执行门禁](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt#L128)、[帧序号契约](../../blueprint/architecture.md#L54)。

14. **操作坐标的相对回退固定在单一屏幕几何。** 生产总装构造 `PointerExecutor` 时未提供当前屏幕宽高，执行器用默认 1080×2400 和固定增益从归一化坐标换算步数。换用其他分辨率或旋转后，输入路由计算的归一化目标与相对执行器的屏幕几何不同。 [默认几何](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L13)、[生产构造](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L335)、[相对坐标换算](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L180)。

15. **实际板载词表被手机内置词表覆盖。** 固件定义模型分区为空时报告空词表和无活跃词。手机总装把空词表与读取失败都替换为内置清单，再把第一项作为活跃词。用户看到尚未烧录或无法核验的项目被标成可用。 [总装替换](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L344)、[板载词表契约](../../../src/firmware/hid_bridge/README.md#L53)、[设置页渲染](../../../src/app/src/main/java/com/aifei/agent/ui/AgentSettingsActivity.kt#L130)。

16. **全局急停的注册与触发未共享原子边界。** 注册先检查停止标志，再独立追加取消回调。两步之间触发急停时，回调可在触发方取得列表后才进入，无法保证在途调用收到取消。VLM 确实在执行网络请求前经过此注册。 [急停注册与触发](../../../src/app/src/main/java/com/aifei/agent/agent/hard_stop.kt#L13)、[VLM 调用方](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_client.kt#L34)。

17. **架构边界以少数单模产物描述默认 BLE 身份。** 文档先写 BLE 构建模拟相对鼠标和键盘，同文默认合一构建不注册键盘并提供 BLE 绝对触控。默认身份、旧单模产物与调试模式缺少明确的适用范围。 [BLE 边界旧表述](../../blueprint/architecture.md#L39)、[合一固件默认契约](../../blueprint/architecture.md#L46)、[构建默认](../../../src/firmware/build.sh#L34)。

18. **架构坐标可用性描述仍停在待验证。** 现行边界称绝对 HID 坐标能否被 Android 接受仍需真机验证，但 t040 已记录目标魅族 20 BLE 直驱坐标真机结果，目标机型的已验证结果仍被描述为未知。 [现行边界](../../blueprint/architecture.md#L40)、[设备验证记录](../../findings/d003_meizu_ble_mt_touch_and_rel_mouse_coexist.md#L5)。

19. **语音急停没有纳入实际 ASR 请求生命周期。** `cancelAll` 更新会话代次，迟到结果会丢弃。生产听写仍发起阻塞 HTTP 请求，`AsrClient` 没有把请求交给全局取消源，取消后网络操作可持续到超时。VLM 已经接入同一急停控制器。 [语音取消与听写](../../../src/app/src/main/java/com/aifei/agent/voice/voice_dialog_coordinator.kt#L173)、[ASR 请求执行](../../../src/app/src/main/java/com/aifei/agent/voice/asr_client.kt#L62)、[VLM 请求注册](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_client.kt#L34)。

20. **离线播报仅检查中文语言可用性。** `OfflineTtsEngine` 查询可用语言并调用 `setLanguage`，生产调用链没有检查或固定离线语音。领域和产品规格均将离线 TTS 定义为固定产品边界。 [TTS 检查与播放](../../../src/app/src/main/java/com/aifei/agent/voice/voice_bridge.kt#L44)、[离线判定](../../../src/app/src/main/java/com/aifei/agent/voice/voice_bridge.kt#L72)、[产品规格](../../specs/standalone_voice_assistant.md#L40)。

21. **领域文档只列 Mac 编排动作契约。** 「动作」词条用 `input_text` 和 `open_app`，端侧 VLM schema 使用 `type` 和 `launch`，词条没有限定 Mac 或说明两种契约。 [共用领域词条](../../blueprint/domain.md#L24)、[端侧动作 schema](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt#L43)、[Mac 动作枚举](../../../scripts/agent_runtime_model.py#L84)。

## 数据安全

22. **App 无应用级备份与恢复入口。** 正式 Manifest 禁用 App 备份，提取规则排除了云备份和设备迁移中的全部 SharedPreferences。任务记录、偏好与密钥都在该域，设置入口提供保存和连接，仓库中未发现经授权导出、导入、密钥重建或恢复演练入口。 [正式 Manifest](../../../src/app/src/main/AndroidManifest.xml#L29)、[设备迁移与云备份规则](../../../src/app/src/main/res/xml/data_extraction_rules.xml#L2)、[记录与偏好位置](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L126)、[密钥持久化](../../../src/app/src/main/java/com/aifei/agent/agent/secret_store.kt#L65)。

23. **配置原地分批覆盖，失败无法整体恢复。** 三个密钥分别写入各自 SharedPreferences edit，普通配置再另行异步写入。中间加密或进程持久化失败时，旧配置可配上部分新密钥，缺少前像、事务提交标记和恢复路径。 [整份配置写入](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L38)、[单个密钥异步写入](../../../src/app/src/main/java/com/aifei/agent/agent/secret_store.kt#L65)。

24. **损坏历史可在下一次任务完成时被覆盖。** `loadRecords` 把 JSON 解析错误转为空集合，`append` 把该集合加新记录后原地回写。同一次调用即可用新记录覆盖原始历史，失去后续恢复材料。 [历史读取](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L58)、[历史追加](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L74)。

25. **用户偏好写入会覆盖无法解码的原值。** `loadMemory` 在 JSON 解析错误时返回空映射，`putMemory` 在此基础上写回整个键。路径目前仅由单测调用，未来一旦接入产品，原无法解码的偏好会被新值直接覆盖。 [偏好读写](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L109)、[现有调用](../../../src/app/src/test/java/com/aifei/agent/agent/LocalAgentStoreTest.kt#L63)。

26. **端侧任务历史未按产品数据契约加密。** 任务目标和模型回复以 JSON 明文进入 `local_agent`。长期规格要求任务历史加密保存在手机本地。 [历史序列化](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L82)、[规格](../../specs/standalone_voice_assistant.md#L40)。

27. **端侧偏好记忆未按产品数据契约加密。** `putMemory` 将任意用户偏好键值直接写入普通偏好文件，调用接口也没有加密封装。 [偏好写入](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L118)、[规格](../../specs/standalone_voice_assistant.md#L40)。

28. **非密钥配置未按产品数据契约加密。** ASR/VLM 端点、模型名、唤醒词及执行设置进入普通 SharedPreferences，机密存储只覆盖三个单独的密钥字段。 [配置保存](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L38)、[规格](../../specs/standalone_voice_assistant.md#L40)。

29. **刷写规程缺少现有 flash 的恢复验证。** 固件 README 要求变更分区前备份 flash，随后给出覆盖分区表和镜像的命令，却未指定备份校验、隔离恢复演练、旧分区回写顺序或恢复成功条件。已有 NVS 保留命令仅适用于原布局恰好相同的板。 [备份提示及首次刷写](../../../src/firmware/hid_bridge/README.md#L25)、[原分区布局条件](../../../src/firmware/hid_bridge/README.md#L37)、[分区定义](../../../src/firmware/hid_bridge/partitions.csv#L1)。

30. **固件验收文档直接从烧录开始。** 真机门禁要求先烧录合一镜像，未声明板卡应为空白、备份应已做恢复验证，或沿用固件 README 的分段升级条件。用已有配对与唤醒词的验收板执行时，文档没有可验证的保留、停止或回退入口。 [真机门禁](../../blueprint/testing.md#L67)、[NVS 覆盖范围](../../../src/firmware/hid_bridge/README.md#L29)。

31. **同步备份完成后没有核对可恢复性。** `FileTransaction.begin` 复制文件或树后把事务推进到 `applying`，journal 只记录原路径存在性。同步器随后执行迁移并可删除原资产。仓库另一提交事务入口已有源副本摘要比对，说明这里的缺口可单独定位。 [备份素材](../../../.repo_template/scripts/repo_task/file_transaction.py#L83)、[事务开始](../../../.repo_template/scripts/repo_task/file_transaction.py#L150)、[迁移写入](../../../.repo_template/scripts/template_sync/apply.py#L243)、[提交事务快照验证](../../../.repo_template/scripts/repo_task/commit_txn.py#L190)。

32. **同步回滚先删当前资产，再尝试读取备份。** 恢复循环对每项先 `_remove(path)` 再复制备份。备份丢失、不可读或复制失败会让当前资产消失，只留下 `restore_failed`。隔离 fixture 验证缺失备份时当前文件确实消失。风险覆盖候选迁移路径和 Git common 状态。 [回滚顺序](../../../.repo_template/scripts/repo_task/file_transaction.py#L204)、[事务资产来源](../../../.repo_template/scripts/repo_task/file_transaction.py#L182)。

33. **无工作区 diff 的 common 状态迁移直接关闭回滚窗口。** `apply` 检测到独立 common 状态差异后立即 `accept`，跳过外部审看与批准。本轮结束后常规回滚拒绝 accepted 状态，下轮 `begin` 会移除上一轮备份。 [独立状态直收尾](../../../.repo_template/scripts/template_sync/apply.py#L303)、[回滚状态限制及备份清理](../../../.repo_template/scripts/repo_task/file_transaction.py#L150)、[同步事务约定](../../../.repo_template/docs/architecture.md#L121)。

34. **回滚前像无法作为持久的旧审阅备份。** 审阅保留策略将超额目录连同未跟踪文件和 `_meta/` 删除，Git 只覆盖已提交部分。同步备份在下一次同步前被移除，文档未规定对未跟踪证据验证独立备份。 [项目审阅资料规则](../../../AGENTS.md#L28)、[裁剪范围](../../../.repo_template/scripts/template_sync/reviews_migration.py#L1)、[执行删除](../../../.repo_template/scripts/template_sync/reviews_migration.py#L81)、[备份保留期限](../../../.repo_template/scripts/template_sync/transaction.py#L66)。

35. **同步文档把提交后 common 状态恢复留给人工处理。** 当前规程明确说明 `git revert` 后 common 状态须从备份人工恢复。没有逐路径恢复步骤、备份恢复验证或原子恢复入口，检查脚本只会报告不一致。 [同步回滚说明](../../../.repo_template/docs/recovery.md#L64)、[提交后取消校验](../../../.repo_template/scripts/repo_task/file_transaction.py#L331)。

36. **配置写入入口缺少存储格式迁移标记。** 普通配置、任务历史、记忆与加密字段直接按固定键和未版本化结构读取。当前长期规格要求扩大加密范围，代码没有可识别旧格式、验证迁移副本和回退的入口。 [持久字段定义](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L126)、[密文格式与常量](../../../src/app/src/main/java/com/aifei/agent/agent/secret_store.kt#L21)、[长期规格](../../specs/standalone_voice_assistant.md#L40)。

37. **本机仓迁移规程最后一步仅核对可读。** 规程要求备份 Git common dir、分支和未提交改动，在隔离副本核对 ledger、refs、执行回执与 review 可读后再迁移。未验证隔离副本能恢复未提交工作、运行状态或失败回退，也未规定后续判定。 [迁移与恢复规程](../../../.repo_template/docs/recovery.md#L50)。

38. **提交钩子指导在事务外删除审阅目录。** 超过保留数量时，hook 输出 Git 删除后再递归删除整个目录的命令，连忽略文件和未跟踪证据一同清除，缺少恢复前像。项目目录规则将裁剪交给带事务的 apply。 [提交钩子提示](../../../.repo_template/hooks/pre-commit#L85)、[项目维护入口](../../../AGENTS.md#L28)。

39. **清理审批只对数量，未绑定文件身份。** skill 要求确认 scan 清单后按相同参数执行 apply，脚本提供 `--expected-count`。若两轮间一个候选消失、另一个新进候选，计数仍可相同，原确认范围外的文件会被直接删除。 [清理 skill 确认约定](../../../.repo_template/skills/repo-cleanup/SKILL.md#L19)、[重新扫描与数量检查](../../../.repo_template/scripts/repo_cleanup.py#L534)、[直接删除](../../../.repo_template/scripts/repo_cleanup.py#L429)。

40. **Mac 配对凭据绕开 App 已有加密存储。** 配对 JSON 含接收端 Bearer token。导入校验成功后，原 JSON 作为普通偏好字符串落盘并原地覆盖，App 已有用于外设和模型密钥的 Keystore 包装。 [配对导入与落盘](../../../src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt#L260)、[配对文件 token 字段](../../../scripts/screen_receiver.py#L228)、[既有加密写入](../../../src/app/src/main/java/com/aifei/agent/agent/secret_store.kt#L65)。

## 简洁实现

41. **遗留语音桥无入口。** `VoiceBridge` 自己构造录音装配、ASR 和播报，实现了第二条语音路径，基线中无构造调用。生产已由 `StandaloneVoiceRuntime` 接管。 [独立语音桥](../../../src/app/src/main/java/com/aifei/agent/voice/voice_bridge.kt#L83)、[实际消费端](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L227)。

42. **旧语音会话类仅由无入口语音桥持有。** `VoiceSession` 另外保存录音生命周期和 ASR→TTS 分派，实际任务语音由 dialog coordinator 处理。 [旧会话类](../../../src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt#L166)、[唯一构造](../../../src/app/src/main/java/com/aifei/agent/voice/voice_bridge.kt#L90)、[生产 dialog 接线](../../../src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt#L63)。

43. **粘贴菜单定位器保留未接入的视觉回调。** `visualFallback` 是可空构造参数，生产和调试入口均只传 service provider，定位失败时回调始终为空。 [粘贴回调参数及调用](../../../src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt#L345)、[生产实例](../../../src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt#L65)、[调试实例](../../../src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt#L113)。

44. **软键盘定位器保留未接线的寻键接口。** `softKeyboardFallback` 没有参数传入方，自定义回退始终为空。常规查找失败后仍遍历现有窗口快照，计算只为该回调使用的 IME 边框。 [键盘回调参数及调用](../../../src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt#L362)、[生产实例](../../../src/app/src/main/java/com/aifei/agent/agent/peripheral_actuator.kt#L72)、[调试实例](../../../src/app/src/debug/java/com/aifei/agent/bridge/BleHidDebugReceiver.kt#L114)。

45. **用户记忆持久化包含只写时间戳。** `MEMORY_UPDATED` 在写入偏好时落盘，但现有读取、寿命控制和测试均不读取该字段。 [只写字段](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L118)。

46. **任务截屏保留配置没有写入端。** `agent_frames` 仅用于清理和单测 fixture，端侧取屏直接返回当次帧。配置每次加载、保存和清理均维护该期限，真实任务帧没有进入该目录。 [清理与目录](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L96)、[截屏配置字段](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L20)、[真实采集入口](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L272)、[测试人工写入](../../../src/app/src/test/java/com/aifei/agent/agent/LocalAgentStoreTest.kt#L69)。

47. **控制器保留无调用的异步启动方法。** `LocalAgentController.startGoal` 只把同一阻塞调用套进独立 coroutine，生产总装自行负责占用、异常和调度，随后直接调用 `runGoalBlocking`。 [冗余启动方法](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt#L20)、[真实调用](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L296)。

48. **控制器保留无调用的急停路径。** `LocalAgentController.hardStop` 为调用 `stopAndRelease` 重新构造一次运行时，通知栏与语音均使用 `AgentStopHub` 经总装急停。 [控制器急停](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt#L42)、[总装急停](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L171)。

49. **控制器保留无调用的重置代理。** `LocalAgentController.reset` 只是转调全局 stop controller，真实手动与语音启动均在总装上直接重置。 [重置代理](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt#L46)、[手动启动](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L148)、[语音启动](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L255)。

50. **控制器保留无调用的急停查询。** `isStopped` 注释称通知/语音调用，仓内只有声明，实际查询直接落在 stop controller。 [冗余查询](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt#L70)、[真实 stop 查询](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt#L92)。

51. **生产文件包含只供测试使用的内存偏好实现。** `InMemoryBlePointerPreferenceStore` 全部实例均位于 JVM 测试，正式持久化仅构造 SharedPreferences 实现。 [测试实现位于 main](../../../src/app/src/main/java/com/aifei/agent/executor/ble_pointer_preference.kt#L41)、[测试引用](../../../src/app/src/test/java/com/aifei/agent/executor/BleAbsFallbackExecutorTest.kt#L1)、[生产构造](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L333)。

52. **低层控制器在每个模型步骤创建新 HTTP 客户端。** `Decider.decide` 每一步创建 `VlmClient`，它的默认构造再创建一个 OkHttpClient。连接池与设置已由库封装，重复实例把同一个运行时的 HTTP 会话拆散。 [每步构造](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_controller.kt#L55)、[客户端默认构造](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_client.kt#L11)。

53. **语音运行时每次听写重建 HTTP 客户端。** `transcribeWav` 每个音频轮次重新构造 `AsrClient`，默认参数重新实例化 OkHttpClient。同一次问答会话的 ASR 请求无法复用连接。 [听写工厂](../../../src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt#L63)、[ASR 客户端](../../../src/app/src/main/java/com/aifei/agent/voice/asr_client.kt#L34)。

54. **E2E 模式查询包装器无调用。** `hid_firmware_mode` 仅把 `_parse_hid_status` 的第二个返回字段丢弃，实际执行器直接调用后者，当前测试及入口没有使用包装器。 [包装器与真实调用](../../../tests/e2e/e2e_agent.py#L402)。

55. **未来键盘后备提前进入生产构建矩阵。** 规格把独立键盘作为实测有需求后再验证的预案，现有固件同时维护 HID 描述符、`type`/`key` 和编译分支，默认关闭但单模默认打开。分支实现的是同一映像的实体键盘身份，尚未交付规格要求的临时独立身份。 [后备规格](../../specs/standalone_voice_assistant.md#L30)、[构建矩阵](../../../src/firmware/build.sh#L34)、[键盘指令分支](../../../src/firmware/hid_bridge/hid_bridge.ino#L677)、[领域文档将其列作后备](../../blueprint/domain.md#L22)。

56. **相对光标纠偏保留未接线的读回控制环。** `cursorReader` 缺省为空，产品总装未注入，纠偏步数和容差都保留在生产配置中。当前产品相对路径只做开环计数，附带一套未用控制环。 [注入与配置](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L13)、[纠偏入口](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L188)、[生产总装](../../../src/app/src/main/java/com/aifei/agent/agent/standalone_agent_host.kt#L335)。

57. **通知栏、语音与测试保留两套急停入口。** 生产入口经 `AgentStopHub` 取消和释放，独立运行时还暴露 `stopAndRelease`，仅无调用控制器方法与单测调用。测试直连后者，不能据此覆盖真实急停编排。 [运行时急停入口](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_runtime.kt#L200)、[生产全局入口](../../../src/app/src/main/java/com/aifei/agent/agent/hard_stop.kt#L46)、[走另一条路径的测试](../../../src/app/src/test/java/com/aifei/agent/agent/LocalAgentRuntimeTest.kt#L208)。

58. **ASR 端点在通用配置上保留无调用方法。** `AgentConfig.asrEndpoint` 无生产或测试引用，实际 ASR 客户端自己解释同一配置字段。 [无调用方法](../../../src/app/src/main/java/com/aifei/agent/agent/agent_config.kt#L49)、[实际端点生成](../../../src/app/src/main/java/com/aifei/agent/voice/asr_client.kt#L33)。

## 优先复用

59. **HID 状态使用正则重写 JSON 字段解析。** `HidProtocol` 对模式与布尔标志逐项匹配字符串，即使字符串只是截断 JSON 也可能提取到字段。App 已使用 `JSONObject`，状态结构可由同一现有库读取并校验。 [状态解析](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L32)、[App 内现有 JSON 依赖](../../../src/app/src/main/java/com/aifei/agent/agent/vlm_protocol.kt#L3)。

60. **唤醒词列表另写一套 JSON 字符串抽取。** `parseWakeList` 以正则拆取 `active` 与数组元素，错误文档可能被解读为有效空词表，字符串转义也未按 JSON 解析。项目已有 `JSONObject` 与 `JSONArray`。 [词表解析](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L48)、[既有 JSON 用法](../../../src/app/src/main/java/com/aifei/agent/agent/local_agent_store.kt#L5)。

61. **同一 Mac 属性文件由两套相同的键值解析器读取。** 两实现逐行 strip、跳过注释并按首个等号分割，均读取 `src/local.properties`，却分别由模型客户端与 HID 客户端维护。 [HID 属性解析](../../../scripts/hid_client.py#L33)、[模型属性解析](../../../scripts/agent_runtime_model.py#L49)。

62. **内置拼音字典优先覆盖已有库。** 代码先查自带的有限字典，仅未命中才导入已有 `pypinyin` 支持路径。即使库已可用，同一汉字映射仍分散在两套来源，仓库文档未给出优先覆盖的领域约束。 [拼音查找顺序](../../../scripts/chinese_input.py#L182)。

63. **固件相对归零循环重复。** 合一 BLE 分支和单模相对分支各写一套横向、纵向报告与节流循环，修复节拍时需要同步两处。文件已有 `movePaced` 调度器。 [归零双份分支](../../../src/firmware/hid_bridge/hid_bridge.ino#L494)、[既有报告调度](../../../src/firmware/hid_bridge/hid_bridge.ino#L248)。

64. **固件相对移动的预算和异常处理重复。** 合一 BLE 与单模相对分支的 step、预算、断连清理、超预算结果完全同构，分支内重复执行同一套检查。 [合一 move](../../../src/firmware/hid_bridge/hid_bridge.ino#L575)、[单模 move](../../../src/firmware/hid_bridge/hid_bridge.ino#L592)。

65. **固件相对拖动的预算与释放重复。** 两种构建各自复制长按、`movePaced`、异常释放和返回状态。 [合一 flick](../../../src/firmware/hid_bridge/hid_bridge.ino#L606)、[单模 flick](../../../src/firmware/hid_bridge/hid_bridge.ino#L629)。

66. **模板格式化入口复制 Git 环境整形。** 常量表与清除规则和清理器、仓库状态工具逐项等同，`_id_scan` 有同模式并可按需保留 index。 [格式化入口](../../../.repo_template/scripts/md_format.py#L33)、[现有 ID 扫描入口](../../../.repo_template/scripts/_id_scan.py#L82)。

67. **模板清理器复制 Git 环境整形。** 独立维护另一份仓库重定向变量列表和规则，变更时需与其他调用点同步。 [清理器](../../../.repo_template/scripts/repo_cleanup.py#L69)、[现有 ID 扫描入口](../../../.repo_template/scripts/_id_scan.py#L82)。

68. **模板仓库状态工具复制 Git 环境整形。** 变量表与过滤逻辑在第三个 CLI 单独维护。 [仓库状态工具](../../../.repo_template/scripts/repo_state.py#L49)、[现有 ID 扫描入口](../../../.repo_template/scripts/_id_scan.py#L82)。

69. **模板合入预检与认领复制同一条成员资产规则。** 两处逐成员读入已验证树，以同一文件名规则拾取同一资产并输出相同错误。预检可以调用已存在的第二层校验，额外再执行第一层。 [预检重复代码](../../../.repo_template/scripts/repo_task/integration.py#L1042)、[认领已有单层实现](../../../.repo_template/scripts/repo_task/integration.py#L1078)。

70. **Spike 两个状态命令复制入口校验。** complete 和 supersede 各自定位目录、校验软链、定位 report、读取 front matter 并核验 SID/slug，之后才进入各自状态迁移。 [complete 入口](../../../.repo_template/scripts/spikes.py#L155)、[supersede 入口](../../../.repo_template/scripts/spikes.py#L265)。

71. **模板同步状态迁移另写资产复制。** `_copy_verify` 再次实现建父目录、保留软链、递归复制或单文件复制。备份层已有等价复制，校验字节才是状态迁移新增语义。 [迁移资产复制](../../../.repo_template/scripts/template_sync/state_root_migration.py#L134)、[事务已有复制](../../../.repo_template/scripts/repo_task/file_transaction.py#L73)。

72. **ASR 的地址规则与已有模型地址拼接重复。** 两处均识别 Base URL 末尾的 `/v1`，从而避免 path 重复。通用实现还会裁剪首尾空白，ASR 独立实现仅会裁剪末尾斜线。 [现有端点逻辑](../../../src/app/src/main/java/com/aifei/agent/agent/agent_config.kt#L61)、[ASR 重复端点逻辑](../../../src/app/src/main/java/com/aifei/agent/voice/asr_client.kt#L33)。

73. **测试编排与模拟桥各实现一套 ADB 子进程包装。** 两个 E2E 模块均自行注入 serial、执行 subprocess、返回文本与换算点击坐标。模拟桥与回归编排用于同一测试 App，近似行为的失败捕获和参数处理分散维护。 [E2E ADB](../../../tests/e2e/e2e_agent.py#L144)、[模拟桥 ADB](../../../tests/e2e/mock_hid_bridge.py#L13)。

74. **测试文本注入协议在两套 ADB 实现内重复。** E2E 的 `_send_testapp_text` 和模拟桥的 `type_text` 各自写入固定广播 action、组件与文本参数。App 侧接收者只有一套，两个发送端分别承担变更同步。 [E2E 文本入口](../../../tests/e2e/e2e_agent.py#L267)、[模拟桥文本入口](../../../tests/e2e/mock_hid_bridge.py#L70)、[接收者](../../../src/testapp/src/main/java/com/aifei/testapp/TestTextReceiver.kt#L1)。

75. **模拟桥重复解析 ADB 前台包名。** 两处都识别 `mCurrentFocus` 和 `mFocusedApp`，又各自用相同正则提取包名，模拟桥独立复制观察规则。 [E2E 前台解析](../../../tests/e2e/e2e_agent.py#L194)、[模拟桥前台解析](../../../tests/e2e/mock_hid_bridge.py#L61)。

76. **模板审阅校验与提示渲染各自查找 H2 小节。** 已存在采用共享围栏规则的 Markdown 可见行处理，review 和 prompt renderer 仍各自维护 H2 搜索循环，分别处理引用和保留围栏正文两项选择。 [review 小节提取](../../../.repo_template/scripts/repo_task/review.py#L121)、[prompt 小节提取](../../../.repo_template/scripts/render_review_prompts.py#L69)。

## 拒绝妥协

77. **Mac 端留着已修复固件缺陷的规避。** `RelativePointer.home` 注释明确把两次大步 `move` 作为旧 `home` BLE 队列溢出的规避。固件已改为 `STEP_MS` 节流，pending 已记录连续 10 次 `home` 真机通过，客户端手工序列仍保留。 [Mac 客户端 workaround](../../../scripts/hid_client.py#L229)、[固件根因修复](../../../src/firmware/hid_bridge/hid_bridge.ino#L494)、[真机证据](../../pending/p031_ble_home_notify_overflow.md#L16)。

78. **Android 端另有一份相对归零规避。** 执行器同样发送两次大步 `move` 并插入固定等待，再直接设软件坐标为零。根因已在固件修复，App 仍维护固件归零命令的平行实现。 [Android 归零](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L188)、[已修复及实测](../../pending/p031_ble_home_notify_overflow.md#L16)。

79. **纯视觉回归为单一场景给通用运行时开特例。** `finish_reply_only` 由场景英文名决定，穿透 E2E 到运行时并跳过通用 `finish` 细节检查。场景判据由评估层掌握，生产编排却为该回归契约保留一条隐含分支。 [特例的场景来源](../../../tests/e2e/run_regression.py#L225)、[向运行时传播](../../../tests/e2e/e2e_agent.py#L674)、[通用动作门槛特例](../../../scripts/agent_runtime.py#L395)。

80. **语音静音只保证排队，未保证开始播放前完成。** `SpeechCoordinator` 先请求静音再立即启动 TTS，生产 `setMuted` 只是异步排队，真正写入失败也不回传。220 ms 尾音窗和续听 FIFO 处理的是播报后的回声，播报起点仍可能抢在外设静音前。 [播报先后](../../../src/app/src/main/java/com/aifei/agent/voice/tts_controller.kt#L51)、[异步半双工队列](../../../src/app/src/main/java/com/aifei/agent/voice/standalone_voice_runtime.kt#L35)、[固件静音语义](../../../src/firmware/hid_bridge/README.md#L56)。

81. **生产固件默认模式仍依赖构建脚本纠偏。** sketch 缺宏时默认单模，随之默认编译实体键盘。仓库 build.sh 另设默认双模并关闭键盘。两处对「默认产物」给出相反身份，任何直接编译 sketch 的开发或验收路径都可能重新引入已确认会压制软键盘的行为。 [sketch 默认值](../../../src/firmware/hid_bridge/hid_bridge.ino#L19)、[构建脚本默认值](../../../src/firmware/build.sh#L20)、[已确认的键盘影响](../../tasks/t043_esp32_mouse_only_default_hid/task.md#L5)。

82. **相对归零单测锁定过时规避。** E2E 测试硬性要求先发两个固定 `move`，在已经验证固件 `home` 可用后仍把补丁序列当作契约，阻止回到单个固件动作。 [测试固定两次 move](../../../tests/unit/test_e2e_agent.py#L970)、[固件 home 已验证](../../pending/p031_ble_home_notify_overflow.md#L16)。

83. **清理 skill 把数量检查写成对未确认文件的保护。** 同数替换场景会通过脚本门禁，文档用表面计数替代实际批准范围与删除对象的一致性。 [流程承诺](../../../.repo_template/skills/repo-cleanup/SKILL.md#L22)、[实际检查](../../../.repo_template/scripts/repo_cleanup.py#L534)。

## 零兼容性负担

84. **Mac 运行时继续维护旧模块导入。** 模块拆分后，`agent_runtime.py` 明示「重新导出以保持导入兼容」。E2E 和若干单测继续从旧聚合模块导入常量、观察类型、模型函数，已存在明确的新归属模块。 [兼容说明及转发](../../../scripts/agent_runtime.py#L2)、[旧入口消费](../../../tests/e2e/e2e_agent.py#L24)、[回归消费](../../../tests/e2e/run_regression.py#L18)、[现行架构仍列兼容入口](../../blueprint/architecture.md#L13)。

85. **合一固件保留旧单模编译接口。** sketch 明示 legacy flags 用于保留原单模构建，build.sh 还允许 `USE_BLE_HID=1` 隐式关闭默认双模。架构明示旧执行器误判新模式字段是保留条件。 [legacy 宏](../../../src/firmware/hid_bridge/hid_bridge.ino#L70)、[构建切换](../../../src/firmware/build.sh#L20)、[架构兼容策略](../../blueprint/architecture.md#L46)、[固件操作手册](../../../src/firmware/hid_bridge/README.md#L48)。

86. **手机 BLE 协议解释旧模式值。** 当前手机同合一固件通信，却在模式解析中继续接受旧 `abs` 和 `rel`，单测显式要求两种旧值仍有效。 [模式别名](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L32)、[兼容测试](../../../src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt#L35)、[合一固件输出](../../../src/firmware/hid_bridge/hid_bridge.ino#L419)。

87. **手机把缺少路径保护的旧固件降级为无保护传输。** 合一固件明确输出 `path_guard:true`，手机遇到缺失字段将继续以非保护命令执行。由此同一手势在不同时代固件上承担不同路径安全契约。 [缺省判定](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L45)、[执行降级](../../../src/app/src/main/java/com/aifei/agent/executor/pointer_executor.kt#L104)、[现行固件能力](../../../src/firmware/hid_bridge/hid_bridge.ino#L419)。

88. **手机将缺失 BLE 绝对能力字段推断为支持。** 当 status 省略 `ble_abs` 时回退到模式推断，测试固定接受仅有旧式最小字段的返回。合一固件实际总发该布尔值。 [能力回退](../../../src/app/src/main/java/com/aifei/agent/bridge/hid_protocol.kt#L42)、[回退测试](../../../src/app/src/test/java/com/aifei/agent/bridge/HidProtocolTest.kt#L46)、[固件固定发出字段](../../../src/firmware/hid_bridge/hid_bridge.ino#L423)。

89. **Mac E2E 兼容缺失键盘能力的旧响应。** 状态缺少 `keyboard` 时默认当作可发送实体键盘指令，而当前合一与单模都返回该字段。内存替身验证省略字段时返回键盘开启。 [键盘能力缺省](../../../tests/e2e/e2e_agent.py#L396)、[固件固定发出字段](../../../src/firmware/hid_bridge/hid_bridge.ino#L434)、[执行路由](../../../tests/e2e/e2e_agent.py#L407)。

90. **架构把旧单模键盘兼容写成持续设计要求。** 当前文档明确要求保留 `ENABLE_KEYBOARD=1` 做 Mac 单模调试兼容，产品规格只保留独立键盘的条件预案。 [架构保留原因](../../blueprint/architecture.md#L46)、[产品预案](../../specs/standalone_voice_assistant.md#L30)。

91. **E2E 解析层负担两代模式枚举。** 同一映射将旧 `abs`/`rel` 和合一固件三种路径折叠为两个旧模式，后续接口继续沿用旧抽象。 [E2E 枚举映射](../../../tests/e2e/e2e_agent.py#L383)、[现行固件状态](../../../src/firmware/hid_bridge/hid_bridge.ino#L419)。

92. **测试把旧单模契约锁进三份现行说明。** 测试要求根 README、固件 README 与架构文档始终保留旧相对单模的字段、命令拒绝说法和固定短语。同时修改旧协议和文档会因文案断言失败。 [三份文档断言](../../../tests/unit/test_e2e_agent.py#L976)。
