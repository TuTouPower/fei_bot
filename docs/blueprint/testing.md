# 测试

本项目是 Android + Python 工具链项目，门禁覆盖 Gradle 构建与 lint、取屏 App JVM 单测、Python 脚本语法、模板契约测试，以及真机能力回归。章节名 `verification_policy` / `verification_notes` / `doctor_cmd` / `test_cmd` / `blackbox_verify` 是机械锚点，不得改名；每个门禁章节只允许一个 bash 代码块。

## verification_policy

project_configured

## verification_notes

固件协议改动还需用 `./src/firmware/build.sh` 构建 ESP32-S3 合一镜像（需 `arduino-cli`），该步在日常 `test_cmd` 外执行。验证范围包括 Android 模块（`:app` 与 `:testapp`）的 Debug 构建、lint 与 JVM 单测、Python 语法和离线单测、HID 固件协议头的 host 端 native 测试（`g++`）以及模板 contract 测试。真机黑盒需要设备解锁和 ADB 授权。设备不可用时执行 `test_cmd`，其中离线设备回归测试用控件树替身检查网页弹窗、媒体播放完成和画廊换页断言。测试 App 的调试广播（`SET_TEXT`、`DUMP_UI`）只在 debug 变体声明并校验进程可调试。`tests/unit/test_testapp_broadcast_access.py` 断言 `main` 与 `release` 源集清单不含任何 receiver、`debug` 源集声明这两个入口；`:testapp:processReleaseMainManifest` 生成合并清单供核对。debug APK 是测试专用产物，同机应用也可向其发广播，不随发布分发。

合一固件默认禁用 Wi-Fi 且不编译实体键盘。首次运行 `./src/firmware/build.sh --download-models` 获取固定版本模型，之后运行 `./src/firmware/build.sh` 验证离线构建及镜像分区。实机 BLE 控制需在本地提供 `HID_TOKEN`。Wi-Fi TCP 调试通道在同一合一镜像上通过显式 `ENABLE_WIFI_DEBUG=1` 启用。刷写已有数据的控制板前须先用 `scripts/firmware_flash.py backup` 与 `verify-backup` 完成全盘备份校验。

`tests/unit/test_firmware_dual_mode.py`、`tests/unit/test_firmware_ble_touch.py` 与 `tests/unit/test_hid_session_firmware.py` 覆盖三路径模式路由（`usb_abs` / `ble_abs` / `ble_rel`）、`ble_mode` 动态切换、BLE 绝对触控报告构造、GATT 越界拒绝、未订阅触控时相对鼠标就绪、按住断连、手势中急停、跨路径点击拒绝及 BLE 配对安全窗超时/主人锁/受控解绑恢复边界；`tests/unit/test_firmware_pairing_window.py` 用可控时钟验证 `PairingWindow`（180s 边界、32 位 `millis()` 回绕、主人回连豁免）与 `PairingResetButton`（20ms 消抖、8s 阈值、录音/人声互斥与释放误触发防护）；`tests/unit/test_firmware_audio.py`、`tests/unit/test_firmware_wake.py` 和 `tests/unit/test_wake_model_package.py` 覆盖音频压缩、分包、VAD、静音、断链清理、模型选择和分区写入。

唤醒自愈真机验收前置：一次性通过 `adb shell pm grant com.aifei.agent android.permission.WRITE_SECURE_SETTINGS` 授权（重装机需重授）。该权限只用于刷新 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 重绑 `AiFeiAccessibilityService`，不授予手势能力。真机用例见「唤醒自愈真机验收」。

端侧 Agent 的 JVM 单测位于 `src/app/src/test/java/com/aifei/agent/agent/`、`src/app/src/test/java/com/aifei/agent/service/` 与 `src/app/src/test/java/com/aifei/agent/ui/`，覆盖本地加密配置与历史清理、第 0 层意图直达、OpenAI 多模态请求与单/多动作解析、按需短边缩图与 Mac 长边编码、有界确定性动作连发与逐步门禁、自适应快等、风险护栏、来电与自身界面防自噬护栏、发送前未上屏/防重发门禁、画面变化上下文回传、硬急停与闭环状态机；全部离线运行。脱离 Mac 的真机全链路验收需要设备空闲与 `t036` 合入，当前登记在 `docs/pending/p037_t038_offline_mac_free_agent_verify.md`，不进 `test_cmd`。

