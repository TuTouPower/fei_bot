---
pid: "p017"
slug: "canvas_gesture_finalization"
status: "closed"
resolution: "transferred"
reason: "已由 t021 修复合入 main（task done），转办闭环"
fix_ref: "t021"
---
# p017 画板把点击、长按和取消误记为笔画

- 来源：codex_review_fei_bot.txt（F022）
- 现象：单击、双击与长按的识别结果会在抬手时被画线状态覆盖，取消触摸也可能保存笔画。
- 影响：手势反馈失真，路径计数增加，撤销会被没有绘制的触摸消耗。
- 根因：TestCanvasView 先运行 GestureDetector，再于 ACTION_DOWN 创建 Path，ACTION_UP/ACTION_CANCEL 共用保存分支，未区分有效拖动与取消。
- 测试缺口：现有回归只覆盖绘制、撤销和清空。补触摸序列测试，断言点击、双击、长按、取消、多指和实际拖动的最终手势状态、pathCount 及撤销结果。
- 线索：核对手势识别回调、触摸分支与笔画写入先后。见 `.scratch/review_fei_bot/source_checks.md` F022。
- 处理：t021；resolution=transferred；reason=已由 t021 修复合入 main（task done），转办闭环
