# Task review t007（reviewer_focus: 代码）

- task：`t007_screen_share_launch_consent`
- spec：`docs/tasks/t007_screen_share_launch_consent/task.md`
- diff_anchor：`7b592a4c001754b3d009a7cfa264b6dca245abd9`
- target：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`
- round：2
- reviewed_at：2026-12-02T05:03:02+08:00

## Findings

无（本轮零 finding；不凑数）。

## 结论

- 前轮 finding 复核（Round 2）：
    - t007_code_f001（minor，交接记录仍写「拉起后自动共享」）：已消除。`docs/handoff.md:11` 现为「NFC `aifei://wake` 与 USB `USB_DEVICE_ATTACHED` 拉起 App，用户点『开始共享画面』后才开始共享」。在交付内容中 grep「自动共享」仅剩 `docs/tasks/t007_screen_share_launch_consent/task.md:5`（bug 背景描述）与 review 报告自身，`README.md:49`、`docs/blueprint/architecture.md:9,29`、`docs/blueprint/domain.md:11`、`docs/handoff.md:11` 四处口径一致，无残留旧说法。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：无命中。`tests/e2e/e2e_agent.py` 579 行（\<600 测试阈值，本 task 净增 30 行）；`scripts/agent_runtime.py` 751 行（\<800 脚本阈值，本 task 净减 2 行）；`src/app/src/test/java/com/aifei/agent/ui/SharingLaunchTest.kt` 194 行、`tests/unit/test_sharing_start.py` 70 行、`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt` 128 行、`src/app/build.gradle.kts` 59 行，均远低于阈值。
    - 圈复杂度：新增 `Adb.start_sharing`（`tests/e2e/e2e_agent.py:229`）近似 CC≈12–13，达「≥10 结论段提示」线，未达本 task 新增即判 minor 的 15；分支均为解析后前置校验早退，可读性可接受。如后续再加判断，建议拆出 `parse_share_control()` 与 `tap_share_control()`。
    - 范围外观察：
        - 门禁：`docs/blueprint/testing.md` 的 `test_cmd` 仍只跑 `assembleDebug lintDebug`，未包含 `:app:testDebugUnitTest`，新增 Robolectric 用例不在日常门禁内；已由既有 `t025`（android_unit_test_gate，来源 p021）跟踪，本报告不重复建单。
        - 来源：`docs/tasks/t007_screen_share_launch_consent/task.md:41` 引用的 `docs/pending/p003_screen_share_launch_consent.md` 在仓库中不存在（anchor 前即如此），「来源 pending 保留原内容与状态」无法核对；本轮不以该点出 finding。
- 总体判断：修复方向与范围正确且最小——`MainActivity` 删除 `autoSharePending` / `handleLaunchIntent` / `onNewIntent`，配件与唤醒入口仅打开界面；用户按钮授权后才 `startSharing()`。两条 AC 在当前完整交付内容上成立，无未解决 critical / important，可 PASS。
- 系统性 follow-up：无（门禁缺口已有 `t025`）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/app/src/main/java/com/aifei/agent/ui/MainActivity.kt:42-68` 只做配对加载、按钮绑定与 `render()`；`src/app/src/main` 内 grep `handleLaunchIntent|maybeStartAutoShare|autoSharePending|onNewIntent` 零命中。重跑 `:app:testDebugUnitTest --rerun-tasks`（4 项 `SharingLaunchTest`，0 失败 0 跳过）覆盖三种拉起 Intent、服务晚到、配对晚导入，均断言 `sharing == false` 且状态发射序列全程无 `true`；停止后 `newIntent` 三次并 `recreate()` 仍断言 `states.drop(afterStop).any { it }` 为假。
- AC-002：TICK-VALID，re_verified。`MainActivity.kt:55-61` 仅按钮点击进入 `startSharing()` / `stopSharing()`，`:91-106` 的 `startSharing` 需 service、pairing 与通知控件均就绪；同一次测试实跑证明点击后 `sharing == true`、再点回 `false`，按钮文案在「开始共享画面」与「停止共享」间切换。配件入口仍在 `src/app/src/main/AndroidManifest.xml:26-39`（`NDEF_DISCOVERED`、`VIEW aifei://wake`、`USB_DEVICE_ATTACHED`），延迟就绪只解锁按钮；E2E `tests/e2e/e2e_agent.py:229` 改为打开界面后点击同一按钮，`tests/unit/test_sharing_start.py` 9 项通过、`pytest tests/unit` 47 项通过。

coverage = 2 / 2

reviewed_scope: 29c12f954b929e5c

verdict: PASS
