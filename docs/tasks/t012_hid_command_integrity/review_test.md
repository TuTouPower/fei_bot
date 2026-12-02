# Task review t012（reviewer_focus: 测试）

- task：`t012_hid_command_integrity`
- spec：`docs/tasks/t012_hid_command_integrity/task.md`
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`
- target：`git diff b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`
- round：1
- reviewed_at：2026-12-02T07:57:28+08:00

reviewed_scope: e6618ba17b6f3c1e

## Findings

### t012_test_f001 - 固件分发/HID 执行层无任何可执行验证，AC-001/002/003 的「无 HID 输出 / 按原内容执行」只靠源码子串断言背书

- 严重度：important
- 锚点：AC-001（过长请求显式失败且无 HID 输出）、AC-002（合法报文按原内容执行）、AC-003（非法/越界数字命令不产生 HID 报告）
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:300-337`（`processLine` 的 overflow 分支与 `parsed.ok ? runCommand(...)` 分发）、`src/firmware/hid_bridge/hid_bridge.ino:406-409`（`loop` 喂入行缓冲）、`tests/unit/test_firmware_protocol.py:194-199`（`test_firmware_uses_shared_protocol_and_rejects_overflow_before_dispatch`）
- 问题：新增的全部 host 测试只编译 `protocol.h` 的 `LineAccumulator`/`splitRequest`/`parseCommand`，从不执行 `.ino` 的 `processLine`、`runCommand`、`typeText`。唯一声称覆盖「overflow before dispatch」的用例只对 `.ino` 源码做 4 条 `in` 子串断言，不验证控制流、不验证固件是否回 `err line too long`、不验证 HID 调用次数。仓库外副本 mutation 实测：
    1. 删除 `processLine` 的 overflow 提前返回，并把 `parsed.ok ? runCommand(...) : "err ..."` 改成无条件 `runCommand(...)` → `pytest tests/unit -q` 仍 185 passed。
    2. 在 `processLine` 里对 `rest` 重新去除尾部空格（即复原 task 背景所述「type 尾随空白丢失」原缺陷）→ 仍 185 passed。
    3. 第 1 项 mutation 下该「rejects overflow before dispatch」用例仍通过：`assert "overflow" in source` 被函数形参 `bool overflow` 满足，属把存在性/子串断言当作行为证据。
        因此 AC-001「显式失败 + 无 HID 输出」、AC-003「不产生 HID 报告」、AC-002「按原内容执行」在固件侧均无真实测试证据。上下文「测试策略」明文要求「固件解析和 HID 替身覆盖报文边界、空白与坐标」，交付中不存在任何 HID 替身，策略未落实。
- 建议：把分发决策（overflow → `err line too long`、parse 失败 → `err usage: ...`、parse 成功 → `runCommand`）与 `runCommand` 的 HID 调用抽到 host 可编译层，或提供 Arduino/USBHID 最小替身 shim；新增断言：512/513 字节、1/3/6 位 ID 下 HID 替身零调用且回 `<id> err line too long`；`abs 1`、`abs 1 2 3`、`move 700 0` 等零 HID 调用且回 `err usage: ...`；`type a  b   ` 到达 HID 层的文本逐字节一致。删除或改写仅做源码子串存在性的用例。

### t012_test_f002 - 客户端 `send` 新增的 `\r` 拒绝分支无测试

- 严重度：minor
- 锚点：行为缺陷（`send` 对 `\r` 的拒绝无回归保护）
- 位置：`scripts/hid_client.py:88-89`，`tests/unit/test_hid_client.py:292-296`
- 问题：`send` 同时拒绝 `\n` 与 `\r`，但 `test_send_rejects_embedded_newline` 只发送 `"ping\nreset"`；删掉 `"\r" in command` 不会让任何测试失败（`test_type_text_rejects_carriage_return` 走的是 `type_text`，不是 `send`）。新增分支只覆盖一半。
- 建议：把该用例参数化为 `\n` / `\r`，各断言 `BridgeError` 与 `bridge.socket is None`。

## 结论

- 前轮 finding 复核：Round 1，不适用。
- 改测方向复核：无。`tests/unit/test_hid_client.py` 仅新增 import 与用例，未删改既有断言；无「迁就实现」的改测。
- 本轮新发现：2 条（1 important + 1 minor）。
- 未进表的提示：
    - 纯逻辑层覆盖质量高：512/513 边界、1/3/6 位 ID、`type` 首尾/连续空白、缺失/非数字/多余/越界参数均在真实生产代码 `protocol.h` 上由 `g++ -Werror` 编译执行；`pytest tests/unit -q` 实测 185 passed。
    - 个别范围常量未取精确端点（`move/flick` ±656、`hold` 100/5000、`swipe` 100/2000 缺合法端点用例），可作为可选扩展，不阻断。
    - `tests/unit/test_firmware_protocol.py` 的 `unhex` helper 未被使用，属风格清理项。
    - 真机 USB HID 未验证（ADB 无设备）；但可测试性声明为「全部 AC 可自动测试」，不能用真机缺席解释上述 host 层缺口。
