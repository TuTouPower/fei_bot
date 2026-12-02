# Task review t015（reviewer_focus: 测试）

- task：`t015_absolute_hid_horizontal_scroll`
- spec：`docs/tasks/t015_absolute_hid_horizontal_scroll/task.md`
- diff_anchor：`1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4`
- target：`git diff 1af3a8dac2eea18c44ed2b62fe8cb958be1ff6f4`
- round：1
- reviewed_at：2026-12-02T10:21:29+08:00

reviewed_scope: 3338324977c856fa

## Findings

### t015_test_f001 - README 支持矩阵只校验错误串存在，未校验矩阵行的能力单元格

- 严重度：minor
- 锚点：AC-002（「绝对与相对模式的可用性均可从文档和结果验证」的文档侧仅弱覆盖）
- 位置：`tests/unit/test_firmware_scroll.py:137-140`
- 问题：`test_readme_documents_the_scroll_support_matrix` 只断言 `err scroll horizontal unsupported in absolute mode` 与 `` |`scroll V H`| `` 两个字符串存在。把 README 中相对模式行的水平列从 `yes` 改成 `no`（`src/firmware/hid_bridge/README.md:76`），仅保留绝对模式行里的错误串，该用例仍然通过（在本仓外副本上实测 `1 passed`）。即「相对模式水平可用」这一核心文档结论无任何断言保护，矩阵被改成与实现矛盾也不会判红。当前文档内容本身与实现一致（`README.md:75-76` 对照 `src/firmware/hid_bridge/hid_bridge.ino:318-325`），故不阻断。
- 建议：直接解析矩阵行并断言两张表的完整能力单元格，例如断言 `|absolute (default)|yes|no` 前缀与 `|relative (`USE_ABS_MOUSE=0`)|yes|yes|` 整行；或用正则提取两行 Build/V/H 三列后逐格比对。

### t015_test_f002 - 测试模块 docstring 声明的证据级别与相对模式实际断言不符

- 严重度：minor
- 锚点：测试可信（自述「报告级证据」与实际的替身调用参数断言不一致）
- 位置：`tests/unit/test_firmware_scroll.py:2-5`（对照 `tests/unit/test_firmware_stubs/USBHIDMouse.h:14-20`）
- 问题：模块 docstring 写「Assertions compare the returned status with the HID reports the production code actually emits」。实际只有绝对模式断言 `test_hid_reports`（`USBHID.h` 的 `SendReport` 记录，`test_firmware_scroll.py:60-62,110-111`）；相对模式三个用例断言的是 `test_mouse_wheels`（替身 `USBHIDMouse::move` 的入参记录，`test_firmware_scroll.py:113-128`），并不存在相对模式发出的 report 级证据。替身位于硬件库边界本身合法，问题只在自述夸大了证据强度，易让后续读者误判相对模式的验证深度。
- 建议：把 docstring 改为「绝对模式断言 HID 报告，相对模式断言传给 HID 驱动的滚轮分量为单次报告」，或给相对模式替身补 `SendReport` 记录以取得对称证据。

## 结论

- 前轮 finding 复核：本轮为首轮，无前轮 finding。
- 改测方向复核：无。diff 未修改任何既有测试的预期：`tests/unit/firmware_sketch_probe.cpp` 只新增 4 个 scroll 场景与 wheel 输出行，`tests/unit/firmware_stubs/USBHIDMouse.h` 只把匿名默认参数命名并记录 wheel/pan，`tests/unit/firmware_stubs/stubs.cpp` 只新增容器定义；`tests/unit/test_firmware_sketch.py:140` 的既有 `5 err usage: scroll V H`（`scroll 128 0` 参数越界）预期未被迁就实现改写。
- 本轮新发现：2 条（均为 minor）。
- 未进表的提示：
    - 两条 zero-scroll 用例（`test_firmware_scroll.py:107-110,131-134`）把「`scroll 0 0` 返回 ok 且不发报告」固化为行为，spec 未定义该语义；当前语义合理（无分量可发），若后续 spec 想约束可补一句。
    - `scroll 0 -3`（负水平）只在绝对模式被 `b != 0` 覆盖，未单测；同一守卫与符号无关，仅属可选扩展。
    - `build_probe` 与 `tests/unit/test_firmware_relative_move.py` 的构建 fixture 重复，属测试基础设施重复，非缺陷。
