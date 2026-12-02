---
pid: "p020"
slug: "device_regression_empty_filter"
status: "closed"
resolution: "transferred"
reason: "已由 t024 修复合入 main（task done），转办闭环"
fix_ref: "t024"
---
# p020 设备回归筛选零匹配仍成功退出

- 来源：codex_review_fei_bot.txt（F026）
- 现象：--only 无匹配时未执行任何用例，仍输出全部通过并返回成功。
- 影响：自动化中的拼写错误或旧选择器可产生假绿。
- 根因：Suite.run 只返回失败列表，不记录筛选命中数。main 将空失败列表解释为成功。另一个入口 run_regression 已有零场景拒绝分支。
- 测试缺口：补 CLI 筛选零匹配、单项匹配和混合结果用例，断言零匹配非零退出，并可从汇总识别选中、执行及结果数量。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F026 探针用 ADB 替身验证没有用例启动。
- 处理：t024；resolution=transferred；reason=已由 t024 修复合入 main（task done），转办闭环