- 总体判断：实现与纯逻辑层测试可信、质量高，但固件分发/HID 执行层零可执行覆盖，AC-001/002/003 的打勾缺少「无 HID 输出 / 按原内容执行」的真实测试支撑，1 条 important 阻断，FAIL。
- 系统性 follow-up：无。该缺口属本 task 契约内，应在 t012 内补齐；t003 只覆盖固件离线编译与协议层，无等价 task 可去重。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。512/513 字节与 1/3/6 位 ID 已在 `protocol.h` 层证实，但固件「显式失败回 `err line too long` + 无 HID 输出」仅由源码子串断言背书，删除分发门控后 185 测试仍全绿。
- AC-002：TICK-VOID，re_verified。`type` 空白在 accumulator/split/parse/客户端 wire 四层有真实断言，但「按原内容执行」所在的 `processLine`→`typeText` 从未被执行，重新引入 trim 后测试仍全绿。
- AC-003：TICK-VOID，re_verified。缺失/非数字/多余/越界参数在 `parseCommand` 层全部拒绝，但「不产生 HID 报告」的 `runCommand` 门控无测试，无条件 dispatch mutation 未被捕获。

coverage = 0 / 3

verdict: FAIL

## Round 2 (2026-12-02T08:10:04+08:00)

- round：2
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 7a7ffa0f389f4bcc

### 前轮 finding 复核

- t012_test_f001：**修不彻底**。新增 `tests/unit/firmware_stubs/` + `firmware_sketch_probe.cpp` + `test_firmware_sketch.py` 确为真实执行：fixture 把 `src/firmware/hid_bridge/hid_bridge.ino` 复制为独立 C++ TU，与探针分别编译后链接，探针驱动生产 `loop()` 的字节循环；`AbsMouse::send` 走生产 `abs_mouse.h` 并落到 `USBHID::SendReport` 替身，`keyboard.write` 捕获键入字节。仓库外副本实测 5 组 mutation 全部判红：`type` 前 trim（`test_type_preserves_whitespace_through_the_sketch`）、忽略 overflow 分支（3 条 overflow 用例）、`kMaxLineBytes` 改 513（`test_request_line_at_513_bytes_is_rejected`）、删除最少参数校验（`test_malformed_commands_reply_usage_and_touch_no_hid`）、tap 交换 press/release（`test_valid_tap_emits_move_press_release`）；`pytest tests/unit -q` 实测 194 passed。**但**原 finding 明确要求的「HID 替身零调用」未落实：新用例用 `action_reports()` 过滤全零报告后只断言「无非零报告」，向 overflow/malformed 路径注入零值 `SendReport` 仍全绿，见 f003。
- t012_test_f002：**已消除**。`tests/unit/test_hid_client.py:296` 新增 `test_send_rejects_embedded_carriage_return`；仓库外副本删除 `scripts/hid_client.py` 的 `or "\r" in command` 后该用例 FAILED（实际尝试连接），断言可判红。

### Findings

#### t012_test_f003 - `action_reports` 过滤全零报告，「无 HID 输出 / 不产生 HID 报告」对零值报告不可判红

- 严重度：important
- 锚点：AC-001「过长请求显式失败且无 HID 输出」、AC-003「缺少参数、含无效字段或越界的数字命令失败且不产生 HID 报告」
- 位置：`tests/unit/test_firmware_sketch.py:68-69`（`action_reports` 只保留 `any(report)` 为真的报告）、`:76`、`:83`、`:119`、`:142`
- 问题：AC 要求「无 HID 输出 / 不产生 HID 报告」，但上述 4 处断言先丢弃全零报告再判空，等价于只断言「没有非零报告」。零值绝对鼠标报告（buttons=0、x=y=0）在真实设备上会把指针移到左上角，是可观察的 HID 输出，不应被当作「无动作」放行。仓库外副本实测：
    1. 在 `hid_bridge.ino` 的 overflow 分支插入 `mouse.moveTo(0, 0);` → `pytest tests/unit/test_firmware_sketch.py -q` 仍 9 passed，探针原始输出出现 `report=000000000000`。
    2. 在 `parseCommand` 失败分支插入 `if (!parsed.ok) releaseAll();` → malformed 场景发出 4 条 `report=000000000000`，仍 9 passed。
        当前实现这两处实际都不发报告（探针原始报告为空），所以改成严格断言无需额外实现改动。`test_unauthenticated_overlong_request_is_auth_failure:91` 的过滤有正当理由（鉴权失败主动断开触发安全释放），但其余 3 处无此前提。
- 建议：仅对 `unauthenticated_overflow` 保留「允许一条全零安全释放」的断言（或断言恰好 `["000000000000"]`）；`overflow_with_id` / `overflow_without_id` / `boundary_513` / `malformed` 直接断言 `reports == []`，并让 `test_request_line_at_512_bytes_executes`、`test_type_empty_payload_is_valid` 一并断言报告为空。

### 结论

- 前轮 finding 复核：f001 修不彻底（执行层已真实覆盖，但「零 HID 调用」被过滤为零报告判空，残留转 f003）；f002 已消除。详见上小节与 diff。
- 改测方向复核：无。本轮测试改动全部为新增文件或用例（`test_firmware_protocol.py`、`test_firmware_sketch.py`、shim、探针均为新增；`test_hid_client.py` 仅新增 import 与用例），未修改任何既有断言预期，不存在「迁就实现」的改测。
- 本轮新发现：1 条（1 important）。
- 未进表的提示：
    - shim 未复制生产逻辑：Arduino/WiFi/USB 均为 API 替身，业务逻辑来自真实 `.ino`、`abs_mouse.h`、`protocol.h`；`USBHIDKeyboard::write` 与 `USBHID::SendReport` 是仅有的效果捕获点，属系统边界替身，合法。
    - `test_request_line_at_512_bytes_executes`（`:132`）、`test_type_empty_payload_is_valid`（`:100`）用 `_` 丢弃报告；`type` 无报告属实现约定，AC 未要求，仅作可选扩展。
    - sketch 层超限用例的请求 ID 只取 1 位（`7`）与不可解析 ID；`1/3/6` 位 ID 的边界在 `test_firmware_protocol.py:66-82` 已真实覆盖，可选补 sketch 层 3/6 位 ID 用例。
    - 实施笔记称覆盖「511/512/513 字节」，实际 sketch 用例为 512/513（511 未单列，边界语义由 512/513 已覆盖），属自述与用例不完全对应，不影响 AC。
    - `docs/blueprint/testing.md` 的 `verification_notes` 仍写 `g++` 与 `arduino-cli` 可用，而 `doctor_cmd` 只检查 `g++`；属 code review 文件范围，供处置参考。
