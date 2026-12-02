---
pid: "p003"
slug: "screen_share_launch_consent"
status: "closed"
resolution: "transferred"
reason: "已由 t007 修复合入 main（task done），转办闭环"
fix_ref: "t007"
---
# p003 外部启动取屏 App 可触发自动共享

- 来源：codex_review_fei_bot.txt（F003）
- 现象：取屏 App 已配对且权限就绪时，外部启动能沿自动共享流程开始发送整屏画面，包括用户已主动停止过共享的情况。
- 影响：新共享会话可能缺少用户本次授权，画面仍发往已配对 Mac。冷启动、已运行 Activity 接收新 Intent，以及权限或配对稍后就绪的待启动状态均在范围内。
- 根因：导出的 MainActivity 在 onCreate 与 onNewIntent 共用 handleLaunchIntent。公开 VIEW 分支直接设置 autoSharePending，maybeStartAutoShare 只检查共享状态、服务与配对，最终调用 startSharing。NFC 与 USB 也汇入该逻辑，配件触发条件需一并核对。[Android Intent 契约](https://developer.android.com/guide/components/intents-filters)
- 测试缺口：现有 E2E 模拟配件启动只验证能启动。补 Android 集成验证，断言普通外部入口、停止后的重入与延迟就绪均不会越权开始共享，并覆盖用户确认与受支持配件流程。
- 线索：基于 manifest 和启动调用链验证。见 `.scratch/review_fei_bot/source_checks.md` F003。
- 处理：t007；resolution=transferred；reason=已由 t007 修复合入 main（task done），转办闭环