- 复验证据：`pytest tests/unit -q` → 233 passed；`pytest tests/unit/test_firmware_scroll.py -v` → 9 passed；在仓库外副本对 `hid_bridge.ino:318-325` 施加 7 个变异（绝对模式删守卫、先发报告后报错、用 `b` 当垂直分量、相对模式丢 pan、相对模式交换两轴、改错误文案、绝对模式恒返回 ok），7 个变异全部被对应用例判红；测试通过复制真实 `src/firmware/hid_bridge/hid_bridge.ino` 编译探针并驱动真实 `loop/processLine/runCommand`，绝对断言来自真实 `AbsMouse` 经 `SendReport` 产生的 6 字节报告。
- 总体判断：测试驱动真实固件代码，AC 断言为具体值与零报告证据，无恒真/弱化/跳过/条件断言；仅 2 条非阻断 minor，PASS。
- 系统性 follow-up：无（未在 `task.py list` 中发现等价测试基础设施 follow-up；f001 可直接在本 task 内修）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。绝对模式纯水平与混合请求均返回 `err scroll horizontal unsupported in absolute mode` 且 `reports == []`（`test_absolute_horizontal_scroll_fails_without_hid_report`、`test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal`，变异「先发后错」「删守卫」「恒 ok」均判红）；相对模式垂直/水平/混合分别断言 `wheels == [(-5, 0)] / [(0, 3)] / [(-5, 3)]` 且回复 ok（`test_relative_*`），变异丢 pan 或换轴均判红。
- AC-002：TICK-VALID，re_verified。绝对模式 `scroll -5 0` 实际产出 wheel=-5 的 HID 报告（`test_absolute_vertical_scroll_emits_vertical_report`，`abs_wheels(reports) == [-5]`）；相对模式同样断言垂直分量（`test_relative_vertical_scroll_emits_vertical_component`）；读写 `src/firmware/hid_bridge/README.md:71-78` 矩阵 absolute=yes/no、relative=yes/yes 与 `hid_bridge.ino:318-325` 逐格一致（矩阵断言的回归保护偏弱见 f001，文档内容本身正确）。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T10:29:26+08:00)

reviewed_scope: 1e9a5b11aaaae972

- round：2
- reviewed_at：2026-12-02T10:29:26+08:00

## Findings

本轮无新 finding。

## 结论

- 前轮 finding 复核：
    - t015_test_f001：已消除。`tests/unit/test_firmware_scroll.py:137-144` 现逐格断言两行矩阵：绝对行完整断言 `|absolute (default)|yes|no; returns \`err scroll horizontal unsupported in absolute mode\`|`，相对行整行断言 `|relative (\`USE_ABS_MOUSE=0\`)|yes|yes|`（`src/firmware/hid_bridge/README.md:75-76`，两串在文件中各唯一）。仓库外副本实测 3 个先前会漏过的变异全部判红：相对行水平 `yes`→`no`、绝对行水平 `no`→`yes`、绝对行垂直 `yes`→`no`，均 `1 failed, 8 passed\`。
    - t015_test_f002：已消除。`test_firmware_scroll.py:1-6` docstring 改为「绝对模式断言真实 AbsMouse HID 报告，相对模式记录交给 USBHIDMouse 设备替身的 wheel/pan 参数」，与实现一致：绝对断言取 `AbsMouse::send` 生成的报告（`src/firmware/hid_bridge/abs_mouse.h:56-63` → `USBHID::SendReport` 记录），相对断言取 `tests/unit/firmware_stubs/USBHIDMouse.h:16-20` 的入参记录，不再夸大证据级别。
- 改测方向复核：无。本轮 diff 未修改既有测试预期；对 `firmware_stubs/USBHIDMouse.h` 的改动只是给匿名默认参数命名并记录 wheel/pan，`firmware_sketch_probe.cpp` 追加 scroll 场景与 wheel 输出，均不改变既有用例语义；`test_firmware_scroll.py` 为新增文件，不存在「把旧断言改成当前实现输出」。
- 本轮新发现：0 条。
- 未进表的提示：
    - 相对零滚轮用例 `test_firmware_scroll.py:131-134` 的 `wheels == []` 在「驱动未被调用」时同样成立，其真正证据是 `replies == ["ok hello", "1 ok"]`；当前不是缺陷，若后续想强化可断言驱动调用次数。
    - 相对模式仍以设备替身入参而非报告字节为证据，属硬件边界；docstring 已如实披露，不算覆盖缺口。
- 复验证据：`pytest tests/unit -q` → 233 passed；`pytest tests/unit/test_firmware_scroll.py -q` → 9 passed；仓库外副本对 `src/firmware/hid_bridge/hid_bridge.ino:318-325` 施加 7 个变异（相对丢 pan、绝对删守卫、绝对用 `b` 当垂直、相对换轴、绝对静默不发报告、改错误文案、相对水平恒零），7 个变异均被对应用例判红；3 个 README 矩阵变异均被 f001 新增断言判红。
- 总体判断：前轮 2 条 minor 均真修，矩阵获得逐格回归保护，docstring 与证据级别一致，AC-001/002 仍由真实固件路径的测试支撑；PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。绝对模式纯水平与混合请求均返回 `err scroll horizontal unsupported in absolute mode` 且 `reports == []`（`test_absolute_horizontal_scroll_fails_without_hid_report`、`test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal`，删守卫/先发后错/改错误文案变异判红）；相对模式垂直/水平/混合断言 `wheels == [(-5, 0)] / [(0, 3)] / [(-5, 3)]` 且回复 ok（`test_relative_*`，丢 pan/换轴/水平恒零变异判红）。
- AC-002：TICK-VALID，re_verified。绝对模式 `scroll -5 0` 产出 wheel=-5 的 HID 报告（`test_absolute_vertical_scroll_emits_vertical_report`，`abs_wheels(reports) == [-5]`）；相对模式断言垂直分量 `(-5, 0)`（`test_relative_vertical_scroll_emits_vertical_component`）；`README.md:75-76` 的 absolute=yes/no、relative=yes/yes 由 `test_readme_documents_the_scroll_support_matrix` 逐格断言，3 个矩阵变异均判红。

coverage = 2 / 2

verdict: PASS
