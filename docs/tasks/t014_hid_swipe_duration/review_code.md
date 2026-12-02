# Task review t014（reviewer_focus: 代码）

- task：`t014_hid_swipe_duration`
- spec：`docs/tasks/t014_hid_swipe_duration/task.md`
- diff_anchor：`fb01e04c6b6f81a19af659d756cc88dd220e1057`
- target：`git diff fb01e04c6b6f81a19af659d756cc88dd220e1057`
- round：1
- reviewed_at：2026-12-02T09:27:12+08:00

reviewed_scope: 76413f11b2ea47d9

## 取证与复验

- `pytest tests/unit -q`（`~/.local/bin/pytest`）：214 passed（含 10 项新增 swipe 用例）。
- `./src/firmware/build.sh`：编译通过（1075744 bytes / 34%）。
- `USE_ABS_MOUSE=0 ./src/firmware/build.sh`：编译通过（1075960 bytes / 34%）。
- 仓库外临时副本编译探针并直读 `report_time`，实测按下→释放间隔：
    - `swipe 0 0 1000 0 2000`：press@60 / release@2060 = 2000 ms，16 条移动报告，末条坐标 `(1000,0)`。
    - `swipe 500 500 500 500 300`：press@60 / release@360 = 300 ms，仅 1 条移动报告，坐标 `(500,500)`。
    - `swipe 0 0 100 0 100`：press@60 / release@160 = 100 ms，末条坐标 `(100,0)`。
    - `swipe 0 0 32767 0 2000`：press@60 / release@2060 = 2000 ms，250 条移动报告，末条坐标 `(32767,0)`。
    - `swipe 0 0 10 0 1500`：press@60 / release@1560 = 1500 ms，末条坐标 `(10,0)`。
- 插值终值核对：`a + (x2 - a) * reports / reports == x2`（`src/firmware/hid_bridge/hid_bridge.ino:252`），`i == reports` 时整数除法不引入偏差；负向 dx 的截断方向只影响中间点，不影响终点。
- 溢出核对：`long` 为 32 位时 `(x2-a)*i ≤ 32767*250 ≈ 8.2e6`，`duration*i ≤ 2000*250 = 5e5`，均在 2^31 内。
- 时序补延迟核对：`target` 用无符号回绕安全的 `(int32_t)(target - millis())`，落后时不 delay、只补不等（`hid_bridge.ino:253-255`），`started` 取在 `press` 之后，因此「按下→释放」按定义等于请求时长。
- 检索 `glideTo`：全仓仅剩定义处 `src/firmware/hid_bridge/abs_mouse.h:25`，无调用方（探针/test 均未引用）。

## Findings

### t014_code_f001 - `AbsMouse::glideTo` 失去唯一调用方后成为死代码

- 严重度：minor
- 锚点：行为缺陷（维护面）——本次改动把 swipe 从 `glideTo` 改为内联报告循环，`glideTo` 不再被任何代码引用
- 位置：`src/firmware/hid_bridge/abs_mouse.h:25-35`
- 问题：`glideTo` 原本仅由 `Kind::kSwipe` 调用；改后 `grep -rn glideTo src tests scripts` 只命中定义本身。保留未被引用的移动逻辑会让人误以为 swipe 仍走该路径，后续调整节奏/步长时容易改错对象，也拖累固件体积与阅读面。
- 建议：删除 `glideTo`（含其 `ms` 形参语义），或在其上注明「保留给后续命令」并说明保留理由；若删除，同时把 `README.md:60` 的 `press, glide, release` 描述改为按压/插值移动/释放。

### t014_code_f002 - 报告数估算重复实现 `moveReports()` 的取整规则

