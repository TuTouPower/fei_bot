---
pid: "p033"
slug: "t033_dual_mode_device_verify"
status: "todo"
---
# p033 t033 双模固件真机插拔与 USB/BLE 共存验收

- 来源：t033 AC-004 与「未知契约清单」中 USB HID + BLE HID 同机共存枚举的实机部分；执行期真机（魅族 20 与 ESP32 N16R8 板）被其它会话占用，按用户约束本 task 只做离线部分。
- 内容：设备空闲后烧录 `DUAL_MODE=1` 单份固件至独立供电的 ESP32-S3 N16R8，接魅族 20 实测：(1) OTG 插上时手机枚举 USB 绝对 HID 并由 `tap`/`swipe` 直接命中目标，`status.mode=usb_abs`；(2) 拔掉 OTG 线后板子由供电口保持供电、BLE 保持或快速恢复，`status.mode=ble_rel`，相对 `move`/`click` 继续响应；(3) BLE 断开/会话超时/控制端切换后鼠标、键盘与媒体键全部释放；(4) BLE GATT 私有控制服务在手机侧完成鉴权与编号指令闭环；(5) 手机侧连续快速写入多条 GATT 编号指令（跨核 SPSC 队列临界区在真实双核时序下的并发压测），确认无丢帧、错帧或解析错误。须记录每步实测结果与是否串扰。
- 2026-12-02 真机记录：`DUAL_MODE=1` 双模固件重新编译并通过 `arduino-cli upload` 烧录至 N16R8（14 段写入全部 Hash verified）。安装最新 App 与测试 App 后，`python3 tests/e2e/test_testapp.py` 真机 11/11 通过。手机已与 `AI Fei Bluetooth HID` 保持配对记录。
- 2026-12-03T01:05:37+08:00 真机复验：`90bdcad` 对齐 App/固件 UUID、GATT 服务注册、MTU 和回复订阅。魅族 20 上系统 HID profile 已连接，App 通过 BLE 直连 N16R8，错误 token 被拒绝，正确 token 鉴权通过。多次关闭并重新建立 App GATT 会话后无须重配对。`ping`、`status` 与 10 条 `home` 共 13/13 条编号指令通过，固件报告 `ble_rel`、`usb=asleep`、`ble=ok`。
- 2026-12-03T01:12:37+08:00 真机复验：同一链路再次建立 App GATT 会话，连续 50 条串行编号 `ping` 全部返回 `ok`。
- 2026-12-03T04:19:00+08:00 t043 纯鼠标默认模式补记：ESP32-S3 已刷入 `ENABLE_KEYBOARD=0` 默认纯鼠标固件并在魅族 20 清除旧配对重连且「输入设备」常开；BLE 路径实测 `0x000580`、`HOGP state=2`、`-keyb/v/h`、`status.keyboard=false`、`type`/`key` 返回 `err keyboard disabled`、移动/长按拖动/点击/滚轮/返回/回桌面均正常且系统搜索框搜狗软键盘正常弹出（`d002`）。本条目同步承接 `t043` AC-003 的物理 USB OTG 插线到魅族 20 后的有线纯鼠标枚举、绝对点击/拖动/返回及有线常连搜狗软键盘弹出实测（当前板子经 UART 连 Mac，未接 OTG 线到手机）。
- 2026-12-03T10:20:50+08:00 真机复验（刷入 `t042` 最新合一固件 `app0` 后）：魅族 20 BLE 直连连续发送 23 条编号指令（`status`、`wake_list` [13 词]、20x `ping`、`reset`）1.38 秒全部返回 `ok`（`mode="ble_abs"`, `ble="ok"`, `ble_abs=true`, `path_guard=true`, `keyboard=false`, `heap=98960`），零丢帧错帧；5 秒长按期间急停 42–56ms 中止并返回 `err gesture interrupted`。
- 未完成：物理 OTG 插拔、USB 绝对纯鼠标 HID 枚举与有线常连搜狗软键盘实测、真机断链/超时后输入释放与跨核并发压力测试。继续挂账。
- 处理：未开；仅完成构建/烧录与真机回归基线，五项验收均未通过。
