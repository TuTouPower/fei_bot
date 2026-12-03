# AI 飞取屏（fei_bot）

Android 11+ 随身语音 AI 手机助手：由「带麦克风的单块外接小装置」负责离线唤醒收音与模拟鼠标点按（不抢手机麦克风、不申请无障碍手势权限、不顶掉手机屏幕输入法），由手机 App 独立完成看屏决策、本地记忆与系统离线语音播报，开箱脱离电脑即可使用；Mac 仅用于开发调试与自动化回归测试。

完整产品目标与交互设计见 [`standalone_voice_assistant.md`](docs/specs/standalone_voice_assistant.md)，当前开发进度见 [`handoff.md`](docs/handoff.md)。

## 目录结构

源码按模板约定收在 `src/`，仓库根只放文档、配置与模板资产。

|路径|内容|
|---|---|
|`src/app`|取屏 App|
|`src/testapp`|能力回归测试 App|
|`src/firmware/hid_bridge`|ESP32-S3 合一固件，双模 HID 与蓝牙语音|
|`scripts/`|Mac 接收端、WorkBuddy 编排、HID 客户端、回归脚本|
|`docs/blueprint`|架构、领域、约定、测试门禁|
|`docs/handoff.md`|当前交接快照|
|`.repo_template/`|模板工具链|

Gradle 工程在 `src/`，根目录用 `./src/gradlew -p src <task>` 调用；本地配置在 `src/local.properties`。

## 端侧备份与恢复

在「端侧 Agent 与外设设置」选择「导出加密备份」，指定目标文件并输入独立备份口令。页面提示回读验证成功后，保存备份文件和口令。备份包含设置、密钥、任务历史、偏好记忆和 Mac 调试配对。板载唤醒词由外设自身保存。

换机或恢复本机数据前先导出当前数据并确认回读成功。在目标手机选择「从加密备份恢复」，选定文件并确认替换范围。文件格式、完整性和口令验证通过后，App 一次替换本机快照。恢复后核对设置页，并按需重新连接外设。口令错误或文件损坏时，保留现有数据和备份文件。

## 手机与 Mac 联调

1. 用 JDK 17 和 Android SDK 35 构建 APK，再通过 ADB 安装到手机。

    ```bash
    ./src/gradlew -p src assembleDebug
    bash scripts/dev_meizu.sh
    ```

2. 确认手机和 Mac 在同一 Wi-Fi。以下命令以 Mac 的 Wi-Fi 接口 `en0`、端口 `8443` 为例。首次用 `init` 生成 TLS 证书和配对文件，以后可直接运行 `serve`。若 Mac 地址变更，在新目录生成一套配对文件并重新导入。

    ```bash
    python3 scripts/screen_receiver.py init --host "$(ipconfig getifaddr en0)"
    python3 scripts/screen_receiver.py serve
    ```

3. 把 `.gradle/screen_receiver/aifei_pairing.json` 复制到手机。在「AI 飞取屏」选择「导入配对文件」，然后从系统设置启用「AI 飞画面采集」。允许通知后点「开始共享画面」。导入成功后可删除手机存储里的临时配对文件，配对文件应只交给这台手机。

4. 在 Mac 读取最新画面。手机停止发送后，接收端至多保留最近一帧约 5 秒。

    ```bash
    python3 scripts/screen_receiver.py fetch > .gradle/latest_screen.jpg
    ```

## 配件拉起与确认共享

- **NFC**：用 NFC Tools 往 NTAG215 写入 URI `aifei://wake`，碰一碰即可拉起 App。
- **USB**：插入 ESP32-S3 后由系统按 USB 设备过滤拉起 App。当前过滤 Espressif 厂商 ID `0x303A`；固件改用其他 VID 时同步修改 [`usb_device_filter.xml`](src/app/src/main/res/xml/usb_device_filter.xml)。首次连接可能需要在系统弹窗中确认。
- 配件和唤醒链接打开取屏 App。导入配对文件、启用取屏权限后，点「开始共享画面」授权本次共享。锁屏或熄屏时暂停取帧，解锁后继续。
- 纯 HID 设备能否触发 USB 拉起取决于固件枚举和系统策略，需实物验证。

## ADB 端到端测试（模拟 ESP32）

仓库内的独立测试 App [`testapp`](src/testapp) 提供以下页面与交互。

