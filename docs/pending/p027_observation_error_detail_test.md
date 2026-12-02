---
pid: "p027"
slug: "observation_error_detail_test"
status: "closed"
resolution: "resolved"
reason: "在 test_runtime_blocks_when_observer_observation_fails 增加底层错误文本断言，验证 blocked_reason 保留 ui_state() 异常详情；pytest tests/unit/test_agent_runtime.py 27 passed"
fix_ref: "fix/pending_001_027_028"
---
# p027 补观察失败错误详情断言

- 来源：t009 遗留（review t009_test_f005）
- 现象：`test_runtime_blocks_when_observer_observation_fails` 只断言 `blocked_reason` 含「无法复核界面状态」前缀，未断言底层 `ui_state()` 异常文本被保留；若 `_read_ui_state` 丢掉 `{error}` 详情，测试仍通过。
- 影响：仅测试覆盖，运行时行为当前正确（`scripts/agent_runtime.py` 的 `StaleObservationError(f"无法复核界面状态：{error}")` 保留详情）。
- 根因：断言精度不足，未覆盖异常链文本。
- 测试缺口：补一行断言，验证 `blocked_reason` 包含底层错误文本（如「dumpsys 读取失败」）。
- 线索：`tests/unit/test_agent_runtime.py` 的 `test_runtime_blocks_when_observer_observation_fails`。
- 处理：fix/pending_001_027_028；resolution=resolved；reason=在 test_runtime_blocks_when_observer_observation_fails 增加底层错误文本断言，验证 blocked_reason 保留 ui_state() 异常详情；pytest tests/unit/test_agent_runtime.py 27 passed
