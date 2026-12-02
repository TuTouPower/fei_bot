---
pid: "p002"
slug: "hid_session_release"
status: "closed"
resolution: "transferred"
reason: "已由 t006 修复合入 main（task done），转办闭环"
fix_ref: "t006"
---
# p002 HID 会话断开或接管时未可靠释放输入

- 来源：codex_review_fei_bot.txt（F001、F002）
- 现象：已认证控制端断开后，固件可能保留按下状态。新连接还未认证时，固件已停掉旧连接并重置会话状态，旧输入未随接管释放。
- 影响：TCP 断开、Wi-Fi 掉线与会话交接均涉及两种鼠标模式。持续按下无定时兜底时，旧输入可一直保留。合法控制端可被未认证连接中断。
- 根因：hid_bridge.ino 的 loop 用 client 布尔值判断断开，又用同一布尔值决定是否清理。ESP32 core 4.0.0 中该值来自 connected()。Wi-Fi 掉线分支也有相同门控。接管分支直接调用 stop()，绕过 disconnectClient() 中的 releaseAll()，鉴权随后才在 processLine() 执行。[ESP32 core 4.0.0 契约](https://raw.githubusercontent.com/espressif/arduino-esp32/4.0.0/libraries/Network/src/NetworkClient.h)
- 测试缺口：Python 断线单测只验证客户端 EOF。补固件会话状态与 HID 报告测试，断言 TCP 或 Wi-Fi 掉线释放鼠标、键盘和 Consumer Control，未认证交接保持旧会话，合法交接清理旧输入。实体板验证待补。
- 线索：源码沿 loop → disconnectClient → releaseAll 核对，未执行会话接管。见 `.scratch/review_fei_bot/source_checks.md` F001/F002。
- 处理：t006；resolution=transferred；reason=已由 t006 修复合入 main（task done），转办闭环
