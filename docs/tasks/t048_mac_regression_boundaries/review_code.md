# Task review t048（reviewer_focus: 代码）

- task：`t048_mac_regression_boundaries`
- spec：`docs/tasks/t048_mac_regression_boundaries/task.md`
- diff_anchor：`71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- target：`git diff 71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- round：1
- reviewed_at：2026-12-03T16:29:41+08:00

reviewed_scope: 5b57ca2e189d55f9

## Findings

### t048_code_f001 - `e2e_agent.py` 仍保留 9 个未使用的兼容转发导入，下游测试仍未从归属模块直接导入模型/观察/执行 API

- 严重度：important
- 锚点：AC-001（模型、观察及执行 API 从各自模块导入）与编号 84（零兼容性负担）
- 位置：`tests/e2e/e2e_agent.py:27,32,40,42-45`、`tests/unit/test_e2e_agent.py:15-25,775,781,910,1066`、`tests/e2e/test_testapp.py:11`
- 问题：`scripts/agent_runtime.py` 已移除旧模块转发，但 `tests/e2e/e2e_agent.py` 仍原样导入并对外转发 9 个本文件完全未使用的符号：`describe`、`element_signature`、`execute_action as execute`（`agent_runtime_action`）、`APP_ALIASES`（`agent_runtime_common`）、`SYSTEM_PROMPT`、`clamp_int`、`format_elements`、`normalize_decision`、`parse_decision`（`agent_runtime_model`）；其中 5 个符号在全仓零调用，另外 4 个（及 `package_allowed`、`UiObservation`、`TEST_APP`）之所以滞留，是因为 `tests/unit/test_e2e_agent.py:15-25` 仍通过 `from e2e_agent import clamp_int, describe, element_signature, normalize_decision, package_allowed`（以及 `e2e_agent.UiObservation`、`e2e_agent.TEST_APP`）消费拆分后的模块 API，`tests/e2e/test_testapp.py:11` 仍从 `e2e_agent` 导入 `TEST_APP`。这与 `docs/blueprint/architecture.md:13` 将 `e2e_agent.py` 改为非兼容「设备编排入口」的声明相矛盾，也未完成 AC-001 要求的直接导入收敛。
- 建议：删除 `tests/e2e/e2e_agent.py` 中 9 个未使用的兼容转发导入；将 `tests/unit/test_e2e_agent.py` 中 `clamp_int`/`normalize_decision` 改为从 `agent_runtime_model` 导入、`describe`/`element_signature` 改为从 `agent_runtime_action` 导入、`package_allowed`/`UiObservation` 改为从 `agent_runtime_observation` 导入、`TEST_APP` 改为从 `agent_runtime_common` 导入；将 `tests/e2e/test_testapp.py` 的 `TEST_APP` 改为从 `agent_runtime_common` 导入。

### t048_code_f002 - 公共 ADB 输入操作归并未覆盖确定性测试及多处残留手写命令

- 严重度：important
- 锚点：AC-002（归并模拟桥、确定性测试和设备编排的公共 ADB 观察和输入操作）与编号 73–75
- 位置：`tests/e2e/test_testapp.py:115,122,142,149,165,231,259,300,308,394,408`、`tests/e2e/e2e_agent.py:262,345`、`tests/e2e/mock_hid_bridge.py:61`、`tests/e2e/adb_common.py:84-91`
- 问题：`tests/e2e/adb_common.py` 新增了 `AdbBase.tap_pixel` / `swipe_pixel` / `keyevent` / `send_testapp_text` / `current_package`，但三处目标消费者并未完成输入归并：
    1. 确定性测试 `tests/e2e/test_testapp.py` 本次未作任何修改，仍有 11 处直接拼装 `adb.shell(f"input tap ...")` / `adb.shell(f"input swipe ...")`（行 115、122、142、149、165、231、259、300、308、394、408），完全绕开 `AdbBase.tap_pixel` / `swipe_pixel`；
    2. `tests/e2e/e2e_agent.py:345`（`start_sharing`）仍手写 `self.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")`，绕开 `self.tap_pixel`；
    3. `tests/e2e/e2e_agent.py:262` 与 `tests/e2e/mock_hid_bridge.py:61` 仍各复制一份相同的 ADB ASCII 文本输入拼装 `self.shell("input text " + shlex.quote(...replace(" ", "%s")))`，未收敛进 `AdbBase`。
        后续若在 `AdbBase` 调整输入转义、参数校验或日志，上述 14 处调用点均不会生效，导致三端 ADB 输入行为分叉。
