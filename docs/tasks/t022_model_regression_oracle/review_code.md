# Task review t022（reviewer_focus: 代码）

- task：`t022_model_regression_oracle`
- spec：`docs/tasks/t022_model_regression_oracle/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:45:22+08:00

reviewed_scope: 83b33d5a246bb463

## Findings

### t022_code_f001 - 纯视觉标题汇报可在答案错误或缺失时通过

- 严重度：important
- 锚点：AC-002，纯视觉回归须核对返回结果。
- 位置：`tests/e2e/run_regression.py:138`、`scripts/agent_runtime.py:825`
- 问题：用离线设备经真实回归入口打开列表、返回首页并结束。显式汇报「我看到的标题是表单页，不是列表页」时，错误答案因包含预期子串而通过。省略 reply、仅在 thought 写「列表页已查看」也通过，因为运行时用于显示的兜底被当成实际汇报。
- 建议：在纯视觉场景明确要求 finish.reply 仅包含所见标题，用实际 reply 校验标题值。补充否定标题及空 reply 的失败用例。

## 结论

- 本轮新发现：1 条。
- 已扫描规格、正确性、安全、接口、性能资源、维护性、健壮性与文档。原有动作边界和纯视觉模型入参未变。
- 规模提示：`scripts/agent_runtime.py` 976 行、`tests/e2e/e2e_agent.py` 677 行。本次增量集中于观察回调和终态复查。第二处的 `execute_goal` 与第一处的 `AgentRuntime.step` 已有多分支。
- 总体判断：排序里程碑和设备证据有效，标题汇报验收存在假绿。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立运行 `pytest tests/unit/test_e2e_regression.py tests/unit/test_agent_runtime.py tests/unit/test_e2e_agent.py -q` 得 89 项通过，核对零动作与缺里程碑时返回失败。
- AC-002：TICK-VOID，re_verified。页面、表单和纯视觉提示路径符合要求，但通过离线入口复现了纯视觉回复明确否定正确标题或未填写 reply 仍被判通过。

coverage = 2 / 2

verdict: FAIL

## Round 2 (2026-12-02T12:49:08+08:00)

reviewed_scope: a38c99ec11aaebfd

## 结论

- 前轮 finding 复核：`t022_code_f001` 已修。纯视觉预设只接受明确提交的标题，实际 `reply` 与设备页面证据中的标题精确比较。用离线设备重跑首轮两个复现，否定标题及空 `reply` 均返回 `oracle_failed`，明确汇报正确标题通过。
- 本轮新发现：0 条。
- 普通编排仍按原配置处理空 `reply`。复核确认页面证据在本地使用，纯视觉模型仍接收截图与已有上下文。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立重跑离线回归与编排相关共 94 项测试，零动作和缺失中间证据的场景均判失败。
- AC-002：TICK-VALID，re_verified。复核有序页面、原始表单文本、结束后首页重读及纯视觉提示，独立探针确认只有明确汇报正确标题且设备证据齐全时通过。

coverage = 2 / 2

verdict: PASS
