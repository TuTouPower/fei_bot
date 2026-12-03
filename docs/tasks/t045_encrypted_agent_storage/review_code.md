# Task review t045（reviewer_focus: 代码）

- task：`t045_encrypted_agent_storage`
- spec：`docs/tasks/t045_encrypted_agent_storage/task.md`
- diff_anchor：`fe71c6b6ece1204242c4262b8f62eda3c879f7a6`
- target：`git diff fe71c6b6ece1204242c4262b8f62eda3c879f7a6`
- round：1
- reviewed_at：2026-12-03T13:59:13+08:00

reviewed_scope: fe3bbdb0aa15b3c3

## Findings

无。

## 结论

- 本轮新发现 0 条。检查了加密边界、备份输入校验、事务落盘、迁移失败处理、主线程响应、旧契约退出及文档。
- 预审反馈已复核。候选文件及两级目录同步后才清理明文源，旧版配对由原格式校验，状态字段拒绝宽松类型转换。口令派生在存储锁外执行，设置保存移至 I/O 线程。
- 相关 JVM 存储与备份设置页用例通过。真机黑盒已尝试，设备锁屏阻断测试靶场。实施侧按项目设备不可用分支完成软件门禁，批次真机门禁待设备解锁复跑。
- 系统性 follow-up：t047 负责蓝牙指针相关偏好和设备能力契约。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对 `local_agent_store.kt:69` 和 `receiver_pairing.kt:70` 的严格迁移、回读及旧值清理顺序，验证 `EncryptedAgentStateTest` 的旧配置、密钥、配对迁移和损坏原件保留断言。
- AC-002：TICK-VALID，re_verified。核对 `secret_store.kt:69` 的加密候选、验证、单次原子替换与目录同步，以及 `local_agent_store.kt:21` 的整状态事务裁剪。复核 `EncryptedAgentFileTest` 的密文回读、错误密钥和篡改断言，确认运行时无截图缓存写入路径。[Linux fsync 文档](https://man7.org/linux/man-pages/man2/fsync.2.html)
- AC-003：TICK-VALID，re_verified。核对 `AgentSettingsActivity.kt:269` 文档选择、导出回读和恢复确认路径，以及 `local_agent_store.kt:52` 在写入前验证完整备份的顺序。复核 `AgentBackupUiTest` 与 `EncryptedAgentStateTest` 的往返、错口令和损坏文件断言。
- AC-004：TICK-VALID，re_verified。核对 `standalone_agent_host.kt:117` 的板上切换路径与 `StandaloneRuntimeWiringTest` 中外设收到 `wake_set`、连接快照更新及本机密文状态保持一致的断言。

coverage = 4 / 4

verdict: PASS
