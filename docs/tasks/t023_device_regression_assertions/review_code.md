# Task review t023（reviewer_focus: 代码）

- task：`t023_device_regression_assertions`
- spec：`docs/tasks/t023_device_regression_assertions/task.md`
- diff_anchor：`660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- target：`git diff 660bb1fca37d35af0d376fc8b437ccc80ed95dfe`
- round：1
- reviewed_at：2026-12-02T12:46:20+08:00

reviewed_scope: 75dbd289c793b328

## Findings

### t023_code_f001 - 音频异步错误可冒充正常播放完成

- 严重度：important
- 锚点：AC-001。播放失败与正常完成共用验收信号。
- 位置：`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:54`、`tests/e2e/test_testapp.py:372`
- 问题：音频播放器只注册完成回调。Android 会在异步错误未处理时仍调用完成监听器，导致解码失败也发布「音频播放完成」。断言随之放行，后续暂停和停止可继续产生预写状态。VideoView 默认错误弹窗需要点击确认才调用完成回调，当前视频完成等待期间没有该点击。[Android MediaPlayer.OnErrorListener](https://developer.android.com/reference/android/media/MediaPlayer.OnErrorListener)
- 建议：消费音频错误回调，发布明确失败状态并释放失效实例，让正常完成回调独占成功标签。

### t023_code_f002 - 覆盖分辨率时纵向手势可能完全落在屏幕外

- 严重度：important
- 锚点：行为缺陷。媒体控件可见性取决于新滚动路径，屏幕覆盖分辨率生效时可能错误报告缺失。
- 位置：`tests/e2e/test_testapp.py:40`、`tests/e2e/test_testapp.py:156`
- 问题：`wm size` 同时返回物理 1200×1600 和实际覆盖 600×1000 时，首个匹配使纵向手势从 (600, 1200) 起步，超出实际触控范围。离线替身使用相同可用媒体和画廊控件，忽略越界手势后会报「播放音频」超时。
- 建议：按当前界面可见的 ScrollView 控件坐标生成纵向手势，或选择生效分辨率并处理显示方向。

## 结论

- 本轮新发现：2 条。
- 未进表的提示：独立运行 9 项离线用例通过。ViewPager2 在外部 idle 回调前更新当前页，画廊断言读取该页码。已检查代码安全、接口边界、资源、维护性、健壮性和文档一致性。
- 总体判断：音频完成信号与有效滚动坐标仍需修复。
- 系统性 follow-up：无。

### AC 复验方式

- AC-001：TICK-VOID，re_verified。网页缺失与画廊不换页可判败，音频失败可生成完成标签，实际分辨率下的滚动还存在可复现的误败。
- AC-002：TICK-VALID，re_verified。核对首页入口和全部注册场景后，README 与测试蓝图对相机及普通列表的确定性覆盖说明吻合。

coverage = 2 / 2

verdict: FAIL

## Round 2 (2026-12-02T12:50:05+08:00)

reviewed_scope: b4d1305de23b7236

- `t023_code_f001` 已消除。视频和音频错误回调均返回 `true` 并发布失败状态，音频清空并释放错误实例。完成回调只接收当前播放器实例，Python 同时等待成功或失败状态并对失败立即判败。见 `src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:33`、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:58`、`tests/e2e/test_testapp.py:362`。
- `t023_code_f002` 已消除。纵向手势从当前 ScrollView 的可见边界计算，控制台物理分辨率不再参与坐标计算。独立复验 1200×1600 物理分辨率与 600×1000 生效分辨率的替身场景，完整媒体用例通过。见 `tests/e2e/test_testapp.py:151`。
- 本轮新发现：0 条。独立运行定向离线用例 12 项全部通过。已复核最终改动的安全、正确性、契约、资源、维护性、健壮性及文档一致性。手机锁屏，本轮从离线用例和实现代码复验。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。检查缺失控件和弹窗关闭判败路径、闲置后发布的 ViewPager2 当前页、播放器完成与错误回调，复跑缺失、未换页、预写标签和播放失败的离线用例。
- AC-002：TICK-VALID，re_verified。核对确定性用例注册与首页断言，README 和测试蓝图均将普通列表与相机限定为入口可见，模型驱动示例独立说明。

coverage = 2 / 2

verdict: PASS

## Round 3 (2026-12-02T13:26:11+08:00)

reviewed_scope: 693b21b10094568f

