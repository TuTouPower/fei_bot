# Task review t012（reviewer_focus: 代码）

- task：`t012_hid_command_integrity`
- spec：`docs/tasks/t012_hid_command_integrity/task.md`
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`
- target：`git diff b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`
- round：1
- reviewed_at：2026-12-02T07:58:48+08:00

reviewed_scope: e6618ba17b6f3c1e

## Findings

### t012_code_f001 - 协议范围常量与 AbsMouse/步长实现各存一份，无编译期绑定

- 严重度：minor
- 锚点：行为缺陷（隐患未爆发）——范围值分叉时固件会拒绝客户端合法动作
- 位置：`src/firmware/hid_bridge/protocol.h:16-20`、`src/firmware/hid_bridge/abs_mouse.h:8-9`、`src/firmware/hid_bridge/hid_bridge.ino:83`、`src/firmware/hid_bridge/hid_bridge.ino:249`
- 问题：`kAxisMax = 32767` 与 `AbsMouse::FULL`、`kRelativeMax = 656` 与 `AbsMouse::MAX_MOVE`（= 32767/50+1）是同一语义值的两份字面量；`kStepMin/kStepMax = 1/40` 与 `movePaced` 内 `constrain(step, 1, 40)`、`flick` 默认 40 同样重复。当前取值一致，但 `protocol.h` 不引用 `abs_mouse.h`（刻意为 host 端可编译），改 `MOVE_SCALE` 时固件校验仍停在 656，客户端合法 `move` 会被 `err usage` 拒绝，且无任何编译期告警。
- 建议：在 `hid_bridge.ino` 中补 `static_assert(aifei::kAxisMax == AbsMouse::FULL)`、`static_assert(aifei::kRelativeMax == AbsMouse::MAX_MOVE)`；步长上下界改由 `kStepMin/kStepMax` 驱动 `movePaced` 的 constrain 与 flick 默认值，让协议常量为单一来源。

### t012_code_f002 - parseCommand 三个“默认值”三元分支为死值，真实默认值仍散在 .ino

- 严重度：minor
- 锚点：死代码 / 可维护性（默认值双来源，读代码会得出错误默认）
- 位置：`src/firmware/hid_bridge/protocol.h:259`、`:275`、`:288`；对照 `src/firmware/hid_bridge/hid_bridge.ino:213`、`:224`、`:239`、`:249`
- 问题：`count == 3 ? values[2] : kHoldMsMin`（另两处为 `kSwipeMsMin`、`kStepMin`）的 else 分支从不参与判定——紧随其后的条件都被 `count == 3 &&` 短路，因此 `ms/duration/step` 的默认值实际只存在于 `.ino`（hold 650 ms、swipe 350 ms、move STEP=10、flick 40）。读 `protocol.h` 会以为缺省是 100 ms / 1 步，与真实行为相反；协议缺省值没有单一来源。
- 建议：删除三元，仅用 `values[i]`，并把 `kHoldMsDefault=650`、`kSwipeMsDefault=350`、`kStepDefault=10`、`kFlickStepDefault=40` 放进 `protocol.h` 由 `.ino` 引用；若坚持 `.ino` 持有默认值，至少不要把 min 常量写成默认表达式。

### t012_code_f003 - 超长行分支绕过鉴权门，且 id 不可解析时回复缺 `<id>` 前缀

- 严重度：minor
- 锚点：行为缺陷——未鉴权连接的超长行处理与鉴权失败路径不一致；回复形状与 README 承诺不符
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:300-311`（对照 `:312-321`）、`src/firmware/hid_bridge/README.md:45`
- 问题：（a）`overflow` 分支位于 `authenticated` 判定之前：未鉴权连接发送一行 >512 字节会收到 `err line too long` 并保持连接，而同一函数里鉴权失败的其它路径都是 `err auth` + `disconnectClient()`。无 HID 执行、无越权，但鉴权前的响应面被扩大。（b）若前 512 字节中没有可解析数字 id（例如 512 个字母），回复是裸 `err line too long`，与 README「answered with `<id> err line too long`」不符；严格客户端 `scripts/hid_client.py:104` 的 `line.startswith(f"{request_id} ")` 会将其判为 `意外回复`。
- 建议：把 overflow 处理移到 `authenticated` 判定之后（或与鉴权失败一样断开）；无 id 时统一回复 `0 err line too long`，或在 README 明确写出“id 不可解析时不带前缀”。

### t012_code_f004 - protocol.h 引入未使用的 `<climits>`

- 严重度：minor
- 锚点：死代码（新增未用 include）
- 位置：`src/firmware/hid_bridge/protocol.h:8`
- 问题：头文件内无 `INT_MAX` / `LONG_MAX` / `CHAR_BIT` 等引用；`errno`/`ERANGE` 由 `<cerrno>` 提供。属本次新增的无效依赖。
- 建议：删除该行。

### t012_code_f005 - doctor_cmd 把可选固件工具列为环境前置，与同文件「固件构建（可选）」矛盾

- 严重度：minor
- 锚点：文档与规格一致性（同文件内自相矛盾 + 扩大硬依赖）
- 位置：`docs/blueprint/testing.md:15`、`:23-24`，对照同文件 `:11`、`:58`
- 问题：`command -v arduino-cli` 成为 doctor 检查项，而 `doctor_cmd` 是每个 task 的 preflight 必跑项（`.agents/skills/task-preflight/SKILL.md:21`）；未安装 `arduino-cli` 的机器/CI 会在每个 task 前置失败。同文件 `verification_notes` 声明固件编译「不进日常 `test_cmd`」，门禁类别表仍标「固件构建（可选）」。`g++` 属必需（`tests/unit/test_firmware_protocol.py` 的探针夹具要用），`arduino-cli` 不是。
- 建议：doctor 只保留 `command -v g++`；`arduino-cli` 改为固件类 task 的条件检查，或在 `verification_notes` 明确“仅在固件改动时要求”。

## 结论

