---
pid: "p019"
slug: "device_regression_assertions"
status: "closed"
resolution: "transferred"
reason: "已由 t023 修复合入 main（task done），转办闭环"
fix_ref: "t023"
---
# p019 确定性设备回归允许关键步骤缺失仍通过

- 来源：codex_review_fei_bot.txt（F025）
- 现象：测不到网页弹窗按钮或画廊时用例仍通过。画廊被找到时也只发出滑动，缺少换页结果断言。
- 影响：网页弹窗功能、画廊和媒体播放退化可能漏检。相机和普通列表滚动没有独立用例，长期文档的逐项覆盖承诺超出脚本断言。
- 根因：test_web/test_media 将必要控件放在可选 if 分支。媒体多数断言来自点击处理器更新的标签，对真实播放状态缺少独立观察。现有 TESTS 注册清单也未单独验证相机及普通列表滚动。
- 测试缺口：补必要控件缺失时失败、网页弹窗内容与关闭状态、画廊页变化及媒体实际行为。核对相机和普通列表滚动契约并让测试与覆盖文档一致。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F025 探针用空查找结果复现两处分支假绿。
- 处理：t023；resolution=transferred；reason=已由 t023 修复合入 main（task done），转办闭环
