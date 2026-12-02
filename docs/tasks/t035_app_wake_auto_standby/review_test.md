# Test Review — t035 Android App 物理唤醒自愈与后台自动待命

reviewed_scope: 575ef3f3183b689e

## 范围

新增 `WakeIntentRouterTest`、`AccessibilitySelfHealTest`、`CaptureGateTest`、`WakeAutoStandbyTest`，以及被删除的两条旧语义测试；离线门禁 `pytest tests/unit -q`（352 passed）、`:app:testDebugUnitTest` + `:testapp:testDebugUnitTest` + `assembleDebug` + `lintDebug`、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）均通过。

## Findings

本轮零 finding。

旧 `SharingLaunchTest` 中「wake 只打开界面不共享」与「后续唤醒不得重启共享」两条用例的预期被 AC-001 直接推翻，已整体删除且未就地改预期，新语义由 `WakeAutoStandbyTest` 独立覆盖。

## 结论

verdict: PASS

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`WakeAutoStandbyTest` 对三种物理唤醒 Intent 断言 `state.sharing` 与 `isFinishing`，并覆盖手动停止后新唤醒重新进入待命、权限缺失时停在引导界面。
- AC-002：TICK-VALID，trust_prior。`AccessibilitySelfHealTest` 覆盖已绑定、无通知、有/无 `WRITE_SECURE_SETTINGS`、注册判定、列表去重与重试退避；另有冷启动绑定就绪后续接待命用例。系统实际重绑行为属部署态，依赖 `p032` 真机补验。
- AC-003：TICK-VALID，re_verified。`CaptureGateTest` 逐项断言交互/锁屏四组合；`WakeAutoStandbyTest` 断言通知停止动作终止待命。
- AC-004：TICK-VALID，trust_prior。按用户硬约束未上真机，无设备侧复验证据；依赖 `p032` 登记待设备空闲后按 `docs/blueprint/testing.md` 补验。

coverage = 3 / 4

建议合并前人工抽查 trust_prior 项（AC-002、AC-004）。
