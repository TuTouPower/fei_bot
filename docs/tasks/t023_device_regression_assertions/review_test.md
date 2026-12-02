# Task review t023（reviewer_focus: 测试）

- task：`t023_device_regression_assertions`
- spec：`docs/tasks/t023_device_regression_assertions/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:45:09+08:00

reviewed_scope: 75dbd289c793b328

## Findings

### t023_test_f001 - 音频播放出错仍能产生验收所需完成状态

- 严重度：important
- 锚点：AC-001。异步错误可伪装成真实播放完成。
- 位置：`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:57`、`tests/e2e/test_testapp.py:375`、`tests/unit/test_device_regression_assertions.py:100`
- 问题：当前音频播放器只设置完成回调。Android 在异步错误未被错误监听器处理时也会调用完成回调，因此播放失败可显示「音频播放完成」并满足测试断言。离线夹具仅模拟完成和「音频播放中」，没有失败分支。[Android MediaPlayer.OnErrorListener](https://developer.android.com/reference/android/media/MediaPlayer.OnErrorListener)
- 建议：为播放失败发布独立状态并消费错误回调，使完成断言只能接受正常完成。增加离线错误状态验证。

## 结论

- 改测方向复核：原有点击后状态断言升级为播放完成，画廊和弹窗的可选路径升级为必经验证。未发现迁就实现修改预期、跳过或 mock 回归逻辑。
- 本轮新发现：1 条。
- 未进表的提示：独立运行离线回归 9 项通过。测试从 ADB 控件树及动作边界驱动实际 Suite，使用断言消息定位负向失败。基线的媒体断言与新夹具时序不同，媒体红灯数量不直接代表各退化均已在旧版独立隔离复现。
- 总体判断：音频完成标签还不能区分失败和实际播放完成。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。离线验证覆盖缺失、假标签和未换页，但 Android 错误路径能提供同样的音频完成标签。
- AC-002：TICK-VALID，re_verified。检查全部注册用例和首页入口断言，README 与测试蓝图均准确限定相机和普通列表为入口可见。

coverage = 2 / 2

verdict: FAIL

## Round 2 (2026-12-02T13:05:11+08:00)

reviewed_scope: b4d1305de23b7236

### 前轮 finding 复核

- `t023_test_f001`（important，音频错误可冒充正常完成）：已消除。视频与音频播放器都注册错误监听并返回 `true`，错误时发布「视频播放失败」/「音频播放失败」且释放并清空失效音频实例；完成回调只接受当前实例（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:35`、`:61`-`:71`）。用例侧 `wait_media_status` 同帧优先取失败标签并立即抛错（`tests/e2e/test_testapp.py:362`），离线新增 `video_play_error` / `audio_play_error` 两例（`tests/unit/test_device_regression_assertions.py:139`）。独立复跑 12 项通过；把被测实现换回锚点版本后同一批用例 11/12 失败，说明这批用例不是恒真假绿。真机错误路径仍只有代码证据（设备锁屏）。

### Findings

#### t023_test_f002 - 长期文档仍宣称确定性回归逐项覆盖 11 类能力

- 严重度：important
- 锚点：AC-002。覆盖说明与用例实际验证范围不符。
- 位置：`docs/blueprint/domain.md:18`、`docs/handoff.md:14`
- 问题：`README.md:105` 与 `docs/blueprint/testing.md:39` 已改为「相机和普通列表只检查首页入口可见」，但 `docs/blueprint/domain.md:18` 仍写「`tests/e2e/test_testapp.py` 逐项验证测试 App 的 11 类页面能力」，`docs/handoff.md:14` 仍写「确定性回归（`tests/e2e/test_testapp.py`）：11 类页面能力，魅族 20 解锁后全部通过」。核对 `tests/e2e/test_testapp.py` 的 `TESTS` 注册（`:201`-`:427`）确认没有相机页拍照用例，也没有普通列表滚动用例，两者只剩首页入口断言（`tests/e2e/test_testapp.py:204`）。domain.md 是 blueprint「当前长期真相」，handoff.md 声明「只维护当前有效上下文」，两处仍会让读者以为拍照与列表滚动已被确定性回归覆盖；p019 记录的失败模式正是「长期文档的逐项覆盖承诺超出脚本断言」。交接记录那句「全部通过」本轮也没有真机证据支撑。
- 建议：把这两行改成与本 task 一致的限定表述（相机、普通列表仅首页入口；网页、媒体、画廊的实际断言范围），并去掉未经本轮验证的「全部通过」；若 handoff.md 由项目级流程维护，至少同步更正覆盖描述。

