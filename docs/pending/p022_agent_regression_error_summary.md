---
pid: "p022"
slug: "agent_regression_error_summary"
status: "closed"
resolution: "transferred"
reason: "已由 t026 修复合入 main（task done），转办闭环"
fix_ref: "t026"
---
# p022 设备回归常见异常越过结构化汇总

- 来源：codex_review_fei_bot.txt（F028）
- 现象：HID、系统 I/O 或 ADB 超时异常可直接打断场景循环。
- 影响：后续独立场景不再执行，已完成结果未写入汇总。直接 e2e_agent CLI 对同类异常也可能输出 traceback 而非预期失败信息。
- 根因：run_scenarios 与 e2e_agent.main 只捕获 AgentRuntimeError 别名。HidBridge 使用独立 BridgeError，连接失败可抛 OSError，Adb.run 使用 subprocess.run，超时抛 TimeoutExpired。execute_goal 还把已知 blocked/stopped 结果改抛成通用错误，回归汇总丢掉原状态和步数。
- 测试缺口：现有场景单测不注入这些真实异常类型。补故障注入，验证结构化失败原因、原有场景结果保留、后续独立场景继续及直接 CLI 退出。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F028 探针分别注入三个异常类型。
- 处理：t026；resolution=transferred；reason=已由 t026 修复合入 main（task done），转办闭环
