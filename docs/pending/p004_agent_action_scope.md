---
pid: "p004"
slug: "agent_action_scope"
status: "closed"
resolution: "transferred"
reason: "已由 t008 修复合入 main（task done），转办闭环"
fix_ref: "t008"
---
# p004 编排执行边界放行过宽的包名和文本输入

- 来源：codex_review_fei_bot.txt（F004、F006）
- 现象：包名白名单接受整个厂商前缀。已放行的系统界面仍可接收 input_text，违反只向测试 App 输入的约束。
- 影响：当前前台检查和 open_app 共用白名单。ADB 与 HID 的输入分派均可向测试 App 以外的界面发送内容。
- 根因：agent_runtime.py 的 package_allowed 用包名前缀近似允许界面与身份，step 只对 open_app 单独进行目标校验。execute_action 先点击再输入，两个执行器调用的中文路由按包名选择发送方式，其职责未限制可输入目标。
- 测试缺口：现有包名测试以常见非许可包为负例。补允许界面与前缀负例，覆盖前台及 open_app。对两种执行器验证系统界面拒绝 input_text 且禁止前置点击，测试 App 的合法输入继续工作。
- 线索：静态检查白名单消费点及 ADB/HID 输入路由。见 `.scratch/review_fei_bot/source_checks.md` F004/F006。
- 处理：t008；resolution=transferred；reason=已由 t008 修复合入 main（task done），转办闭环