- 建议：在 `tests/e2e/adb_common.py::AdbBase` 中补充 `input_ascii_text(self, text: str)`（封装 `input text` 与空格/shell 转义）并由 `e2e_agent.py:262` 与 `mock_hid_bridge.py:61` 复用；将 `e2e_agent.py:345` 改为 `self.tap_pixel(...)`；将 `tests/e2e/test_testapp.py` 中 11 处 `input tap`/`input swipe` 改为 `adb.tap_pixel` / `adb.swipe_pixel`（同时让 `tests/unit/test_device_regression_assertions.py` 的测试替身 `DeviceUi` 继承 `AdbBase` 或提供委托到 `shell` 的 `tap_pixel`/`swipe_pixel`，保持旧测试断言不变）。

### t048_code_f003 - 拆分重构后残留死代码与冗余转发包装

- 严重度：minor
- 锚点：行为缺陷（清理不彻底，引入无调用死代码与冗余重写）
- 位置：`tests/e2e/e2e_agent.py:7,183-185,300-301`、`tests/e2e/mock_hid_bridge.py:23-24`
- 问题：
    1. `tests/e2e/e2e_agent.py:7` 的 `import shutil` 在 `Adb.__init__` 迁入 `adb_common.py` 后已无任何引用；
    2. `tests/e2e/e2e_agent.py:183-185` 的 `Adb._parse_focus` 仅单行转发 `parse_foreground_package(window)`，`300-301` 行的 `Adb.current_package` 与父类 `AdbBase.current_package()` 完全重复（全仓仅本类内部两处调用 `_parse_focus`，可直接调用 `parse_foreground_package` 并直接继承 `AdbBase.current_package()`）；
    3. `tests/e2e/mock_hid_bridge.py:23-24` 的 `Adb.command()` 在改用 `self.run` / `self.shell_text` / `self.send_testapp_text` 后全仓零调用。
- 建议：移除 `e2e_agent.py:7` 的 `shutil` 导入、删除冗余的 `Adb._parse_focus` / `Adb.current_package`（`ui_state` 内直接调用 `parse_foreground_package(window)`），并删除 `mock_hid_bridge.py:23-24` 的死方法 `command()`。

### t048_code_f004 - `lookup_pinyin` 在 `pypinyin` 可用但返回空/非 ASCII 时仍回退内置字表

- 严重度：minor
- 锚点：AC-002（中文转换以可用库实现为权威）与文档/代码一致性
- 位置：`scripts/chinese_input.py:183,188-198`
- 问题：`lookup_pinyin()` 的文档字符串写明「优先使用 pypinyin 库，缺失时再回退内置常用字表」，但实现中 `if char in COMMON_PINYIN_MAP: return COMMON_PINYIN_MAP[char]` 位于 `try ... except ImportError:` 块之外。当 `pypinyin` 已安装可用、但对某输入返回空列表或非 ASCII 结果（表明权威库认为无 ASCII 拼音映射）时，仍会继续查内置 `COMMON_PINYIN_MAP`，与「仅在库不可用时兜底」的声明不一致。
- 建议：将 `COMMON_PINYIN_MAP` 查表分支移入 `except ImportError:` 内，当 `pypinyin` 成功导入时直接以 `lazy_pinyin` 结果（有效 ASCII 拼音或 `None`）作为唯一权威结果返回。

## 结论

- 本轮新发现：4 条（important 2 条，minor 2 条）
- 未进表的提示：
    - 规模与复杂度：本 task 对 `scripts/agent_runtime.py`（515 行）、`scripts/hid_client.py`（484 行）、`tests/e2e/e2e_agent.py`（760 行）、`tests/unit/test_agent_runtime.py`（760 行）均为净减行，新建文件均远低于阈值；既有高复杂度函数（`e2e_agent.py::parse_ui_elements` CC=23、`execute_goal` CC=16、`start_sharing` CC=13，`mock_hid_bridge.py::run` CC=25，`agent_runtime.py::step`/`run` CC=13，`chinese_input.py::dispatch` CC=13，`hid_client.py::send` CC=12，`run_regression.py::_oracle_failure` CC=10）本次均未新增分支，后续演进时建议拆分。
    - 安全与文档细项：`tests/e2e/adb_common.py:91` 的 `keyevent` 当前所有调用方均传入白名单常量，可顺手改为 `shlex.quote(str(code))` 做纵深防御；`scripts/agent_runtime_common.py:1` 模块 docstring 仍只写「共享常量与异常基类」，可补充说明现已承载 Mac 唯一属性文件解析器 `load_properties`。
    - 7 视角扫描均已完成（安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档·规格一致）。
