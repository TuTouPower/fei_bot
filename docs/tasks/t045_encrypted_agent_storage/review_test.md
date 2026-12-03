# Task review t045（reviewer_focus: 测试）

- task：`t045_encrypted_agent_storage`
- spec：`docs/tasks/t045_encrypted_agent_storage/task.md`
- diff_anchor：`fe71c6b6ece1204242c4262b8f62eda3c879f7a6`
- target：`git diff fe71c6b6ece1204242c4262b8f62eda3c879f7a6`
- round：1
- reviewed_at：2026-12-03T13:59:32+08:00

reviewed_scope: fe3bbdb0aa15b3c3

## Findings

无。

## 结论

- 改测方向复核：旧明文存储与逐键密钥断言、手机镜像唤醒词和闲置截图清理用例按变化后的契约整体移除。回归测试重建加密快照、实体设置页唤醒词和急停、无取屏时任务终止反馈。调试配对测试仅注入 Android Keystore 系统边界替身。设置保存用例改为等待实际异步提交，仍检查原有模式与播报偏好。完整 diff 未发现迁就实现的预期改写、跳过、恒真断言、弱化或 mock 生产加密和回读逻辑。
- 本轮新发现：0 条。预审记录的真实密文落盘、迁移输入、损坏备份及原设置页交互覆盖均在最终范围内有对应测试。
- 未进表的提示：逐份复核落盘、迁移、SAF、设置页和运行时接线 JUnit XML，五组共 23 项通过。设备门禁已尝试，ADB 可达但设备锁屏。项目采用设备不可用时的离线替代，整批真机门禁待设备解锁后复跑。
- 总体判断：端侧行为由实际密文文件、旧状态迁移、备份 SAF 交互和外设协议边界的回归测试覆盖。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。检查 `encrypted_agent_state_test.kt:23`、`encrypted_agent_state_test.kt:42`、`encrypted_agent_state_test.kt:53`、`encrypted_agent_state_test.kt:90` 及 `encrypted_agent_state_test.kt:105`、`encrypted_agent_state_test.kt:129`，确认旧设置、密钥、历史、记忆、配对迁移和失败保留原件断言，当前 XML 无失败。
- AC-002：TICK-VALID，re_verified。`encrypted_agent_file_test.kt:22` 使用真实文件和 AES，校验密文读回、错误密钥、损坏与加密失败保留现有文件；`encrypted_agent_state_test.kt:62` 验证单份版本快照和普通偏好文件，既有 `LocalAgentStoreTest.kt` 验证历史裁剪，`OnDemandCaptureTest.kt` 覆盖空闲零截图及任务单帧。
- AC-003：TICK-VALID，re_verified。`agent_backup_ui_test.kt:42` 使用实际设置动作、文档选择结果及真实导出与回读，错误口令保留现有值，正确口令恢复；`encrypted_agent_state_test.kt:143` 另验证密文篡改被拒及全量历史与记忆恢复。
- AC-004：TICK-VALID，re_verified。`StandaloneRuntimeWiringTest.kt:141` 和 `StandaloneStandbyUiTest.kt:188` 验证真实 BLE 客户端发出 `wake_set`、设置页更新、本地快照保持原内容及断开提示；`firmware_wake_probe.cpp` 检查硬件协议实现的保存失败保持前态及重启读回。

coverage = 4 / 4

verdict: PASS