- 严重度：minor
- 锚点：行为缺陷（潜在分叉）——同一「距离→报告数」取整规则存在两份实现
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:244-249`（重复 `src/firmware/hid_bridge/hid_bridge.ino:85-87` 的 `moveReports`）
- 问题：`moveReports(dx, dy, step)` 已实现 `(max(|dx|,|dy|) + step - 1) / step`；swipe 分支又手写了一遍同样的上取整与同样的 `max(labs(...), labs(...))`。两者一旦有一侧改动（例如调整步长语义、改成下取整或换用欧氏距离），`moveWithinBudget` 的预算估算与 swipe 的实际报告数就会不一致，且现有测试只覆盖 swipe 路径，发现不了分叉。
- 建议：改为 `const long reports = distance > 0 ? min(moveReports(x2 - a, y2 - b, AbsMouse::MIN_STEP), AbsMouse::MAX_REPORTS) : 1;`，让取整规则只有一处真相源。

## 结论

- 前轮 finding 复核：Round 1，首轮，无前轮项。
- 本轮新发现：2 条（均 minor）。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 468 物理行（实现源码 ≥400 为 minor 阈值，未达 800），本 task 净增 10 行；按降级规则只在结论列出，不进 finding 表。`tests/unit/test_firmware_swipe.py` 117 行、`tests/unit/firmware_sketch_probe.cpp` 166 行均在测试阈值（600）以下。
    - 圈复杂度：`runCommand()` 近似 CC ≈ 30，主体是「一行一条命令」的表驱动分派 `switch`，属规则排除类型；本 task 在 `kSwipe` 分支新增 2 个 `if` 与 1 个 `for`（+3）。建议后续若该分支继续增长再抽 `runSwipe()`，本轮不阻断。
    - 范围外观察（非 finding，供合并后留意）：
        1. 时长 > 940 ms 的 swipe 现在必然超过 `processLine` 的 1000 ms 判定，会额外回一行 `warn slow <ms>`（实测 `swipe_long_slow` 得 `warn slow 2060`）。`scripts/hid_client.py:109` 已忽略 `warn ` 前缀，端到端无影响，仅提示协议观测面变化。
        2. 报告节奏由距离决定：`swipe 0 0 1000 0 2000` 只有 16 条移动报告，间隔 125 ms；且最后一条移动报告比 release 早一个间隔到达目标。这是「按时长补延迟」的必然结果，AC 未约束事件密度，但真机手势流畅度属上下文区「有意不测」。
        3. 短时长 + 大距离（100 ms / 32767）需发 250 条报告，真机 USB 报告发送开销可能主导总时长。host 替身 `delay()` 零成本、`SendReport` 不推进假时钟，该风险测不到，建议合并后在真机抽查最坏组合。
- 总体判断：实现层真实满足 AC-001 与 AC-002（时长按请求补偿、终点精确、末条报告为释放），仅 2 条 minor，无 blocking。
- 系统性 follow-up：建议（非阻断）新增 follow-up「固件替身补充报告发送耗时模型」，slug `firmware_stub_report_cost`，用途是让时长类 AC 在主机侧也能覆盖报告开销下界；现有 tid 列表无等价项。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。`hid_bridge.ino:250-256` 以 `started + duration*i/reports` 为目标时刻逐报告补偿延迟，`started` 位于 `press` 之后；探针实测 2000/300/100/2000/1500 ms 五例的按下→释放间隔与请求值完全一致（长、短、零距离全覆盖）。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:252` 在 `i == reports` 时按 `a + (x2-a)*reports/reports` 精确落到 `x2/y2`，随后 `:257` 调用 `mouse.release(MOUSE_LEFT)`；探针末条 `buttons=1` 报告坐标分别为 `(1000,0)`/`(500,500)`/`(100,0)`/`(32767,0)`/`(10,0)`，末条报告 `buttons=0` 且坐标为同一终值。

coverage = re_verified 2 / 2

verdict: PASS

## Round 2 (2026-12-02T09:33:00+08:00)

reviewed_scope: 198c25065c6e1873

### 取证与复验（Round 2）

