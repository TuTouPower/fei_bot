---
pid: "p006"
slug: "active_window_observation"
status: "closed"
resolution: "transferred"
reason: "已由 t010 修复合入 main（task done），转办闭环"
fix_ref: "t010"
---
# p006 控件观察缺少系统与独立弹窗窗口

- 来源：codex_review_fei_bot.txt（F008、F023）
- 现象：系统前台无法得到真实控件列表。测试 App 弹出独立窗口时，控件列表仍来自底层 Activity，窗口变化可能被判为无变化。
- 影响：系统界面或弹窗上的风险文字可能漏过，旧控件坐标可能误导下一步。纯视觉模式跳过控件树检查，模型未标记风险时仍缺独立证据。
- 根因：Adb.ui_elements 固定读取 TestUiDumpReceiver 写出的测试 App 数据。TestBaseActivity 暂停时清理跟踪对象，receiver 无 Activity 时返回空集合。有 Activity 时 receiver 只遍历 decorView，漏掉 Dialog 和 BottomSheetDialog 的独立窗口。AgentRuntime 对非空列表优先使用控件签名，空列表不触发界面关键词拦截。
- 测试缺口：单测向运行时注入理想控件列表。补实际 observer 集成用例，覆盖系统界面、对话框、BottomSheet、纯视觉以及观察失败。断言遮挡后的控件集合、变化判断和高风险阻断与当前窗口一致。
- 线索：核对 observer、Activity 生命周期和真实窗口创建点。见 `.scratch/review_fei_bot/source_checks.md` F008/F023。
- 处理：t010；resolution=transferred；reason=已由 t010 修复合入 main（task done），转办闭环
