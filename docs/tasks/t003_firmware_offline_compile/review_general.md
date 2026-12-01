# Task review t003（reviewer_focus: 通用）

- task：`t003_firmware_offline_compile`
- spec：`docs/tasks/t003_firmware_offline_compile/task.md`
- diff_anchor：`57f3c36fbc16da360346497e6709ea0a3611be73`
- target：`git diff 57f3c36fbc16da360346497e6709ea0a3611be73`
- round：1
- reviewed_at：2026-12-02T02:59:29+08:00

reviewed_scope: 9f26df9fbcf25823

## Findings

无（已覆盖规格合规与 AC 复核、实现正确性、安全、契约·类型·Breaking、性能与资源、架构与可维护性、健壮性与可观测、测试可信与覆盖、文档/配置一致性视角，未发现阻断或非阻断缺陷）。

## 结论

- 本轮新发现：0 条
- 未进表的提示：`src/firmware/hid_bridge/hid_bridge.ino:4` 头部注释仍写有 `Build with ESP32 Arduino core 3.3.x.`，而本机实际安装并验证的 core 版本为 `esp32:esp32@4.0.0`（非阻断，不影响功能与编译）。
- 总体判断：双分支固件编译修复与 `tests/unit/test_hid_client.py` 协议一致性及边界单测均已独立复验通过，仓库工作区无敏感凭据或构建产物残留，满足全部验收标准。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立核验本机 `arduino-cli`（1.6.0）与 `esp32:esp32`（4.0.0）已就绪，并在隔离临时目录中使用 `secrets.example.h` 与 `src/firmware/build.sh` 相同的 FQBN 及 `-DUSE_ABS_MOUSE=1` / `-DUSE_ABS_MOUSE=0` 编译均以退出码 0 成功生成 `.bin`（分别为 1088480 bytes 与 1088008 bytes）。
- AC-002：TICK-VALID，re_verified。核查 `src/firmware/build.sh:15`（`PartitionScheme=app3M_fat9M_16MB`）、`src/firmware/hid_bridge/README.md:22` 与 `src/firmware/hid_bridge/hid_bridge.ino:12`（前置 `#include <USBHIDMouse.h>` 并移除重复引入），且双分支编译复验均通过。
- AC-003：TICK-VALID，re_verified。核查 `tests/unit/test_hid_client.py:12-229` 保留原有用例并新增覆盖 `hello` 鉴权失败、`ping`/`tap`/`swipe`/`hold`/`type`/`key`/`reset`/`back`/`home`/`status`/`press-for` 报文格式、异步 `status`/`warn` 过滤、`err` 回复、意外请求编号、断线与 `bridge_config` 的单测，独立执行 `pytest tests/unit -q` 结果为 `23 passed`。

coverage = 3 / 3

verdict: PASS