- `~/.local/bin/pytest tests/unit -q`：219 passed；`tests/unit/test_firmware_swipe.py`：15 passed。
- `./src/firmware/build.sh`（`USE_ABS_MOUSE=1`）与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh` 均编译通过（1075780 / 1075960 bytes，34%）。
- 仓库外临时副本重编探针并直读 `report_time`，按下→释放间隔：现有 5 场景 2000 / 300 / 100 / 2000 / 1500 ms，与请求值一致；追加 `swipe 0 0 32767 0 100`（250 条移动报告最坏组合）= 100 ms，追加 `swipe 32767 32767 0 0 2000`（反向长距）= 2000 ms。
- 终点核对：`src/firmware/hid_bridge/hid_bridge.ino:251` 的整数插值在 `i == reports` 时等于目标；实测末条按下报告坐标 (1000,0)/(500,500)/(100,0)/(32767,0)/(10,0)/(0,0)，末条报告 `buttons=0` 且坐标同值。
- 死代码复核：`grep -rn glideTo --exclude-dir=.git .` 仅命中本 task 的 review/progress 记录，`src/` 无残留；`MIN_STEP` / `MAX_REPORTS` 仍被 `src/firmware/hid_bridge/hid_bridge.ino:247` 使用，无新增未引用符号。
- 指纹：`task.py review-status --task-dir docs/tasks/t014_hid_swipe_duration` 报 `review_scope=stale` 是因报告仍为 Round 1 指纹；按 `repo_task.monitoring.review_scope_fingerprint` 重算当前 worktree 得 `198c25065c6e1873`，与派审注入值一致。

### Findings（Round 2）

本轮新发现 0 条。

### 结论（Round 2）

- 前轮 finding 复核：
    - `t014_code_f001`：已消除。`src/firmware/hid_bridge/abs_mouse.h:23-24` 只保留 `MIN_STEP` / `MAX_REPORTS`，`glideTo` 定义已删除，全仓无调用方；`src/firmware/hid_bridge/README.md:60` 命令表仍用动词 “glide” 描述该命令，是对行为的概括而非指向已删函数，与实现不矛盾，不再跟踪。
    - `t014_code_f002`：已消除。`src/firmware/hid_bridge/hid_bridge.ino:245-248` 改为 `min(moveReports(x2 - a, y2 - b, AbsMouse::MIN_STEP), AbsMouse::MAX_REPORTS)`，取整规则回到 `moveReports()` 单一来源；整倍数距离（如 64）比旧 `floor+1` 少一条中间报告，但终点与按下→释放时长实测不变。
- 修复引入的新问题：未发现。距离为 0 时 `reports = 1`，仍保证按下期间至少一条报告并补足时长；`reports ≤ 250` 与 `duration ≤ 2000` 下 `(x2-a)*i` ≤ 8.2e6、`duration*i` ≤ 5e5，均无 32 位溢出。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 467 物理行（相对 anchor 458 净增 9，未达 800 阻断线），按降级规则只列出；`tests/unit/test_firmware_swipe.py` 158 行、`tests/unit/firmware_sketch_probe.cpp` 166 行均在测试阈值 600 以下。
    - 圈复杂度：`runCommand()` 仍为「一行一条命令」的表驱动 `switch`，属规则排除类型；`kSwipe` 分支本轮新增 1 个 `if` 与 1 个 `for`，未达 15 阈值。
    - 风格小项（未达 finding）：`hid_bridge.ino:244` 的 `distance` 现仅用于零距离判定，其 `max(labs(...))` 与 `moveReports()` 内部重复计算；可简化为 `if (x2 != a || y2 != b)`，不影响正确性。
    - 真机最坏组合（250 条报告 / 100 ms）仍只在 fake clock 下验证，host 替身 `SendReport` 不推进假时钟，真机 USB 发送开销是否撑住 100 ms 本仓无法证明；与 Round 1 提示同一项，维持非阻断，建议合并后设备抽查。
- 总体判断：前轮 2 条 minor 均已闭环，本轮无 critical / important / minor，实现层继续满足两条 AC，PASS。
- 系统性 follow-up：无已登记等价项（`task.py list` 未含报告发送耗时模型相关 tid）；Round 1 建议的 `firmware_stub_report_cost`（非阻断）仍可作为后续基础设施增强。

### AC 复验方式（Round 2）

- AC-001：TICK-VALID，re_verified。`src/firmware/hid_bridge/hid_bridge.ino:249-255` 以 `started + duration*i/reports` 为目标时刻补延迟，`started` 在 `press` 之后；探针实测长/短/零距离/最大距离+最短时长/反向长距五类共 7 例，间隔与请求值一致。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:251` 末次报告精确落于 `x2/y2`，`:256` 随后 `mouse.release(MOUSE_LEFT)`；7 例实测末条按下报告坐标均等于目标、末条报告 `buttons=0`。

