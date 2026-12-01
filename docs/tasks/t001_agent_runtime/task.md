# Task spec

## 背景

当前 Mac 侧「取帧 → WorkBuddy 决策 → 执行动作 → 回读画面」编排逻辑全部写在测试脚本 `tests/e2e/e2e_agent.py` 中，缺少独立的生产级运行时模块、中文输入能力，以及基于模拟 HID 桥的多步组合与纯视觉模式回归。

## 契约区

### 范围

- 将决策循环、动作归一化、安全边界校验、卡死检测与重试/回退策略抽离为 `scripts/` 下的正式运行时模块，`tests/e2e/e2e_agent.py` 改为复用该模块并保持既有 CLI 兼容。
- 设计并实现不依赖实体硬件的中文/非 ASCII 文本输入能力（保持纯 ASCII 走快速 `type` 路径，含中文时按策略完成拆分与下发）。
- 在 `tests/e2e/` 增加多页面组合长任务与纯视觉模式（不注入控件树提示）回归入口及结构化结果汇总，并在 `tests/unit/` 补齐离线单元测试。

### 非范围

- 不修改 ESP32 固件源码（由 `t003` 负责编译验证）或 Android 取屏 App 代码（由 `t005` 负责）。
- 不操作 `com.aifei.testapp` 与系统界面以外的任何第三方应用。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [x] AC-001：运行时模块独立存在于 `scripts/`，无需导入 `tests/` 即可运行单步与多步编排循环；连续无变化达到阈值时触发重试/恢复并在超限后安全终止。
- [x] AC-002：动作或界面命中高风险关键词（支付、转账、密码、删除）或非白名单应用时立即阻断执行并停止循环。
- [x] AC-003：纯 ASCII 文本保持原 `type` 路径；含中文或常见中文标点时不再直接拒绝，能按中文输入策略完成拆分与下发。
- [x] AC-004：`tests/e2e/` 提供多步长任务与纯视觉模式回归入口并输出结构化汇总；`pytest tests/unit -q` 与 `python3 -m py_compile` 全部通过。
- [x] AC-005：`[deploy]` 在魅族 20 解锁状态下配合模拟 HID 桥，跑通中文输入及至少 1 条跨页面长任务/纯视觉回归。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

- AC-001 至 AC-004 可通过 mock 帧源、mock 模型与 mock 执行器在 `tests/unit/` 离线自动测试。
- AC-005 依赖真机解锁连接与 WorkBuddy 在线推理，需真机实跑验证。

## 上下文区

- 关联 spec：无
- 来源：无

### 有意不测

- 真实 WorkBuddy 远端大模型推理输出与物理 HID 触控延迟：单测中使用 stub，真机由模拟 HID 桥替代。

### 测试策略

- `tests/unit/` 覆盖运行时状态机、高风险拦截、中文分段/路由、纯视觉提示词与报告汇总；真机解锁后运行 `tests/e2e/`。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- 魅族 Flyme 默认输入法在模拟 HID / 真实按键下的候选词上屏行为：已于魅族 20（`MEIZU_20`，默认输入法 `com.tencent.wetype/.plugin.hld.WxHldService`）解锁状态下在 `TestFormActivity` 实测：`adb shell input text` 绕过软键盘拼音组词且点击输入框可能触发 Flyme 密码库弹窗；`com.aifei.testapp/.TestTextReceiver` 广播（`testapp_broadcast` 路由）可稳定上屏中文 `"你好，测试！"`（`DUMP_UI` 读回 `"你好，测试！"`）。模拟 HID 桥下采用 `ChineseInputRouter` `auto` 策略（纯 ASCII 走 `HidBridge.type_text`，`testapp` 中文走 `testapp_broadcast`，其他场景按 `ime_pinyin`/`segmented_ime` 拆分下发）；真实 ESP32 实体键盘在第三方软键盘下的候选词上屏待硬件联调时再复核。

### 风险与回退

- 风险：抽离破坏原有 E2E CLI 参数，或纯盲打选词受输入法状态影响。
- 回退：保留兼容入口包装；中文输入提供明确的通道切换与失败显式报错。

### 依赖与约束

- 只允许操作白名单应用与系统界面，严禁触碰第三方业务 App。

### Finalization 时更新的 blueprint

- `docs/blueprint/architecture.md`：更新 `scripts/` 分层职责说明。
- `docs/blueprint/domain.md`：补充中文输入策略说明。
- `docs/blueprint/testing.md`：补充长任务/纯视觉 E2E 运行命令说明。
