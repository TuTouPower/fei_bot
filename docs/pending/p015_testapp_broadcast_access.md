---
pid: "p015"
slug: "testapp_broadcast_access"
status: "closed"
resolution: "transferred"
reason: "已由 t019 修复合入 main（task done），转办闭环"
fix_ref: "t019"
---
# p015 测试 App 文本注入入口在 release 无访问控制

- 来源：codex_review_fei_bot.txt（F019）
- 现象：release 测试 App 仍导出文本写入接收器，接收器缺少调用者授权检查。
- 影响：其它本机应用可能干扰测试 App 聚焦输入框，影响表单、搜索及回归结果。DUMP_UI 也导出且可触发私有文件写入，跨应用读取能力未证实。
- 根因：TestTextReceiver 位于 main manifest 且 exported=true，未声明权限；onReceive 获取当前聚焦的 EditText 后直接写入。DUMP_UI 与其共享导出配置风险，处理职责不同。
- 测试缺口：现有测试依赖合法 ADB 注入。补 debug/release 合并清单与 Android 集成用例，验证非授权调用不会改写输入，合法开发回归能力可用，并决策 dump 入口发布范围。
- 线索：静态核对两个 manifest receiver 与 Kotlin 源码。见 `.scratch/review_fei_bot/source_checks.md` F019。
- 处理：t019；resolution=transferred；reason=已由 t019 修复合入 main（task done），转办闭环
