# Task review t015（reviewer_focus: 代码）

- task：`t015_absolute_hid_horizontal_scroll`
- spec：`docs/tasks/t015_absolute_hid_horizontal_scroll/task.md`
- diff_anchor：`1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4`
- target：`git diff 1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4`
- round：1
- reviewed_at：2026-12-02T10:24:03+08:00

reviewed_scope: 3338324977c856fa

## Findings

本轮 0 条。实现层逐条核对后未发现满足 blocking 硬阈值或需进表的 minor 缺陷；需提示的规模、复杂度与范围外观察见「结论 → 未进表的提示」。

## 结论

- 前轮 review：本轮为首轮（Round 1），无前轮 finding 需复核。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 474 物理行（实现源码阈值 400，本 task 净增 5 行）。按降级规则只在此列出，不进 finding 表；该文件是单 sketch 入口，Arduino 构建要求 `.ino` 与 `setup()/loop()` 同文件，属可解释的硬约束，不建议为凑行数拆文件。
    - 圈复杂度：`runCommand`（`src/firmware/hid_bridge/hid_bridge.ino:187-343`）手算 McCabe ≈30（基数 1 + 5 个前置早返回 + 21 个 `case` 臂 + 各臂内嵌套 if / 三元），本轮新增 1 个分支（`:320` 的 `if (b != 0)`）。未产生可观测缺陷，按规则只作结论段提示。
    - 范围外观察 1（替身证据语义）：`tests/unit/firmware_stubs/USBHIDMouse.h:18` 用 `if (wheel || pan)` 过滤零值，而生产 `USBHIDRelativeMouse::move`（esp32 core 4.0.0 `USBHIDMouse.cpp:100-103`）无条件 `sendReport`。因此 `tests/unit/test_firmware_scroll.py:131` 的 `wheels == []` 只能证明「替身里没有记录非零分量」，不能证明「`scroll 0 0` 不发 HID 报告」，用例名 `..._is_ok_without_reports` 在硬件层不成立。属测试轴，test reviewer（`t015_test_f002`）已就同一替身证据强度出过 minor，不重复进表。
    - 范围外观察 2（根因温床）：`src/firmware/hid_bridge/abs_mouse.h:26-29` 的 `move(int, int, int8_t wheel = 0, int8_t = 0)` 静默丢弃第 4 参数 pan，正是原缺陷（绝对模式静默丢 H）得以存在的原因。本 task 在调用方加守卫已满足 AC，但类型层仍允许「传 pan 被吞」，未来新调用点可复发同样问题；`abs_mouse.h` 不在本 diff 内，仅作提示。
    - 范围外观察 3（产品可达性）：绝对构建下水平滚轮完全不可达，改 `USE_ABS_MOUSE=0` 又会破坏编排依赖的 tap / 长按 / swipe。该取舍已由既有 `t016`（相对固件与编排兼容范围）承载，不重复立 finding。
    - 范围外观察 4（既有协议怪癖）：`recentReply`（`src/firmware/hid_bridge/hid_bridge.ino:67-74`）给任何缓存回执前缀 `ok `，`result ID` 重放失败请求会得到 `ok err ...`。本 diff 未触及该路径，且 `scripts/` 内无 `result` 重放调用方，pre-existing，不阻断。
    - 范围外观察 5（spec 引用悬空）：`docs/tasks/t015_absolute_hid_horizontal_scroll/task.md` 的来源链接指向 `docs/pending/p011_absolute_hid_horizontal_scroll.md`，该文件不在仓库（`docs/pending/` 仅 p001 / p027 / p028），`git log --all` 亦无历史。属 spec 创建期遗留，本 diff 只改打勾行，不据此出 finding；建议收尾时补回 pending 或改指 t015。
