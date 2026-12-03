# Task spec

## 背景

2026-12-03 魅族 20 物理 USB OTG 实测证实（见 `docs/findings/d007_meizu_usb_abs_mouse_rotary_encoder.md`）：当前固件有线 USB 绝对指针采用 `Generic Desktop / Mouse` 搭配绝对 X/Y 与滚轮，Android `EventHub` 将其误判为 `ROTARY_ENCODER | EXTERNAL`，导致尽管内核收到坐标，应用层收到 0 个触摸事件，有线 `usb_abs` 实际不可用。需将有线 USB 绝对指针从根因重构为标准 HID Digitizer 触控屏协议，使有线与蓝牙绝对路径在 Android 11+ 上具备一致的直驱触控能力，同时保持无实体键盘、软键盘正常弹出与滚轮/急停/路径保护契约完整。

## 契约区

### 范围

- 重构 ESP32-S3 合一固件有线 USB 绝对指针 HID 描述符与报告发送逻辑，使其在 Android 11+ 上被识别为外接直驱触控屏，并保持独立滚轮能力而不污染触控屏设备分类。
- 同步更新固件宿主单测、手势/断连/挂起唤醒释放测试与相关架构/固件文档。
- 在魅族 20 真机通过物理 USB OTG 完成有线 `usb_abs` 枚举、精确落点/拖动、软键盘弹出与 `p033`/`p036` 有线项验收。

### 非范围

- 不引入实体键盘 HID 描述符，不放宽无障碍禁手势边界。
- 不改变 BLE `ble_abs`/`ble_rel` 协议或引入旧单模兼容宏。
- 不修改长期规格 `docs/specs/standalone_voice_assistant.md`。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [x] AC-001：合一固件有线 USB 绝对指针改用标准 HID Digitizer 触控屏报告（支持按下、移动、长按、滑动与抬起），在全范围 `0..32767` 坐标下输出符合直驱触控屏语义的报告，且全程不注册任何实体键盘描述符。
- [x] AC-002：有线 USB 垂直滚轮在独立鼠标/滚轮通道工作且不导致主触控屏设备被归类为旋钮；有线水平滚动与 `type`/`key` 维持既有显式错误返回契约；急停、会话超时、模式切换与 USB 挂起唤醒后全部触点与按键均可靠释放。
- [x] AC-003：宿主固件单测、协议单测、Android 单测及真实 ESP32-S3 合一固件编译全部通过，覆盖触控报告序列、坐标边界、长按/滑动中断释放、滚轮路径及无键盘不变量。
- [x] [deploy] AC-004：在魅族 20 物理接入 ESP32-S3 原生 USB OTG 口实测：系统枚举为外接直驱触控屏（非 `ROTARY_ENCODER`）且维持 `-keyb/v/h`（软键盘正常弹出）；有线 `usb_abs` 对目标点点击与滑动在测试画板精准命中且 `flags=0`；急停可即时中断长按并释放触点。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-001 至 AC-003 可通过宿主 C++ 固件测试、Python 协议测试、Android 单测与真实 `arduino-cli` 编译自动验证。
- [deploy] AC-004 依赖真实 Android `EventHub` 与物理 USB OTG 枚举，须在魅族 20 + ESP32-S3 N16R8 真机插线实测验证。

## 上下文区

- 关联 spec：docs/specs/standalone_voice_assistant.md
- 来源：`docs/findings/d007_meizu_usb_abs_mouse_rotary_encoder.md`（2026-12-03 魅族 20 真机实测确认），关联 `p033`、`p036`。

### 有意不测

- 非 Android 主机（如 Windows/macOS）USB 绝对触控行为：本产品目标平台为 Android 11+。

### 测试策略

- 先补失败测试复现 USB 描述符不含 Digitizer Touch Screen 语义及报告序列契约，再完成固件重构并通过宿主固件单测、真实 `arduino-cli` 编译与魅族 20 物理 USB OTG 真机验证。
- 涉及退役旧 USB 绝对鼠标描述符断言的旧测试按本仓 TDD 规矩整体移除并写明理由，不就地改旧预期。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- 已核实（2026-12-04 魅族 20 物理接 ESP32-S3 原生 USB OTG 实测）：在同一复合 USB HID 接口下，主触控设备（`Espressif Systems ESP32S3_DEV` `/dev/input/event9`）被 `EventHub`/`dumpsys input` 识别为 `Classes: TOUCH | TOUCH_MT | EXTERNAL`、`INPUT_PROP_DIRECT`、`ABS_MT_SLOT: min=0, max=1`、`Touch Input Mapper (mode - DIRECT)`、`DeviceType: TOUCH_SCREEN`、`X: 0..1079.967, Y: 0..2399.927` 且无 `ROTARY_ENCODER`；独立 `Consumer Control` 鼠标物理滚轮通道（`/dev/input/event10`）识别为 `Classes: CURSOR | EXTERNAL`、`Sources: MOUSE`、`HaveVWheel: true`，在 `TestListActivity` 发送 `scroll -5 0` 从 `条目 01..19` 正常滚至 `条目 09..28`；`dumpsys activity | grep mGlobalConfiguration` 维持 `-keyb/v/h`，点击 `MainActivity` 普通输入框 `etQuickGoal` 后搜狗软键盘正常弹出（`mInputShown=true`、`mIsInputViewShown=true`）；`TestInputProbeActivity` 实测 `tap`/`swipe` 全程 `source=TOUCHSCREEN (0x1002)`、`tool=FINGER`、`flags=0`（22 帧 `MOVE` 在 `350 ms` 内 `y` 恒为 `421.5888671875`），`TestCanvasActivity` 滑动命中 `手势：画线 / 笔画：1`，`hold_reset` 急停在 `51ms` 中断 5s 长按并发送 `UP`，`scroll 0 3` 显式返回 `err scroll horizontal unsupported in absolute mode`。

### 风险与回退

- 风险：USB Digitizer 报告格式或 Contact Count/Tip Switch 时序偏差可能导致 Android 忽略抬起事件或触点粘连。
- 回退：刷写前须使用 `scripts/firmware_flash.py backup` 与 `verify-backup` 保留 16 MiB 完整备份，异常时通过 `rollback` 恢复原镜像。

### 依赖与约束

- 保持单一纯指针三路径合一固件架构（`usb_abs`/`ble_abs`/`ble_rel`），不新增编译矩阵或实体键盘回退。
- 保持 Android 11+ 产品约束与无障碍禁手势边界。

### Finalization 时更新的 blueprint

- `docs/blueprint/architecture.md`：更新有线 USB 绝对触控屏设备形态说明（与 BLE 直驱触控对齐）。
- `src/firmware/hid_bridge/README.md`：更新有线 USB HID 描述符与能力说明。
