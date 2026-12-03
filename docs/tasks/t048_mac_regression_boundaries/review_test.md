# Task review t048（reviewer_focus: 测试）

- task：`t048_mac_regression_boundaries`
- spec：`docs/tasks/t048_mac_regression_boundaries/task.md`
- diff_anchor：`71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- target：`git diff 71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- round：1
- reviewed_at：2026-12-03T16:30:05+08:00

reviewed_scope: 5b57ca2e189d55f9

## Findings

### t048_test_f001 - `test_e2e_agent.py` 仍从 `e2e_agent` 兼容转发导入模型、观察与执行 API，且测试未守护 `e2e_agent` 去兼容转发

- 严重度：important
- 锚点：AC-001（Mac 配置解析只有一个实现，模型、观察及执行 API 从各自模块导入）
- 位置：`tests/unit/test_e2e_agent.py:15-25`、`tests/unit/test_e2e_agent.py:775`、`tests/unit/test_e2e_agent.py:781`、`tests/unit/test_e2e_agent.py:808`、`tests/unit/test_e2e_agent.py:910`、`tests/unit/test_e2e_agent.py:1066`、`tests/unit/test_adb_common.py:31-43`
- 问题：`tests/unit/test_agent_runtime.py` 与 `tests/unit/test_e2e_regression.py` 已改为从 `agent_runtime_common` / `agent_runtime_model` / `agent_runtime_observation` 直接导入，但 `tests/unit/test_e2e_agent.py:15-25` 仍继续从 `e2e_agent` 导入模型 API（`clamp_int`、`normalize_decision`，以及行 808 的 `e2e_agent.WorkBuddy`）、观察 API（`package_allowed`，以及行 775 的 `e2e_agent.UiObservation`）与执行/动作 API（`describe`、`element_signature`）。这迫使 `tests/e2e/e2e_agent.py:27,32,40-45` 保留 9 个文件内完全未使用的兼容转发符号（`describe`、`element_signature`、`execute`、`APP_ALIASES`、`SYSTEM_PROMPT`、`clamp_int`、`format_elements`、`normalize_decision`、`parse_decision`）。同时 `tests/unit/test_adb_common.py:31-43`（`test_agent_runtime_does_not_reexport_split_module_symbols`）仅断言 `agent_runtime` 不再导出旧符号，未能拦截测试经由 `e2e_agent` 继续消费聚合兼容导入的缺口。
- 建议：将 `tests/unit/test_e2e_agent.py` 中对模型、观察、执行/动作 API 及共享常量的导入改为直接从 `agent_runtime_model` / `agent_runtime_observation` / `agent_runtime_action` / `agent_runtime_common` 导入（同步清理 `tests/e2e/e2e_agent.py` 中不再需要的未用转发导入），并在 `tests/unit/test_adb_common.py` 增加对 `e2e_agent` 不再充当拆分模块兼容转发层的断言。

### t048_test_f002 - AC-002 缺失对确定性测试（`test_testapp.py`）与公共 ADB 像素/按键输入及 `e2e_agent` 观察路径的测试验证

- 严重度：important
- 锚点：AC-002（归并模拟桥、确定性测试和设备编排的公共 ADB 观察和输入操作）
- 位置：`tests/unit/test_adb_common.py:76-109`（`test_e2e_and_mock_bridge_share_adb_common_layer`）、`tests/e2e/test_testapp.py:113-166,231,259,300,308,394,408`、`tests/e2e/adb_common.py:84-91`
- 问题：AC-002 明确要求归并「模拟桥、确定性测试和设备编排」三方的公共 ADB 观察与输入操作，但当前测试与交付存在两处实质覆盖空白：
    1. 确定性测试 `tests/e2e/test_testapp.py` 未在本次改动中迁移至 `AdbBase.tap_pixel` / `swipe_pixel`（仍在 11 处直接拼装 `adb.shell(f"input tap/swipe ...")`），且 `tests/unit/test_adb_common.py` 完全未导入或验证 `test_testapp` 复用 `adb_common` 公共层。
    2. `tests/e2e/adb_common.py:84-91` 新增并被 `e2e_agent.Adb`、`mock_hid_bridge.Adb` 及 `MockBridge` 重构调用的公共输入方法 `tap_pixel`、`swipe_pixel`、`keyevent` 在整个 `tests/unit/` 中零调用覆盖（任意参数顺序或命令拼装错误均不会触发任何单测红灯）；同时 `tests/unit/test_adb_common.py:101` 仅调用私有方法 `e2e_adb._send_testapp_text(...)`，跳过了 `e2e_agent.Adb.current_package()` 与公开 `input_text()` 路径，且第 107 行把捕获命令与生产函数 `adb_common.build_testapp_set_text_command("你好 world")` 自比，未断言字面广播契约（`com.aifei.testapp.action.SET_TEXT` / `com.aifei.testapp/.TestTextReceiver` / `--es text`）。
