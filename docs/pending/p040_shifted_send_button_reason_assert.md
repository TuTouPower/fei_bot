---
pid: "p040"
slug: "shifted_send_button_reason_assert"
status: "todo"
---
# p040 补充键盘收起位移发送按钮防重发断言与专项覆盖

- 来源：`t051` Round 2 测试复审遗留 finding `t051_test_f003`（minor，非阻断）
- 内容：在 `src/app/src/test/java/com/aifei/agent/agent/ActionGuardrailStateTest.kt` 的 `shiftedGuard` 用例中，对软键盘收起导致发送按钮纵坐标位移后的重复点击断言补充 `(outcome as GuardOutcome.BlockRecoverable).reason.contains("重复")` 校验，并覆盖输入框非空及 `editableFields` 为空时位移发送按钮仍被拦截；同时可按 `review_test.md` 提示补齐 `Key("enter")` 未上屏原因、非发送语义 `viewId`（如 `sender_name`）负向与连续 `Key("enter")` 防重发用例。因 `t051` AC-002 主链路及空节点图标防重发已在 `SuperappGuardrailsTest` 与 `SuperappObserverTest` 显式断言 `"重复"` 且本项不阻断 AC，留待后续单测清障补齐。
- 处理：未开
