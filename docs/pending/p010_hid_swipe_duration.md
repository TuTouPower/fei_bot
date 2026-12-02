---
pid: "p010"
slug: "hid_swipe_duration"
status: "closed"
resolution: "transferred"
reason: "已由 t014 修复合入 main（task done），转办闭环"
fix_ref: "t014"
---
# p010 绝对滑动实际用时短于请求时长

- 来源：codex_review_fei_bot.txt（F014）
- 现象：短距离慢滑会快速完成，零距离 swipe 也不会按请求时长保持按下。
- 影响：慢拖可能被识别为快速滑动或点击，编排无法靠 duration 表达预期手势。
- 根因：runCommand 由距离和 duration 推出步长，再强制最小步长 64。AbsMouse.glideTo 按距离和步长生成固定间隔报告，未补足请求时长。滑 1000 HID 单位、请求 2000 ms 时，按下至释放的延时约 128 ms，另有按下前 60 ms。
- 测试缺口：Python 单测只验证 duration 报文字段。补固件时钟/HID 报告测试，覆盖短、长和零距离、最短与最长时长，并断言按下至释放时间和终点。
- 线索：按 runCommand 公式计算步长，再调用实际 AbsMouse::glideTo 累计延时。见 `.scratch/review_fei_bot/abs_mouse_probe.cpp`。
- 处理：t014；resolution=transferred；reason=已由 t014 修复合入 main（task done），转办闭环