- 前轮 finding 复核：本轮为 Round 1，无前轮 finding。
- 本轮新发现：5 条，全部 minor。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 416 行（≥400 实现源码阈值），但本 task 净减 12 行（428 → 416，命令解析迁出），按降级规则不进表；`protocol.h` 322 行、`scripts/hid_client.py` 228 行、`tests/unit/test_firmware_protocol.py` 199 行、`tests/unit/test_hid_client.py` 296 行均未达阈值。
    - 圈复杂度：`parseCommand` 近似 CC ≈ 30（18 条命令分发 + 数字校验簇）、`runCommand` ≈ 25（switch 分发）、`processLine` ≈ 10。`runCommand` 本 task 是把 20 个平铺 `if` 收敛成 `switch`，分支数未增；三者均为解析/分发函数，按「纯表驱动 / 分发函数」排除规则不进表。若继续加命令，建议改命令表 + 校验函数指针，避免 if 链继续增长。
    - 范围外观察：`loop()` 的 `while (client.available())`（`hid_bridge.ino:405-410`）在客户端持续灌包时不复位看门狗，该结构在改动前已存在，本次未引入也未加剧；超长行仍逐字节丢弃至换行（`protocol.h:116-130`），属预期行为。
- 总体判断：实现完整满足 AC-001/002/003，客户端与固件的 512 字节边界在计数口径（含请求 ID、按 UTF-8 字节）上一致，`type` 空白保真与数字参数严格消费均已落地并可复验；5 条 minor 不阻断。
- 系统性 follow-up：已核对 `.repo_template/scripts/task.py list`，无等价 follow-up；f001/f002 的协议常量收敛与相邻的 `t013`（相对 HID 移动执行预算）、`t016`（相对固件与编排兼容范围）不等价，建议随上述任务一并处理，本轮不新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:15` `kMaxLineBytes=512` 与 `hid_client.py:13` `MAX_REQUEST_BYTES=512` 同口径（含 id、UTF-8 字节、不含换行）；独立编译探针实测 512 字节行 `complete stored=512`、513 字节 `overflow stored=512`、512+CRLF 亦 complete；`hid_bridge.ino:405-410` 溢出整行转 `processLine` 的 overflow 分支直接回复且不进入 `parseCommand`/`runCommand`；`pytest tests/unit -q` 185 项通过（其中 `test_firmware_protocol.py` 与 `test_hid_client.py` 合计 92 项），含 1/3/6 位 id 与 id 增长计入长度的用例。
- AC-002：TICK-VALID，re_verified。`protocol.h:312-316` `type` 直接取行内剩余原文，`LineAccumulator::feed`（`protocol.h:116-130`）只丢弃 `\r`、`\n`；`hid_client.py:87-99` 不再做任何 strip；探针 `parse "type  a  b  "` 返回 `text=20612020622020`（" a b "），实测尾随/连续空格保留，`test_type_text_preserves_trailing_spaces_on_the_wire` 断言线上报文为 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:162-194` 用 `strtol` 加 `end` 位置与 `ERANGE` 判定，`protocol.h:239-318` 逐命令校验数量与范围；`hid_bridge.ino:329-335` 仅在 `parsed.ok` 时调用 `runCommand`，失败只回 `err usage: ...`。探针实测 `abs 32768`、`hold 10 20 99`、`scroll 128 0`、`move 700 0`、`press_for 60001`、`abs 1 2 3`、`move 1 2 x` 均 `err`，31 个畸形用例在 pytest 中通过；两个鼠标模式 `./src/firmware/build.sh` 均编译成功。

coverage = 3 / 3

verdict: PASS

## Round 2 (2026-12-02T08:09:49+08:00)

- round：2
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 7a7ffa0f389f4bcc

### 前轮 finding 复核（以 diff 与代码为准）

- t012_code_f001：**主要风险消除，建议做了一半**。`src/firmware/hid_bridge/hid_bridge.ino:340-342` 新增两个 `static_assert`，把 `aifei::kAxisMax` 绑定到 `AbsMouse::FULL`、`kRelativeMax` 绑定到 `AbsMouse::MAX_MOVE`；`movePaced`（`:83`）改用 `aifei::kStepMin/kStepMax`。残留：`flick` 默认步长仍是字面量 `40`（`:249`），未引用 `kStepMax`，属原建议未做尽；当前取值一致，无可观测缺陷，不再单列 finding。
- t012_code_f002：**已消除**。`src/firmware/hid_bridge/protocol.h` 中三处 `count == 3 ? values[i] : kXxxMin` 死三元已删除（`grep kHoldMsMin/kSwipeMsMin` 仅剩范围校验用），默认时长/步长只在执行侧 `hid_bridge.ino:213/224/239/249` 出现，不再有与真实默认相反的误导值。
- t012_code_f003：**修不彻底**。(a) overflow 判定已移到 `authenticated` 之后（`hid_bridge.ino:302-322`）；独立编译同一 `.ino` 的 host 探针实测 `unauthenticated_overflow` 回 `err auth` 并断链，未鉴权超长行不再获得响应面。(b) 首个 512 字节无法解析数字 ID 时仍回裸 `err line too long`（`:319`，实测 600 个 `x` 得到该回复且连接保持），README 未记录此形状；拆为本轮 minor f006。
- t012_code_f004：**已消除**。`protocol.h:5-8` 仅 `#include <cerrno>/<cstddef>/<cstdlib>/<string>`，无 `<climits>`。
- t012_code_f005：**检查项已消除，文案未同步**。`docs/blueprint/testing.md:23` 的 doctor 代码块已只剩 `command -v g++`；但同节描述行 `:15` 仍写「`g++` 与 `arduino-cli` 可用」，拆为本轮 minor f007。
- 附带观察（非 finding）：`progress.md` Round 1 处置表的 `finding_id` 与内容错位——`t012_code_f001` 行写的是 f003 的修复（超长行先过鉴权），`t012_code_f003` 行写的是 f001 的修复（`static_assert` 绑定）。建议实施侧更正，否则追溯会错配。

### t012_code_f006 - 无 ID 超长行回复裸错误，README 只承诺 `<id> err line too long`