## doctor_cmd

环境前置检查：JDK 17、Android SDK、Python 3.14.7、pytest 与 C++20 编译器（`g++`/`c++`）可用。

```bash
test -n "$JAVA_HOME" && test -x "$JAVA_HOME/bin/javac"
test -n "$ANDROID_HOME" && test -d "$ANDROID_HOME/platforms"
python3 -c 'import sys; sys.exit(0 if sys.version_info >= (3, 14, 7) else "需要 Python 3.14.7+")'
pytest .repo_template/tests --collect-only -q -m contract
command -v md_kx
command -v g++
command -v c++
```

## test_cmd

日常门禁：Python 语法、Python 单测、Android 单测与构建/lint、release 清单合并、模板契约测试。

JVM 单测失败令 Gradle 返回非零并中断后续命令，门禁失败；构建、lint 与其余门禁仍保留在同一入口。

```bash
python3 -m py_compile scripts/*.py tests/e2e/*.py &&
pytest tests/unit -q &&
JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" ./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest :testapp:processReleaseMainManifest assembleDebug lintDebug --console=plain &&
pytest .repo_template/tests -q -m contract
```

## blackbox_verify

确定性设备回归需要解锁的魅族 20 和 ADB 连接。网页用例验证 JS 弹窗内容与关闭。媒体用例等待播放器完成回调，并验证画廊从第 1 页滑到第 2 页。高级列表用例验证搜索、多选、长按和滑动删除。相机与普通列表只检查首页入口可见，拍照、图片回显和普通列表滚动未列入确定性回归。

`test_testapp.py --only <名称片段>` 按用例名称筛选。无匹配时在连接 ADB 前报告错误并以退出码 2 结束。有匹配时汇总选中、执行、通过和失败数量。用例启动失败也计入已执行及失败，有失败时退出码为 1，全部通过时为 0。

`e2e_agent.py run` 的退出码：正常完成为 0；达到最大步数、被安全规则阻断或卡死停止为 1，达到最大步数时 `--summary-json` 仍写出未完成摘要；模型要求用户决定（`ask_user`）为 3。`--max-steps` 只接受正整数，零和负数在启动设备前按参数错误退出。

```bash
adb get-state
python3 tests/e2e/test_testapp.py
```

多步模型回归使用 `python3 tests/e2e/run_regression.py --mode all`。模型显式结束后，汇总按测试 App 活动窗口的控件 ID 和文本核验结果。多页场景须依次观察到首页、列表页、返回首页和包含精确中文值「你好，测试」的表单页，再复查最终首页。纯视觉场景须观察到首页和列表页，结束后复查首页，并要求 `finish.reply` 精确填写观察到的页面标题。验收使用的控件证据仅在本地比对，纯视觉决策仍只接收截图和既有上下文。缺少证据时场景失败，汇总记录原因。

手机锁屏时，`pytest tests/unit/test_e2e_regression.py -q` 可离线验收模型回归判据。测试模拟设备、截图与模型响应，执行真实编排与汇总流程。

## 合一固件真机验收

