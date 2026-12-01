# Task review t007（reviewer_focus: 测试）

- task：`t007_screen_share_launch_consent`
- spec：`docs/tasks/t007_screen_share_launch_consent/task.md`
- diff_anchor：`7b592a4c001754b3d009a7cfa264b6dca245abd9`
- target：`git diff 7b592a4c001754b3d009a7cfa264b6dca245abd9`
- round：2
- reviewed_at：2026-12-02T05:01:30+08:00

## Round 2 (2026-12-02T05:01:30+08:00)

reviewed_scope: 29c12f954b929e5c

## Findings

本轮 0 条。第 1 轮 3 条 minor 均已核对修复到位，无新增阻断或非阻断 finding。

## 结论

- 前轮 finding 复核（Round 2，依据当前工作区与 ref 差异重新计算，不沿用第 1 轮结论）：
    - `t007_test_f001` 已消除。`src/app/src/test/java/com/aifei/agent/ui/SharingLaunchTest.kt:170` 的 `trackSharing()` 用 `Dispatchers.Unconfined + Job` 从 Activity 创建前开始收集 `AiFeiAccessibilityService.state` 的发射序列；未授权路径在 `:78`（三种配件/唤醒 intent）、`:92`（取屏服务晚到）、`:133`（配对晚到）断言全程无 `sharing=true`，并在 `:76`、`:131` 补了「开始共享画面」按钮文案断言。`:148` 的 `states.contains(true)` 是正向对照，证明该收集器确实能记录 `true`，负向断言不是恒真。回归场景（启动后立刻停止仍回到 false）会因序列中出现 `true` 判红。
    - `t007_test_f002` 已消除。导入配对用例在测试输入流 `close()` 时 `CountDownLatch.countDown()`（`SharingLaunchTest.kt:116-121`），`:123` 先等文件读取真正完成，再有界等待主 Looper（`:124-129`），不再以固定 1 秒轮询赌 IO 时序；超时为 10 秒报明确失败信息，不掩盖问题。
    - `t007_test_f003` 已消除。`tests/unit/test_sharing_start.py:25-26` 断言 `shell_text` 收到的命令同时包含 `uiautomator dump` 与 `cat `，覆盖了 `tests/e2e/e2e_agent.py:231-235` 新增的 dump 组合命令。
- 改测方向复核：无。本轮 diff 没有修改任何既有测试的断言或预期；新增测试与辅助函数均按 AC 组织。`tests/e2e/e2e_agent.py` 的 `start_sharing` 变更是把 NFC 深链拉起改为「打开 App → 校验 btnShare 可用/前台 → 点击」，方向与 AC 一致，并新增控件状态、前台切换与坐标合法性校验，不属于迁就实现的弱化改测。
- 本轮新发现：0 条
- 未进表的提示：
    - 独立重跑 `pytest tests/unit -q`：47 passed；单跑 `tests/unit/test_sharing_start.py`：9 passed（含 6 个非法控件参数化用例）。
    - 独立重跑 `bash .scratch/gradle_gate.sh testDebugUnitTest --rerun-tasks`：BUILD SUCCESSFUL；`src/app/build/test-results/testDebugUnitTest/` 显示 4 个测试类共 14 项（`SharingLaunchTest` 4、`FrameThrottlePolicyTest` 5、`SharingStatusFormatterTest` 2、`ReconnectBackoffPolicyTest` 3），全部 0 failure / 0 error / 0 skipped。
    - 危险模式扫描无命中：无 `.skip` / `.only` / `@Ignore`，无恒真断言，无删/反转/注释 expect，无 `@SuppressWarnings` / `# type: ignore`，无 mock 被测逻辑本身；`tests/unit/test_sharing_start.py` 只 mock `adb.shell` / `shell_text` / `current_package` 这一设备边界，`SharingLaunchTest` 未使用 mock。
    - `tests/unit/test_sharing_start.py:23` 用 `startswith("am start -W -n ")` 而非精确组件断言：该前缀恰好能排除旧 NFC 深链命令（旧命令以 `-a android.nfc.action.NDEF_DISCOVERED` 开头），且 `MAIN_ACTIVITY` 常量本轮未变，属可接受的定向断言，不作为 finding。
    - 测试策略四项均有对应：无授权冷启动、`onNewIntent` 重入、Activity 重建、用户显式启动；「有意不测」的实体 NFC/USB 枚举按约定不计缺口。
    - 门禁缺口仍由既有 `t025`（日常门禁运行 Android JVM 单测，来源 p021）跟踪：`docs/blueprint/testing.md` 的 `test_cmd` 未包含 `:app:testDebugUnitTest`，本报告不重复建单。
    - 真机回归未执行（设备锁屏），本轮 AC 复验基于可重跑的 Robolectric 与 Python 单测，不依赖真机证据。
    - 配对晚到用例仍有「等主 Looper 就绪」的 5ms 有界轮询，但前置的真实依赖已由 `CountDownLatch` 消除，正常路径首轮即退出，仅极端调度停滞时才会等到超时，维持第 1 轮 minor 的修复结论。
- 总体判断：核心 AC 有真实、可失败且能触达生产实现的测试支撑；未发现假绿、危险模式或改测迁就实现，PASS。
- 系统性 follow-up：`t025` 已登记日常门禁缺口；本轮无需新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`SharingLaunchTest` 的 `wake link and accessories...`（`SharingLaunchTest.kt:71-78`）、`launch before capture service connects...`（`:86-92`）、`importing a pairing...`（`:102-133`）覆盖外部/配件冷启动、权限晚到、配对晚到，均断言 `sharing==false` 且状态序列从未出现 `true`；`explicit start and stop...`（`:141-166`）覆盖停止后三种唤醒重入与 `recreate()`，`states.drop(afterStop).any { it }` 证明不会重开会话。重跑 `testDebugUnitTest` 4 项全过。
- AC-002：TICK-VALID，re_verified。`explicit start and stop...` 通过真实 `performClick()` 断言 `state.sharing==true`、按钮变「停止共享」，再次点击后回到 false/「开始共享画面」；三种配件 intent 与服务/配对晚到用例证明这些入口只打开控件、不自动共享；`test_sharing_start.py` 9 项覆盖 ADB 授权点击路径的控件可用性、前台校验与坐标校验，重跑全过。

coverage = 2 / 2

verdict: PASS