- `t023_code_f001` 已消除。重读最终实现：视频错误监听先于 `setVideoURI` 注册并返回 `true` 抑制系统弹窗，音频错误回调清空并释放当前实例，完成回调按 `audio === player` 只接受当前播放器。见 `src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:33`、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:61`、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:64`、`tests/e2e/test_testapp.py:362`。
- `t023_code_f002` 已消除。`Ui.__init__` 不再读取 `wm size`，`scroll_to` 用当前 `ScrollView` 的可见边界生成纵向手势，画廊横滑坐标取自画廊控件自身 bounds。见 `tests/e2e/test_testapp.py:151`、`tests/e2e/test_testapp.py:392`。
- Round 2 后交付变化为文档与 spec：`docs/blueprint/domain.md:18`、`docs/handoff.md:14` 改成「网页弹窗、媒体播放完成、画廊换页、高级列表操作与首页入口可见性；相机与普通列表只检查首页入口可见」，并删除未经本轮验证的「全部通过」。`README.md:105`、`docs/blueprint/testing.md:39` 表述与之一致，逐条核对注册用例（`tests/e2e/test_testapp.py:201`-`tests/e2e/test_testapp.py:427`）后确认脚本确无拍照与普通列表滚动用例，只有首页入口断言（`tests/e2e/test_testapp.py:204`），文档与实际范围相符。
- 本轮审阅期间离线用例文件被再次修订，已按最终工作区内容复核：`run_selected` 改为按 `Suite.run` 签名分派（`tests/unit/test_device_regression_assertions.py:130`），当前分支走 `run(only)`，合并 t024 后走 `run(cases)`；用最终内容复跑离线 12 项与 `pytest tests/unit` 261 项均通过。

### 本轮新发现

无新增 finding。

### 未进表的提示

- 文件行数：`tests/e2e/test_testapp.py` 453 行（测试阈值 600）、`tests/unit/test_device_regression_assertions.py` 185 行、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt` 150 行，均未超阈值，不出 finding。
- 圈复杂度：`test_media`、`scroll_to`、`wait_media_status` 为线性流程，CC 均低于 10，不提示。
- 测试层观察（交 test 轴，不进表）：`DeviceUi.shell_text` 的 `wm size` 分支已无调用方，`test_media_regression_scrolls_inside_the_visible_viewport` 传的 `override_size=True` 实际不再改变替身行为；该用例的「覆盖分辨率」语义弱于命名，viewport 断言仍由替身 swipe 边界检查兜底。
- 验证证据边界：手机锁屏，本轮无真机黑盒。画廊断言依赖 `ViewPager2` 的 `contentDescription` 进入控件树，已用 `viewpager2:1.1.0` 字节码确认 `PageAwareAccessibilityProvider.onInitialize` 把自身 `importantForAccessibility` 设为 YES（`androidx.viewpager.widget.ViewPager` 为无障碍类名），但未做真机 dump 复核。
- 本地复验：`pytest tests/unit -q` 261 passed；定向离线用例 12 passed；`py_compile` 通过；`:testapp:assembleDebug`、`:testapp:lintDebug` BUILD SUCCESSFUL；`md_format --changed --check` 一致。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。网页按钮 `tap(..., timeout=3)` 缺失即抛 `AssertionError`（`tests/e2e/test_testapp.py:340`），确认后校验弹窗消息消失（`tests/e2e/test_testapp.py:349`）；画廊缺失由 `scroll_to` 抛错（`tests/e2e/test_testapp.py:169`），换页断言读 `currentItem` 驱动的第 2 页标签（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:98`、`tests/e2e/test_testapp.py:397`）；媒体只接受完成/失败回调发布的状态（`tests/e2e/test_testapp.py:362`、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:62`），预写「播放中」标签不再作为成功信号。离线 12 项覆盖缺失按钮、卡住弹窗、缺画廊、不换页、仅标签与播放错误。
- AC-002：TICK-VALID，re_verified。`README.md:105`、`docs/blueprint/testing.md:39`、`docs/blueprint/domain.md:18`、`docs/handoff.md:14` 均限定相机与普通列表只做首页入口可见性；`tests/e2e/test_testapp.py:204` 只断言 `打开列表页`、`打开相机页` 等入口，注册用例中无拍照、图片回显或普通列表滚动，文档与用例实际范围一致。

coverage = 2 / 2

verdict: PASS

## Round 4 (2026-12-02T13:30:00+08:00)

reviewed_scope: 693b21b10094568f

### 前轮 finding 复核

- `t023_code_f001`（important，音频异步错误可冒充正常完成）：未回退。视频错误监听仍先于 `setVideoURI` 注册并返回 `true`（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:35`-`:38`），音频错误回调清空并释放当前实例（`:64`-`:71`），完成回调按 `audio === player` 只接受当前播放器（`:61`-`:63`）；Python 侧仍对失败标签立即判败（`tests/e2e/test_testapp.py:362`-`:367`）。
- `t023_code_f002`（important，覆盖分辨率下纵向手势越界）：未回退。`Ui.__init__` 仍不读取 `wm size`（`tests/e2e/test_testapp.py:37`-`:39`），`scroll_to` 用当前 `ScrollView` 的可见 bounds 生成手势（`:151`-`:169`），画廊横滑坐标取自画廊控件自身 bounds（`:392`-`:396`）。
- Round 3 测试轴指出的 `Suite.run` 覆盖缺口（test 轴编号，不在本轴重复）已由本轮改动处理：`run_selected` 改为委托生产 `Suite.run` 分派，下面单独复核。Round 3 本轴为 0 finding，无其他前轮项。
- Round 3 后交付变化：`tests/unit/test_device_regression_assertions.py` 增加 `inspect` 导入并重写 `run_selected`（`:130`-`:137`），`task.md` 撤回后重新打勾，`progress.md` 补记归因（流程文件，不入指纹）。本轮按当前工作区重算指纹 `693b21b10094568f`（Round 3 的 `5755f7866c80b61c` 对应未打勾的中间态）。

