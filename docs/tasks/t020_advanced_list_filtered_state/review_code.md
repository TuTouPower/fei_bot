# Task review t020（reviewer_focus: 代码）

- task：`t020_advanced_list_filtered_state`
- spec：`docs/tasks/t020_advanced_list_filtered_state/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:41:59+08:00

reviewed_scope: 51c989dd10ebb718

## Findings

### t020_code_f001 - 删除同名条目后拖动可崩溃

- 严重度：important
- 锚点：AC-001。部分合法列表操作会使后续拖动失败。
- 位置：`src/testapp/src/main/java/com/aifei/testapp/AdvancedListAdapter.kt:84`、`src/testapp/src/main/java/com/aifei/testapp/AdvancedListAdapter.kt:104`
- 问题：从初始 30 行下拉刷新，新增「刷新条目 31」到「刷新条目 35」。删任意原始行后再刷新，新增第二条「刷新条目 35」。在两条均未勾选时删除靠后的同名行，`visible.removeAt` 删靠后实例，`all.remove(row)` 按值相等删靠前实例。勾选可见列表中余下的同名行再将其删除，`all` 中未勾选的另一实例无法被按值移除。当前列表直接拖动两条其他行时，新增循环比可见列表多迭代一次，访问 `visible[visible.size]` 并抛出越界异常。
- 建议：移除与可见行同一引用的全量行，使两份列表维护相同的行对象。用同名行删除后拖动与重筛覆盖该路径。

## 结论

- 本轮新发现：1 条
- 未进表的提示：无。审阅覆盖安全、正确性、契约、性能、维护性、健壮性与规格一致性。
- 总体判断：同名行操作后会破坏拖动依赖的列表不变量。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VOID，re_verified。追踪刷新、删除与拖动的数据流，确认新增排序循环在两份列表数量分叉时越界。
- AC-002：TICK-VALID，re_verified。按钮点击与文案均读取可见项的完整勾选状态，筛选与手动勾选触发同一状态更新回调。

coverage = 2 / 2

verdict: FAIL

## Round 2 (2026-12-02T12:44:28+08:00)

reviewed_scope: 67e40d2dc2df49d8

### 结论

- 前轮 finding 复核：`t020_code_f001` 已消除。两份列表均按可见条目的引用删除同一实例，同名条目的勾选状态或值相等情况不会影响删除目标。复核新增回归路径，修复前的测试结果记录了排序循环越界。
- 本轮新发现：0 条
- 未进表的提示：无。复核覆盖安全、正确性、契约、性能、维护性、健壮性与规格一致性。
- 总体判断：同名行删除后仍维持可见列表与匹配项的一一对应，最终实现满足两条验收标准。
- 系统性 follow-up：无

### AC 复验方式

- AC-001：TICK-VALID，re_verified。核对按引用删除、按匹配位置回写与筛选使用同一判定，确认同名条目删除后拖动仍可回写完整顺序，隐藏条目保持原位置。
- AC-002：TICK-VALID，re_verified。按钮操作和文案共用可见全选判定，手动勾选与筛选触发同一更新回调，空结果显示「全选」。

coverage = 2 / 2

verdict: PASS