coverage = re_verified 2 / 2

verdict: PASS

## Round 3 (2026-12-02T09:41:39+08:00)

reviewed_scope: efe4974d57838f15

### 取证与复验（Round 3）

- `~/.local/bin/pytest tests/unit -q`：221 passed（`tests/unit/test_firmware_swipe.py` 含 10 项 swipe 用例）。
- `./src/firmware/build.sh`（`USE_ABS_MOUSE=1`）与 `USE_ABS_MOUSE=0 ./src/firmware/build.sh` 均编译通过（1075780 / 1075960 bytes，34%）。
- 仓库外临时副本按 `test_firmware_swipe.py` 相同编译参数重编探针并直读 `report_time`：现有 6 场景按下→释放间隔 2000 / 300 / 100 / 2000 / 1500 / 2000 ms，末条按下报告坐标等于目标，末条报告 `buttons=0`，释放后无报告。
- 补充场景（临时副本，不入库）：`swipe 32767 32767 0 0 200` 反向长距 = 200 ms，末条 `(0,0)`。
- 报告耗时模型复核：`test_hid_report_cost_ms=1` 时 `swipe 0 0 32767 0 100` 实测 251 ms；`=5` 时 1255 ms；`=1` 时 `swipe 0 0 32767 0 300` 为 300 ms。
- 中间坐标分布：`swipe_long_slow` 按住期间 17 条报告 x 序列 `0,62,…,1000` 均匀，前后半段均含中间坐标。
- 指纹：按 `repo_task.monitoring.review_scope_fingerprint` 对当前 worktree 重算得 `efe4974d57838f15`，与派审注入值一致。

### Findings（Round 3）

#### t014_code_f003 - 短时长长距离 swipe 的报告数不受时长约束，生产路径必然超时

- 严重度：important
- 锚点：AC-001 —— 合法输入 `swipe 0 0 32767 0 100`（坐标 0–32767、时长 100–2000 ms 均在 README 登记范围内）的按下→释放间隔约为请求时长的 2.5 倍
- 位置：`src/firmware/hid_bridge/hid_bridge.ino:245-255`
- 问题：`reports` 只由距离与 `MIN_STEP` 决定（`min(moveReports(...), MAX_REPORTS)`），时长仅用于目标时刻，于是每报告可用预算 = `duration / reports`。最坏合法组合 32767 / 100 ms 得 `reports = 250`，预算仅 0.4 ms。生产链路 `AbsMouse::send` → `USBHID::SendReport`（工具链 `libraries/USB/src/USBHID.cpp:332`）在端点未就绪时直接返回 false，就绪时阻塞等待 `tud_hid_report_complete_cb` 释放信号量；该 core 的 HID 端点 polling interval 固定 1 ms（同文件 `:209-211`，`TUD_HID_INOUT_DESCRIPTOR(..., 1)`）。因此 250 条报告实际至少约 250 ms，`:252-254` 的 `delay(remaining)` 只在落后时补等、无法回收已花的发送时间。anchor 版本的 `step = max(MIN_STEP, distance * STEP_MS / duration)` 会把报告数压到约 `duration / 8`（本例 13 条），本次改写删掉时长项，属回归；`AbsMouse::send` 同时忽略 `SendReport` 的 false 返回，未就绪的报告会被静默丢弃。用本 task 新增的 `test_hid_report_cost_ms` 注入 1 ms 即可在本仓复现：251 ms（请求 100 ms），5 ms 时 1255 ms。1 ms 不是设备噪声而是 core 的端点上界。
- 建议：报告数同时受时长下界约束，例如 `reports = min(moveReports(...), MAX_REPORTS, max(1L, duration / SWIPE_REPORT_FLOOR_MS))`（floor 取 ≥2 ms 留循环余量），或恢复按 `duration` 自适应步长；并补一条 `test_hid_report_cost_ms=1` + 最大距离/最短时长场景。