- 七视角扫描（逐条确认已过，未命中）：
    - 实现正确性：`b != 0` 守卫在 `mouse.move` 之前（`hid_bridge.ino:320-321`），混合请求先失败后不发报告，无部分报告；`a`/`b` 由 `protocol.h:301-308` 限定 ±127，`(int8_t)` 截断无越界；垂直路径 `mouse.move(0, 0, (int8_t)a)` 命中 `AbsMouse::move` 的 wheel 分支（`abs_mouse.h:26-29`）；相对路径单次 `move(0, 0, V, H)` 同时携带 wheel/pan，与 core 4.0.0 相对描述符含 `AC Pan`（`hid_descriptor` 中 `HID_USAGE_CONSUMER_AC_PAN`）一致。
    - 安全：无新增外部输入面、无凭证/日志/反序列化改动；错误串不含内部地址或敏感信息。
    - 契约·Breaking：新增错误串为回执词汇表扩张，已在 `README.md:75` 与 `:78` 明示语义与「不发部分报告」保证；仓库内无 `scroll` 生产调用方（`scripts/agent_runtime.py:205` 把模型 `scroll` 归一为 `swipe`，`scripts/hid_client.py:167-169` 仅透传），故无静默破坏；spec「风险与回退」已预先接受旧调用端开始收到明确失败。
    - 性能·资源：wheel 一次报告，无循环、无 IO 增加。
    - 架构·可维护性：`#if USE_ABS_MOUSE` 分支与本文件既有 kHome/kMove/kFlick 写法一致；能力边界写进 README 支持矩阵，`tests/unit/test_firmware_scroll.py:137` 用文档断言把 README 错误串与固件串绑在一起，降低漂移风险。
    - 健壮性·可观测：错误信息具体到模式与分量，便于定位；无空 catch / 吞错（本文件无异常机制）。
    - 测试·文档·规格：`- [x]` 两条 AC 均有真实实现与产物支撑（见下「AC 复验方式」）；`README.md:71-78` 矩阵与 `hid_bridge.ino:318-325` 逐格一致（absolute: yes/no；relative: yes/yes）；仓库内无其它文档提到 `scroll`，无过期文档残留。