0. **烧录前置保护（必检）**：若验收板已有配对或唤醒词 NVS 数据，必须先执行 `python3 scripts/firmware_flash.py backup --port <serial> --output local/esp32_backup.bin` 与 `verify-backup`，核对 16 MiB 大小、SHA-256 及 `0x8000` 分区表无误后方可继续；若原分区表 `nvs` 符合 `0x9000/0x5000`，使用 `flash --mode preserve-nvs --backup ...` 保留 NVS；否则确认已验证备份（或确认为空白板并显式声明 `--blank-board`）后再执行 `flash --mode fresh`。异常或需要回退时，执行 `python3 scripts/firmware_flash.py rollback --port <serial> --backup local/esp32_backup.bin`（含 `verify-flash` 核验）。
1. 按前置保护条件烧录单一合一镜像与多套唤醒词模型（当前 13 套），接好 INMP441 与实体按键。关闭手机 Wi-Fi，板子改用独立电源，手机配对并订阅音频通知。
2. 查询 `wake_list`，确认已烧录的模型清单可用。喊默认词录音，切换另一词后重试，重新上电后再查生效词。测试非法词保持原设置。
3. 分别用声学唤醒与按键录音，核对开始帧、连续音频帧、静音结束帧及 WAV 回放清晰度。测试 `m` 屏蔽、`u` 解除和 15 秒看门狗恢复，确认手机外放和通话正常。
4. 在同一 BLE 连接连续录音并移动指针、按键。验证控制会话有效、录音序号连续；录音及按住期间断开蓝牙，确认录音中止且重连后无卡键。通过日志记录切换耗时、内部堆和 PSRAM 剩余空间。
5. 纯鼠标模式与屏幕软键盘共存验收：在魅族 20 清除旧蓝牙配对缓存后重新配对合一纯指针固件，保持蓝牙「输入设备」开关开启，确认 `status.keyboard=false`、`status.path_guard=true`、`type`/`key` 立即返回 `err keyboard disabled`、指针移动/点击/长按/拖动/滚轮及 `back`/`homescreen` 正常，且系统搜索框聚焦时搜狗完整软键盘正常弹出、无「Shift + 空格」外接实体键盘提示条。
6. 蓝牙无线绝对触控探测与落点验收（`t040`）：断开手机 USB 数据线，仅通过蓝牙连接已烧录合一固件的 ESP32-S3，核验 `dumpsys input` 同时枚举外接直驱 `TOUCH_SCREEN`（`INPUT_PROP_DIRECT`，`ABS_MT_SLOT 0..1`）与 `Cursor Input Mapper` 且 `mGlobalConfiguration` 保持 `-keyb/v/h`；通过调试广播触发 `AndroidBleAbsProbe` 与 `PointerExecutor`，确认首轮探测返回 `supported` 并落盘偏好；依次在 `TestInputProbeActivity`（验证三次直点、长按与纯水平滑动均为 `SOURCE_TOUCHSCREEN/TOOL_TYPE_FINGER` 且落点误差 `<= 1 px`、无鼠标箭头）、`TestCanvasActivity`（斜向画线与清空按钮直点）、`TestFormActivity`（直点打开表单与提交）与 `TestWebActivity`（直点网页按钮与滑动）完成验收；随后下发 `ble_mode rel` 验证 `status.mode=ble_rel`、绝对指令被拒且相对 `move` 正常，再切回 `ble_mode abs` 并通过调试广播在 5 秒长按期间触发 `reset`，核验立即抬起且手势回报中断。若在不兼容 ROM 上探测返回不支持，则验证自动切 `ble_mode rel` 并经相对鼠标路径完成同一组点击滑动。

## 唤醒自愈与独立待命按需取屏真机验收

设备占用时本用例不跑，登记 pending，待设备空闲后补验；离线侧以 `:app:testDebugUnitTest` 覆盖 Intent 路由、自愈判定、免电脑独立待命状态机、空闲零截图门控、按需取帧冷却退避与通知停止/急停状态机。

1. `adb shell pm grant com.aifei.agent android.permission.WRITE_SECURE_SETTINGS`，确认无障碍服务已开启并在「端侧 Agent 设置」填好本地多模态模型配置与外设口令（无需导入电脑配对文件，不启动 `screen_receiver.py`）。
2. 将 App 从最近任务划掉或执行 `adb shell am force-stop com.aifei.agent`，贴近 `NTAG215` 标签拉起；`adb shell dumpsys accessibility` 应显示 `AiFeiAccessibilityService` 已绑定，App 自动进入 `StandbyMode.STANDALONE` 并退回后台，通知栏显示「暂停/停止待命」与「急停释放」。
3. 静置独立待命 60 秒，确认 `onDemandCaptures` 保持为 `0`（零周期性截图）；随后发起多步含中文输入的任务，核验外设真实完成应用拉起、点击、免键盘中文上屏与滑动，任务结束或急停后 `onDemandCaptures` 不再增长。
4. 在长按或执行中点按通知栏/设置页「急停释放」，核验在途请求取消且外设 1 秒内收到 `reset` 并中止手势；点按「暂停/停止待命」确认会话释放、前台通知消失。
5. 重复清理后插拔 ESP32 USB 设备（VID `12346`）拉起，核验同样的自愈绑定与后台待命；若 Flyme「强行停止」态屏蔽 USB 广播，按 NFC 主通道回退并记录。

