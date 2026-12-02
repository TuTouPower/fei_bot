---
pid: "p021"
slug: "android_unit_test_gate"
status: "closed"
resolution: "transferred"
reason: "已由 t025 修复合入 main（task done），转办闭环"
fix_ref: "t025"
---
# p021 日常门禁遗漏取屏 App JVM 单测

- 来源：codex_review_fei_bot.txt（F027）
- 现象：日常 test_cmd 运行 Android 构建和 lint，未执行 t005 新增的取屏 App JVM 单测。
- 影响：帧节流、重连退避和共享状态格式化的现有单测即使失败，日常门禁仍可能通过。p001 另记录现有用例本身的边界覆盖。
- 根因：testing.md 未把 t005 AC-003 的 :app:testDebugUnitTest 带入长期门禁，构建与 lint 命令没有指定本地测试任务。[Android 命令行测试](https://developer.android.com/studio/test/command-line)
- 测试缺口：从日常命令入口验证 JVM 报告实际产生且测试失败能使门禁失败，更新门禁范围说明。
- 线索：`.scratch/review_fei_bot/reproduce.py` 核对 test_cmd 和任务记录，未执行 Gradle。
- 处理：t025；resolution=transferred；reason=已由 t025 修复合入 main（task done），转办闭环
