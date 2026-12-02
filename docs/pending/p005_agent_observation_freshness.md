---
pid: "p005"
slug: "agent_observation_freshness"
status: "closed"
resolution: "transferred"
reason: "已由 t009 修复合入 main（task done），转办闭环"
fix_ref: "t009"
---
# p005 编排发出动作及回读时缺少观察时序校验

- 来源：codex_review_fei_bot.txt（F005、F007）
- 现象：模型推理期间前台变化后仍可执行旧动作。序号更大的动作前缓存帧也可充当动作结果。
- 影响：陈旧动作可能被送往无关界面或使用失效坐标。陈旧回读可能引发重复动作、误判无变化或误触发恢复。恢复 back 同样缺少前台复核，恢复后的取帧也以旧帧序号为基准。
- 根因：AgentRuntime.step 在调用 decider 前检查当前包名，动作下发前无新的前台与屏幕状态校验。输入动作的点击与发送之间也存在等待。step/run 的回读以历史观察帧的序号为水位，wait_frame 只比较序号与接收端缓存年龄，无法约束帧的采集时刻。
- 测试缺口：现有替身按预设顺序交帧。补时序集成测试，覆盖推理中切换前台、锁屏、旋转、点击后输入前变化和恢复动作；断言陈旧目标不会触发动作，动作前已经采集的帧不会被认作执行结果。
- 线索：F005 为源码核对。F007 可在 `.scratch/review_fei_bot/reproduce.py` 运行离线缓存帧探针。
- 处理：t009；resolution=transferred；reason=已由 t009 修复合入 main（task done），转办闭环