- 严重度：minor
- 锚点：文档与规格一致性（f003 残留）；`README.md:45` 对可达输入描述不完整
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:313-321`（`:319` 裸回复）、`src/firmware/hid_bridge/README.md:45`
- 问题：鉴权修复后，overflow 分支在 `splitRequest` 失败时回 `err line too long`（无 `<id>` 前缀）并保持连接（实测 `overflow_without_id`：`ok hello` / `err line too long` / `2 ok`）。README 只写 "answered with `<id> err line too long`"，未写第三形状；第三方严格客户端按 `<id> ` 前缀匹配时会判为意外回复。仓库内 `scripts/hid_client.py` 发送前已本地拒绝超限，故只影响外部调用端。
- 建议：README 补一句「首个 512 字节解析不出请求 ID 时回不带前缀的 `err line too long`」，或固件统一回 `0 err line too long` 并同步文档。

### t012_code_f007 - doctor_cmd 描述行仍把可选 arduino-cli 列为环境前置

- 严重度：minor
- 锚点：文档与规格一致性（f005 残留）：同节描述与检查块、`verification_notes`、门禁类别表三处矛盾
- 位置：`docs/blueprint/testing.md:15`，对照同文件 `:11`、`:23`、`:57`
- 问题：`:15` 仍写「环境前置检查：… `g++` 与 `arduino-cli` 可用」，但代码块（`:23`）不检查 `arduino-cli`；`:11` 明说固件编译「不进日常 `test_cmd`」，`:57` 标「固件构建（可选）」。按描述行准备环境的读者会误以为 `arduino-cli` 是硬前置。
- 建议：`:15` 去掉 `arduino-cli`，改为「固件 task 另需 `arduino-cli`（可选）」。

### 结论

- 前轮 finding 复核：见上小节。f002/f004 已消除；f001 主要风险消除、建议未做尽（无缺陷）；f003、f005 修不彻底，残留部分分别转 f006、f007。
- 本轮新发现：2 条，均 minor。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 422 行（≥400 实现源码阈值），但本 task 相对 anchor 净减 6 行（428 → 422），按降级规则不进表；`protocol.h` 321、`scripts/hid_client.py` 228、`tests/unit/test_firmware_sketch.py` 142、`test_firmware_protocol.py` 191 均未达阈值。
    - 圈复杂度：`parseCommand`（`protocol.h:208-321`）近似 CC ≈ 60（33 个 `if`、20 个 `||`、15 个三元，126 行），为本次新建的 20 命令线性 if 链；无嵌套分支、每命令内联校验，按「分发函数」排除规则不进表。若继续加命令，建议改命令表 + 每命令校验函数，避免链继续增长。
    - 行为收窄（已接受的取舍）：`USE_ABS_MOUSE=0` 构建下 `move 700 0` 现在回 `err usage`（`protocol.h:215-221` 的范围校验与鼠标模式无关），旧实现由 `movePaced` 分步执行；±656 本为绝对鼠标单报上限。`README.md:43` 已把它写成协议统一范围，符合 task.md「更严格的解析可能拒绝旧调用端的异常报文」已接受风险，不单列 finding；若 rel 模式需要大步长，应另立 task。
    - `processLine`（`hid_bridge.ino:334`）用未 trim 的 `rest` 判断 `result` 前缀，`1  result 5`（双空格）会走 `keepReply` 多占一条最近回复槽位；无可观测错误。
- 总体判断：实现层完整满足 AC-001/002/003——客户端与固件同为 512 字节（含 ID、UTF-8 字节、不含换行），超限整行丢弃且不进入 `parseCommand`/`runCommand`，`type` 空白逐字节保真，缺失/非数字/多余/越界参数全部在 `runCommand` 之前失败；本轮仅 2 条 minor 残留，不阻断。
- 系统性 follow-up：已只读核对 `.repo_template/scripts/task.py list`，t013/t016 只覆盖相对移动预算与兼容范围，不等价；f006/f007 属本 task 内收尾，建议本轮直接修，不新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:14` `kMaxLineBytes=512` 与 `scripts/hid_client.py:13` `MAX_REQUEST_BYTES=512` 同口径，`test_firmware_protocol.py:63-86` 用 1/3/6 位 ID 实测 512 完/513 溢；独立把真实 `.ino` 编成 host 探针运行：`boundary_512` → `1 ok` 且 `typed=505×y`，`boundary_513` → `1 err line too long` 且 `typed` 为空、无任何 `report=` 行（即零 HID 调用），`overflow_with_id` → `7 err line too long` + 后续 `2 ok`；两种鼠标模式 `arduino-cli compile` 均成功。客户端侧 `test_hid_client.py:247-277` 断言 512 发送、513 在 connect 之前抛 `过长`，`next_id` 不变。超长行仍整行丢弃到换行，不进入解析。
- AC-002：TICK-VALID，re_verified。`protocol.h:312-316` `type` 直接取行剩余原文，`splitRequest` 只切首个空格后原样保留；探针实测 `type  a  b  ` → `text=20612020622020`（`" a  b  "`），真实 `.ino` 探针 `type_whitespace` 输出 `typed=61202062202020`（`"a  b   "`，尾随/连续空格保留），`type` 空载荷回 `ok` 且不键入；`hid_client.py:87-99` 不再 strip，`test_hid_client.py` 断言线上报文 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:170-200` 用 `strtol` 的 `end` 位置与 `ERANGE` 拒绝非数字/尾随文本，`numbers()` 校验数量，各命令逐项校验范围；`hid_bridge.ino:329-335` 仅 `parsed.ok` 时调用 `runCommand`。真实 `.ino` 探针 `malformed` 场景 6 条畸形命令（`tap 1 2 3`、`tap 1`、`abs 0 32768`、`hold 1 2 99`、`scroll 128 0`、`move 1 2 0`）全部 `err usage: …`，无 `typed`、无 `report=`；`test_firmware_protocol.py:174-213` 覆盖 32 个畸形用例。`reset`/`ping` 等非数字命令仍在 `usbReady` 前返回，与改动前一致。

coverage = 3 / 3

verdict: PASS

## Round 3 (2026-12-02T08:15:31+08:00)

- round：3
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: a46aa9a0ebdabab4

### 前轮 finding 复核（以 diff 与代码为准）

- t012_code_f001：**已消除（维持 Round 2 结论）**。`src/firmware/hid_bridge/hid_bridge.ino:339-343` 的 `static_assert` 仍把 `aifei::kAxisMax` 绑定到 `AbsMouse::FULL`、`kRelativeMax` 绑定到 `AbsMouse::MAX_MOVE`；`movePaced`（`:83`）继续引用 `kStepMin/kStepMax`。`flick` 相对模式的默认步长仍为字面量 `40`（`:249`），与 `kStepMax` 当前取值一致，无可观测缺陷，按 Round 2 决定不再重开。
- t012_code_f002：**已消除**。`src/firmware/hid_bridge/protocol.h:256-292` 的 `hold`/`swipe`/`move`/`flick` 只用 `command.values` 与 `count` 判断，不再有与真实默认相反的 `kXxxMin` 三元；默认时长/步长只存在于执行侧 `hid_bridge.ino:213/224/239/249`。
- t012_code_f003：**已消除**。`src/firmware/hid_bridge/hid_bridge.ino:302-322` 的 overflow 分支位于 `:303` 鉴权判定之后；未鉴权超长行回 `err auth` 并断链（探针 `unauthenticated_overflow` 输出 `reply=err auth`，仅一条零值安全释放 `report=000000000000`）。首个 512 字节解析不出 ID 时的裸错误已由 README 记录（转 f006 并闭环）。
- t012_code_f004：**已消除**。`protocol.h:5-10` 仅引入 `<cerrno>/<cstddef>/<cstdlib>/<string>`，无 `<climits>`。
- t012_code_f005：**已消除**。`docs/blueprint/testing.md:23` 的 doctor 代码块只有 `command -v g++`，`arduino-cli` 只在 `verification_notes`/门禁类别表作为可选固件工具出现。
- t012_code_f006：**已消除**。`src/firmware/hid_bridge/README.md:45` 明确写出「If no request ID can be parsed from the oversized line, the reply is the bare `err line too long`」；`hid_bridge.ino:319` 实测 `overflow_without_id` 回 `err line too long` 且连接保持（后续 `2 ok`），文档与实现一致。
- t012_code_f007：**已消除**。`docs/blueprint/testing.md:15` 描述行已改为「JDK 17、Android SDK、Python 3.14.7、pytest 与 `g++` 可用」，不再把可选 `arduino-cli` 列为环境前置。

### Findings

本轮 finding 表为空（0 条）。前轮 2 条 minor（f006/f007）均已闭环，未发现修复过程引入的新问题。

### 结论

- 前轮 finding 复核：f001-f007 全部消除；f001 的 `flick` 默认字面量、f003 的裸错误形状均按 Round 2 决定收口，无可观测缺陷。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 422 行（≥400 实现源码阈值），但本 task 相对 anchor 净减 6 行（428 → 422），按降级规则不进表；`protocol.h` 321、`scripts/hid_client.py` 228、`tests/unit/test_hid_client.py` 303、`test_firmware_protocol.py` 191、`test_firmware_sketch.py` 138，均未达阈值。
    - 圈复杂度：`parseCommand`（`protocol.h:195-319`）近似 CC ≈ 60（本 task 新建的 20 命令线性 if 链，每命令内联校验，无嵌套），按「纯分发函数」排除规则不进表；继续加命令前建议改命令表 + 每命令校验函数。`runCommand` 的 `switch` 为平铺分发，不另计。
    - 范围外观察（测试基础设施，归测试轴）：`tests/unit/firmware_stubs/USBHIDMouse.h:8` 的 `move(int, int, int = 0)` 只有 3 参，而 `hid_bridge.ino:272` 的 `mouse.move(0, 0, (int8_t)a, (int8_t)b)` 使用 4 参；以 `-DUSE_ABS_MOUSE=0` 编译真实 `.ino` 的 host 探针会在该调用处报 `too many arguments`。当前 `test_firmware_sketch.py` 只编译默认 abs 构建，故 rel 构建的执行分支无 host 覆盖。该缺口不影响本 task 的解析层 AC（rel/abs 共用 `protocol.h`），未进 finding 表。
    - 流程观察：`progress.md` Round 1 处置表中 `t012_code_f001` 行仍写 f003 的修复内容、`t012_code_f003` 行仍写 f001 的修复内容（Round 2 已提示，未更正），影响追溯但不影响代码与 AC。
    - 工作区完整性：`git status --porcelain` 中仅有 `review_code.md`、`review_test.md` 两个 reviewer 过程文件为未跟踪，无 reviewer 看不到的未跟踪交付文件。
- 总体判断：修复后实现层完整满足 AC-001/002/003；独立重跑 `pytest tests/unit -q` 为 194 passed，独立编译真实 `.ino` 探针复现：512 字节行执行并键入 505 字节、513 字节行回 `<id> err line too long` 且零报告、无 ID 超长行回裸错误且连接保持、6 条畸形命令回 `err usage` 且零报告、`type` 输出 `61202062202020`（`"a  b   "`）；无未解决 critical/important。
- 系统性 follow-up：已沿用前轮只读核对 `.repo_template/scripts/task.py list` 的结论，无等价 follow-up；f006/f007 已在本 task 内闭环，本轮不新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:14` 的 `kMaxLineBytes=512` 与 `scripts/hid_client.py:13` 的 `MAX_REQUEST_BYTES=512` 同口径（含请求 ID、按 UTF-8 字节、不含换行）；重跑 194 项单测通过；独立编译真实 `.ino` 探针：`boundary_512` 回 `1 ok` 并键入 505 字节，`boundary_513` 回 `1 err line too long`、`typed=` 为空且无任何 `report=` 行，`overflow_with_id` 回 `7 err line too long`、`overflow_without_id` 回 `err line too long` 后连接仍可执行 `2 ok`；1/3/6 位 ID 的 512/513 边界在 `test_firmware_protocol.py:66-82` 真实执行。
- AC-002：TICK-VALID，re_verified。`protocol.h:311-316` 的 `type` 直接取首个空格后的原文，`splitRequest` 不裁剪；独立探针 `type_whitespace` 输出 `typed=61202062202020`（`"a  b   "`，尾随/连续空格逐字节保留）；`test_firmware_protocol.py:141-143` 另覆盖前导空格与空载荷，`test_hid_client.py:279-286` 断言线上报文 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:161-193` 用 `strtol` 的 `end` 位置与 `ERANGE` 拒绝非数字/尾随文本，各命令在 `:246-309` 校验数量与范围；独立探针 `malformed` 的 6 条命令全部回 `err usage: ...`，`typed=` 为空且无 `report=` 行；`test_firmware_protocol.py:153-191` 的 32 条畸形用例全部拒绝；`hid_bridge.ino:332-333` 仅在 `parsed.ok` 时调用 `runCommand`。

coverage = 3 / 3

verdict: PASS

## Round 4 (2026-12-02T08:21:06+08:00)

- round：4
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 781bc0e7402d2425

### 前轮 finding 复核（以 diff 与代码为准）

- t012_code_f001：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:340-342` 的 `static_assert` 把 `aifei::kAxisMax` 绑定 `AbsMouse::FULL`、`kRelativeMax` 绑定 `AbsMouse::MAX_MOVE`；`movePaced`（`:84`）引用 `kStepMin/kStepMax`。`flick` 默认步长仍为字面量 `40`（`:250`），与 `kStepMax` 同值，维持 Round 2 的不重开决定。
- t012_code_f002：**仍已消除**。`src/firmware/hid_bridge/protocol.h:256-299` 的 `hold`/`swipe`/`move`/`flick` 仅按 `count` 与 `values` 判定，无与真实默认相反的 `kXxxMin` 三元。
- t012_code_f003：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:303` 鉴权先于 `:313` 的 overflow 分支；探针实测 `unauthenticated_overflow` 只回 `err auth`，仅一条零值安全释放报告。
- t012_code_f004：**仍已消除**。`protocol.h:7-10` 仅 `<cerrno>/<cstddef>/<cstdlib>/<string>`。
- t012_code_f005：**仍已消除**。`docs/blueprint/testing.md:23` 的 doctor 代码块只有 `command -v g++` 与既有检查项。
- t012_code_f006：**仍已消除**。`src/firmware/hid_bridge/README.md:45` 写明无 ID 时回裸 `err line too long`；探针 `overflow_without_id` 输出与文一致且连接保留（后续 `2 ok`）。
- t012_code_f007：**仍已消除**。`docs/blueprint/testing.md:15` 不再把 `arduino-cli` 列为环境前置。
- 并行测试轴 t012_test_f004（HID 替身只捕获 `SendReport` 与 `keyboard.write`）：**本轮修复在代码层可复核**。`tests/unit/firmware_stubs/USBHIDKeyboard.h:10-11` 记录 `releaseAll` 与 `press`，`tests/unit/firmware_stubs/USBHIDConsumerControl.h:10` 记录 `press`，状态变量与探针输出分别为 `tests/unit/firmware_stubs/Arduino.h:16-18`、`tests/unit/firmware_stubs/stubs.cpp:13-15`、`tests/unit/firmware_sketch_probe.cpp:70-72`；`tests/unit/test_firmware_sketch.py:74` 对所有场景断言零 Consumer，`:83/:92/:102/:110/:118/:136/:148/:156/:165` 断言零按键，`:84/:93/:110/:118/:136/:148/:156/:166` 断言零释放计数。独立复验：在临时副本对 `kTap` 分支分别注入 `keyboard.press(KEY_RETURN)` 与 `consumer.press(0x00B8)` 后运行 `test_firmware_sketch.py`，两次均为 `1 failed`（分别报 `b'\xb0' == b''`、`b'\x00\x00\x00\xb8' == b''`），未注入时 9 项全绿，证明替身捕获与断言确实生效而非恒真。

### Findings

本轮 finding 表为空（0 条）。

### 结论

- 前轮 finding 复核：f001-f007 全部维持消除（依据见上小节）；本轮改动只触及 `tests/unit/firmware_stubs/`、`tests/unit/firmware_sketch_probe.cpp`、`tests/unit/test_firmware_sketch.py` 三个测试侧文件，生产代码与文档与 Round 3 审阅内容一致，未引入新问题。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 422 行（≥400 实现源码阈值），本 task 相对 anchor 净减 6 行，按降级规则不进表；`protocol.h` 321、`scripts/hid_client.py` 228、`tests/unit/test_hid_client.py` 303、`test_firmware_protocol.py` 191、`test_firmware_sketch.py` 166，均未达测试源码 600 阈值。
    - 圈复杂度：`parseCommand`（`protocol.h:195-319`近似 CC ≈ 60，为本 task 新建的 20 命令线性 if 链，无嵌套，按「纯分发函数」排除；`runCommand` 的 `switch` 为平铺分发，不另计。
    - 替身保真度（测试基础设施，归测试轴）：`tests/unit/firmware_stubs/USBHIDMouse.h:8` 的 `move` 仅 3 参，而 `hid_bridge.ino:272` 的 scroll 用 4 参、`AbsMouse::move` 也是 4 参；以 `-DUSE_ABS_MOUSE=0` 编译真实 `.ino` 的 host 探针会在该处报参数过多，rel 构建的执行分支仍只有 `arduino-cli` 编译证据。另 `mouse.release(0xff)` 与 `consumer.release()` 未建模，若有人删除这两个释放调用，现有断言不会判红（`keyboard.releaseAll` 已覆盖）。两者都不影响本 task 的解析层 AC 与现有零 HID 断言，仅作覆盖扩展提示，不构成 finding。
    - 工作区完整性：`git status --porcelain` 中未跟踪项只有 `review_code.md`、`review_test.md` 两个 reviewer 过程文件，无 reviewer 看不到的未跟踪交付文件。
- 总体判断：当前工作区实现层完整满足 AC-001/002/003；独立重跑 `pytest tests/unit -q` 为 194 passed，独立编译真实 `.ino` 探针复现：`boundary_512` 回 `1 ok` 并键入 505 字节、`boundary_513` 回 `1 err line too long` 且 typed/keypress 为空、无 `report=`、`overflow_with_id` 回 `7 err line too long`、`overflow_without_id` 回裸错误后链路可继续、`unauthenticated_overflow` 回 `err auth`、`malformed` 6 条命令全部 `err usage` 且零按键零 Consumer 零释放、`type_whitespace` 键入 `61202062202020`（`"a  b   "`）；无未解决 critical/important。
- 系统性 follow-up：沿用前轮只读核对 `.repo_template/scripts/task.py list` 的结论，无等价 follow-up；本轮无需新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:14` 的 `kMaxLineBytes=512` 与 `scripts/hid_client.py:13` 的 `MAX_REQUEST_BYTES=512` 同口径（含请求 ID、UTF-8 字节、不含换行）；`tests/unit/test_firmware_protocol.py:66-82` 以 1/3/6 位 ID 实测 512 完成、513 溢出且仅保留前 512 字节；独立探针 `boundary_512` 回 `1 ok` 并键入 505 字节，`boundary_513` 回 `1 err line too long` 且 `typed=`/`keypress=`/`consumer=` 为空、无 `report=`，`overflow_with_id` 回 `7 err line too long`，`overflow_without_id` 回 `err line too long` 后仍可执行 `2 ok`；重跑 `pytest tests/unit -q` 194 passed。
- AC-002：TICK-VALID，re_verified。`protocol.h:311-316` 的 `type` 取首个空格后的原文，`splitRequest`（`:140-151`）不裁剪；独立探针 `type_whitespace` 输出 `typed=61202062202020`（`"a  b   "`，尾随与连续空格逐字节保留），`type_empty` 回 `1 ok` 且零键入；`tests/unit/test_firmware_protocol.py:92-96` 与 `tests/unit/test_hid_client.py:279-286` 覆盖 CR 剥离与线上报文 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:161-193` 用 `strtol` 的 `end` 位置与 `ERANGE` 拒绝非数字/尾随文本，`:246-309` 逐命令校验数量与范围；独立探针 `malformed` 的 6 条命令（`tap 1 2 3`、`tap 1`、`abs 0 32768`、`hold 1 2 99`、`scroll 128 0`、`move 1 2 0`）全部回 `err usage: ...`，`typed=`/`keypress=` 为空、`release_all=0`、无 `report=`；`hid_bridge.ino:331-333` 仅在 `parsed.ok` 时调用 `runCommand`；`tests/unit/test_firmware_protocol.py:153-191` 的 32 条畸形用例全部拒绝。

coverage = 3 / 3

verdict: PASS

## Round 5 (2026-12-02T08:29:39+08:00)

- round：5
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`

