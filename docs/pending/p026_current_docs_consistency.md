---
pid: "p026"
slug: "current_docs_consistency"
status: "closed"
resolution: "transferred"
reason: "已由 t030 修复合入 main（task done），转办闭环"
fix_ref: "t030"
---
# p026 README 和当前交接未反映已完成工作及仓库路径

- 来源：codex_review_fei_bot.txt（F032、F033）
- 现象：README 仍指向 ESP32 core 3.3.x，handoff 仍把双分支离线编译和 Mac 编排写为未完成。README 的测试 App 链接仍指向迁移前路径。
- 影响：接手者可能重复已完成工作、选用未验证的 core 或找不到源码。handoff 未记录交出时的固定 HEAD，无法追溯交接快照。
- 根因：t003 已记录 core 4.0.0 下相对/绝对固件离线构建通过，t001 已交付 Mac 编排实现，但当前说明和交接未同步；模块已迁至 src/testapp，README 本地链接未迁移。设备端烧录和实物验证仍待核验。
- 测试缺口：核对 t001/t003 最终记录与当前 README/handoff，区分离线构建和实机状态。验证交接 SHA 可解析以及 README 本地链接目标存在。
- 线索：`.scratch/review_fei_bot/reproduce.py` 中 F032/F033 探针核对任务记录、交接文本与路径。
- 处理：t030；resolution=transferred；reason=已由 t030 修复合入 main（task done），转办闭环