### 结论

- 前轮 finding 复核：`t023_test_f001` 已消除（见上）。
- 改测方向复核：无迁就实现改预期。既有断言只被加强：网页弹窗从可选分支改为必需并补关闭后校验；媒体从点击处理器标签改为「播放完成 / 播放失败」双等待；画廊从可选滑动改为必须换到第 2 页。删除的 `wm size` 读取在锚点版本里只给未使用的 `self.width/height` 赋值（`git show 660bb1f:tests/e2e/test_testapp.py` 仅在 `:40`-`:44`），不构成覆盖丢失。
- 本轮新发现：1 条。
- 未进表的提示：真机黑盒未执行（设备锁屏），AC-001 的真机侧（ViewPager2 的 `content-desc` 是否出现在控件树、`scroll_to` 是否真的触发滚动、失败标签是否可见）只有代码级证据。`Ui.scroll_to` 先用 `find(text)` 判断目标是否已在控件树，若设备控件树返回裁剪外节点，回滚不会发生，随后 `tap_node` 会点到屏幕外坐标，此风险未复现。`VideoView`/`MediaPlayer` 错误路径没有 Kotlin 自动化测试，只能靠真机或代码审查。离线替身的画廊节点类名仍是 `androidx.viewpager.widget.ViewPager`（真机为 ViewPager2），当前按 `content-desc` 定位，只影响替身保真度。
- 复验命令：`pytest tests/unit/test_device_regression_assertions.py -q` → 12 passed；`pytest tests/unit -q` → 261 passed；`python3 -m py_compile tests/e2e/test_testapp.py` → 通过；以 `git show 660bb1f:tests/e2e/test_testapp.py` 替换被测模块后运行同一批离线用例 → 11 failed / 1 passed；review scope 指纹重算 → 与本轮 `reviewed_scope` 一致。
- 总体判断：用例本身可信且能区分旧实现，但长期文档仍有超出实际验证范围的覆盖承诺，AC-002 不成立。
- 系统性 follow-up：无（与 p019 同源，属本 task 未改完的部分，不另开 task）。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。离线 9 条缺失控件/未换页/预写标签用例、2 条正常行为用例、1 条可见视口用例全部通过，换回锚点实现后 11/12 失败；代码侧视频与音频错误回调抑制完成标签，画廊页码取自 `currentItem` 并在 idle 更新（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:96`-`:99`、`:109`）。
- AC-002：TICK-VOID，re_verified。README 与 `docs/blueprint/testing.md` 已与实际范围一致，但 `docs/blueprint/domain.md:18`、`docs/handoff.md:14` 仍宣称确定性回归逐项覆盖 11 类能力（含相机与列表），与 `tests/e2e/test_testapp.py` 的 `TESTS` 实际范围不符。

coverage = 2 / 2

verdict: FAIL

## Round 3 (2026-12-02T13:19:44+08:00)

reviewed_scope: 5755f7866c80b61c

### 前轮 finding 复核

- `t023_test_f002`（important，长期文档仍宣称 11 类能力逐项覆盖）：已消除。`docs/blueprint/domain.md:18` 与 `docs/handoff.md:14` 已改为「网页弹窗、媒体播放完成、画廊换页、高级列表操作与首页入口可见性；相机与普通列表只检查首页入口可见」，并删掉未经本轮验证的「全部通过」；`README.md:105`、`docs/blueprint/testing.md:39` 与这两处表述一致。核对 `tests/e2e/test_testapp.py:201-205`，相机与普通列表只有 `打开相机页`、`打开列表页` 等入口断言，注册用例中确无拍照与普通列表滚动，文档与实际范围相符。
- `t023_test_f001`（Round 1，音频错误可冒充正常完成）：保持已修，未回退。视频与音频错误监听仍返回 true 并发布失败标签，音频出错时清空并释放失效实例（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:35-38`、`:61-72`）。

