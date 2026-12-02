---
pid: "p023"
slug: "agent_startup_resource_cleanup"
status: "closed"
resolution: "transferred"
reason: "已由 t027 修复合入 main（task done），转办闭环"
fix_ref: "t027"
---
# p023 编排启动失败与清理失败可遗留资源

- 来源：codex_review_fei_bot.txt（F029）
- 现象：HID 已连接、接收端已创建后，就绪等待失败不会关闭 HID 或终止接收端。
- 影响：同进程执行或批量回归可能留下 socket 或子进程，影响下一次运行。借用的已运行接收端与自建进程应按各自所有权处理。
- 根因：execute_goal 在 try 前建立 HID 连接并启动和等待接收端。HidBridge.connect 在创建 reader 后的握手异常也缺少统一回收，其上下文管理器进入失败不会执行 exit。清理段依序执行，清理自身发生未捕获异常可跳过余下资源。
- 测试缺口：补各阶段故障注入，包含 HID 握手、启动、接收端就绪与清理自身异常，断言已拥有资源逐项回收、原失败可诊断且借用资源未被终止。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F029 探针用替身验证等待失败时未调用清理。
- 处理：t027；resolution=transferred；reason=已由 t027 修复合入 main（task done），转办闭环
