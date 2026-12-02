---
pid: "p018"
slug: "model_regression_oracle"
status: "closed"
resolution: "transferred"
reason: "已由 t022 修复合入 main（task done），转办闭环"
fix_ref: "t022"
---
# p018 多步回归缺少独立任务结果判据

- 来源：codex_review_fei_bot.txt（F024）
- 现象：模型立即结束且没有任何执行器动作时，两个预设回归场景仍汇总为通过。
- 影响：多页导航、中文输入和返回首页可能都未完成，但回归输出全绿。结构化汇总目前无法证明目标达成。
- 根因：run_scenarios 将 RunResult.status == finished 作为唯一通过条件。运行时根据 finish 动作生成该状态，场景未提供独立的校验器。
- 测试缺口：既有汇总单测也按注入的 finished 统计通过。为每个场景验证独立页面与实际效果证据，覆盖零动作、缺中间步骤和终态错误，保留纯视觉决策不注入控件的约束。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F024 探针以空动作历史复现。
- 处理：t022；resolution=transferred；reason=已由 t022 修复合入 main（task done），转办闭环
