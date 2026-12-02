---
pid: "p008"
slug: "hid_command_integrity"
status: "closed"
resolution: "transferred"
reason: "已由 t012 修复合入 main（task done），转办闭环"
fix_ref: "t012"
---
# p008 HID 协议截断报文、丢失文本尾空白并接受畸形坐标

- 来源：codex_review_fei_bot.txt（F010、F011、F012）
- 现象：超过固件行缓冲的请求会按保留前缀执行，type 的尾随空白丢失，tap/abs 参数不足时可使用默认零坐标。
- 影响：已获授权的调用端可能收到成功但只完成部分输入，或因参数无效而发生非预期鼠标动作。512 字节边界包含请求 ID 与命令，影响各命令行。
- 根因：loop 满 512 字节后丢弃后续字节，换行时照常解析；客户端没有对应上限。processLine 对整行和剩余命令 trim()。runCommand 对 tap/abs 使用未检查返回数量的 sscanf；同类扫描确认其它数字分支也有尾部参数未完整消费，swipe 终点由 glideTo 钳位而非显式校验。
- 测试缺口：FakeFirmwareServer 不实现固件行缓冲且会 strip 报文。补固件解析和 HID 输出测试，覆盖 511/512/513 字节、不同 ID 长度、字节完整性、尾随/全空白原样输入、畸形参数拒绝且无 HID 报告；客户端检查边界一致。
- 线索：核对固件行读取、解析与客户端拼包。见 `.scratch/review_fei_bot/source_checks.md` F010–F012。
- 处理：t012；resolution=transferred；reason=已由 t012 修复合入 main（task done），转办闭环