- 建议：将 `tests/e2e/test_testapp.py` 中的像素点击/滑动调用统一到 `AdbBase.tap_pixel` / `swipe_pixel`（并让 `tests/unit/test_device_regression_assertions.py` 的 `DeviceUi` 替身继承 `AdbBase` 或实现对应接口），同时在 `tests/unit/test_adb_common.py` 补充覆盖：三方（`e2e_agent.Adb`、`mock_hid_bridge.Adb`/`MockBridge`、`test_testapp`）共享 `AdbBase` 观察（`current_package`）与输入（公开 `input_text`/`type_text` 断言字面广播命令，以及 `tap`/`long_press`/`swipe`/`hold`/`key`/`homescreen`/`back` 落到 `tap_pixel`/`swipe_pixel`/`keyevent`）及 `error_cls` 错误包装行为。

### t048_test_f003 - AC-003 运行时统一已完成语义单测未覆盖 `vision_only=True` 分支

- 严重度：minor
- 锚点：AC-003（纯视觉的场景结果判定留在回归层，通用运行时具有同一已完成响应语义）
- 位置：`tests/unit/test_adb_common.py:46-73`（`test_runtime_uniform_finish_preserves_raw_reply_on_step_record`）、`tests/unit/test_e2e_regression.py:217-230`（`test_vision_only_requires_exact_title_in_explicit_reply`）
- 问题：`test_runtime_uniform_finish_preserves_raw_reply_on_step_record` 仅以默认 `vision_only=False` 运行 `AgentRuntime`；而 `test_vision_only_requires_exact_title_in_explicit_reply` 在 `missing-reply` 用例中只断言 `status == "oracle_failed"` 与 `blocked_reason`，未断言 `summary["results"][0]["reply"] == "列表页"`。若未来 `AgentRuntime` 在 `vision_only=True` 分支重新引入 `finish` 响应特例，现有单测无法捕捉。
- 建议：对 `test_runtime_uniform_finish_preserves_raw_reply_on_step_record` 按 `@pytest.mark.parametrize("vision_only", [False, True])` 参数化（并可补测 `reply=""` 且 `thought=""` 时回退 `"完成"`），并在 `test_vision_only_requires_exact_title_in_explicit_reply` 的 `missing-reply` 场景核对 `RunResult.reply` 仍遵循通用回退语义。

### t048_test_f004 - 属性加载与 `pypinyin` 优先单测可进一步强化边界行为断言

- 严重度：minor
- 锚点：AC-001、AC-002
- 位置：`tests/unit/test_adb_common.py:17-28`、`tests/unit/test_chinese_input.py:130-142`
- 问题：`test_load_properties_is_single_shared_implementation` 仅验证函数对象 `is` 相同及直调 `agent_runtime_common.load_properties(tmp_path)`，未端到端通过 `hid_client.bridge_config()` 与 `agent_runtime_model.workbuddy_config(tmp_path)` 读同一临时属性文件；`test_lookup_pinyin_prefers_pypinyin_over_builtin_map` 的 `fake_pypinyin.lazy_pinyin` 忽略了入参检查，未校验传入了 `char == "测"` 与 `style == fake_pypinyin.Style.NORMAL`，也未覆盖经由 `ChineseInputRouter.dispatch(..., strategy="ime_pinyin")` 的整条调用链。
- 建议：在 `test_load_properties_is_single_shared_implementation` 中分别调用 `hid_client.bridge_config()`（配合 `monkeypatch.setattr(hid_client, "ROOT", tmp_path)`）和 `agent_runtime_model.workbuddy_config(tmp_path)` 验证真实消费行为；在 `test_lookup_pinyin_prefers_pypinyin_over_builtin_map` 中记录并断言 `lazy_pinyin` 收到的 `(char, style)` 参数，并可补测 `ChineseInputRouter` 在 `pypinyin` 可用时以库结果为准。

## 结论