- 总体判断：本轮核心修复成立（真实编译并执行 `.ino`、5 组 mutation 判红、`\r` 用例补全），但 AC-001/003 的「无 HID 报告」仍以过滤零报告的方式断言，可被零值 `SendReport` 绕过，1 条 important 阻断，FAIL。
- 系统性 follow-up：无。该断言属本 task 测试范围内，直接补齐即可。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。512/513 字节与 1/3/6 位 ID 在真实 `.ino`/`protocol.h` 上判红，超限回复 `<id> err line too long` 且 `typed == b""`；但「无 HID 输出」用 `action_reports` 过滤零报告，注入 `mouse.moveTo(0,0)` 后仍 9 passed，该子句不可判红。
- AC-002：TICK-VALID，re_verified。`test_type_preserves_whitespace_through_the_sketch` 断言生产 `typeText` 输出逐字节等于 `b"a  b   "`，仓库外副本在 `parseCommand` 对 `type` 重新 trim 后该用例判红。
- AC-003：TICK-VOID，re_verified。6 类畸形命令的 `err usage` 回复与删除最少参数校验的 mutation 均判红；但「不产生 HID 报告」同样经 `action_reports` 过滤，向 parse 失败分支注入 `releaseAll()` 产生 4 条全零报告后仍 9 passed。

coverage = 1 / 3

verdict: FAIL

## Round 3 (2026-12-02T08:16:12+08:00)

- round：3
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: a46aa9a0ebdabab4

### 前轮 finding 复核

- t012_test_f001：**已消除**。`tests/unit/test_firmware_sketch.py` 的 fixture 把 `src/firmware/hid_bridge/hid_bridge.ino` 复制为独立 TU，与 `tests/unit/firmware_sketch_probe.cpp` 链接后由探针驱动生产 `loop()`；仓库外副本实测：overflow 分支注入 `mouse.moveTo(0, 0)` → 3 项红；`if (overflow)` 改为 `if (false && overflow)` → 3 项红；`typeText` 复原尾部 trim → `test_type_preserves_whitespace_through_the_sketch` 红。分发/HID 执行层不再是源码子串断言。
- t012_test_f002：**已消除**。`tests/unit/test_hid_client.py:296` 的 `test_send_rejects_embedded_carriage_return` 存在；仓库外副本删除 `scripts/hid_client.py` 的 `or "\r" in command` 后该用例 FAILED（ConnectionRefusedError），断言可判红。
- t012_test_f003：**已消除**。`tests/unit/test_firmware_sketch.py` 已无 `action_reports`/`any(report)` 过滤；`:72`、`:79`、`:115`、`:138` 直接断言 `reports == []`，`:87` 对鉴权失败断链只允许 `reports == [bytes(6)]`。仓库外副本实测：overflow 分支注入 `mouse.moveTo(0, 0)`（全零 6 字节报告）→ 3 项红；parse 失败分支注入 `releaseAll()` → `test_malformed_commands_reply_usage_and_touch_no_hid` 红。零值报告不再被放行。
- 代码轴并行 minor（f006/f007 对应项）：`src/firmware/hid_bridge/README.md:45-47` 已写明「id 不可解析时回复裸 `err line too long`」；`docs/blueprint/testing.md` 的 `doctor_cmd` 只保留 `command -v g++`，`arduino-cli` 仅在 `verification_notes` 作为固件构建说明，已一致。

### Findings

#### t012_test_f004 - HID 替身未捕获键盘/消费者报告，「无 HID 输出」仍有一条未断言通路

- 严重度：minor
- 锚点：AC-001「过长请求……无 HID 输出」、AC-003「……不产生 HID 报告」的残余面（主通路已严格覆盖，故不阻断）
- 位置：`tests/unit/firmware_stubs/USBHIDKeyboard.h:11-12`（`press`/`releaseAll` 空实现）、`tests/unit/firmware_stubs/USBHIDConsumerControl.h:10`（只写 `firmware_test::consumer_keys`，探针不输出该向量）、`tests/unit/test_firmware_sketch.py:72`、`:87`、`:115`、`:138`
- 问题：`reports == []` 只覆盖 `USBHID::SendReport` 落下的鼠标报告；键盘仅经 `keyboard.write` 计入 `typed`；`keyboard.press`/`releaseAll` 与 `consumer.press` 不产生任何可断言的输出。仓库外副本在 overflow 分支插入 `keyboard.press(0x04); consumer.press(0x00e9);` 后，`pytest tests/unit/test_firmware_sketch.py -q` 仍 9 passed。真实设备上这两类调用会发出键盘/消费者 HID 报告，与 AC 的「无 HID 输出」相悖；例如把 `releaseAll()` 一类安全释放挪进错误分支时不会被发现。
- 建议：stub 为键盘 `press`/`releaseAll` 与 consumer `press`/`release` 增加调用计数（或统一汇入 `test_hid_reports`），探针输出计数，并在上述 4 处断言为空；顺带让 `test_request_line_at_512_bytes_executes`（`:129`）与 `test_type_empty_payload_is_valid`（`:97`）也断言 `reports == []`。