## BLE 桥接与中文输入真机验收

设备占用时本用例不跑，登记 pending（p036），待设备空闲后补验；离线侧以 `:app:testDebugUnitTest` 覆盖协议编码、鉴权与队列上限、断连复位、双模分发、相对步进/校准上限和免实体键盘四级文字输入路由（零 `type`/`Ctrl+V`）。

1. 魅族 20 插线连接 N16R8，`status.mode` 应为 `usb_abs`；在测试 App 表单、画板、WebView 上逐项验证点击、长按、拖动落点。
2. 拔线后手机配对 `AI Fei Bluetooth HID`，`status.mode` 默认 `ble_abs`（支持直驱触控）并可切 `ble_rel`；重复相同用例，核对直驱与归零分段移动落点及步数上限中止行为。
3. 在魅族 20 纯鼠标模式下（搜狗屏幕键盘保持可用且无外接物理键盘提示条），分别在测试 App 原生表单框、WebView 输入框与系统搜索框实测中英文输入与提交（`t044`、`d004`）：原生框优先无障碍直填且不污染剪贴板；直填不可用或走第 2 级时，经 `TransientClipboardActivity` 写剪贴板并交还焦点，软键盘稳定后重读输入框最新坐标并驱动外设长按，经 `AccessibilityService.windows` 定位非活跃浮窗「粘贴」入口并由鼠标点击上屏；提交优先点页面按钮或可见软键盘右下角动作键，未出现菜单或入口时绝不盲点。
4. 模拟 BLE 断开与超时，确认队列被清空、重连后先发 `reset` 释放，急停时 `reset` 优先于待发指令。
5. 观察无障碍截图是否含系统鼠标指针并记录默认速度下的指针加速曲线；记录第三方输入框搜狗软键盘弹出与瞬态页焦点恢复表现，回填 p036。

## 语音交互闭环与日常/测试双模式验收

1. 离线单测（`:app:testDebugUnitTest` 与 `pytest tests/unit/test_ble_gatt_uuid_contract.py tests/unit/test_firmware_wake.py`）覆盖 `AgentScopeMode`（`DAILY` 开放常规包 + 高风险拦截、`DEV_TEST` 拦第三方包）、`FilteredVoiceFeedback` 步骤默认静音/开启播报与关键反馈常播、`SpeechCoordinator` 220ms 尾音保护及中途取消、`VoiceDialogCoordinator` `ask_user` 播报→尾音保护→`'u'`→`'l'` 续听→合并上下文续跑/超时静默退出/语音取消口令急停，以及固件 `VoiceSession::triggerFollowUp`（6000ms 等待窗）与蓝牙语音服务 UUID 契约。
2. 真机联调（魅族 20 + 烧录最新合一固件的 ESP32-S3）：确认设置页默认「日常使用模式」且「执行步骤语音提示」关闭；经 BLE 同连接验证控制服务与语音服务（`e6e2f001`）发现、离线中文 TTS（`com.google.android.tts`）播报问题后等待 220ms 尾音消散并依次写出 `'m'`→`'u'`→`'l'`；接好 INMP441 麦克风后在断电脑独立供电下实测唤醒词发起任务、提问免唤醒直接续答、日常/测试双模式切应用实测及媒体/通话通道并发（与 `p034`/`p035`/`p037` 统一销账）。

## 场景失败与退出语义

多场景回归以单个场景为失败边界：HID `BridgeError`、系统 I/O `OSError`、ADB `subprocess.TimeoutExpired` 与运行时错误都记入该场景的结构化结果，`status=error` 并写可诊断原因；先前场景结果保留，后续独立场景继续执行。

运行被安全门禁或卡死检测终止时，`status` 保留 `blocked_risk` / `blocked_package` / `blocked_stale` / `stopped_stuck`，并保留 `steps_executed`、`stuck_recoveries` 与 `blocked_reason`。