|页面|测试 App 提供的能力|
|---|---|
|首页|所有页面入口、信息展示|
|列表页 / 高级列表|滚动、搜索过滤、多选、全选、长按菜单、拖动排序、滑动删除、下拉刷新、滚动加载更多|
|表单页|输入框、开关、提交与结果反馈|
|上传页|系统文件选择器、内置文件、分段进度|
|相机页|权限、预览、拍照、图片回显|
|输入检测|`MotionEvent` source/toolType/压力/设备信息|
|标签页|Tab 切换、ViewPager 左右滑动|
|控件与弹窗|Spinner、RadioGroup、SeekBar、Switch、对话框、BottomSheet、PopupMenu、日期/时间选择器、Snackbar、Toast、通知、剪贴板、系统分享|
|网页页|WebView 加载、网页输入框/按钮、JS 弹窗、文件输入|
|媒体页|视频播放/暂停/重播、音频播放/暂停/停止、相册选图、横向画廊|
|画板与手势|画线、单击/双击/长按、缩放、撤销、清空|

端到端脚本用 ADB 代替 ESP32 执行点击、滑动和输入，并把最新画面交给 WorkBuddy 决策，循环执行“观察 → 决策 → 操作 → 回读”。

1. 构建并安装取屏 App 和测试 App：

    ```bash
    ./src/gradlew -p src :app:assembleDebug :testapp:assembleDebug
    bash scripts/dev_meizu.sh
    adb install -r src/testapp/build/outputs/apk/debug/testapp-debug.apk
    ```

2. 确认手机已解锁、`src/local.properties` 中 WorkBuddy 配置有效，并检查环境：

    ```bash
    python3 tests/e2e/e2e_agent.py doctor
    ```

3. 运行测试。脚本启动 Mac 接收端，通过已授权的 ADB 打开取屏 App 并点击「开始共享画面」，再从测试 App 首页开始。结束后停止共享。

    ```bash
    python3 tests/e2e/e2e_agent.py run --goal "打开列表页，向下滚动直到看见列表底部文字，然后点返回首页回到测试 App 首页"
    python3 tests/e2e/e2e_agent.py run --goal "打开表单页，姓名输入 Alice，备注输入 hello，打开同意测试条款开关，点击提交表单，确认页面显示提交成功"
    python3 tests/e2e/e2e_agent.py run --goal "打开上传页，使用内置示例文件，点击开始上传，等待上传完成"
    python3 tests/e2e/e2e_agent.py run --goal "打开相机页，点击拍照，确认页面显示拍照完成"
    python3 tests/e2e/e2e_agent.py run --goal "回到桌面，然后下拉打开通知状态栏，再向上滑动收起"
    ```

常用参数：`--max-steps` 限制步数，`--keep-current` 保留当前界面，`--allow-risky` 放行模型标记的高风险动作，`--serial` 指定 ADB 设备。`--max-steps` 只接受正整数，零和负数在启动设备前按参数错误退出。模型正常完成为退出码 0；达到最大步数、被安全规则阻断或卡死停止为 1（未完成，`--summary-json` 仍会写出）；模型要求用户决定（`ask_user`）为 3。

不依赖模型的确定性回归：

```bash
python3 tests/e2e/test_testapp.py
python3 tests/e2e/test_testapp.py --only 标签页
```

该脚本直接读取控件树并执行动作。网页用例确认 JS 弹窗显示预期消息，点击确认后返回网页。媒体用例等待视频和音频实际播放完成，并在横滑后确认画廊从第 1 页切换到第 2 页。高级列表用例验证搜索、多选、长按和滑动删除。相机和普通列表仅检查首页入口可见。拍照和普通列表滚动另有上面的模型驱动示例。脚本还通过 `aifei-test://<页面>` 深链检查标签页和画板入口。

每次动作后会重新读取当前活动窗口的控件树（含系统窗口和测试 App 独立弹窗），把「屏幕变化：是/否/未知」写进下一轮模型上下文，减少模型在动作无效时继续假装成功。动作下发前会复核前台、锁屏与屏幕几何，回读只接受动作完成后到达的新帧，超时则报告失败而不是使用旧帧。纯视觉模式仍用控件树拦截高风险界面，但不把控件列表交给模型；控件树读取失败或为空时保守停止。测试 App 的「输入检测」页记录 `MotionEvent` 的 source、toolType、buttonState、压力、尺寸等，用于对比 ADB 输入和真实 HID 鼠标的可检测性。

