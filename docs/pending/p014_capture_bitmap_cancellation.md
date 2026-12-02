---
pid: "p014"
slug: "capture_bitmap_cancellation"
status: "closed"
resolution: "transferred"
reason: "已由 t018 修复合入 main（task done），转办闭环"
fix_ref: "t018"
---
# p014 截图协程取消时可能漏回收 Bitmap

- 来源：codex_review_fei_bot.txt（F018）
- 现象：停止共享或截图超时时，已创建的软件 Bitmap 可能没有交给共享循环，因而错过显式 recycle。
- 影响：反复超时或启停时 native 内存压力可能增加，实际影响待用设备或资源计数验证。
- 根因：captureBitmap 在复制前判断 isActive，之后计算指纹并用 resume(captured) 交接资源，未定义取消时释放。外层 withTimeoutOrNull 也可能在内部已取得结果、调用方尚未取得结果时超时。循环的 finally 只覆盖调用方已收到的对象。[协程资源交接](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/suspend-cancellable-coroutine.html#returning-resources-from-a-suspended-coroutine) [超时契约](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/with-timeout-or-null.html)
- 测试缺口：JVM 单测覆盖纯策略类。补可控调度和资源计数验证，覆盖复制前、复制中、恢复排队和超时结果交接，断言 Bitmap 恰好释放一次。
- 线索：基于实现和协程契约确认取消窗口。见 `.scratch/review_fei_bot/source_checks.md` F018。
- 处理：t018；resolution=transferred；reason=已由 t018 修复合入 main（task done），转办闭环
