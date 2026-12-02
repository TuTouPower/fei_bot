---
pid: "p024"
slug: "agent_cli_max_steps_exit"
status: "closed"
resolution: "transferred"
reason: "已由 t028 修复合入 main（task done），转办闭环"
fix_ref: "t028"
---
# p024 编排 CLI 达到最大步数仍报告成功退出

- 来源：codex_review_fei_bot.txt（F030）
- 现象：直接运行 e2e_agent.py run 达到 max_steps 后退出码仍为 0；--max-steps=0 也可进入该流程。
- 影响：shell 自动化可把尚未完成、甚至零步执行当成功。run_regression 已将此状态视作失败。
- 根因：execute_goal 对 max_steps 打印信息后返回结果，command_run 丢弃返回值。参数解析只校验整数类型，未限制必须为正。
- 测试缺口：补直接 CLI 测试，覆盖 finished、max_steps、blocked 以及零和负数参数，明确 ask_user 的退出语义，验证结构化摘要仍可读。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F030 探针通过 CLI 入口注入 max_steps 结果。
- 处理：t028；resolution=transferred；reason=已由 t028 修复合入 main（task done），转办闭环