直接运行 `tests/e2e/e2e_agent.py` 遇到同类故障时输出中文原因并以非零码退出，不打印 traceback。多场景汇总中任一场景失败时 `run_regression.py` 退出码为 1。

## Schema / codegen 验证

无 schema、migration 或 codegen。

## 门禁类别清单

|类别|本项目覆盖|
|---|---|
|单元测试|`pytest tests/unit -q` 覆盖坐标换算、鉴权、动作解析与测试 App 清单变体；`./src/gradlew -p src :app:testDebugUnitTest :testapp:testDebugUnitTest` 覆盖取屏 App 的帧节流、重连退避、状态格式化等 JVM 用例（含 Robolectric 场景）与测试 App 行为；`pytest .repo_template/tests -q -m contract` 覆盖模板契约|
|静态检查|`./src/gradlew -p src lintDebug` 与 `python3 -m py_compile`|
|构建|`./src/gradlew -p src assembleDebug`|
|合一固件构建|首次 `./src/firmware/build.sh --download-models`，之后 `./src/firmware/build.sh` 离线打包。需要 `arduino-cli` 和 `esp32:esp32@4.0.0`|
|双模逻辑单测|`pytest tests/unit/test_firmware_dual_mode.py tests/unit/test_firmware_pairing_window.py` 与 `tests/unit/test_hid_session_firmware.py` 用 native probe 验证路径选择、绝对指令门控、GATT 会话鉴权/长度/参数校验、断链/超时/接管释放及 180 秒配对安全窗与 8 秒按键重置状态机|
|语音与唤醒单测|`pytest tests/unit/test_firmware_audio.py tests/unit/test_firmware_wake.py tests/unit/test_wake_model_package.py -q`|
|BLE OTA 升级单测|`pytest tests/unit/test_firmware_ota.py tests/unit/test_ble_gatt_uuid_contract.py -q` 与 `./src/gradlew -p src :app:testDebugUnitTest --tests "*.BleOtaTest" --tests "*.OtaSettingsUiTest"`|
|真机回归|`python3 tests/e2e/test_testapp.py`（确定性回归，覆盖范围见 `blackbox_verify`）与 `python3 tests/e2e/run_regression.py --mode all`（多步长任务/纯视觉，需解锁设备）|

## BLE OTA 无线升级与回滚验收

- 离线单测由 `tests/unit/test_firmware_ota.py` 覆盖镜像头、字节长度/分块越界、乱序偏移、SHA-256 核验、中断取消、命令互斥与双分区/NVS 保护，由 `BleOtaTest` / `OtaSettingsUiTest` 覆盖手机端 `OtaImageValidator` 校验、窗口确认重传、取消与回滚 UI 反馈、升级与本地任务互斥。
- 真机无线升级验收流程（魅族 20 + ESP32-S3 N16R8，仅依赖电源或充电口且无需电脑）：
    1. 先经串口使用 `scripts/firmware_flash.py backup` + `verify-backup` 保留 16 MiB 完整备份并确保板载已有 `v0.4.0` 以上支持 OTA 的合一固件。
    2. 打开取屏 App「端侧 Agent 设置」并连接已配对的 `AI Fei Bluetooth HID`，核验显示当前固件版本号、活动槽位（`app0`）与 `valid` 状态。
    3. 选中损坏/不合法 `.bin` 文件，确认本地校验拦截（头部非法、芯片 ID 不符、体积超限或完整度错误被固件 `ota_end` 拒收）且不切换启动槽位。
    4. 选中新版本合一应用镜像（如 `hid_bridge_v0.4.1.bin`），点按「开始无线升级」：核验实时百分比进度（约 39.8 KiB/s、1.2 MB 约 30 s 内完成），升级中点按「中止升级」可在数秒内发送 `ota_abort` 安全取消；完整跑完后外设切换 `app1` 重启、手机自动回连并在新镜像自检通过后展示新版本号与 `app1 | valid`，原有蓝牙配对及 13 套 WakeNet9 唤醒词完好保留。
    5. 演练回滚：向非活跃槽位下发自检失败的测试镜像，外设重启后自检触发 `esp_ota_mark_app_invalid_rollback_and_reboot()` 自动切回上一健康分区，手机回连后界面显式提示已自动回滚及失败槽位名称。