- 改测方向复核：无。`tests/unit/test_agent_runtime.py` 与 `tests/unit/test_e2e_regression.py` 仅调整了符合 AC-001 的模块导入路径，未删除或弱化任何既有断言；`tests/unit/test_chinese_input.py` 仅追加 2 条新测试；全量危险模式扫描未命中恒真断言、删改断言、弱化断言、`.skip`/`.only` 或不当 mock。
- 本轮新发现：4 条（important 2 条、minor 2 条）。
- 未进表的提示：独立复跑 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（466 passed）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）全部通过；未跟踪交付文件检查（`git status --short`）干净。
- 总体判断：存在 2 条未解决的 important 级测试与覆盖阻断项（AC-001 的 `test_e2e_agent.py` 兼容导入残留、AC-002 的确定性测试及公共 ADB 像素/按键/观察路径测试缺失），本轮判 FAIL。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。`scripts/agent_runtime.py` 已移除重导出且 `load_properties` 归并到 `scripts/agent_runtime_common.py`，但 `tests/unit/test_e2e_agent.py:15-25` 仍通过 `e2e_agent` 导入 `clamp_int`、`normalize_decision`、`package_allowed`、`describe`、`element_signature` 等模型/观察/执行 API，且 `tests/unit/test_adb_common.py` 未覆盖此残留。
- AC-002：TICK-VOID，re_verified。`tests/unit/test_chinese_input.py:130-161` 已真实验证 `pypinyin` 优先与缺失回退，但确定性测试 `tests/e2e/test_testapp.py` 未归并至 `AdbBase` 像素输入且在 `tests/unit/test_adb_common.py` 中零覆盖，同时 `tap_pixel`/`swipe_pixel`/`keyevent` 与 `e2e_agent.Adb` 公开观察/输入路径在离线单测中缺乏验证。
- AC-003：TICK-VALID，re_verified。独立复跑 `tests/unit/test_adb_common.py` 与 `tests/unit/test_e2e_regression.py`（全量 466 项单测通过），已验证 `RuntimeConfig` 移除 `finish_reply_only`、通用运行时保留 `StepRecord.reply` 原始空值与 `RunResult.reply` 回退语义，且纯视觉显式 `reply` 校验留在 `tests/e2e/run_regression.py` 回归层。

coverage = 3 / 3

verdict: FAIL

## Round 2 (2026-12-03T16:42:23+08:00)

- target：`git diff 71076f5f18883f9ba67fe3555bda8f01b3c0263c`
- round：2
- reviewed_at：2026-12-03T16:42:23+08:00

reviewed_scope: 8534c8af2133d4ce

### Findings

无新发现。

### 结论

- 前轮 finding 复核：
    - `t048_test_f001`（important）：已消除。`tests/unit/test_e2e_agent.py:13-25,774,780,807,909,1065` 已改为直接从 `agent_runtime_action`、`agent_runtime_common`、`agent_runtime_model`、`agent_runtime_observation` 导入对应 API，`tests/e2e/test_testapp.py:14-15` 已从 `agent_runtime_common` 导入 `TEST_APP`，`tests/e2e/e2e_agent.py` 已删除 9 个未使用的兼容转发导入；`tests/unit/test_adb_common.py:55-79`（`test_agent_runtime_and_e2e_agent_do_not_reexport_split_module_symbols`）已同时断言 `agent_runtime` 与 `e2e_agent` 不再保留兼容转发导出。
    - `t048_test_f002`（important）：已消除。`tests/e2e/test_testapp.py` 全部 11 处手写 `input tap` / `input swipe` 已迁移至 `AdbBase.tap_pixel` / `swipe_pixel`（全仓 `tests/e2e/` 与 `scripts/` 仅 `tests/e2e/adb_common.py:85,88,91,94` 保留底层 ADB 输入命令拼装），`tests/unit/test_device_regression_assertions.py:12` 的 `DeviceUi` 已继承 `adb_common.AdbBase` 在不弱化旧断言的前提下全量复用公共像素输入；`tests/unit/test_adb_common.py:111-169`（`test_e2e_mock_bridge_and_testapp_share_adb_common_layer`）已覆盖 `e2e_agent.Adb`、`mock_hid_bridge.Adb`、`test_testapp.Ui` 三方公共观察与输入路径（公开 `current_package`、`input_text`、`type_text`、`input_ascii_text`、`tap_pixel`、`swipe_pixel`、`keyevent` 与 `Ui.tap_node`/`long_press`/`swipe_node`），并以字面命令断言广播协议与 `input tap`/`swipe`/`keyevent`/`text` 输出。
    - `t048_test_f003`（minor）：已消除。`tests/unit/test_adb_common.py:82-108` 已按 `@pytest.mark.parametrize("vision_only", [False, True])` 参数化验证双分支的统一 `finish` 回退语义与 `StepRecord.reply` 原始字段保留；`tests/unit/test_e2e_regression.py:231-233` 已在 `missing-reply` 用例中断言 `summary["results"][0]["reply"] == finish["thought"]`。
    - `t048_test_f004`（minor）：已消除。`tests/unit/test_adb_common.py:44-52` 已端到端调用 `hid_client.bridge_config()` 与 `agent_runtime_model.workbuddy_config(tmp_path)` 验证同一属性文件读取；`tests/unit/test_chinese_input.py:213-246` 已记录并断言 `lazy_pinyin` 入参 `("测", "normal")`，验证 `pypinyin` 返回非 ASCII 时不回退 `COMMON_PINYIN_MAP`（`"试"` 在 `COMMON_PINYIN_MAP` 中且返回 `None`，覆盖 Round 1 `t048_code_f004` 修复），并端到端覆盖 `ChineseInputRouter.dispatch("测")` 走 `ime_pinyin` 路径。
