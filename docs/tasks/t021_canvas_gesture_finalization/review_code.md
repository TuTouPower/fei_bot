# Task review t021（reviewer_focus: 代码）

- task：`t021_canvas_gesture_finalization`
- spec：`docs/tasks/t021_canvas_gesture_finalization/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:44:39+08:00

reviewed_scope: 0202c7cd7d0a561a

## Findings

### t021_code_f001 - 轻点后立刻水平拖动会丢失笔画

- 严重度：important
- 锚点：AC-002。正常单指水平拖动应提交一条有效笔画。
- 位置：`src/testapp/src/main/java/com/aifei/testapp/TestCanvasView.kt:47`、`src/testapp/src/main/java/com/aifei/testapp/TestCanvasView.kt:101`。
- 问题：在 (40, 40) 轻点，约 76 ms 后在同点按下，水平拖至 (160, 40) 再抬手。核对本地 Android API 32 framework 实现，第二次按下已进入双击分支，后续移动和抬手只发出 `onDoubleTapEvent`，不会触发唯一创建路径的 `onScroll`。水平移动也不增加 `ScaleGestureDetector` 快速缩放所需的纵向跨度。当前代码会保留「双击 / 笔画：0」，原实现会保存这次水平拖画。
- 建议：补测这条输入序列，允许双击候选在出现足够的单指绘制位移后转为绘制，并继续优先处理已识别的缩放。

## 结论

- 本轮新发现：1 条。
- 未进表的提示：`onTouchEvent` 按控制流近似圈复杂度为 12，可在处理手势竞争时收敛状态分支。
- 总体判断：取消、独立点击与长按的提交条件成立，轻点后的真实拖画回归阻断合并。
- 已核对安全、正确性、公开契约、资源使用、可维护性、异常收尾与文档契约。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。手势探测器将独立单击、双击和长按交给各自回调，取消分支清除预览且不会写入笔画集合。
- AC-002：TICK-VOID，re_verified。Android 双击候选会截获从同点立即开始的水平拖动，导致抬手时没有可提交的路径。

coverage = 2/2

verdict: FAIL

## Round 2 (2026-12-02T12:47:41+08:00)

reviewed_scope: e0adb5d924f2ea14

### 结论

- 前轮 finding 复核：`t021_code_f001` 已消除。`TestCanvasView.kt:42` 在第二次触摸移动超过系统阈值时创建路径。`TestCanvasView.kt:105` 在处理绘制移动和抬手前优先处理缩放。横向用例显示一条有效笔画，竖向快速缩放用例确认保留缩放反馈且笔画为零。
- 本轮新发现：0 条。
- 未进表的提示：`onTouchEvent` 圈复杂度约为 10。取消、缩放与新触摸共用一次状态清理逻辑。
- 总体判断：两项 AC 均有完整实现。已复核实际源码、用例输入与断言，以及 Robolectric XML 中 8 项通过的记录。
- 已核对安全、正确性、公开契约、资源使用、可维护性、异常收尾与文档契约。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。单击和长按走各自反馈路径，双击候选仅在抬手时确认，取消清理预览且不写入笔画集合。
- AC-002：TICK-VALID，re_verified。普通拖画和轻点后横向拖画均在抬手时提交一次，清空和撤销更新笔画计数，快速缩放及多指切换丢弃预览并保留缩放反馈。

coverage = 2/2

verdict: PASS