### 改测方向复核

无。本轮把 `action_reports` 过滤改成严格 `reports == []` / `[bytes(6)]` 属收紧断言，方向正确；`tests/unit/test_hid_client.py` 只新增用例，未改既有断言；未发现「让断言迁就当前实现」的改测。

### 结论

- 前轮 finding 复核：f001 已消除；f002 已消除；f003 已消除（严格断言 + 两组 mutation 判红）。详见上小节。
- 本轮新发现：1 条（1 minor）。
- 未进表的提示：
    - `test_request_line_at_512_bytes_executes`（`:129`）与 `test_type_empty_payload_is_valid`（`:97`）仍用 `_` 丢弃报告，属可选扩展（已并入 f004 建议）。
    - sketch 层超限用例的请求 ID 只取 1 位（`7`）与不可解析 ID；1/3/6 位 ID 的 512/513 边界在 `tests/unit/test_firmware_protocol.py:66-82` 已真实覆盖，超限回复回显 6 位 ID 未单测，可作为可选补强。
    - `tests/unit/test_firmware_protocol.py:57` 的 `unhex` helper 未被使用，风格清理项。
    - `docs/blueprint/testing.md` 的 `verification_notes` 提到固件编译需 `arduino-cli` 且不进日常 `test_cmd`，`doctor_cmd` 只要求 `g++`，两者已一致，不需处置。
    - 环境实测：`pytest tests/unit -q` → 194 passed；本机 `g++` 可用；未接真机跑 USB HID，但可测试性声明为全部 AC 可自动测试，本轮有 host 执行层证据支撑。
