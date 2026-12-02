# Task review t020（reviewer_focus: 测试）

- task：`t020_advanced_list_filtered_state`
- spec：`docs/tasks/t020_advanced_list_filtered_state/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:42:03+08:00

reviewed_scope: 51c989dd10ebb718

## Findings

无。

## 结论

- 改测方向复核：无。新增 4 条均有行为断言，红灯 XML 的 4 条失败分别落在可见勾选、重筛文案、跨行排序和隐藏行顺序断言。
- 本轮新发现：0 条。
- 未进表的提示：排序测试通过生产拖动回调调用的 adapter 方法复验顺序。触屏手势识别留给设备验证。
- 总体判断：核对测试不存在恒真断言、关键 mock、条件跳过和阈值放宽。独立重跑 `:testapp:testDebugUnitTest --offline --rerun-tasks`，4 项通过。
- 系统性 follow-up：Android JVM 单测纳入日常门禁的话题已登记 t025。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 `AdvancedListTest` 的两条排序测试，生产 adapter 多位置移动后保留重筛和清筛顺序，交错隐藏行的相对顺序及位置均符合预期。
- AC-002：TICK-VALID，re_verified。重跑 `AdvancedListTest` 的两条 Activity 测试，真实按钮和行点击处理器验证隐藏勾选保留、可见项全选与取消、手动勾选、重筛及空结果文案。

coverage = 2 / 2

verdict: PASS

## Round 2 (2026-12-02T12:44:53+08:00)

reviewed_scope: 67e40d2dc2df49d8

### 结论

- 前轮测试审阅无 finding。代码审阅发现的 `t020_code_f001` 已增加回归。新增用例过滤后删除靠后的同名行，勾选并删除另一同名行，再移动剩余条目和清空筛选。红测在生产 `move` 中触发越界异常，修复后断言完整顺序。
- 改测方向复核：仅新增同名行用例，前轮 4 项覆盖及断言保留。
- 本轮新发现：0 条。独立重跑 `:testapp:testDebugUnitTest --offline --rerun-tasks`，5 项通过。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。重跑 3 项排序回归，包含多位置移动、重筛与清筛后的隐藏行顺序，以及删除同名行后移动并清筛的完整列表。
- AC-002：TICK-VALID，re_verified。重跑两项 Activity 回归，核对真实行点击及按钮点击后的勾选、隐藏项保留、手动勾选和重筛文案。

coverage = 2 / 2

verdict: PASS
