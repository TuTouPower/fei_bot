# Task review t021（reviewer_focus: 测试）

- task：`t021_canvas_gesture_finalization`
- spec：`docs/tasks/t021_canvas_gesture_finalization/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:44:53+08:00

reviewed_scope: 0202c7cd7d0a561a

## Findings

### t021_test_f001 - 单击后立即起笔的真实拖动未覆盖

- 严重度：important
- 锚点：AC-002。双击识别窗口内，单击后立即从同一点横向拖动，抬手仍显示双击且笔画为零。
- 位置：`src/testapp/src/test/java/com/aifei/testapp/canvas_gesture_test.kt:58`、`src/testapp/src/test/java/com/aifei/testapp/canvas_gesture_test.kt:94`、`src/testapp/src/main/java/com/aifei/testapp/TestCanvasView.kt:47`
- 问题：双击用例第二次触摸没有移动，绘制用例从单独的触摸开始。可按现有双击用例首个单击，等待 60 ms，再从 `(40, 40)` 按下并横向移到 `(140, 40)` 后抬手。用测试 SDK 32 的 `GestureDetector` 字节码核对，第二次按下时锁定双击，随后移动仅走 `onDoubleTapEvent` 并跳过 `onScroll`。横移不会触发按 Y 轴间距计算的单指快速缩放。当前实现因此不会初始化笔画，既有绘制测试无法揭露该回归。
- 建议：添加该组合序列，断言抬手显示画线且笔画数为一，并修复双击候选对真实拖动的拦截。

## 结论

- 改测方向复核：无。新增用例使用生产 Activity、触摸分发、按钮处理及原生画布渲染，未改动既有断言。
- 本轮新发现：1 条。
- 未进表的提示：无。危险模式扫描未发现规避断言、跳过或模拟被测逻辑。缩放正则验证反馈格式与精确的零笔画计数，随后以精确匹配验证抬手后的反馈。
- 总体判断：离线重跑 `:testapp:testDebugUnitTest --tests com.aifei.testapp.CanvasGestureTest --offline`，现有 6 个用例通过。AC-002 存在可定位的缺测回归。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。点击轻微移动、连续双击、长按后移动及取消预览用例通过生产触摸分发，验证反馈与笔画数。
- AC-002：TICK-VOID，re_verified。既有普通绘制、撤销、清空与多指序列通过，SDK 控制流证实单击后在双击窗口内横向绘制会丢失笔画。

coverage = 2 / 2

verdict: FAIL

## Round 2 (2026-12-02T12:47:54+08:00)

reviewed_scope: e0adb5d924f2ea14

- 前轮 finding 复核：`t021_test_f001` 已消除。用例 `horizontal drag immediately after a tap still draws a stroke` 在同一点完成单击、76 ms 后开始第二次触摸、水平移动再抬手，精确断言「画线」与一条笔画。实现对双击候选中超出触摸阈值的移动初始化笔画，复审重跑验证该序列通过。「纵向快速缩放」配对用例核实同一触摸窗口内纵向拖动仍保留缩放提示和零笔画。
- 改测方向复核：无。抽取缩放反馈断言保留原匹配规则及后续精确断言。新增用例执行真实触摸分发并核对界面反馈和计数。
- 本轮新发现：0 条。危险模式复扫未发现规避交互、弱化断言或跳过。
- 总体判断：离线重跑 `:testapp:testDebugUnitTest --tests com.aifei.testapp.CanvasGestureTest --offline`，8 个用例全部通过，无跳过。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。点击轻微移动、双击抬手、长按后移动与取消预览用例独立复跑通过，核对实际提示与笔画数。
- AC-002：TICK-VALID，re_verified。独立复跑确认普通绘制实际渲染并仅在抬手时计一笔，撤销与清空计数正确，多指切换和纵向快速缩放保留缩放反馈，单击后横向拖动正常计一笔。

coverage = 2 / 2

verdict: PASS