reviewed_scope: 86d3a3b0cbbbc74a

### 前轮 finding 复核（以 diff 与代码为准）

- t012_code_f001：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:340-342` 的 `static_assert` 仍把 `aifei::kAxisMax` 绑定 `AbsMouse::FULL`、`kRelativeMax` 绑定 `AbsMouse::MAX_MOVE`；`movePaced`（`:84`）引用 `kStepMin/kStepMax`；`flick` 相对模式默认步长仍是字面量 `40`（`:249`），与 `kStepMax` 同值，维持 Round 2 的不重开决定。
- t012_code_f002：**仍已消除**。`src/firmware/hid_bridge/protocol.h:256-299` 的 `hold`/`swipe`/`move`/`flick` 仅按 `count` 与 `values` 判定，无与真实默认相反的 `kXxxMin` 三元。
- t012_code_f003：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:302` 鉴权判定先于 `:313` 的 overflow 分支；独立探针 `unauthenticated_overflow` 只回 `err auth`，仅一条零值安全释放报告（`report=000000000000`，`release_all=1`）后断链。
- t012_code_f004：**仍已消除**。`protocol.h:7-10` 仅 `<cerrno>/<cstddef>/<cstdlib>/<string>`。
- t012_code_f005：**仍已消除**。`docs/blueprint/testing.md:23` 的 doctor 代码块只有 `command -v g++`，`arduino-cli` 仅出现在 `:11` 验证说明与 `:57` 可选固件构建行。
- t012_code_f006：**仍已消除**。`src/firmware/hid_bridge/README.md:45` 写明无 ID 时回裸 `err line too long`；探针 `overflow_without_id` 输出 `ok hello` / 裸 `err line too long` / `2 ok`，文档与实现一致。
- t012_code_f007：**仍已消除**。`docs/blueprint/testing.md:15` 的环境前置只列 JDK 17、Android SDK、Python 3.14.7、pytest 与 `g++`。
- 并行测试轴 t012_test_f005（`consumer.release` 未捕获、`type` 正向用例丢弃鼠标报告）：**代码层可复核且已闭环**。`tests/unit/firmware_stubs/USBHIDConsumerControl.h:11` 记录 `release()`，状态变量见 `tests/unit/firmware_stubs/Arduino.h:19` 与 `tests/unit/firmware_stubs/stubs.cpp:16`，探针输出见 `tests/unit/firmware_sketch_probe.cpp:73`；`tests/unit/test_firmware_sketch.py:88/98/109/119/129/148/161/171/181` 逐场景断言释放计数，`:116/126/168/178` 等对无输出场景断言 `reports == []`。独立复验（临时副本，未改仓库）：删掉 `releaseAll()` 内 `consumer.release()` 后 `test_unauthenticated_overlong_request_is_auth_failure` 报 `assert 0 == 1` 判红；在 `typeText` 注入 `mouse.moveTo(0, 0)` 后 `test_type_preserves_whitespace_through_the_sketch`、`test_type_empty_payload_is_valid`、`test_request_line_at_512_bytes_executes` 三条判红（恢复后 9 passed），证明新增断言与释放计数确实生效而非恒真。

