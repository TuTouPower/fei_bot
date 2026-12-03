---
pid: "p039"
slug: "e2e_testapp_ascii_ime_bypass"
status: "closed"
resolution: "resolved"
reason: "将 Adb.input_text 在 com.aifei.testapp 上的输入策略统一收敛为 testapp_broadcast（直接经 TestTextReceiver 广播注入，不再走易被第三方中文输入法拦截的 adb shell input text），按 TDD 规矩整体移除旧契约单测并新增双语广播单测；py_compile 与 pytest tests/unit 467 passed，魅族 20 微信输入法开启下 python3 tests/e2e/test_testapp.py 11/11 全部通过"
fix_ref: "main"
---
# p039 Adb.input_text 在测试 App 走 input text 被中文输入法截获

- 现象：魅族 20 当前默认输入法为中文模式下的第三方输入法（如微信输入法 `com.tencent.wetype`）时，运行 `tests/e2e/test_testapp.py` 的 `表单输入与开关` 向 `com.aifei.testapp` 输入 `"Alice"` 超时，输入框仅落字 `"e"`。
- 影响：Mac 调试回归中 `tests/e2e/e2e_agent.py::Adb.input_text` 与 `tests/e2e/test_testapp.py` 对测试 App 的纯 ASCII 输入；生产手机端已走免键盘四级路由不受影响。
- 根因：`Adb.input_text` 仅允许目标为 `com.aifei.testapp`，却以 `strategy="auto"` + `ascii_sender=self.input_ascii_text` 构造 `ChineseInputRouter`，导致纯 ASCII 文本走 `adb shell input text` 模拟按键事件并被第三方中文输入法拼音缓冲截获；非 ASCII 文本已走 `TestTextReceiver` 广播不受影响。已扫全仓：`HidGestures.input_text` 在真实纯指针固件下 `keyboard=false`（`ascii_sender=None`）已全部走 `TestTextReceiver` 广播，无同类问题。
- 测试缺口：旧单测 `test_adb_input_text_allowed_on_test_app` 锁定了 `input text hello` 契约，未覆盖第三方中文输入法激活时 `Adb.input_text` 应走测试广播的约束。
- 线索：2026-12-03 魅族 20 真机（`mCurId=com.tencent.wetype/.plugin.hld.WxHldService`）运行 `python3 tests/e2e/test_testapp.py --only 表单输入与开关` 稳定复现；对比 `send_testapp_text("Alice")` 立即精准上屏。
- 处理：main；resolution=resolved；reason=将 Adb.input_text 在 com.aifei.testapp 上的输入策略统一收敛为 testapp_broadcast（直接经 TestTextReceiver 广播注入，不再走易被第三方中文输入法拦截的 adb shell input text），按 TDD 规矩整体移除旧契约单测并新增双语广播单测；py_compile 与 pytest tests/unit 467 passed，魅族 20 微信输入法开启下 python3 tests/e2e/test_testapp.py 11/11 全部通过
