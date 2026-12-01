# Task spec

## 背景

`src/firmware/hid_bridge/` 下的 ESP32-S3 固件源码此前因 `esp32:esp32` core 下载过慢尚未完成一次编译验证，语法、头文件兼容与 `USE_ABS_MOUSE=0/1` 双分支构建状态均未确认。

## 契约区

### 范围

- 在本机安装 `arduino-cli`（Homebrew）与 `esp32:esp32` core（支持镜像或代理加速）。
- 通过 `src/firmware/build.sh` 验证 `USE_ABS_MOUSE=1`（默认）与 `USE_ABS_MOUSE=0`（相对鼠标）两个编译分支均可成功产出固件二进制。
- 在 `tests/unit/` 补充固件命令协议（`hello`、`tap`、`swipe`、`hold`、`type`、`key`、`reset`、`back`、`home`、`status`）与 `scripts/hid_client.py` 报文格式一致性的离线单元测试。

### 非范围

- 不进行 ESP32-S3 实物烧录、USB HID 枚举与串口实机调试。
- 不将包含 Wi-Fi 密码的 `secrets.h` 或编译产物 `.bin` 提交入库。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [x] AC-001：`[deploy]` 本机 `arduino-cli` 与 `esp32:esp32` core 就绪，使用临时或示例 `secrets.h` 执行 `USE_ABS_MOUSE=1 ./src/firmware/build.sh` 与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh` 均以退出码 0 编译通过并生成 `.bin`。
- [x] AC-002：若编译过程中发现固件语法或库 API 兼容问题，已在源码中修复并重新通过双分支编译。
- [x] AC-003：`tests/unit/` 新增协议一致性与边界单测，且 `pytest tests/unit -q` 全部通过。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-001 依赖本机安装 `arduino-cli` 与下载约 500MB+ 的 `esp32:esp32` core 工具链，属于本机环境编译验证；AC-002、AC-003 可直接验证。

## 上下文区

- 关联 spec：无
- 来源：无

### 有意不测

- 固件上电运行、Wi-Fi 连网与 USB 枚举：无实体板子，留待硬件到货验收。

### 测试策略

- 本地执行双分支 `build.sh` 编译（注意验证后清理临时 `secrets.h` 与构建产物，避免污染仓库）；Python 侧用 `pytest tests/unit -q` 校验协议报文。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- 本机网络下 `esp32:esp32` core 的下载速度与镜像可用性：已验证可用，通过本地代理 `http://127.0.0.1:7890`（`arduino-cli` 1.6.0）可在约 3 分钟内完成 `esp32:esp32@4.0.0` 安装。

### 风险与回退

- 风险：`esp32:esp32` 最新版 core 的 USBHID API 与固件代码存在签名差异。
- 回退：根据编译器报错定点调整固件 API 或固定兼容的 core 版本号。

### 依赖与约束

- `secrets.h` 必须在 `.gitignore` 内，严禁提交真实凭据。

### Finalization 时更新的 blueprint

- `docs/blueprint/testing.md`：如固件编译纳入可选检查，补充对应命令说明；否则写无。