### Findings

#### t023_test_f003 - 派审后未记录地改写了离线用例调用骨架，`Suite.run` 失去离线覆盖

- 严重度：minor
- 锚点：无 AC 违反；测试基础设施与过程缺陷：`Suite.run` 的分派与失败聚合不再被任何离线用例触达。
- 位置：`tests/unit/test_device_regression_assertions.py:129-139`
- 问题：本轮 review 会话开始时 `git diff --stat` 显示该文件 174 行，现为 187 行；Round 2 报告引用的 `:139` 对应旧版 `video_play_error` 参数行，当前 `:139` 是 `run_selected` 的 `return []`。文件 mtime `13:08:29` 晚于 review 提示词生成（`13:06:57`）与 Round 2 报告（`13:05:11`），`progress.md` 的 Round 3 记录只写「同步文档、重跑离线用例 12 项」，未提这次改写。新 helper 用 `regression.TESTS` 自行分派并只捕获 `AssertionError`，绕开生产 `Suite.run`（`tests/e2e/test_testapp.py:186-198`）：此前三条用例都经 `Suite.run(selection)` 运行，现在 `Suite.run` 的选择与失败聚合没有任何单测触达。改写方向本身是加强（`assert len(cases) == 1` 阻止选择无匹配时 `run` 返回空列表造成恒真通过），未改任何断言的预期值，不构成迁就实现。
- 建议：在 `progress.md` 记录本次骨架改写的归因；保留至少一条经 `Suite.run` 运行并断言失败聚合的用例，或在 t024 修复 `--only` 汇总时一并补上 `Suite.run` 的离线覆盖。

### 结论

