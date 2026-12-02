---
pid: "p016"
slug: "advanced_list_filtered_state"
status: "closed"
resolution: "transferred"
reason: "已由 t020 修复合入 main（task done），转办闭环"
fix_ref: "t020"
---
# p016 高级列表过滤后的排序和全选状态不一致

- 来源：codex_review_fei_bot.txt（F020、F021）
- 现象：拖动后重新过滤可能改变已看到的顺序；隐藏的已选行会导致未选中的可见行触发取消全选。
- 影响：列表状态在筛选和清空筛选时不稳定，隐藏条目也可能被排序路径意外重排。全选按钮文案在手动勾选或重筛后不会同步更新。
- 根因：AdvancedListAdapter.move 对 visible 执行删除再插入，对 all 使用 swap，且将可见索引当全量索引。Activity 用 all 的 selectedCount() 与 visible 的 itemCount 比较，再只更新 visible。按钮文案仅由全选点击处理器修改。
- 测试缺口：设备回归覆盖搜索、标记和删除，未覆盖排序恢复或全选。补 adapter 与界面测试，验证跨位拖动、筛选拖动的隐藏行顺序、重筛后顺序、全选切换及文案。
- 线索：按 adapter 两套集合变换和 Activity 全选判断核对。见 `.scratch/review_fei_bot/source_checks.md` F020/F021。
- 处理：t020；resolution=transferred；reason=已由 t020 修复合入 main（task done），转办闭环