### 本轮骨架改动复核

- 当前分支形态：`Suite.run(self, only=None)` 仍按名称筛选（`tests/e2e/test_testapp.py:186`-`:198`）。`run_selected` 先用 `inspect.signature(suite.run).parameters` 判断，参数中无 `cases` 时调用 `suite.run(selection)`，即生产 `Suite.run` 的真实路径（`tests/unit/test_device_regression_assertions.py:135`-`:137`）。定向 12 项离线用例全过。
- 合并 t024 后的形态：main 已合入 `Suite.run(self, cases)`（同一 `start`/`function`/`except Exception` 聚合骨架）。把该形态注入模块后签名探测走 `suite.run(cases)` 分支，12 项离线用例同样全过，说明探测分支与 t024 的接口边界一致。
- 确实经过生产分派：将 `Suite.run` 替换为抛异常桩后，`run_selected` 立即失败，证明用例不再由本地复制的循环分派；失败聚合也来自 `Suite.run`，拒绝类用例仍断言 `len(failures) == 1` 且错误消息命中（`tests/unit/test_device_regression_assertions.py:157`-`:161`）。
- 残余风险（非阻断）：t023 合入含 t024 的 main 后，`run(only)` 支路成为死代码，可在合并后删除；`inspect.signature` 是过渡兼容层，若未来 `Suite.run` 改名参数会退化为传字符串并响亮失败（不是假绿）；本地仍自行做选择，但 `assert len(cases) == 1` 阻止无匹配时静默通过。

### Findings

本轮无新增 finding。

### 结论

- 前轮 finding 复核：`t023_code_f001`、`t023_code_f002` 均未回退；Round 3 无本轴 finding。
- 本轮新发现：0 条。
- 未进表的提示：
    - 文件行数：`tests/e2e/test_testapp.py` 453 行（测试阈值 600）、`tests/unit/test_device_regression_assertions.py` 185 行、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt` 150 行，均未超阈值。
    - 圈复杂度：`test_media`、`scroll_to`、`wait_media_status`、`run_selected` 均为线性/单分支流程，CC 低于 10。
    - 测试层观察（交 test 轴）：`DeviceUi.shell_text` 的 `wm size` 分支仍无调用方；`test_media_regression_scrolls_inside_the_visible_viewport` 的 `override_size=True` 不再改变替身行为；`视频已暂停`/`音频已暂停` 仍是点击处理器标签，不证明真暂停，AC-001 依赖的完成/失败等待不受影响。
    - 验证证据边界：真机已连接且解锁，但 `uiautomator dump` 间歇返回 137，logcat 为 `UiAutomationService ... already registered`，无法取得可复现黑盒；`ViewPager2` 的 `content-desc` 是否进入控件树仍只有代码级证据。该阻塞属设备环境，不是本 diff 缺陷。
    - 派审提示词注入指纹 `64307e51` 早于 `task.md` 重新打勾与单测骨架改写，本轮按当前工作区重算为 `693b21b10094568f`。
- 总体判断：骨架改动把离线用例重新接回生产 `Suite.run`，两种接口形态下断言值、用例数与选择条件均未变，未引入弱化或假绿；两条 AC 在实现层成立。
- 系统性 follow-up：无新增；t024 已合入 main，其 `run(cases)` 形态已被本 task 用例覆盖。

### AC 复验方式

- AC-001：TICK-VALID，re_verified。网页弹窗按钮缺失时 `tap(..., timeout=3)` 抛 `AssertionError`（`tests/e2e/test_testapp.py:340`），确认后校验消息消失（`:349`）；画廊缺失由 `scroll_to` 抛错（`:169`），换页断言读 `currentItem` 驱动的第 2 页标签（`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:96`-`:100`、`:109`-`:111`、`tests/e2e/test_testapp.py:397`）；媒体只接受完成/失败回调发布的状态（`tests/e2e/test_testapp.py:362`-`:367`、`src/testapp/src/main/java/com/aifei/testapp/TestMediaActivity.kt:61`-`:71`），预写「播放中」不再作为成功信号。独立复跑 12 项离线用例全过，模拟 t024 `run(cases)` 形态 12 项全过，替换 `Suite.run` 为抛异常桩后立即失败，证明用例经过生产分派。
- AC-002：TICK-VALID，re_verified。`README.md:105`、`docs/blueprint/testing.md:39`、`docs/blueprint/domain.md:18`、`docs/handoff.md:14` 与 `tests/e2e/test_testapp.py:201`-`:205` 及 `TESTS` 注册逐条吻合：相机与普通列表只有首页入口断言，注册用例中无拍照、图片回显与普通列表滚动，四处文档一致限定。

coverage = 2 / 2

verdict: PASS