### Findings

本轮 finding 表为空（0 条）。相对 Round 4，生产代码（`src/firmware/hid_bridge/*`、`scripts/hid_client.py`）与文档均未再变更；本轮改动只落在测试替身与探针/测试断言，未发现修复引入的新问题。

### 结论

- 前轮 finding 复核：f001-f007 全部维持消除（依据见上小节）；测试轴 f005 的两个缺口已闭合，且经 mutation 证明断言有效。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 422 行（≥400 实现源码阈值），但本 task 相对 anchor 净减 6 行（428 → 422），按降级规则不进表；`protocol.h` 321、`scripts/hid_client.py` 228、`tests/unit/test_hid_client.py` 303、`test_firmware_protocol.py` 191、`test_firmware_sketch.py` 181、`firmware_sketch_probe.cpp` 109，均未达测试源码 600 阈值。
    - 圈复杂度：`parseCommand`（`protocol.h:195-319`）近似 CC ≈ 60，为本 task 新建的 20 命令线性 if 链、每命令内联校验且无嵌套，按「纯分发函数」排除规则不进表；`runCommand` 的 `switch` 为平铺分发，不另计。
    - 替身保真度（测试基础设施，归测试轴）：`tests/unit/firmware_stubs/USBHIDMouse.h:8` 的 `move` 仅 3 参，而 `hid_bridge.ino:272` 的 scroll 与 `AbsMouse::move` 为 4 参，`-DUSE_ABS_MOUSE=0` 的 host 探针无法直接编译；独立验证时在临时副本给替身补 4 参 `move` 重载后，rel 构建真实 `.ino` 可编译且 `malformed`/`type_whitespace` 场景输出与 abs 构建一致。另 `mouse.release(0xff)`（`hid_bridge.ino:95`）仍未建模，删掉它现有断言不会判红；`homescreen`/`back`/`eject` 路径的 `consumer.release()` 也仅有 releaseAll 路径被断言。均属覆盖扩展，不影响本 task 解析层 AC 与现有零 HID 断言，不构成 finding。
    - 工作区完整性：`git status --porcelain` 中未跟踪项只有 `review_code.md`、`review_test.md` 两个 reviewer 过程文件，无 reviewer 看不到的未跟踪交付文件。
