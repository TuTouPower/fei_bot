---
pid: "p028"
slug: "agent_runtime_split"
status: "closed"
resolution: "resolved"
reason: "将 979 行 agent_runtime.py 拆为 common（常量与异常）、observation（观察复核）、model（WorkBuddy 客户端与协议解析）、action（动作执行与回读）四个模块，编排循环保留并在入口重导出全部公开名称；AST 对比确认其余函数与常量逐字未变；test_cmd 全绿（393 passed, 1 skipped）"
fix_ref: "fix/pending_001_027_028"
---
# p028 拆分编排运行时与回读模块

- 来源：t009 review 系统性 follow-up
- 内容：`scripts/agent_runtime.py` 已约 929 行，超过实现源码 800 行阈值，包含模型客户端、动作归一化、观察复核、动作执行、回读与运行循环。建议按「编排/观察复核/回读」拆分模块，保持现有公开导入兼容。
- 为什么现在没做：t009 范围是观察新鲜度修复，拆分属独立重构，避免混入行为变更。
- 处理：fix/pending_001_027_028；resolution=resolved；reason=将 979 行 agent_runtime.py 拆为 common（常量与异常）、observation（观察复核）、model（WorkBuddy 客户端与协议解析）、action（动作执行与回读）四个模块，编排循环保留并在入口重导出全部公开名称；AST 对比确认其余函数与常量逐字未变；test_cmd 全绿（393 passed, 1 skipped）