- 总体判断：f003 的零报告过滤已彻底移除，严格相等断言可判红；AC-001/002/003 均有真实执行层证据，仅余 1 条 minor，PASS。
- 系统性 follow-up：无。该残余面属本 task 测试范围内，直接补齐即可。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_overlong_request_fails_with_id_and_runs_no_hid`、`test_overlong_request_without_id_fails_and_keeps_link`、`test_request_line_at_513_bytes_is_rejected` 精确断言回复且 `reports == []`，512 字节由 `test_request_line_at_512_bytes_executes` 证明可执行，`test_line_limit_matches_client_constant` 锁定固件与 `hid_client.MAX_REQUEST_BYTES` 同为 512；副本 mutation（overflow 注入 `mouse.moveTo(0,0)`、禁用 overflow 分支、删客户端长度校验）分别 3/3/2 项红。
- AC-002：TICK-VALID，re_verified。`test_type_preserves_whitespace_through_the_sketch` 断言生产 `typeText` 输出 `typed == b"a  b   "`；`test_type_text_preserves_trailing_spaces_on_the_wire` 断言线上报文为 `"1 type a  b   "`；副本 mutation 复原尾部 trim 后前者红。
- AC-003：TICK-VALID，re_verified。`test_malformed_commands_reply_usage_and_touch_no_hid` 对 6 类畸形命令断言精确 `err usage` 回复且 `reports == []`；副本 mutation 在 parse 失败分支插入 `releaseAll()` 后该用例红；`parseCommand` 层 32 例拒绝用例覆盖缺失/非数字/多余/越界。

coverage = 3 / 3

verdict: PASS

## Round 4 (2026-12-02T08:22:30+08:00)

- round：4
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 781bc0e7402d2425

### 前轮 finding 复核

- t012_test_f001：**仍已消除**。`tests/unit/test_firmware_sketch.py:19-47` 的 fixture 继续把 `src/firmware/hid_bridge/hid_bridge.ino` 复制为独立 TU，与 `tests/unit/firmware_sketch_probe.cpp` 链接后由探针驱动生产 `loop()`；仓库外副本实测 overflow 分支注入 `mouse.moveTo(0, 0)` → 3 项红。
- t012_test_f002：**仍已消除**。`tests/unit/test_hid_client.py:296` 的 `test_send_rejects_embedded_carriage_return` 存在，断言 `BridgeError` 与 `socket is None`。
- t012_test_f003：**仍已消除**。`tests/unit/test_firmware_sketch.py:82`、`:91`、`:135`、`:164` 仍为严格 `reports == []`，`:101` 只允许一条全零安全释放；副本实测 parse 失败分支注入 `mouse.moveTo(0,0)`（`M3b`）与 `releaseAll()`（`M3c`）各 1 项红。
- t012_test_f004：**已消除（核心）**。`tests/unit/firmware_stubs/USBHIDKeyboard.h:10-11` 已记录 `releaseAll` 计数与 `press` 字节，`tests/unit/firmware_stubs/USBHIDConsumerControl.h:10` 记录 consumer usage，`tests/unit/firmware_sketch_probe.cpp:70-72` 输出 `keypress`/`release_all`/`consumer`，`tests/unit/test_firmware_sketch.py:74` 对每个场景全局断言 `consumers == b""`。仓库外副本实测：overflow 分支注入 `keyboard.press(0x04)` → 3 项红；单独注入 `consumer.press(0x00e9)` → 3 项红；注入 `keyboard.write('x')` → 3 项红；注入 `keyboard.releaseAll()` → 3 项红；注 `mouse.release(0xff)` → 3 项红；valid tap 注入 `keyboard.press` → 1 项红。同类残余（未捕获的 `consumer.release()` 与 4 处 `_` 丢弃）另列 f005 与提示，f004 本身已闭环。

### Findings

#### t012_test_f005 - `consumer.release()` 的 HID 报告仍未捕获，失败路径塞入裸 `release()` 不可判红

- 严重度：minor
- 锚点：AC-001「过长请求……无 HID 输出」、AC-003「……不产生 HID 报告」的残余面（现有实现两条失败路径均不调用它，主通路已严格覆盖，故不阻断）
- 位置：`tests/unit/firmware_stubs/USBHIDConsumerControl.h:11`（`release()` 空实现）、`tests/unit/firmware_sketch_probe.cpp:70-72`（只输出 `consumer_keys`）
- 问题：真实 core 的 `USBHIDConsumerControl::release()` 会调用 `send(0)` 发出一条 2 字节全零 consumer 报告（本机 `~/Library/Arduino15/packages/esp32/hardware/esp32/4.0.0/libraries/USB/src/USBHIDConsumerControl.cpp` 实测 `release()` 返回 `send(0)`），因此它是与 `keyboard.releaseAll()` 同类的真实 HID 输出通道；但 stub 的 `release()` 为空，探针也不输出计数。仓库外副本在 overflow 分支插入 `consumer.release();` 后 `pytest tests/unit/test_firmware_sketch.py -q` 仍 9 passed（M6）。与已捕获的 `keyboard.releaseAll` 处理不对称：将来把 consumer 释放挪进错误分支不会被发现。该报告为全零、对 Android 无可观察动作，故非阻断。
- 建议：stub 为 `release()` 增加计数（或在探针统一把 consumer 的 press/release 都写入 `consumer_keys`），并在无输出场景断言为 0；鉴权失败断链场景比照 `release_all == 1` 允许恰好一次。

### 改测方向复核

无。本轮测试侧改动全部为收紧或新增：stub 增加捕获、探针增加 `keypress`/`release_all`/`consumer` 输出、场景新增等值断言，均为 `==` 严格比较；`tests/unit/test_hid_client.py` 相对 anchor 仅替换 import 行 + 新增 6 个用例（`git diff --numstat` 为 75 增 1 删），未改任何既有断言预期。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 保持已消除；f004 已消除（四个通道 `keyboard.press`/`keyboard.releaseAll`/`consumer.press`/`keyboard.write` 及鼠标报告均由独立 mutation 判红）。详见上小节。
- 本轮新发现：1 条（1 minor）。
- 未进表的提示：
    - `tests/unit/test_firmware_sketch.py:107`、`:115`、`:153` 对 `reports` 用 `_` 丢弃，`:141` 对 `typed` 用 `_` 丢弃：仓库外副本在 `type` 分支注入 `mouse.moveTo(1, 1)` 后 9 passed（M4）。这些是合法报文正向用例，AC 的「无 HID 输出」只约束失败路径，属可选收紧（f004 建议中的「顺带」项）。
    - sketch 层 `key` / `homescreen` / `back` 正向 HID 命令无用例，`keypresses`/`consumers` 目前只作否定断言；AC 未要求，属可选扩展。
    - sketch 层超限请求 ID 仍只取 1 位（`7`）与不可解析 ID；1/3/6 位 ID 的 512/513 边界在 `tests/unit/test_firmware_protocol.py:66-82` 已真实覆盖。
    - `tests/unit/test_firmware_protocol.py:57` 的 `unhex` helper 仍未使用，风格清理项。
    - 环境实测：`pytest tests/unit -q` → 194 passed（仓库内与仓库外副本一致）；`g++` 可用；未接真机跑 USB HID，但可测试性声明为全部 AC 可自动测试，host 执行层证据充分。
- 总体判断：HID 输出通道（鼠标报告、`keyboard.write`/`press`/`releaseAll`、`consumer.press`）现均有可判红断言，f004 闭环，AC-001/002/003 复核成立；仅余 1 条 minor（未捕获的 `consumer.release()`），PASS。
- 系统性 follow-up：无。残余通道属本 task 测试范围内，直接补齐即可。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_line_limit_matches_client_constant` 锁定固件与客户端同为 512；`test_line_at_limit_completes_without_overflow` / `test_line_one_byte_over_limit_is_overflow` 对 1/3/6 位 ID 判 512 完成、513 溢出且只留前 512 字节；sketch 层 4 条超限用例：带 ID / 无 ID 断言精确 `err line too long`，未鉴权断言 `err auth` 且只允许一条既有全零安全释放，513 字节断言拒绝；四者均同时断言 `typed == b""`、`keypresses == b""`、`release_all == 0`、`consumers == b""`；副本 mutation 注入按键/Consumer/键写/全零鼠标报告/`releaseAll` 均判红（M1/M2/M7/M8），客户端三条长度用例覆盖拒绝、边界放行与递增 ID。
- AC-002：TICK-VALID，re_verified。`test_type_preserves_whitespace_through_the_sketch` 断言生产 `typeText` 输出逐字节等于 `b"a  b   "`；`test_type_text_preserves_trailing_spaces_on_the_wire` 断言线上报文 `"1 type a  b   "`；`test_parse_accepts_valid_commands` 覆盖 `type hello  world  ` / `type  leading` / `type ` 原文；副本把 `parseCommand` 的 `text = arg` 改为 `trimSpaces(arg)` 后协议层 2 项、sketch 层 1 项红（P1/P1b）。
- AC-003：TICK-VALID，re_verified。`test_malformed_commands_reply_usage_and_touch_no_hid` 对 6 类畸形命令断言精确 `err usage` 回复以及零 `typed`/零 `reports`/零按键/零释放/零 consumer；副本在 parse 失败分支注入 `mouse.moveTo(0,0)`、`releaseAll()`、`keyboard.press`+`consumer.press` 均判红（M3b/M3c/M3）；删除最少参数校验或 scroll 越界校验后该用例红（P2/P3）；协议层 32 例拒绝用例覆盖缺失/非数字/多余/越界。