HID 执行器可以用模拟桥先跑通协议，不需要真实硬件：

```bash
python3 tests/e2e/mock_hid_bridge.py --port 7203 --token test-token &
python3 tests/e2e/e2e_agent.py run --executor hid --hid-host 127.0.0.1 --hid-port 7203 --hid-token test-token --goal "打开表单页，姓名输入 Alice，点击提交表单"
```

模拟桥把 `tap`/`swipe`/`type`/`homescreen` 等 HID 命令翻译成 ADB 动作；`open_app` 和最近任务仍走 ADB 以保证测试稳定。接上真实 ESP32 后，去掉模拟桥，把 `--hid-host` 和 `--hid-token` 指向固件配置即可。

测试脚本只允许操作 `com.aifei.testapp` 和明确列出的系统界面包（桌面、状态栏、文件选择器、权限弹窗、系统设置），前缀相似的包会被拒绝；文字输入只对测试 App 放行，其它界面在点击前即拒绝。遇到微信、抖音等第三方应用会立即停止。测试 App 的文本通过专用广播写入当前输入框，避免中文输入法把 ADB 按键重排；实体 ESP32 仍需自行处理输入法。系统文件选择器没有测试 App 的控件树，上传回归当前使用「使用内置示例文件」；真实文件选择器还需要更强的系统 UI 识别。截图和日志只写入 `.gradle/e2e` 和 `.gradle/screen_receiver`，不会提交到仓库。

## ESP32 HID 固件与语音

ESP32-S3 N16R8 接上 INMP441 和实体按键后，单一合一镜像同时承担蓝牙语音回传与三路径纯指针硬件执行（不注册实体键盘，常连时不压制搜狗等屏幕软键盘）。默认关停 Wi-Fi；有线接入优先 `usb_abs` 绝对直点，拔线独立供电后默认优先 `ble_abs` 蓝牙直驱绝对触控，不兼容机型自动切换 `ble_rel` 蓝牙相对鼠标回退。板载模型支持 13 套无品牌名唤醒词（默认「你好小智」，以及 Sophia、Hi Andy、Hi Jason、Hi Joy、Hi Telly、Hi Jolly、小宇同学、嗨小欧、嗨小象、Hi 小巫、Hi 小星、Hi 喵喵），通过蓝牙控制指令切换并掉电保留。

```bash
brew install arduino-cli
arduino-cli core install esp32:esp32@4.0.0
./src/firmware/build.sh --download-models
./src/firmware/build.sh
```

首次下载模型后可离线构建。Mac 局域网调试可通过 `ENABLE_WIFI_DEBUG=1` 在同一合一镜像上开启 TCP 通道，所有客户端统一校验 `status.mode`（`usb_abs` / `ble_abs` / `ble_rel`）、`path_guard=true` 与 `keyboard=false`，并在每次手势前按当前模式以 `in_mode` 保护下发；切至 `ble_rel` 时使用固件 `home` 归零与有界相对移动。N16R8 已验证 13 词合一镜像烧录、魅族 20 蓝牙直驱触控与相对回退、唤醒词切换与重启保留及同连接输入控制，接麦后的声学唤醒、收音清晰度和录音并发待 INMP441 到货后补验（见 `docs/pending/p034_t034_device_audio_verify.md`）。未烧录或需升级的控制板须先按 [固件说明](src/firmware/hid_bridge/README.md) 通过 `scripts/firmware_flash.py` 完成全盘备份与校验。

## 接收接口

局域网接收端使用 HTTPS 和配对文件里的 Bearer Token。新连接的 TLS 握手在独立连接线程执行，不阻塞主循环接纳下一个连接；握手受超时和并发上限约束，超时或失败会关闭该连接。`POST /frame` 接收 `image/jpeg`，同时要求 `X-Screen-Width` 和 `X-Screen-Height`，其值为手机原始画面的像素尺寸。成功返回 `204`。`GET /frame` 返回最近一帧，响应头包含帧序号、帧龄和原始尺寸。无可用新帧时返回 `404`。接收服务仅在内存中保存最近一帧。
