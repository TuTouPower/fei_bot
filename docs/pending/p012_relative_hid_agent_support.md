---
pid: "p012"
slug: "relative_hid_agent_support"
status: "closed"
resolution: "transferred"
reason: "已由 t016 修复合入 main（task done），转办闭环"
fix_ref: "t016"
---
# p012 相对固件模式无法执行编排手势

- 来源：codex_review_fei_bot.txt（F016）
- 现象：按 README 切换相对鼠标后，自动化 tap、长按及 swipe 无法执行。
- 影响：不接受绝对 HID 坐标的 Android 设备无法仅靠更换固件构建恢复编排。手动相对命令仍有各自的使用路径。
- 根因：USE_ABS_MOUSE=0 时固件不编译 tap/hold/swipe 分支。HidGestures 无条件调用对应绝对命令，也未消费 status.mode；无法在启动时判断协议兼容性。
- 测试缺口：模拟桥按绝对语义响应，双分支编译也未运行手势。补模式协商与手势能力测试，验证相对构建的明确支持范围和提前反馈。
- 线索：核对 README、HidGestures、HidBridge 和固件条件分支。见 `.scratch/review_fei_bot/source_checks.md` F016。
- 处理：t016；resolution=transferred；reason=已由 t016 修复合入 main（task done），转办闭环