- 复验证据：`pytest tests/unit -q` → 233 passed（含新增 9 项）；`arduino-cli compile` 本机 esp32 core 4.0.0 对 `-DUSE_ABS_MOUSE=1` 与 `-DUSE_ABS_MOUSE=0` 均编译通过（1075832 / 1075960 bytes，34%）；`git status --short --untracked-files=all` 中实现/测试交付物均已 `git add -N` 或已跟踪，唯一未跟踪文件是 `docs/tasks/t015_absolute_hid_horizontal_scroll/review_test.md`（test reviewer 产物，非实施交付）。
- 总体判断：5 行实现守卫 + 支持矩阵文档，行为面与 AC 逐字对齐、无范围外发挥，本轮无 critical / important / minor，PASS。
- 系统性 follow-up：已有 `t016`（`relative_hid_agent_support`，绝对构建下水平滚轮不可达与相对构建编排兼容的取舍）承载范围外观察 3；其余提示不需新 task。未在 `task.py list` 发现与「固件能力矩阵 / 错误串词汇表」等价的既有 follow-up。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/firmware/hid_bridge/hid_bridge.ino:319-324` 在绝对构建下 `b != 0` 即返回 `err scroll horizontal unsupported in absolute mode` 且先于任何 `mouse.move`，混合请求零报告；相对构建单次 `mouse.move(0, 0, (int8_t)a, (int8_t)b)` 同时送 wheel 与 pan。`pytest tests/unit -q` 233 passed，`test_absolute_horizontal_scroll_fails_without_hid_report` / `test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal` 断言回复与 `reports == []`，`test_relative_*` 断言 `wheels == [(-5, 0)] / [(0, 3)] / [(-5, 3)]`，断言值为具体字面量、非恒真。
- AC-002：TICK-VALID，re_verified。绝对构建 `scroll -5 0` 经真实 `AbsMouse::send` 产出 6 字节 HID 报告，`test_absolute_vertical_scroll_emits_vertical_report` 断言 `abs_wheels(reports) == [-5]`；相对构建 `test_relative_vertical_scroll_emits_vertical_component` 断言 `wheels == [(-5, 0)]`；可见性口径由 `src/firmware/hid_bridge/README.md:71-78` 矩阵给出，两行能力格与 `hid_bridge.ino:318-325` 及 `abs_mouse.h` 描述符（无 pan）逐一吻合，两种构建均编译通过。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T10:27:54+08:00)

reviewed_scope: 1e9a5b11aaaae972

### 前轮 finding 复核

- Round 1（代码轴）：0 finding，无 blocker 需闭环。本轮以当前工作区重算审查范围（`git diff 1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4` 全量交付 + 未跟踪交付文件），实现与文档内容未变，复核结论维持。
- `t015_test_f001`（测试轴，minor，README 矩阵断言过弱）：已闭环。`tests/unit/test_firmware_scroll.py:139-144` 现分别断言 README 的 scroll 命令行、absolute 行完整单元格（含错误串）与 relative 行 `yes|yes`；对照 `src/firmware/hid_bridge/README.md:73-76`，任一能力格或错误串被改都会使断言失败，不再是「错误串存在」式弱断言。
- `t015_test_f002`（测试轴，minor，docstring 高估证据强度）：已闭环。`tests/unit/test_firmware_scroll.py:1-6` 明确区分「绝对构建断言真实 AbsMouse HID 报告」与「相对构建记录交给 USBHIDMouse 替身的 wheel/pan 入参」；与实现一致：绝对路径走真实 `src/firmware/hid_bridge/abs_mouse.h`，仅末端 `USBHID::SendReport` 由 `tests/unit/firmware_stubs/USBHID.h` 记录入 `test_hid_reports`；相对路径断言替身 `move()` 入参（`tests/unit/firmware_stubs/USBHIDMouse.h:16-18`）。

### Findings

|finding_id|severity|锚点|位置|问题|
|---|---|---|---|---|
|—|—|—|—|本轮无新增 finding|

本轮新发现 0 条；同轮未引入新缺陷。

### 结论

- 前轮 finding 复核：代码轴无前轮 finding；测试轴 `t015_test_f001` / `t015_test_f002` 按当前 diff 核实均已修，且修复只增强断言与澄清 docstring，未删断言、未弱化预期、未新增跳过。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 474 物理行（实现源码阈值 400，本 task 净增 5 行）。按降级规则只列出，不进 finding 表；该文件是 Arduino 单 sketch 入口，`.ino` 与 `setup()/loop()` 必须同文件，属可解释硬约束。
    - 圈复杂度：`runCommand`（`src/firmware/hid_bridge/hid_bridge.ino:187-343`）手算 McCabe ≈30，本轮新增 1 个分支（`:320` 的 `if (b != 0)`）；未产生可观测缺陷，仅提示。
    - 范围外观察：绝对构建下水平滚轮不可达的产品取舍仍由既有 `t016` 承载；`src/firmware/hid_bridge/abs_mouse.h:26-29` 静默丢弃 pan 的根因温床未在本 diff 内，维持 Round 1 的提示口径，不立 finding。
- 独立性复验：`pytest tests/unit -q` → 233 passed（新增 9 项全绿）；`pytest tests/unit/test_firmware_scroll.py -q` → 9 passed；两种构建（默认与 `-DUSE_ABS_MOUSE=0`）在用例内被 g++ 实际编译并执行。核对 esp32 core 4.0.0 `USBHIDMouse.cpp:100-103` 相对鼠标 `move` 无条件 `sendReport` 且 report 带 pan 字段，描述符 `hid_device.h:238-244` 含 `HID_USAGE_CONSUMER_AC_PAN`，与 README 相对行 `yes|yes` 一致；`abs_mouse.h:40-56` 描述符仅含 Wheel、无 pan，与绝对行 `yes|no` 一致。`git status --short --untracked-files=all` 除两份 review 报告外无未跟踪交付文件，审查范围无盲区。
- 总体判断：实现与文档较 Round 1 未变，前轮测试 minor 修复未削弱断言，本轮无 critical / important / minor，PASS。
- 系统性 follow-up：维持既有 `t016`；本轮无新增。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`src/firmware/hid_bridge/hid_bridge.ino:318-324` 绝对构建下 `b != 0` 先于任何 `mouse.move` 返回 `err scroll horizontal unsupported in absolute mode`，纯水平与混合请求零 HID 报告（`test_absolute_horizontal_scroll_fails_without_hid_report`、`test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal` 断言回复与 `reports == []`）；相对构建单次 `mouse.move(0, 0, (int8_t)a, (int8_t)b)` 同时送 wheel 与 pan，`test_relative_mixed_scroll_emits_both_components` 断言 `wheels == [(-5, 3)]`，分量不丢。
- AC-002：TICK-VALID，re_verified。绝对构建 `scroll -5 0` 经真实 `AbsMouse::send` 产出 wheel=-5 的 HID 报告（`test_absolute_vertical_scroll_emits_vertical_report` 断言 `abs_wheels(reports) == [-5]`）；相对构建断言 `wheels == [(-5, 0)]`，core 4.0.0 相对描述符含 Wheel 与 AC Pan，`USBHIDRelativeMouse::move` 无条件上报；可用性由 `src/firmware/hid_bridge/README.md:71-78` 矩阵给出，absolute `yes|no`、relative `yes|yes` 与两处描述符逐格吻合。

coverage = 2 / 2

verdict: PASS
