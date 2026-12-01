# Task spec

## 背景

直接运行 e2e_agent.py run 达到 max_steps 后退出码仍为 0；--max-steps=0 也可进入该流程。

## 契约区

### 范围

- 明确直接运行 e2e_agent.py run 的参数和退出结果。

### 非范围

- 多步回归的完成证据与摘要格式重构。

### 验收标准

<!-- 规范（门禁必留，不得删除） -->

只写可观察、可独立验证的行为；每条使用稳定且不复用的 `AC-NNN`。需真实部署或人工环境验证时在编号前加 `[deploy]`。创建时均为未勾选（`- [ ]`）；实施验证通过后由实施 Agent 就地打勾（`- [x]`）；由 Review Agent 独立复核打勾真实性。技术选型不作为行为 AC。review 判 FAIL 且需修改交付内容时，实施 Agent 撤回全部打勾，修复并重验后重新打勾；reviewer 用 `TICK-VALID` / `TICK-VOID` 逐条判定。

<!-- /规范 -->

- [ ] AC-001：CLI 在达到最大步数时给出非零退出，明确显示未完成，已有摘要仍可读取。
- [ ] AC-002：零和负数步数在启动设备前拒绝。正常完成、阻断和询问状态的 CLI 语义明确。

### 可测试性声明

<!-- 规范（门禁必留，不得删除） -->

逐条说明不可自动测试的 AC 及替代验证；全部可测则写“全部 AC 可自动测试”。

<!-- /规范 -->

全部 AC 可自动测试。

## 上下文区

- 关联 spec：无
- 来源：[p024](../../pending/p024_agent_cli_max_steps_exit.md)（2026-12-02 核实，修复范围见契约区）
- 当前仓库无已登记长期 spec，修复契约记录于本 task。

### 有意不测

- 不触发真实设备 MAX_STEPS，透过 CLI 结果注入可验证退出。

### 测试策略

- CLI 替身覆盖参数拒绝、finished、max_steps、blocked 和 ask_user。

### 未知契约清单

<!-- 规范（门禁必留，不得删除） -->

未核实的外部契约标为 `UNVERIFIED-BLOCKING` 或 `UNVERIFIED-SPIKE`；核实后改写为结论和验证方式。无则写“无”。

<!-- /规范 -->

- 无

### 风险与回退

- 风险：曾依赖零步成功的调用端需要更新。
- 回退：本 task 实现 commit。

### 依赖与约束

- 来源 pending 文件按用户要求保留原内容和状态。

### Finalization 时更新的 blueprint

- README 和 docs/blueprint/testing.md 中脚本退出语义。
