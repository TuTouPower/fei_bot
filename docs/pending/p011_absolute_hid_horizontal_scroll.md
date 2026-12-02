---
pid: "p011"
slug: "absolute_hid_horizontal_scroll"
status: "closed"
resolution: "transferred"
reason: "已由 t015 修复合入 main（task done），转办闭环"
fix_ref: "t015"
---
# p011 绝对鼠标水平滚动未执行却返回成功

- 来源：codex_review_fei_bot.txt（F015）
- 现象：默认绝对模式接受水平 scroll，纯水平请求仍返回 ok，却没有水平滚轮 HID 报告。
- 影响：调用方会把没有发生的动作视为成功。混合垂直与水平请求时，纵向报告也无法证明横向分量完成。
- 根因：scroll 把水平分量传至 AbsMouse::move 第四参数，参数未被使用，HID descriptor 也只声明垂直滚轮。
- 测试缺口：补默认构建纯水平、纯垂直和混合请求测试。断言支持的分量实际产生报告，无法支持的请求明确失败，比较两种构建的协议反馈。
- 线索：主机替身直接调用实际 AbsMouse，验证水平分量不发报告。见 `.scratch/review_fei_bot/abs_mouse_probe.cpp`。
- 处理：t015；resolution=transferred；reason=已由 t015 修复合入 main（task done），转办闭环