- 前轮 finding 复核：`t023_test_f002` 已消除；`t023_test_f001` 保持已修。
- 改测方向复核：无迁就实现改预期。原有断言只被加强：网页弹窗从可选分支改为必需并校验关闭后状态；媒体从点击处理器标签改为「完成 / 失败」双等待；画廊从可选的只滑动改为必须出现第 2 页。删除的 `wm size` 读取在锚点版本只给未使用的 `self.width/height` 赋值，不构成覆盖丢失。
- 本轮新发现：1 条（minor）。
- 未进表的提示：真机黑盒未执行（设备锁屏），`content-desc` 是否进入控件树、WebView 按钮与 JS 弹窗节点、`Ui.scroll_to` 遇裁剪外节点的行为只有代码证据；若控件树返回屏外节点，`tap_node` 可能点到屏外坐标，后果是误败而非假绿。离线替身画廊节点类名仍是 `androidx.viewpager.widget.ViewPager`（真机为 ViewPager2），只影响替身保真度。`DeviceUi.shell_text` 的 `wm size` 分支在读取删除后已是死代码（`tests/unit/test_device_regression_assertions.py:24-28`）。`视频已暂停`/`音频已暂停` 仍是点击处理器标签，不证明真暂停，但 AC-001 依赖的是完成/失败等待，与锚点语义一致。派审提示词注入指纹 `64307e51` 与当前 `5755f786` 不同：`task.md` 重新打勾（`13:10:12`）与上述单测骨架改写都发生在提示词生成之后，本报告按当前工作区重算指纹。
- 总体判断：f002 已消除，两条 AC 均有可独立复跑的离线证据，本轮未引入断言弱化；仅 1 条非阻断的骨架改写归因缺失。
- 系统性 follow-up：`Suite.run` 的 `--only` 无匹配汇总缺口已有 `t024_device_regression_empty_filter`，不重复开 task。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复跑 12 项离线用例全过，换回锚点 `tests/e2e/test_testapp.py` 后 11/12 失败。用例覆盖网页弹窗按钮/弹窗结果缺失、弹窗未关闭、画廊缺失、滑后不换页、视频音频预写标签与播放失败；完成标签只由播放器完成回调产生，错误回调发布失败并返回 true（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:34-38`、`:61-72`），画廊页码取自 `currentItem` 并在 idle 发布（`:96-100`、`:109-112`）。
- AC-002：TICK-VALID，re_verified。逐条比对 `README.md:105`、`docs/blueprint/testing.md:39`、`docs/blueprint/domain.md:18`、`docs/handoff.md:14` 与 `tests/e2e/test_testapp.py:201-205` 及 `TESTS` 注册：相机与普通列表只有首页入口断言，无拍照与列表滚动用例，四处文档一致限定去掉未验证的「全部通过」。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T13:25:40+08:00)

reviewed_scope: 693b21b10094568f

### 前轮 finding 复核

- `t023_test_f003`（minor，离线用例绕开 `Suite.run`）：已消除。`tests/unit/test_device_regression_assertions.py:130-137` 现在先用 `inspect.signature(suite.run).parameters` 判断接口形态，再调用 `suite.run(cases)`（合并 t024 后）或 `suite.run(selection)`（当前分支），两条路径都委托生产 `Suite.run` 的分派与失败聚合，不再由测试本地复制。`progress.md` 的 Round 3 处置表已记录归因。
- `t023_test_f002`（Round 2）与 `t023_test_f001`（Round 1）：保持已消除 / 已修，本轮 diff 未回退。

### Findings

本轮无新 finding。

### 结论

- 前轮 finding 复核：`t023_test_f003` 已消除；`t023_test_f001`、`t023_test_f002` 保持关闭。
- 改测方向复核：无迁就实现改预期。本轮唯一测试改动是让既有用例重新走生产 `Suite.run`，断言值、用例数与选择条件均未变；`assert len(cases) == 1` 保留，选择无匹配时仍会立即失败。
- 本轮新发现：0 条。
- 未进表的提示：真机黑盒未执行（设备锁屏），`content-desc` 是否进入控件树、WebView 按钮与 JS 弹窗节点、`Ui.scroll_to` 遇裁剪外节点的行为仍只有代码证据，后果是误败而非假绿。`inspect.signature` 兼容分支在 t023 合入含 t024 的 main 后，`run(only)` 支路成为死代码，可在合并后删除。`DeviceUi.shell_text` 的 `wm size` 分支仍是死代码（`tests/unit/test_device_regression_assertions.py:25-29`）。`视频已暂停`/`音频已暂停` 仍是点击处理器标签，不证明真暂停；AC-001 证据依赖完成/失败等待。
- 总体判断：f003 已真实消除，两条 AC 的离线证据在分支形态与合并 t024 后的形态下都可独立复验，本轮未引入弱化或假绿。
- 系统性 follow-up：无新增；t024 已在 main 合入，其 `run(cases)` 形态已由本 task 用例覆盖。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。独立复跑 12 项离线用例全过；模拟 t024 的 `run(cases)` 接口 12 项全过；把 `Suite.run` 替换为抛异常后 12 项全败，证明用例确实经过生产分派；换回锚点实现 11/12 失败。完成标签只由播放器完成回调产生，错误回调发布失败并返回 true（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:34-38`、`:61-72`），画廊页码取自 `currentItem` 并在 idle 发布（`:96-100`、`:109-112`）。
- AC-002：TICK-VALID，re_verified。`README.md:105`、`docs/blueprint/testing.md:39`、`docs/blueprint/domain.md:18`、`docs/handoff.md:14` 与 `tests/e2e/test_testapp.py:201-205` 及 `TESTS` 注册逐条吻合：相机与普通列表只有首页入口断言，无拍照与列表滚动用例，四处文档一致限定。

coverage = 2 / 2

verdict: PASS