- 总体判断：当前工作区实现层完整满足 AC-001/002/003；独立重跑 `pytest tests/unit -q` 为 194 passed，独立用真实 `.ino` 编译 host 探针复现：`boundary_512` 回 `1 ok` 并键入 505 字节，`boundary_513` 回 `1 err line too long` 且 `typed`/`keypress`/`consumer` 为空、无 `report=`，`overflow_with_id` 回 `7 err line too long`，`overflow_without_id` 回裸错误后仍可 `2 ok`，`unauthenticated_overflow` 回 `err auth`，`malformed` 6 条命令全部 `err usage` 且零按键零 Consumer 零释放，`type_whitespace` 键入 `61202062202020`（`"a  b   "`），`valid_tap` 报告序列为 `006400c80000`/`016400c80000`/`006400c80000`；无未解决 critical/important。
- 系统性 follow-up：沿用前轮只读核对 `.repo_template/scripts/task.py list` 的结论，无等价 follow-up；本轮无需新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:14` 的 `kMaxLineBytes=512` 与 `scripts/hid_client.py:13` 的 `MAX_REQUEST_BYTES=512` 同口径（含请求 ID、按 UTF-8 字节、不含换行）；`tests/unit/test_firmware_protocol.py:66-82` 以 1/3/6 位 ID 实测 512 完成、513 溢出且只保留前 512 字节；独立探针（真实 `.ino`）`boundary_512` 回 `1 ok` 并键入 505 字节，`boundary_513` 回 `1 err line too long` 且 `typed=`/`keypress=`/`consumer=` 为空、无 `report=`，`overflow_with_id` 回 `7 err line too long`，`overflow_without_id` 回裸 `err line too long` 后连接仍可执行 `2 ok`；`tests/unit/test_hid_client.py:250-280` 断言 512 发出、513 在 connect 前抛 `过长`、ID 增长后边界随动；`pytest tests/unit -q` 194 passed。
- AC-002：TICK-VALID，re_verified。`protocol.h:311-316` 的 `type` 直接取首个空格后的原文，`splitRequest`（`:140-151`）不裁剪；独立探针 `type_whitespace` 输出 `typed=61202062202020`（`"a  b   "`，尾随与连续空格逐字节保留），`type_empty` 回 `1 ok` 且零键入；`tests/unit/test_firmware_sketch.py:113-129` 对该路径断言 `reports == []` 与零释放，注入 `mouse.moveTo` 后判红；`tests/unit/test_hid_client.py:299-306` 断言线上报文 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:161-193` 用 `strtol` 的 `end` 位置与 `ERANGE` 拒绝非数字/尾随文本，`:246-309` 逐命令校验数量与范围；独立探针 `malformed` 的 6 条命令（`tap 1 2 3`、`tap 1`、`abs 0 32768`、`hold 1 2 99`、`scroll 128 0`、`move 1 2 0`）全部回 `err usage: ...`，`typed=`/`keypress=` 为空、`release_all=0`、`consumer_release=0`、无 `report=`；`hid_bridge.ino:332-333` 仅在 `parsed.ok` 时调用 `runCommand`；`tests/unit/test_firmware_protocol.py:153-191` 的 32 条畸形用例全部拒绝。

