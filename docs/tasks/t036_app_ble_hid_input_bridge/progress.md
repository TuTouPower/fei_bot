---
tid: "t036"
slug: "app_ble_hid_input_bridge"
title: "Android App BLE 桥接、相对鼠标校准与通用中文输入"
status: "done"
branch: "t036_app_ble_hid_input_bridge"
worktree: ""
review_level: "full"
review_limit: "5"
verify_limit: "5"
diff_anchor: "302e291e725b8edacd03cee2139cdbadd425a9d0"
spec_source_sha: "302e291e725b8edacd03cee2139cdbadd425a9d0"
depends_on: ""
conflicts_with: ""
note: "路线3脱离Mac改造：App直连ESP32执行与全App中文输入"
---

# Task 进展

front matter 只经 `task.py` 修改；reviewer 只写对应 `review_*.md`。

## 实施笔记

执行期记录关键步骤、决策、验证、阻塞和用户批准的新轮次上限。

创建期不预测实施步骤。只记有追溯价值的内容；无事项时写“无”。

- 2026-12-02T22:10:00+08:00：启动前 `t036.depends_on=t033` 被 active attempt 硬阻断；经用户单独授权移除该调度边并单独提交（`302e291`）。App 侧按 t033 公布的 GATT 指令语义实现，固件 UUID 集中在 `BleControlGatt`，t033 收尾后只需对齐常量。
- 2026-12-02T22:10:00+08:00：用户硬约束——魅族 20 与 ESP32 板被其他会话占用，本 task 只做离线部分；`[deploy] AC-004` 不上真机，登记 `p036` 待设备空闲补验。两项真机未知契约改写为不依赖真机事实的设计结论并归口 p036，严格 preflight PASS。
- 2026-12-02T22:22:00+08:00：抽出纯 JVM 内核（协议编码/鉴权队列、双模执行器、三层文本路由）与 Android 边界适配器（GATT 传输、无障碍节点写、剪贴板瞬态页）；TDD 先红后绿，新增 27 条 JVM 单测。
- 2026-12-02T22:30:00+08:00：完整 `test_cmd` 通过（Python 362 passed、Android 构建/lint、模板契约 393 passed / 1 skipped）；真机黑盒按硬约束未跑，登记 p036。
- 2026-12-02T22:44:00+08:00 ~ 22:56:00+08:00：full review 五轮。Round 1 发现 f001（断连回调未接线，important）与 f002~f004（minor）；Round 2 修 f001~f004 后引入 f005（静态回调覆盖）、f006（节点未回收）；Round 3 改为 requestId 注册表后引入 f007（全局剪贴板单槽位）；Round 4 改为 PasteSequence 串行后引入 f008（剪贴板段与 HID 段顺序）；Round 5 将粘贴改为同步边界并删除 PasteSequence，全部 8 条 finding 消除，code/test 双轴 PASS。每轮都按「撤回全部打勾 → 修复 → 重跑门禁 → 重新打勾 → 下一轮复审」执行。
- 2026-12-02T22:56:00+08:00：最终复审 `reviewed_scope=1c4e88df544a6509`，code/test PASS；AC-001~003 `TICK-VALID/re_verified`，AC-004 `TICK-VALID/trust_prior`（勾选仅表示离线交付完成，真机复验归 p036）。

## Review 处置

每个结构化 finding 一行。`已修` 表示本 task 已修复；`遗留` 必须指向 `pNNN` 或 follow-up tid；`撤回` 必须写清理由。critical/important 未解决时不得 PASS。

### Round 1 (2026-12-02T22:43:59+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t036_code_f001|important|已修|断连回调未接到客户端，空闲断连重连不发 reset；新增 BleBridgeSession 接线并补状态迁移用例|src/app/src/main/java/com/aifei/agent/bridge/ble_bridge_session.kt:20；src/app/src/test/java/com/aifei/agent/bridge/BleHidClientTest.kt:110|
|t036_code_f002|minor|已修|Ctrl+V 早于瞬态页关闭；改由页关闭回调触发并提供聚焦点击钩子|src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:67|
|t036_code_f003|minor|已修|BLE 扫描无停止；补 stopScan、命中即停与 10 秒超时|src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt:73|
|t036_code_f004|minor|已修|无障碍节点未回收；取用后 recycle|src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:23|

### Round 2 (2026-12-02T22:48:35+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t036_code_f005|important|已修|静态 onClosed 回调在多段粘贴时被覆盖；改为按 requestId 索引的一次性回调注册表|src/app/src/main/java/com/aifei/agent/input/paste_callback_registry.kt:1|
|t036_code_f006|minor|已修|非可编辑分支的节点未回收|src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:46|