coverage = 3 / 3

verdict: PASS

## Round 5 (2026-12-02T08:29:53+08:00)

- round：5
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 86d3a3b0cbbbc74a

### 前轮 finding 复核

- t012_test_f001：**仍已消除**。`tests/unit/test_firmware_sketch.py:19-47` 的 fixture 把 `src/firmware/hid_bridge/hid_bridge.ino` 复制为独立 TU，与 `tests/unit/firmware_sketch_probe.cpp` 链接后由探针驱动生产 `loop()`。仓库外副本实测：`if (overflow)` 改为 `if (false && overflow)` → 3 项红（3 条超限用例）；`protocol.h` 的 `text = arg` 改为 `trimSpaces(arg)` → 协议层 2 项 + sketch 层 1 项红。
- t012_test_f002：**仍已消除**。`tests/unit/test_hid_client.py:296` 存在 `test_send_rejects_embedded_carriage_return`；副本把 `scripts/hid_client.py:88` 的 `if "\n" in command or "\r" in command:` 改为 `if False:` 后 2 项红（`\n` / `\r` 各一）。
- t012_test_f003：**仍已消除**。`tests/unit/test_firmware_sketch.py:85`、`:95`、`:116`、`:126`、`:145`、`:168`、`:178` 均为严格 `reports == []`，`:106` 对鉴权失败断链只允许 `[bytes(6)]`。副本在 overflow 分支注入 `mouse.moveTo(0, 0)` / `mouse.release(0xff)` 各 3 项红；parse 失败分支注入 `consumer.release()` → `test_malformed_commands_reply_usage_and_touch_no_hid` 红。零值报告不再被过滤。
- t012_test_f004：**仍已消除**。`tests/unit/firmware_stubs/USBHIDKeyboard.h:10-11`、`USBHIDConsumerControl.h:10` 均记录调用，探针 `firmware_sketch_probe.cpp:70-72` 输出 `keypress`/`release_all`/`consumer`，`test_firmware_sketch.py:74` 对每个场景全局断言 `consumers == b""`。副本注入 `keyboard.press(0x04)` / `keyboard.write(0x78)` / `keyboard.releaseAll()` / `consumer.press(0x00e9)` 均 3 项红，parse 失败分支注入 `keyboard.*` 亦红。
- t012_test_f005：**已闭环**。`USBHIDConsumerControl.h:11` 的 `release()` 计入 `firmware_test::consumer_releases`，`firmware_sketch_probe.cpp:73` 输出 `consumer_release=`，`run_scenario` 解析该键（`test_firmware_sketch.py:58`、`:73-74`），9 个场景全部断言该值（超限/畸形/正向均为 0，鉴权失败为 1）。副本实测：overflow 分支注入 `consumer.release();` → 3 项红；stub 恢复空 `release()` → `test_unauthenticated_overlong_request_is_auth_failure` 红。该通道现可判红，不再是不对称残余。

### Findings

#### t012_test_f006 - `test_valid_tap_emits_move_press_release` 仍用 `_` 丢弃 `typed`，tap 成功路径的键盘键入面不可判红

- 严重度：minor
- 锚点：行为缺陷（无 AC 约束，主通路已覆盖；成功路径一条 HID 通道无断言）
- 位置：`tests/unit/test_firmware_sketch.py:152`（`replies, _, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "valid_tap")`）
- 问题：本轮已把其余正向用例的 `reports` 丢弃改为严格断言，但 `valid_tap` 的 `typed` 仍被 `_` 丢弃。仓库外副本在 `runCommand` 的 `Kind::kTap` 分支首行插入 `keyboard.write(0x78);` 后 `pytest tests/unit -q` 仍 **194 passed**，探针 `typed=78` 无人比较。即 tap 同时打字这一可观察错误在当前用例下不可见。该用例其余四个通道（`reports`/`keypresses`/`release_all`/`consumer_releases`）均有断言。
- 建议：把 `_` 换成 `typed` 并补 `assert typed == b""`，与其他正向用例保持一致。

### 改测方向复核

