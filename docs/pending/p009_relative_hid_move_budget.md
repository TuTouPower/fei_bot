---
pid: "p009"
slug: "relative_hid_move_budget"
status: "closed"
resolution: "transferred"
reason: "已由 t013 修复合入 main（task done），转办闭环"
fix_ref: "t013"
---
# p009 相对鼠标移动缺少执行预算

- 来源：codex_review_fei_bot.txt（F013）
- 现象：相对模式下，move/flick 执行耗时随位移增加，期间占用固件主循环。
- 影响：大位移期间心跳、定时释放与断链检查被推迟，并可能触发 8 秒看门狗重启。flick 还会在循环期间保持按下。
- 根因：两条相对分支共用 movePaced，只限制单步步长。循环以固定 STEP_MS 延时推进剩余位移，没有位移上限、总预算或中途退出检查。绝对模式 move/flick 在进入 mouse.move 前限制位移。
- 测试缺口：现有相对固件验证只编译。补相对构建的边界、固定时钟与 HID 日志测试，校验超限请求、执行时间和中断时的释放。
- 线索：按实际循环和默认步长核算耗时。见 `.scratch/review_fei_bot/source_checks.md` F013。
- 处理：t013；resolution=transferred；reason=已由 t013 修复合入 main（task done），转办闭环