### Round 3 (2026-12-02T22:51:28+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t036_code_f007|important|已修|剪贴板为全局单槽位，两段写入先于任一 Ctrl+V；改为同步粘贴边界，单段完成后才返回|src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:77|

### Round 4 (2026-12-02T22:52:53+08:00)

|finding_id|severity|status|rationale|fix_ref|
|---|---|---|---|---|
|t036_code_f008|important|已修|ASCII 段早于前段中文粘贴下发；粘贴改为同步完成后路由再推进，并补全局顺序用例|src/app/src/main/java/com/aifei/agent/input/android_text_sinks.kt:77；src/app/src/test/java/com/aifei/agent/input/TextRouterTest.kt:84|

### Round 5 (2026-12-02T22:55:18+08:00)

Round 5 零 finding；code/test 双轴 PASS。

## 收尾报告

### 验收与验证

- task：[`task.md`](task.md)
- 结果：全部满足（离线范围）；`[deploy] AC-004` 的勾选仅表示离线实现交付完成，真机复验按用户硬约束登记 `p036` 待补
- 测试：`python3 -m py_compile scripts/*.py tests/e2e/*.py` 通过；`pytest tests/unit -q` 362 passed；`:app:testDebugUnitTest` 18 套件 77 例（新增 27 例）全通过，`:testapp:testDebugUnitTest`、`assembleDebug`、`lintDebug`、`pytest .repo_template/tests -q -m contract` 393 passed / 1 skipped 均通过；`git diff --check` 通过
- 黑盒：`docs/blueprint/testing.md` 的确定性设备回归与新增「BLE 桥接与中文输入真机验收」需魅族 20 + ESP32 且设备解锁，设备被其他会话占用，按用户硬约束未执行；AC-004 与两项真机未知契约补验登记 `p036`，离线侧以 JVM 单测覆盖指令编码、鉴权/队列/断连复位、双模分发、相对步进与校准上限、三层路由及其全局时序
- review：Round 1~5 独立 code/test 双轴审查，最终 code/test 均 PASS（累计 8 条 finding 全部已修，`reviewed_scope` `1c4e88df544a6509`）；AC-001/002/003 为 `TICK-VALID/re_verified`，AC-004 为 `TICK-VALID/trust_prior`
- AC 判定：见 `task.md` 行内打勾

### 结果摘要

- 交付 App 侧 BLE GATT 执行桥：设备发现/绑定记忆、GATT 写入与通知回复、有上限重传、断连回调驱动客户端复位重连、`hello` 鉴权、编号指令与待发队列上限、急停 `reset` 全键释放。
- 交付双模统一执行器：按 `status.mode` 分发 `usb_abs` / `ble_rel`，绝对模式线性映射坐标，相对模式归零、分段步进、可选纠偏与步数/偏差硬上限，异常一律释放按键。
- 交付三层中文输入路由：ASCII 走 HID、原生控件节点 `ACTION_SET_TEXT`、WebView/自绘框走瞬态焦点页写剪贴板 + 物理 `Ctrl+V`；粘贴改为同步边界保证多段文本与 HID 段的全局顺序，不申请手势权限。
- 遗留：`p036`——AC-004 真机插线/拔线定位、拖动与中文上屏补验，以及指针可见性/加速曲线、瞬态粘贴焦点恢复两项真机契约。

### 长期文档闭环

- `docs/blueprint/architecture.md`：新增 App BLE 执行桥分层、双模坐标换算与三层输入路由。
- `docs/blueprint/domain.md`：更新执行器/中文输入策略术语、手机角色与边界。
- `docs/blueprint/testing.md`：新增「BLE 桥接与中文输入真机验收」节，明确设备占用时登记 pending 并离线侧覆盖。
- specs_index: not_applicable: `task.md` 关联 spec 为无，无长期 spec 变更。

## 真机补验记录（2026-12-02）

- 最新 App/测试 App 已安装；确定性设备回归 11/11 通过，表单/画板/WebView 等页面可操作；手机保留 `AI Fei Bluetooth HID` 配对记录。
- 未完成：USB 绝对与 BLE 相对落点对比需物理插拔 OTG；BLE 连接与 GATT 控制通道未建立；中文上屏三路路由、指针加速曲线与瞬态页补点属人工/硬件观察项，无法远程执行。AC-004 继续挂 `p036`，不销账。

## 真机补验记录（2026-12-03）

- `90bdcad` 恢复魅族 20 App 直连 ESP32 的 GATT 控制。`ble_rel` 连续 10 次 `home` 成功，`type BLE-OK` 经真实 HID 键盘写入测试 App 表单。`python3 tests/e2e/test_testapp.py` 11/11 通过。插拔与两模式指针定位、中文路由、截图和焦点契约仍挂 `p036`。
