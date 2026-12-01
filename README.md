# AI 飞取屏

Android 11+ 取屏客户端。用户开启共享后，App 通过无障碍服务采集屏幕，以约每秒一帧的速度把 JPEG 发送给同一 Wi-Fi 下配对的 Mac。屏幕锁定或熄灭时暂停取屏，通知栏可停止共享。手机输入由独立的 ESP32 HID 外设负责。


## 手机与 Mac 联调

1. 用 JDK 17 和 Android SDK 35 构建 APK，再通过 ADB 安装到手机。

   ```bash
   ./gradlew assembleDebug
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

## 配件拉起与自动共享

- **NFC**：用 NFC Tools 往 NTAG215 写入 URI `aifei://wake`，碰一碰即可拉起 App。
- **USB**：插入 ESP32-S3 后由系统按 USB 设备过滤拉起 App。当前过滤 Espressif 厂商 ID `0x303A`；固件改用其他 VID 时同步修改 [`usb_device_filter.xml`](app/src/main/res/xml/usb_device_filter.xml)。首次连接可能需要在系统弹窗中确认。
- 触发拉起时，若已启用取屏权限并导入配对文件，App 会自动开始共享。锁屏或熄屏时先暂停，解锁后继续取帧。
- 纯 HID 设备能否触发 USB 拉起取决于固件枚举和系统策略，需实物验证。

## 接收接口

局域网接收端使用 HTTPS 和配对文件里的 Bearer Token。`POST /frame` 接收 `image/jpeg`，同时要求 `X-Screen-Width` 和 `X-Screen-Height`，其值为手机原始画面的像素尺寸。成功返回 `204`。`GET /frame` 返回最近一帧，响应头包含帧序号、帧龄和原始尺寸。无可用新帧时返回 `404`。接收服务仅在内存中保存最近一帧。