- 改测方向复核：无。`tests/unit/test_e2e_agent.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_regression.py` 仅调整符合 AC-001 的导入路径并补充断言，`tests/unit/test_device_regression_assertions.py` 仅让替身继承 `adb_common.AdbBase` 未删改任何既有断言，`tests/unit/test_chinese_input.py` 与 `tests/unit/test_adb_common.py` 均为新增验证；全量危险模式扫描未命中恒真断言、删改/弱化断言、`.skip`/`.only` 或不当 mock（经核查 `tests/unit/test_e2e_regression.py:231` 的条件判断针对静态参数输入 `finish`，对 `missing-reply` 用例必然执行且不削弱其余参数断言）。
- 本轮新发现：0 条
- 未进表的提示：
    - 独立复跑 `python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（467 passed）与 `pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）全部通过；`git status --short` 无未跟踪交付文件。
    - 可选覆盖扩展（非阻断）：`tests/unit/test_e2e_regression.py:231-233` 未来可简化为无条件断言 `summary["results"][0]["reply"] == (finish.get("reply") or finish.get("thought"))`；`tests/unit/test_adb_common.py` 后续也可顺手补测 `MockBridge` 的 `homescreen`/`back` 命令分发及 `AdbBase.run` 非零退出码的 `error_cls` 包装。
- 总体判断：Round 1 全部 4 条测试 finding 及代码修复对应回归测试均已真实修复并独立验证通过，本轮无新 finding 且全部 AC 复验有效，判 PASS。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立核查 `tests/unit/test_adb_common.py:18-79`、`tests/unit/test_e2e_agent.py:13-25`、`tests/unit/test_agent_runtime.py:6-8`、`tests/unit/test_e2e_regression.py:9-12` 并复跑 `pytest tests/unit -q`（467 passed），已真实验证 `load_properties` 为 `agent_runtime_common` 单一实现且经由 `hid_client.bridge_config()` 与 `agent_runtime_model.workbuddy_config()` 消费，`agent_runtime` 与 `e2e_agent` 不再兼容导出拆分模块符号，测试均从各自归属模块直接导入。
- AC-002：TICK-VALID，re_verified。独立核查 `tests/unit/test_chinese_input.py:213-265`、`tests/unit/test_adb_common.py:111-169`、`tests/unit/test_device_regression_assertions.py:12`、`tests/unit/test_sharing_start.py:15-27` 及全仓 ADB 输入命令扫描并复跑全量单测，已真实验证 `lookup_pinyin` 与 `ChineseInputRouter` 以可用 `pypinyin` 为唯一权威并在缺库时回退内置字表，且 `e2e_agent.Adb`、`mock_hid_bridge.Adb`、`test_testapp.Ui` 三方均归并到 `adb_common.AdbBase` 公共观察与输入层并由离线单测字面断言覆盖。
- AC-003：TICK-VALID，re_verified。独立核查 `tests/unit/test_adb_common.py:79-108` 与 `tests/unit/test_e2e_regression.py:217-234` 并复跑全量单测，已真实验证 `RuntimeConfig` 无 `finish_reply_only`、`AgentRuntime` 在 `vision_only=False/True` 下保持统一 `finish` 回复回退语义并保留 `StepRecord.reply` 原始值，纯视觉显式 `reply` 判定留在 `tests/e2e/run_regression.py` 回归层。

coverage = 3 / 3

verdict: PASS