- 总体判断：编号 61（单一 `load_properties`）与 79 / AC-003（纯视觉回归判定留在回归层、通用运行时保持统一 `finish` 语义）已从根因解决；但 AC-001（`e2e_agent.py` 仍有 9 个未使用兼容转发且 `test_e2e_agent.py`/`test_testapp.py` 仍经 `e2e_agent` 导入模型/观察/执行 API）与 AC-002（`test_testapp.py` 11 处及 `e2e_agent.py`/`mock_hid_bridge.py` 3 处 ADB 输入操作未归并至 `AdbBase`）存在 2 项 blocking finding，判 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。`load_properties` 已收敛至 `scripts/agent_runtime_common.py:50-60` 且 `scripts/agent_runtime.py` 已去除兼容转发，但 `tests/e2e/e2e_agent.py:27,32,40,42-45` 仍保留 9 个未使用的兼容转发导入，且 `tests/unit/test_e2e_agent.py:15-25` 与 `tests/e2e/test_testapp.py:11` 仍通过 `e2e_agent` 导入模型、观察、执行与公共常量 API（见 `t048_code_f001`）。
- AC-002：TICK-VOID，re_verified。`scripts/chinese_input.py:182-198` 已将 `pypinyin` 调整为优先路径，`e2e_agent.Adb` 与 `mock_hid_bridge.Adb` 已继承 `tests/e2e/adb_common.py::AdbBase` 共享子进程、前台解析与 TestApp 广播，但 `tests/e2e/test_testapp.py` 仍有 11 处、`tests/e2e/e2e_agent.py:262,345` 与 `tests/e2e/mock_hid_bridge.py:61` 仍有 3 处未归并的 ADB 输入操作（见 `t048_code_f002`）。
- AC-003：TICK-VALID，re_verified。核查 `scripts/agent_runtime.py:25-51,361-373`、`tests/e2e/e2e_agent.py:617,662-668`、`tests/e2e/run_regression.py:123-152,254-257` 并独立运行 `pytest tests/unit -q`（466 passed）确认 `finish_reply_only` 已彻底移除，通用运行时对 `finish`/`ask_user` 保持统一回复回退语义并在 `StepRecord.reply` 保留原始字段，纯视觉显式 `reply` 判定完全留在回归层 `_explicit_finish_reply` / `_oracle_failure`。

coverage = 3 / 3

verdict: FAIL

## Round 2 (2026-12-03T16:42:15+08:00)

- diff_anchor：`71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- target：`git diff 71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- round：2
- reviewed_at：2026-12-03T16:42:15+08:00

reviewed_scope: 8534c8af2133d4ce

### Findings

无（本轮 clean review，前轮 4 项 finding 均已从根因消除，未引入新缺陷）。

### 结论

- 前轮 finding 复核：
    - `t048_code_f001`（important）：已消除。`tests/e2e/e2e_agent.py:24-43` 已删除全部 9 个未使用的兼容转发导入并移除 `import agent_runtime`，当前文件内所有导入符号均被本文件直接使用（AST 扫描零未使用导入）；`tests/unit/test_e2e_agent.py:13-25,774,780,807,909,1065` 与 `tests/e2e/test_testapp.py:14-15` 均已改为直接从 `agent_runtime_action` / `agent_runtime_common` / `agent_runtime_model` / `agent_runtime_observation` 导入对应 API，全仓已无经 `agent_runtime` 或 `e2e_agent` 转发消费拆分模块符号的路径。
    - `t048_code_f002`（important）：已消除。`tests/e2e/adb_common.py:84-94` 已补充 `AdbBase.input_ascii_text` 并与 `tap_pixel` / `swipe_pixel` / `keyevent` / `send_testapp_text` / `current_package` 构成统一共享 ADB 观察与输入基类；`tests/e2e/e2e_agent.py:226,230,235,238,247,258,327`、`tests/e2e/mock_hid_bridge.py:40,45,49,53,57,77,81,147,150` 与 `tests/e2e/test_testapp.py:119,125,145,152,168,234,262,303,311,397,411` 已全部收口至 `AdbBase` 方法（`tests/unit/test_device_regression_assertions.py:12` 的 `DeviceUi` 亦继承 `adb_common.AdbBase`）；全仓 grep 确认 `tests/e2e/` 除 `adb_common.py` 外已无任何手写 `input tap/swipe/text/keyevent`。
    - `t048_code_f003`（minor）：已消除。`tests/e2e/e2e_agent.py` 已删除未使用的 `import shutil` 与冗余的 `Adb._parse_focus` / `Adb.current_package`（`ui_state` 直接调用 `parse_foreground_package(window)`，前包查询直接继承 `AdbBase.current_package()`）；`tests/e2e/mock_hid_bridge.py` 已删除零调用的 `Adb.command()` 及未使用的 `shlex` / `subprocess` 导入。
    - `t048_code_f004`（minor）：已消除。`scripts/chinese_input.py:182-195` 已将 `COMMON_PINYIN_MAP.get(char)` 移入 `except ImportError:` 分支内，当 `pypinyin` 可用时以 `lazy_pinyin` 结果（有效 ASCII 拼音或 `None`）作为唯一权威返回，与 docstring 语义一致。