无。本轮相对 anchor 的测试改动全部为收紧或新增：`tests/unit/test_hid_client.py` 仅替换 import 行 + 新增 6 个用例（numstat 75 增 1 删，未改既有断言预期）；`test_firmware_sketch.py` / `test_firmware_protocol.py` / 探针 / stubs 均为新增文件（`git diff --diff-filter=D` 为空，无删除测试）。未发现「让断言迁就当前实现」的改测。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 保持已消除；f005 已闭环（`consumer_release` 计数入 stub、入探针、入 9 个场景断言，双向 mutation 判红）。详见上小节。
- 本轮新发现：1 条（1 minor）。
- 未进表的提示：
    - `run_scenario`（`test_firmware_sketch.py:59-76`）对未知探针键静默忽略，属探针/解析器配对设计；新增通道若写错键名不会被报警。可选加 `else: raise AssertionError(key)`。
    - `tests/unit/firmware_stubs/USBHIDMouse.h:7-10` 的 `move`/`press`/`release` 为空实现，仅影响 `USE_ABS_MOUSE=0` 编译分支；sketch 测试固定走默认 abs 模式，AC 未要求相对模式，不阻断。
    - sketch 层 `key` / `homescreen` / `back` / `eject` 正向 HID 用例仍缺，`keypresses` / `consumers` 只作否定断言；AC 未要求，属可选扩展。
    - sketch 层超限用例请求 ID 仍只取 1 位（`7`）与不可解析 ID；1/3/6 位 ID 的 512/513 边界在 `test_firmware_protocol.py:66-82` 已真实覆盖。
    - `tests/unit/test_firmware_protocol.py:57` 的 `unhex` helper 仍未使用，风格清理项。
    - 环境实测：仓库内 `pytest tests/unit -q` → 194 passed；仓库外副本 194 passed，与仓库内一致；本机 `g++` 可用；未接真机，但可测试性声明为全部 AC 可自动测试，host 执行层证据充分。
- 总体判断：五轮累计要求已落实——五类 HID 输出通道（鼠标报告、`keyboard.write`/`press`/`releaseAll`、`consumer.press`/`release`）在失败路径均可判红，AC-001/002/003 打勾有真实执行层与 mutation 证据；仅剩 1 条 minor（正向 tap 丢弃 `typed`），PASS。
- 系统性 follow-up：无。f006 属本 task 测试范围内，改一行即可。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_line_limit_matches_client_constant` 交叉锁定 `aifei::kMaxLineBytes` 与 `hid_client.MAX_REQUEST_BYTES` 同为 512；`test_line_at_limit_completes_without_overflow` / `test_line_one_byte_over_limit_is_overflow` 对 1/3/6 位 ID 判 512 完成、513 只留前 512 字节；sketch 层 `test_overlong_request_fails_with_id_and_runs_no_hid`、`test_overlong_request_without_id_fails_and_keeps_link`、`test_request_line_at_513_bytes_is_rejected` 断言精确 `err line too long` 且 `typed`/`reports`/`keypresses`/`release_all`/`consumer_releases` 全为零；客户端 `test_send_rejects_request_line_over_firmware_limit` 证明超限不发送且不涨 ID，`test_send_allows_request_line_at_firmware_limit` 证明 512 字节放行；副本 mutation（禁用 overflow 分支 3 红、限长改 511 时 9 红、客户端限长改 513 与删除长度校验均红）全部判红。
- AC-002：TICK-VALID，re_verified。`test_type_preserves_whitespace_through_the_sketch` 断言生产 `typeText` 输出逐字节等于 `b"a  b   "`；`test_type_empty_payload_is_valid` 断言空文本 `typed == b""`；`test_type_text_preserves_trailing_spaces_on_the_wire` 断言线上报文 `"1 type a  b   "`；`test_parse_accepts_valid_commands` 覆盖 `type hello  world  ` / `type  leading` / `type ` 原文；副本 mutation（`text = trimSpaces(arg)`：协议层 2 红 + sketch 层 1 红；`type` 跳过空格 1 红；丢末字节 2 红）。
- AC-003：TICK-VALID，re_verified。`test_malformed_commands_reply_usage_and_touch_no_hid` 对 6 类畸形命令（tap 多参/缺参、abs 越界、hold 时长越界、scroll 越界、move step 0）断言精确 `err usage` 回复及零 `typed`/零 `reports`/零按键/零释放/零 consumer 释放；协议层 32 例拒绝用例覆盖缺失/非数字/多余/越界；副本 mutation（parse 失败分支注入 `mouse.moveTo(0,0)`、`releaseAll()`、`consumer.release()`、伪造 `ok` 回复、删除最少参数校验）均判红。

coverage = 3 / 3

verdict: PASS

## Round 6 (2026-12-02T08:35:35+08:00)

- round：6
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: ef624549583e7cdd

### 前轮 finding 复核

- t012_test_f001：**仍已消除**。`tests/unit/test_firmware_sketch.py:19-47` 的 fixture 仍把 `src/firmware/hid_bridge/hid_bridge.ino` 复制为独立 TU 并与 `tests/unit/firmware_sketch_probe.cpp` 链接，探针驱动生产 `loop()`；`pytest tests/unit -q` 194 passed。
- t012_test_f002：**仍已消除**。`tests/unit/test_hid_client.py:296` 的 `test_send_rejects_embedded_carriage_return` 仍在，断言 `BridgeError` 与 `bridge.socket is None`。
- t012_test_f003：**仍已消除**。`tests/unit/test_firmware_sketch.py:85`、`:95`、`:116`、`:126`、`:145`、`:169`、`:179` 均为严格 `reports == []`，`:106` 对鉴权失败断链只允许 `[bytes(6)]`；无零报告过滤。
- t012_test_f004：**仍已消除**。`tests/unit/firmware_stubs/USBHIDKeyboard.h:10-11` 记录 `releaseAll` 计数与 `press` 字节，`USBHIDConsumerControl.h:10-11` 记录 consumer press/release，`firmware_sketch_probe.cpp:69-73` 输出 `typed`/`keypress`/`release_all`/`consumer`/`consumer_release`，`run_scenario`（`test_firmware_sketch.py:50-78`）逐键解析。
- t012_test_f005：**仍已闭环**。9 个 sketch 场景全部解包 `typed, reports, keypresses, release_all, consumer_releases` 并断言，鉴权失败场景允许恰好一次安全释放（`:106-109`）。
- t012_test_f006：**已闭环**。`tests/unit/test_firmware_sketch.py:152` 已把 `_` 改为 `typed`，并在 `:154` 补 `assert typed == b""`。仓库外副本实测：在 `src/firmware/hid_bridge/hid_bridge.ino` 的 `Kind::kTap` 分支首行插入 `keyboard.write(0x78);` 后 `pytest tests/unit -q` → `1 failed, 193 passed`，失败点为 `test_firmware_sketch.py:154`（`assert typed == b""`）；还原后 194 passed。tap 成功路径的键盘键入面现可判红。

### 危险模式扫描

- 无 `_` 丢弃 `run_scenario` 返回值：9 处调用全部完整解包（`test_firmware_sketch.py:82-176`）；`grep` 命中的 `_` 仅为 `str.partition` 占位（`test_firmware_sketch.py:60`、`test_screen_receiver.py:145`），与本 task 断言无关。
- 无 `.skip` / `.only` / `xfail` / `pytest.mark.skip` / `# type: ignore` / `# noqa` / `eslint-disable`；无注释掉断言、无恒真断言、无条件包裹断言（`if cond: assert ...`）。
- 无删除测试：`git diff b4c8f7375997a224c58d6e8fd3dbef0bd86d4825 --diff-filter=D --name-only` 为空；测试数与前几轮一致（194 passed）。
- `tests/unit/test_hid_client.py` 相对 anchor 仍为 75 增 1 删（唯一删除为 import 行替），既有断言未改。