### 结论（Round 3）

- 前轮 finding 复核：
    - `t014_code_f001`：仍闭环。`src/firmware/hid_bridge/abs_mouse.h` 已无 `glideTo`，全仓无引用。
    - `t014_code_f002`：仍闭环。`hid_bridge.ino:248` 复用 `moveReports()`，取整规则单一来源。
    - Round 2 测试轴 `t014_test_f003` 与两条提示不属本轴；其针对的实现行为已在本轮复核：截止时间补偿在 `test_hid_report_cost_ms=5` 下成立，移动报告均匀覆盖按住期间前后半段，释放后无报告。
- 本轮新发现：1 条（important）。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 467 物理行（相对 anchor 净增 9，未达 800），按降级规则只列出；`tests/unit/test_firmware_swipe.py` 164 行、`tests/unit/firmware_sketch_probe.cpp` 169 行均在测试阈值 600 以下。
    - 圈复杂度：`runCommand()` 为「一行一条命令」表驱动 `switch`，属规则排除类型；`kSwipe` 分支新增 1 个 `if` 与 1 个 `for`，未达 15。
    - 风格小项（未达 finding）：`hid_bridge.ino:245` 的 `distance` 现仅用于零距离判定，`max(labs(...))` 与 `moveReports()` 内部重复计算；可改为 `if (x2 != a || y2 != b)`。
- 总体判断：AC-002 稳定成立；AC-001 在「短时长 + 长距离」合法输入上被生产路径的 1 ms 报告间隔打破，实现未覆盖该组合，本轮 FAIL。
- 系统性 follow-up：无已登记等价项；第 1 轮建议的 `firmware_stub_report_cost` 已被本 task 直接落地，不必再建。

### AC 复验方式（Round 3）

