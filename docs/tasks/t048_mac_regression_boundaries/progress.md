---
tid: "t048"
slug: "mac_regression_boundaries"
title: "归一 Mac 配置、测试设备和回归边界"
status: "done"
branch: "t048_mac_regression_boundaries"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "71076f5f18883f9ba67fe3555bda8f01b3c0263c"
spec_source_sha: "7d3eea4682cc1cda3778884fd89d2f8a0bde40dd"
depends_on: "t047"
conflicts_with: ""
note: "来源全仓开发铁律审阅，问题 61,62,73–75,79,84"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 配置与模块边界（编号 61、84）：将 `load_properties()` 唯一实现收敛至 `scripts/agent_runtime_common.py`，由 `scripts/agent_runtime_model.py`、`scripts/hid_client.py` 与 `tests/e2e/e2e_agent.py` 复用；`scripts/agent_runtime.py` 移除全部旧模块兼容转发（内部改用私有模块别名并仅暴露 `AgentRuntime`/`RuntimeConfig`/`StepRecord`/`RunResult`/`build_parser`/`main`）；`tests/e2e/e2e_agent.py`、`tests/e2e/run_regression.py`、`tests/unit/test_agent_runtime.py`、`tests/unit/test_e2e_regression.py` 与 `docs/blueprint/architecture.md` 全部改为从归属模块直接导入。
- 中文拼音与共享 ADB 层（编号 62、73–75）：`scripts/chinese_input.py::lookup_pinyin()` 改为优先调用 `pypinyin.lazy_pinyin` 作为权威来源，仅在 `ImportError` 或无 ASCII 输出时回退 `COMMON_PINYIN_MAP`；新增共享模块 `tests/e2e/adb_common.py`（统一 `AdbBase` 子进程与像素手势封装、`parse_foreground_package()` 前台包名解析及 `build_testapp_set_text_command()` 广播协议），`tests/e2e/e2e_agent.py` 与 `tests/e2e/mock_hid_bridge.py` 继承复用（`tests/e2e/test_testapp.py` 经 `e2e_agent.Adb` 共享同一实现）。
- 纯视觉回归边界（编号 79）：移除 `RuntimeConfig.finish_reply_only`、`AgentRuntime.step()` 的场景特例分支及 `e2e_agent.execute_goal(..., finish_reply_only=...)` 透传；通用运行时对 `finish`/`ask_user` 保持统一回复语义，并在 `StepRecord.reply` 保留模型原始 `reply` 字段，由回归评估层 `tests/e2e/run_regression.py::_explicit_finish_reply` / `_oracle_failure` 独立判定纯视觉显式回复要求。
- 旧测试处置：本任务无旧契约测试被删除或改写预期，全部既有单测原样保留并通过；新增 `tests/unit/test_adb_common.py` 与 `tests/unit/test_chinese_input.py` 拼音优先级单测覆盖全部 7 项需求。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-03T16:31:16+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t048_code_f001|important|已修|移除 `tests/e2e/e2e_agent.py` 中 9 个未使用的旧模块兼容转发导入，`tests/e2e/test_testapp.py` 与 `tests/unit/test_e2e_agent.py` 全部改为从归属模块直接导入|`tests/e2e/e2e_agent.py:22`, `tests/e2e/test_testapp.py:13`, `tests/unit/test_e2e_agent.py:12`|
|t048_code_f002|important|已修|将 `tests/e2e/test_testapp.py` 全部 11 处 `input tap/swipe`、`e2e_agent.py` 的 `input tap`/`input text` 及 `mock_hid_bridge.py` 的 `input text` 统一归并到 `adb_common.AdbBase`|`tests/e2e/adb_common.py:82`, `tests/e2e/test_testapp.py:114`, `tests/e2e/e2e_agent.py:255`, `tests/e2e/mock_hid_bridge.py:55`|
|t048_code_f003|minor|已修|移除 `e2e_agent.py` 无用 `shutil` 导入与冗余 `_parse_focus`/`current_package` 重写，并移除 `mock_hid_bridge.py` 零调用 `command()` 方法|`tests/e2e/e2e_agent.py:1`, `tests/e2e/mock_hid_bridge.py:17`|
|t048_code_f004|minor|已修|`scripts/chinese_input.py::lookup_pinyin` 将 `COMMON_PINYIN_MAP` 回退移入 `except ImportError:` 内，确保 `pypinyin` 可用时为唯一权威来源|`scripts/chinese_input.py:182`|
|t048_test_f001|important|已修|`tests/unit/test_e2e_agent.py` 全部直接从归属模块导入，`tests/unit/test_adb_common.py` 新增 `e2e_agent` 去兼容转发断言|`tests/unit/test_e2e_agent.py:12`, `tests/unit/test_adb_common.py:66`|
|t048_test_f002|important|已修|`tests/unit/test_adb_common.py` 覆盖 `AdbBase` 全部公共方法、`e2e_agent.Adb.current_package/input_text` 字面广播契约及 `test_testapp.Ui` 像素手势，`test_device_regression_assertions.py` 的 `DeviceUi` 继承 `AdbBase`|`tests/unit/test_adb_common.py:109`, `tests/unit/test_device_regression_assertions.py:12`|
|t048_test_f003|minor|已修|`test_runtime_uniform_finish_preserves_raw_reply_on_step_record` 按 `vision_only in (False, True)` 参数化，并在 `test_e2e_regression.py` 核验 `RunResult.reply` 统一回退语义|`tests/unit/test_adb_common.py:82`, `tests/unit/test_e2e_regression.py:231`|
|t048_test_f004|minor|已修|补充 `bridge_config`/`workbuddy_config` 端到端属性读取测试及 `pypinyin` 入参、无回退和 `ChineseInputRouter` 整链路测试|`tests/unit/test_adb_common.py:18`, `tests/unit/test_chinese_input.py:130`|

### Round 2 (2026-12-03T16:43:32+08:00)

Round 2 零 finding（代码复审 PASS、测试复审 PASS，`reviewed_scope: 8534c8af2133d4ce`，3/3 `TICK-VALID`）。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py`、`pytest tests/unit -q`（467 passed）、`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain`（全绿）、`pytest .repo_template/tests -q -m contract`（393 passed, 1 skipped）、`git diff --check` 无输出。
- 黑盒：当前真机锁屏不可交互，按 `docs/blueprint/testing.md` 设备不可用分支完成全量软件门禁与 `pytest tests/unit/test_e2e_regression.py -q`（包含在 467 passed 中）。
- review：Round 1 发现（代码 4 条、测试 4 条）已全部根因修复并重验；Round 2 双轴独立复审（[`review_code.md`](review_code.md)、[`review_test.md`](review_test.md)）均 PASS（零 finding，`reviewed_scope: 8534c8af2133d4ce`，3/3 `TICK-VALID`）。
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 完成全仓开发铁律审阅第 61,62,73–75,79,84 项（共 7 项）根因修复，收敛 Mac 配置解析、拼音库优先级、E2E/模拟桥公共 ADB 层、模块直接导入与纯视觉回归判定边界。

### 长期文档闭环

- specs_index: not_applicable: 本任务工作范围限于 Mac 开发回归工具与模块边界重构，不修改长期产品规格 docs/specs/standalone_voice_assistant.md。