### 改测方向复核

无。本轮唯一测试改动是把 `valid_tap` 的 `_` 换成 `typed` 并新增 `assert typed == b""`，属收紧断言、与生产实现一致；未发现「让断言迁就实现」的改测。

### 结论

- 前轮 finding 复核：f001 / f002 / f003 / f004 / f005 保持已消除；f006 已闭环（`typed` 纳入断言，注入 `keyboard.write` mutation 判红）。详见上小节。
- 改测方向复核：无。
- 本轮新发现：0 条。
- 未进表的提示：
    - `run_scenario`（`test_firmware_sketch.py:59-76`）对未知探针键静默忽略；新增通道键名写错不会被报警，可选加 `else: raise AssertionError(key)`。
    - `tests/unit/firmware_stubs/USBHIDMouse.h:7-10` 的 `move`/`press`/`release` 为空实现，仅影响 `USE_ABS_MOUSE=0` 相对模式；sketch 测试固定走 abs 模式，AC 未要求，不阻断。
    - sketch 层 `key` / `homescreen` / `back` / `eject` 正向 HID 用例仍缺，`keypresses` / `consumers` 只作否定断言；AC 未要求，属可选扩展。
    - 协议层合法用例未取部分范围端点（`move/flick` ±656、`hold` 100/5000、`swipe` 100/2000）；边界另一侧已有拒绝用例，属可选扩展。
    - `tests/unit/test_firmware_protocol.py:57` 的 `unhex` helper 仍未使用，风格清理项。
    - 环境实测：仓库内 `pytest tests/unit -q` → 194 passed；仓库外副本基线 194 passed；本机 `g++` 可用；未接真机，但可测试性声明为全部 AC 可自动测试，host 执行层证据充分。
- 总体判断：f006 已按建议修复并可判红，六轮累计要求全部落实，无新增 finding，AC-001/002/003 打勾均有真实执行层与 mutation 证据，PASS。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`test_line_limit_matches_client_constant` 交叉锁定 `aifei::kMaxLineBytes` 与 `hid_client.MAX_REQUEST_BYTES` 同为 512；`test_line_at_limit_completes_without_overflow` / `test_line_one_byte_over_limit_is_overflow` 对 1/3/6 位 ID 判 512 完成、513 只留前 512 字节；sketch 层 `test_overlong_request_fails_with_id_and_runs_no_hid`、`test_overlong_request_without_id_fails_and_keeps_link`、`test_request_line_at_513_bytes_is_rejected` 断言精确 `err line too long` 且 `typed`/`reports`/`keypresses`/`release_all`/`consumer_releases` 全为零；客户端 `test_send_rejects_request_line_over_firmware_limit` 与 `test_send_allows_request_line_at_firmware_limit` 分别证明超限不发送、512 字节放行；`test_limit_accounts_for_growing_request_id` 证明 ID 增长后重算余量。
- AC-002：TICK-VALID，re_verified。`test_type_preserves_whitespace_through_the_sketch` 断言生产 `typeText` 输出逐字节等于 `b"a  b   "`；`test_type_empty_payload_is_valid` 断言空文本 `typed == b""`；`test_type_text_preserves_trailing_spaces_on_the_wire` 断言线上报文 `"1 type a  b   "`；`test_parse_accepts_valid_commands` 覆盖 `type hello  world  ` / `type  leading` / `type ` 原文；前轮副本 mutation（`text = trimSpaces(arg)`、跳过空格、丢末字节）均判红。
- AC-003：TICK-VALID，re_verified。`test_malformed_commands_reply_usage_and_touch_no_hid` 对 6 类畸形命令断言精确 `err usage` 回复及零 `typed`/零 `reports`/零按键/零释放/零 consumer 释放；协议层 32 例拒绝用例覆盖缺失/非数字/多余/越界；前轮副本 mutation（parse 失败分支注入 `mouse.moveTo(0,0)`、`releaseAll()`、`consumer.release()`、伪造 `ok` 回复、删除最少参数校验）均判红。

coverage = 3 / 3

verdict: PASS