- AC-001：TICK-VOID，re_verified。`hid_bridge.ino:245-255` 的报告数不含时长约束，32767/100 ms 需 250 条报告而端点间隔 1 ms；探针注入 `test_hid_report_cost_ms=1` 实测 251 ms，5 ms 时 1255 ms，超出请求时长 2.5–12 倍。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:251` 末次移动精确落于 `x2/y2`，`:256` 随后 `mouse.release(MOUSE_LEFT)`；8 例（含反向长距与耗时注入）实测末条按下报告坐标等于目标、末条报告 `buttons=0` 且释放后无报告。

coverage = re_verified 2 / 2

verdict: FAIL

## Round 4 (2026-12-02T09:51:43+08:00)

reviewed_scope: f1a56ed824aa8d03

### 取证与复验（Round 4）

- `~/.local/bin/pytest tests/unit -q -p no:cacheprovider`：224 passed；`tests/unit/test_firmware_swipe.py`：20 passed。
- `USE_ABS_MOUSE=1 ./src/firmware/build.sh`：1075792 bytes（34%）；`USE_ABS_MOUSE=0 ./src/firmware/build.sh`：1075960 bytes（34%），两模式均编译通过。`build/` 已 gitignore，不影响指纹。
- 指纹：按 `repo_task.monitoring.review_scope_fingerprint` 对当前 worktree 重算得 `f1a56ed824aa8d03`，与派审注入值一致；`task.py review-status` 报 stale 只因盘上最后一条仍为 Round 3 指纹。
- 1 ms/报告最坏组合（仓库外临时副本，未改仓库）：`test_hid_report_cost_ms=1` + `swipe 0 0 32767 0 100` 实测 51 条按压期报告（1 press + 50 move）、按下→释放 = 100 ms、终点 `(32767,0)`、末条 `buttons=0`。报告时刻 1,2,4,…,98，release@100，间隔 2 ms，恰好容纳 1 ms 发送耗时。
- 上限有效性 mutation（临时副本）：删掉 `hid_bridge.ino:250` 的时长约束后同场景变为 251 ms，证明新增 cap 是 100 ms 成立的原因，且该用例能在 cap 退化时判红。
- 锚点对照（anchor 版 `.ino`+`abs_mouse.h` 编同一探针）：常规场景按压期报告数与终点完全一致——`swipe_long_slow` 17 条 `(1000,0)`、`swipe_min_duration` 3 条 `(100,0)`、`swipe_far_max_duration` 251 条 `(32767,0)`、零距离 2 条 `(500,500)`、`10 单位/1500 ms` 2 条 `(10,0)`；差异只在时刻分布（anchor 128/16/2000/8/8 ms → 本轮 2000/100/2000/300/1500 ms），故本次修复未降低常规场景分辨率，也未移动终点。
- 中间分布：`swipe_long_slow` 按住期 x 序列 `0,62,…,1000` 等距，中点进度 0.5；`swipe_far_min_duration` 在 1 ms 发送耗时下 x 均匀覆盖 0→32767，中点进度 0.5，无「先长按后瞬间跳完」。
- 边界复核：`reports = min(ceil(distance/64), 250, max(1, duration/2))`，`reports ≥ 1`；`target = duration*i/reports` 因 `reports ≤ duration/2 < duration` 严格单调；`(x2-a)*i ≤ 32767*250 ≈ 8.2e6`、`duration*i ≤ 5e5`，32 位 `long` 无溢出；`(int32_t)(target - millis())` 回绕安全，落后只补不等。距离为 0 时 `reports=1` 仍按住完整时长。
- 残余风险（非 finding）：2 ms 下限在 1 ms 发送下只有 1 ms 余量，RTOS tick 取整与 USB 抖动未在真机验证；真机黑盒仍因无 ADB 设备未执行，属既定「有意不测」之外的可观测性缺口，仅提示合并后设备抽查。

### Findings（Round 4）

本轮新发现 0 条。

### 结论（Round 4）

- 前轮 finding 复核：
    - `t014_code_f001`：仍闭环。`src/firmware/hid_bridge/abs_mouse.h:23-24` 仅剩 `MIN_STEP` / `MAX_REPORTS`，全仓无 `glideTo` 引用。
    - `t014_code_f002`：仍闭环。`src/firmware/hid_bridge/hid_bridge.ino:249` 复用 `moveReports()`，取整规则单一来源。
    - `t014_code_f003`：已消除。`hid_bridge.ino:250` 以 `duration / SWIPE_REPORT_FLOOR_MS` 约束报告数，`started`（`:244`）前移到 `press` 之前；1 ms/报告最坏组合实测 100 ms（修前 251 ms），删除 cap 的 mutation 回红 251 ms，用例 `swipe_far_min_duration` 真实覆盖该组合并注入 1 ms 成本。
    - 测试轴 `t014_test_f004`（时间维度进度断言）的修复对本轴的影响已复核：分布断言依赖的实现时刻表在当前代码上成立（中点进度 0.5），无实现层问题。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 469 物理行（相对 anchor 净增 11，未达 800 阻断线），按降级规则只列出；`tests/unit/test_firmware_swipe.py` 174 行、`tests/unit/firmware_sketch_probe.cpp` 172 行均在测试阈值 600 以下。
    - 圈复杂度：`runCommand()` 仍为「一行一条命令」的表驱动 `switch`，属规则排除类型；`kSwipe` 分支本轮仅把报告数计算拆为两步 `min`，未新增分支层级，未达 15。
    - 风格小项（未达 finding）：`hid_bridge.ino:246` 的 `distance` 现仅用于零距离判定，`max(labs(...))` 与 `moveReports()` 内部重复计算；可改为 `if (x2 != a || y2 != b)`，不影响正确性。
    - 残余风险见「取证与复验」末条：2 ms 下限的 1 ms 余量与真机 tick/USB 抖动未验证，建议合并后真机抽查最坏组合。
- 总体判断：时长上限修复真实生效，最坏合法组合在 1 ms/报告下回到请求时长，常规场景报告数与终点相对 anchor 无回归，AC-001/AC-002 均成立，无 critical / important / minor。
- 系统性 follow-up：无（第 1 轮建议的 `firmware_stub_report_cost` 已在本 task 落地，勿重复建）。

### AC 复验方式（Round 4）

- AC-001：TICK-VALID，re_verified。`hid_bridge.ino:244-257` 报告数受 `duration/2ms` 上限约束、以 `started + duration*i/reports` 逐报告补延迟；临时探针注入 1 ms/报告的成本模型实测 7 个场景（含 32767/100 ms 最坏组合）按下→释放均为请求时长，删 cap mutation 回红 251 ms。
- AC-002：TICK-VALID，re_verified。`:253` 在 `i == reports` 时精确插值到 `x2/y2`，`:258` 随后 `mouse.release(MOUSE_LEFT)`；7 场景实测末条按压报告坐标等于目标、末条报告 `buttons=0`，与 anchor 版终点逐项一致。

coverage = re_verified 2 / 2

verdict: PASS

## Round 5 (2026-12-02T09:59:47+08:00)

reviewed_scope: fdce3d540ef841c4

### 取证与复验（Round 5）

- `~/.local/bin/pytest tests/unit -q -p no:cacheprovider`：224 passed（6.66s），与实施自述一致。
- `USE_ABS_MOUSE=1 ./src/firmware/build.sh`：1075792 bytes（34%）；`USE_ABS_MOUSE=0 ./src/firmware/build.sh`：1075960 bytes（34%），两模式编译通过。
- 指纹：按 `repo_task.monitoring.review_scope_fingerprint` 对当前 worktree 重算得 `fdce3d540ef841c4`，与派审注入值一致；`git status --short` 只有交付文件与两份 review 报告，无 reviewer 看不到的未跟踪交付物。
- 实现层相对 Round 4 未变：`hid_bridge.ino:244-258` 与 `abs_mouse.h` 内容仍为 `started` 取在 `press` 之前、`reports = min(moveReports, MAX_REPORTS, duration/2ms)`、逐报告 `started + duration*i/reports` 补延迟、终值插值后 `release`；本轮 diff 新增内容集中在测试/探针侧（释放时刻中点、平均间隔下界）。
- 探针直读 `report_time`（`.scratch/` 临时副本，用后删除，指纹不受影响），7 场景按下→释放间隔：2000 / 300 / 100 / 2000 / 1500 / 2000（注入 5 ms/报告）/ 100（注入 1 ms/报告），均等于请求值；`swipe_far_max_duration` 按压期 251 条（1 press + 250 move），`swipe_far_min_duration` 51 条；全部场景末条按压报告坐标等于目标、末条报告 `buttons=0` 且释放后无报告。
- mutation 复核（临时副本，独立于实施自述）：
    - 「前半个时长完成全部位移再保持」→ 释放时刻归一化后中点进度 1.00，落出 `[0.25, 0.75]`，判红。
    - `SWIPE_REPORT_FLOOR_MS` 改 1 → `swipe_far_min_duration` 按压期 101 条、平均报告间隔 1.00 ms（< 1.8），判红。该 mutation 的间隔 101 ms 本身仍在 `±2 ms` 容差内，说明新增的平均间隔断言是唯一能拦住它的断言，确实承重。
- 边界复核：`reports ≥ 1`；`reports ≤ duration/2` 保证 `target` 严格单调且每报告预算 ≥2 ms；`(x2-a)*i ≤ 8.2e6`、`duration*i ≤ 5e5` 无 32 位溢出；`(int32_t)(target - millis())` 回绕安全；`distance == 0` 时 `reports = 1` 仍保持完整时长，实测 300 ms。

### Findings（Round 5）

本轮新发现 0 条，finding 表为空。

### 结论（Round 5）

- 前轮 finding 复核（以 diff 与当前代码为准）：
    - `t014_code_f001`：仍闭环。`src/firmware/hid_bridge/abs_mouse.h` 无 `glideTo`，全仓无引用，仅保留 `MIN_STEP` / `MAX_REPORTS` 且两者仍被 `.ino:249` 使用。
    - `t014_code_f002`：仍闭环。`hid_bridge.ino:249` 复用 `moveReports(x2-a, y2-b, AbsMouse::MIN_STEP)`，取整规则单一来源，无第二份手写实现。
    - `t014_code_f003`：已消除。`hid_bridge.ino:250` 的 `duration / SWIPE_REPORT_FLOOR_MS` 约束使最坏合法组合（32767 / 100 ms）在 1 ms/报告成本下回到 100 ms；本轮复跑该场景得 100 ms，且 `floor=1` mutation 虽只把间隔拉到 101 ms（仍在容差内），也已被报告密度断言判红，证明约束不可退化为 1 ms。
    - 跨轴 `t014_test_f005`（中点进度用 `pressed[-1]`）：其修复只改 `tests/unit/test_firmware_swipe.py:168-178`，对实现层无影响；本轮独立验证该断言在「前半时长走完全部位移」mutation 下判红，实现侧满足其前提（中点进度 0.5）。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件过大：`src/firmware/hid_bridge/hid_bridge.ino` 469 物理行（相对 anchor 458 净增 11，未达 800 阻断线），按降级规则只列出；`src/firmware/hid_bridge/abs_mouse.h` 69 行、`tests/unit/test_firmware_swipe.py` 178 行、`tests/unit/firmware_sketch_probe.cpp` 172 行均在阈值内。
    - 圈复杂度：`runCommand()` 为「一行一条命令」的表驱动 `switch`，属规则排除类型；`kSwipe` 分支自 Round 4 未再新增分支，未达 15。
    - 风格小项（未达 finding，四轮一致未修，不影响正确性）：`hid_bridge.ino:246` 的 `distance` 仅用于零距离判定，其 `max(labs(...))` 与 `moveReports()` 内部重复计算。
    - 残余风险（非 finding）：2 ms 报告下限在 1 ms/报告成本下只有 1 ms 余量，RTOS tick 取整与真机 USB 抖动未验证；真机黑盒因无 ADB 设备未执行。合并后建议真机抽查 `32767 / 100 ms` 与长按零距离两类。
- 总体判断：实现层继续真实满足 AC-001 与 AC-002，前轮 3 条 finding 全部闭环，本轮 0 条新 finding，无 critical / important / minor。
- 系统性 follow-up：无（Round 1 建议的 `firmware_stub_report_cost` 已在本 task 落地；`task.py list` 无等价项）。

### AC 复验方式（Round 5）

- AC-001：TICK-VALID，re_verified。`hid_bridge.ino:244-257` 以 `started + duration*i/reports` 逐报告补延迟，报告数受 `duration/2ms` 上限约束；7 场景（长/短/零距离/最大距离最短时长/短距长时长/注入 5 ms 与 1 ms 报告成本）实测按下→释放等于请求时长，`floor=1` mutation 被判红。
- AC-002：TICK-VALID，re_verified。`hid_bridge.ino:253` 在 `i == reports` 时精确落到 `x2/y2`，`:258` 随后 `mouse.release(MOUSE_LEFT)`；7 场景末条按压报告坐标均等于目标、末条报告 `buttons=0`、释放后无报告。

coverage = re_verified 2 / 2

verdict: PASS
