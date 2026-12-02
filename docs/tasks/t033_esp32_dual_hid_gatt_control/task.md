# Task spec

## 背景

当前 `src/firmware/hid_bridge` 固件在编译期把 USB HID 与 BLE HID 二选一隔离，且控制命令依赖 Mac 通过同一局域网 Wi-Fi TCP（7203 端口）下发。为实现「不带电池、外接电源供电，插手机 USB 唤醒或使用绝对坐标、拔掉 USB 后无缝切回蓝牙操控，且脱离 Mac 与 Wi-Fi 在手机端直连控制」，需要让 ESP32-S3 固件同时支持 USB 与 BLE 双模 HID 运行时自动路由，并暴露 BLE GATT 私有控制通道。

## 契约区

### 范围

- 在 ESP32-S3 固件中同时启用 USB HID（绝对鼠标 + 键盘 + Consumer Control）与 BLE HID（相对鼠标 + 键盘 + Consumer Control），按 USB 挂载状态实时路由执行通路，插拔 USB 线无需重启或切 NVS 模式。
- 新增 BLE GATT 私有控制与状态服务，复用现有命令与回复语义（`hello` 鉴权、编号指令、状态回报、急停 `reset`、断链释放与看门狗）。
- 固件状态通过蓝牙与串口清晰报告当前活跃执行通路（`usb_abs` 或 `ble_rel`）及 BLE/USB 就绪状态。
- 保留 ESP32-S3 双口硬件供电兼容与 Espressif VID (`0x303A`) 标识，使通过 OTG 口连接手机时可触发 App USB 拉起，拔除 OTG 线且供电口有电时保持蓝牙在线。

### 非范围

- I2S 麦克风录音、唤醒词检测与蓝牙音频流回传（由 `t034` 负责）。
- Android App 侧 BLE GATT 客户端、相对鼠标校准与中文输入（由 `t036` 负责）。
- 彻底移除既有 Mac 调试串口/Wi-Fi 构建选项（本 task 保持离线编译门禁可测）。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [ ] AC-001：固件离线构建成功，在单份固件内同时包含 USB 绝对坐标 HID、BLE 相对坐标 HID 及 BLE GATT 控制服务；既有协议边界单测通过。
- [ ] AC-002：当 USB OTG 处于挂载就绪态时，控制通道报告当前模式为绝对模式（`usb_abs`）并接受绝对坐标指令（`tap` / `swipe` / `hold` / `abs`）；当 USB OTG 未挂载而 BLE 已连接时，控制通道报告为相对模式（`ble_rel`）并拒绝未校准的绝对跳转指令，仅执行相对移动与按键。
- [ ] AC-003：BLE GATT 控制通道强制执行会话鉴权与命令长度/参数校验；未鉴权会话发送输入指令被拒绝且不产生任何 HID 报告；蓝牙断开、会话超时或切换控制端时立即释放所有按下中的鼠标按键、键盘按键与媒体键。
- [ ] [deploy] AC-004：在 `ESP32-S3 N16R8` 独立供电（供电口接外部电源）并连入魅族 20 真机实测：插上 OTG 线时手机识别 USB 设备并由绝对鼠标直接命中目标；拔掉 OTG 线后板子不掉电、蓝牙保持或快速恢复就绪，手机立即由 BLE 相对鼠标继续响应移动与点击。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-004：依赖 `ESP32-S3 N16R8` 实体双 Type-C 口与魅族 20 真机 USB/BLE 协议栈并发枚举表现，无法纯离线模拟；通过在 N16R8 烧录固件后插拔 OTG 线配合魅族 20 测试 App「输入检测」页逐项实测验证。

## 上下文区

- 关联 spec：无
- 说明：当前仓库无已登记的长期 spec（`task.py specs list --json` 为空），交付契约记录在本 task。
- 来源：用户需求（2026-12-02 明确路线 3 脱离 Mac 目标：插电/充电宝常电供电，插 USB 走绝对坐标、拔掉切蓝牙鼠标，且硬件连接可唤醒 App；已核实 `t031` 仅支持单一 BLE HID + Wi-Fi TCP，无等价双模热切换与 BLE GATT task。）

### 有意不测

- 魅族 20 之外的其他品牌 Android 机型在 USB+BLE 同时枚举下的专属驱动差异。

### 测试策略

- 离线构建与单测：通过 `./src/firmware/build.sh` 验证双模固件在 `esp32:esp32@4.0.0` 编译通过，并运行 `pytest` 覆盖命令解析、模式切换路由、鉴权与断链释放逻辑。
- 真机实测：烧录 N16R8，接独立供电测试 USB 热插拔前后 `status` 模式字段、魅族 20 蓝牙自动恢复与点击输入。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- USB HID 与 BLE HID 同机共存枚举：`UNVERIFIED-SPIKE`，需在 N16R8 + 魅族 20 实测同时初始化 `USBHID` 与 `BLEHIDDevice` 后，OTG 插上时手机是否正常触发 `USB_DEVICE_ATTACHED` 且输入不串扰，拔线后 BLE HID 是否无需重启板子即可正常继续发报告。

### 风险与回退

- 风险：ESP32-S3 同时开启 TinyUSB HID + NimBLE/Bluedroid + GATT 服务可能导致 SRAM 紧张或拔线瞬间状态判定抖动。
- 回退：若单芯片同时暴露 USB HID 与 BLE HID 在特定 ROM 上互扰，保留 USB 口仅作 CDC 设备拉起 App + 供电，控制与鼠标统一走 BLE 通道作为保底方案。

### 依赖与约束

- 无前置 task；依赖 `t031` 已合入 `main` 的 BLE HID 基础设施。
- 固件必须保留看门狗喂狗与 512 字节指令上限，断链后先发送中性释放报告再恢复输入。

### Finalization 时更新的 blueprint

- `docs/blueprint/architecture.md`：补充 ESP32-S3 USB+BLE 双模热切换及 BLE GATT 控制通道架构描述。
- `docs/blueprint/testing.md`：补充双模固件构建参数与真机插拔验收步骤。