- 本轮新发现：0 条
- 未进表的提示：
    - 规模与复杂度：本 task 对 `scripts/agent_runtime.py`（515 行，-36）、`scripts/hid_client.py`（484 行，-10）、`tests/e2e/e2e_agent.py`（742 行，-44）、`tests/e2e/mock_hid_bridge.py`（207 行，-23）、`tests/unit/test_agent_runtime.py`（760 行，-5）、`tests/unit/test_e2e_agent.py`（1104 行，-1）均为净减行；`tests/e2e/test_testapp.py`（459 行，+3）位于 `tests/` 未达测试文件 600 行阈值；新建文件 `tests/e2e/adb_common.py`（94 行）与 `tests/unit/test_adb_common.py`（169 行）均远低于阈值。既有高复杂度函数本次均未新增分支。
    - 纵深防御与注释细项（非阻断）：`tests/e2e/adb_common.py:94` 的 `keyevent` 当前全部调用方仅传白名单常量，后续可顺手加 `shlex.quote(str(code))`；`scripts/agent_runtime_common.py:1` 的模块 docstring 仍只写「共享常量与异常基类」，可顺手补充 `load_properties`。
    - 7 视角复扫均已完成（安全、正确性、契约·Breaking、性能·资源、架构·可维护性、健壮性·可观测、文档·规格一致），无新增风险或遗留重复实现；全部 6 个脚本/E2E CLI 入口 `--help` / `--list` 冒烟通过，`pytest tests/unit -q` 467 passed。
- 总体判断：Round 1 的 2 项 important 与 2 项 minor finding 均已在根因层面彻底消除，未引入新缺陷，全部 3 条 AC 均经独立复验成立，判 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核查 `scripts/agent_runtime_common.py:50-60`、`scripts/hid_client.py:12,60`、`scripts/agent_runtime_model.py:10,51`、`scripts/agent_runtime.py:15-20`、`tests/e2e/e2e_agent.py:24-43`、`tests/e2e/run_regression.py:18-20`、`tests/e2e/test_testapp.py:14-15`、`tests/unit/test_e2e_agent.py:13-25` 及全仓 grep，确认 `load_properties` 仅有唯一实现且全仓模型、观察、执行与公共常量均从各自归属模块直接导入，无残留兼容转发。
- AC-002：TICK-VALID，re_verified。核查 `scripts/chinese_input.py:182-195`、`tests/e2e/adb_common.py:21-94`、`tests/e2e/e2e_agent.py:143-328`、`tests/e2e/mock_hid_bridge.py:16-151`、`tests/e2e/test_testapp.py:117-412` 及 `pytest tests/unit -q`（467 passed），确认 `lookup_pinyin` 以可用 `pypinyin` 为唯一权威（仅 `ImportError` 回退内置字表），且模拟桥、确定性测试与设备编排的公共 ADB 观察和输入操作已完整归并至 `adb_common.AdbBase`。
- AC-003：TICK-VALID，re_verified。核查 `scripts/agent_runtime.py:25-51,361-373`、`tests/e2e/e2e_agent.py:599,644-650`、`tests/e2e/run_regression.py:123-152,254-257` 并运行 `pytest tests/unit -q`（467 passed），确认 `finish_reply_only` 已彻底移除，通用运行时对 `finish`/`ask_user` 保持统一回复回退语义并在 `StepRecord.reply` 保留原始字段，纯视觉显式 `reply` 判定完全留在回归层 `_explicit_finish_reply` / `_oracle_failure`。

coverage = 3 / 3

verdict: PASS