coverage = 3 / 3

verdict: PASS

## Round 6 (2026-12-02T08:40:12+08:00)

- round：6
- diff_anchor：`b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`
- target：`git diff b4c8f7375997a224c58d6e8fd3dbef0bd86d4825`（基于当前工作区重算）

reviewed_scope: ef624549583e7cdd

### 前轮 finding 复核（以 diff 与代码为准）

- t012_code_f001：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:340-342` 的 `static_assert` 仍把 `aifei::kAxisMax` 绑定 `AbsMouse::FULL`、`kRelativeMax` 绑定 `AbsMouse::MAX_MOVE`；`abs_mouse.h` 的 `FULL=32767`、`MAX_MOVE=656` 与 `protocol.h:15-16` 一致，探针编译期即失败于不一致。
- t012_code_f002：**仍已消除**。`src/firmware/hid_bridge/protocol.h:256-299` 的 `hold`/`swipe`/`move`/`flick` 只按 `count` 与 `values` 判定，解析层不再持与执行侧相反的默认值；默认 650/350/STEP（`hid_bridge.ino:213/224/239`）只在执行侧决定。
- t012_code_f003：**仍已消除**。`src/firmware/hid_bridge/hid_bridge.ino:302` 鉴权判定先于 `:313` overflow 分支；独立探针 `unauthenticated_overflow` 只回 `err auth`，随后一条零值安全释放报告（`report=000000000000`、`release_all=1`、`consumer_release=1`）并断链。
- t012_code_f004：**仍已消除**。`protocol.h:7-10` 仅 `<cerrno>/<cstddef>/<cstdlib>/<string>`，无未使用头。
- t012_code_f005：**仍已消除**。`docs/blueprint/testing.md:23` 的 doctor 代码块只有 `command -v g++`，`arduino-cli` 只出现在 `:11` 验证说明与 `:57` 可选固件构建行。
- t012_code_f006：**仍已消除**。`src/firmware/hid_bridge/README.md:45` 写明无 ID 时回裸 `err line too long`；探针 `overflow_without_id` 依次输出 `ok hello` 的 hex、裸 `err line too long`、`2 ok`，与文档一致。
- t012_code_f007：**仍已消除**。`docs/blueprint/testing.md:15` 的环境前置只列 JDK 17、Android SDK、Python 3.14.7、pytest 与 `g++`。
- 并行测试轴 t012_test_f006（`valid_tap` 丢弃 `typed`）：**代码层复核已闭环**。`tests/unit/test_firmware_sketch.py:154` 现断言 `typed == b""`；`tests/unit/firmware_stubs/USBHIDKeyboard.h:8` 把 `write()` 记入 `firmware_test::typed_bytes`，`tests/unit/firmware_sketch_probe.cpp:69` 输出该字段。独立复验（`.scratch/` 下临时副本，未改工作区，验证后已清理）：基线 9 passed；在 `Kind::kTap` 分支注入 `keyboard.write(0x78);` 后 `test_valid_tap_emits_move_press_release` 判红，报 `assert b'x' == b''`（`tests/unit/test_firmware_sketch.py:154`）。断言非恒真，`tap` 路径的键盘输出确实被捕获。
- 相对 Round 5 的交付差异：生产代码（`src/firmware/hid_bridge/*`、`scripts/hid_client.py`）与文档未变更，唯一变化是上述 `typed` 断言；本轮未发现修复引入的新问题。

### Findings

本轮 finding 表为空（0 条）。

### 结论

- 前轮 finding 复核：code 轴 f001-f007 全部维持消除；并行测试轴 f006 的缺口经 mutation 复现确认已闭合。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 422 行（≥400 实现源码阈值），本 task 相对 anchor 净减 6 行，按降级规则不进表；`protocol.h` 321、`scripts/hid_client.py` 228、`tests/unit/test_hid_client.py` 303、`test_firmware_protocol.py` 191、`test_firmware_sketch.py` 182、`firmware_sketch_probe.cpp` 109，均未达测试源码 600 阈值。
    - 圈复杂度：`parseCommand`（`protocol.h:195-319`）近似 CC ≈ 60，为本 task 新建的 20 命令线性 if 链、每命令内联校验且无嵌套，按「纯分发函数」排除；`runCommand`（`hid_bridge.ino:170-291`）为平铺 `switch` 分发，不另计。
    - 范围外观察（不作 finding）：
        - `protocol.h:161-193` 的 `parseNumbers` 错误出参被 `:214-222` 的 `numbers` lambda 无条件覆盖为 `usage`，`invalid number` / `too many arguments` / `missing arguments` 三段诊断文本实际不可达；对外回复始终是 README 承诺的 `err usage: ...`，无可观察行为差异，属后续清理项。
        - `LineAccumulator::feed`（`protocol.h:117`）忽略行内任意 `\r`（含 `type` 文本）；客户端 `scripts/hid_client.py:88` 已拒绝 `\r`，实现侧无触发路径，且为改动前既有语义。
        - 测试替身保真度（归测试轴）：`tests/unit/firmware_stubs/USBHIDMouse.h:8` 的 `move` 只有 3 参，真实 `.ino:272` 的 scroll 与 `AbsMouse::move` 用 4 参，rel 模式 host 探针仍需临时补重载；不影响本 task 解析层 AC 与现有零 HID 断言。
    - 工作区完整性：`git status --porcelain` 未跟踪项只有 `review_code.md`、`review_test.md` 两个 reviewer 过程文件，无 reviewer 看不到的未跟踪交付文件；`reviewed_scope` 于清理临时验证目录后重算仍为 `ef624549583e7cdd`。
- 总体判断：当前工作区实现层完整满足 AC-001/002/003，无未解决 critical/important；独立重跑 `pytest tests/unit -q` 194 passed、`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过、`pytest .repo_template/tests -q -m contract` 389 passed / 1 skipped；用真实 `.ino` 独立编译探针复现 `boundary_512`（`1 ok` + 505 字节键入）、`boundary_513` / `overflow_with_id`（`err line too long` 且 typed/keypress/consumer 为空、无 `report=`）、`overflow_without_id`（裸错误后 `2 ok`）、`malformed`（6 条全 `err usage`）、`type_whitespace`（`typed=61202062202020`）、`valid_tap`（`006400c80000`/`016400c80000`/`006400c80000`）。本次 diff 未触及 Android 源码，Gradle 门禁沿用 Round 5 证据，未重跑。
- 系统性 follow-up：沿用前轮只读核对 `.repo_template/scripts/task.py list` 的结论，无等价 follow-up；本轮无需新建 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`protocol.h:14` 的 `kMaxLineBytes=512` 与 `scripts/hid_client.py:13` 的 `MAX_REQUEST_BYTES=512` 同口径（含请求 ID、按 UTF-8 字节、不含换行）；`tests/unit/test_firmware_protocol.py:66-82` 用 1/3/6 位 ID 实测 512 完成、513 溢出且只保留前 512 字节；独立探针（真实 `.ino`）`boundary_512` 回 `1 ok` 并键入 505 字节，`boundary_513` 回 `1 err line too long` 且 `typed=`/`keypress=`/`consumer=` 为空、无 `report=`，`overflow_with_id` 回 `7 err line too long`，`overflow_without_id` 回裸 `err line too long` 后仍可执行 `2 ok`；`tests/unit/test_hid_client.py:246-280` 断言 512 发出、超限在 connect 前抛 `过长`、ID 位数增长后边界随动；`pytest tests/unit -q` 194 passed。
- AC-002：TICK-VALID，re_verified。`protocol.h:311-316` 的 `type` 直接取首个空格后的原文，`splitRequest`（`:140-151`）不裁剪；独立探针 `type_whitespace` 输出 `typed=61202062202020`（`"a  b   "`，连续与尾随空格逐字节保留），`type_empty` 回 `1 ok` 且零键入；`hid_bridge.ino:274-275` 把 `command.text` 原样交给 `typeText`；`tests/unit/test_firmware_protocol.py:141-143` 覆盖 `type  leading` 与尾随空格，`tests/unit/test_hid_client.py:282-290` 断言线上报文 `1 type a  b   `。
- AC-003：TICK-VALID，re_verified。`protocol.h:161-193` 以 `strtol` 的 `end` 位置与 `ERANGE` 拒绝非数字/尾随文本，`:246-309` 逐命令校验参数个数与范围；独立探针 `malformed` 的 6 条命令（`tap 1 2 3`、`tap 1`、`abs 0 32768`、`hold 1 2 99`、`scroll 128 0`、`move 1 2 0`）全部回 `err usage: ...`，`typed=`/`keypress=` 为空、`release_all=0`、`consumer_release=0`、无 `report=`；边界复核 `move -656 -656 1`、`hold 0 0 5000`、`press_for 60000`、`scroll -127 -127` 通过，`move -657 0`、`hold 0 0 5001` 被拒；`hid_bridge.ino:332-333` 仅在 `parsed.ok` 时调用 `runCommand`；`tests/unit/test_firmware_protocol.py:153-191` 的 32 条畸形用例全部拒绝。

coverage = 3 / 3

verdict: PASS
