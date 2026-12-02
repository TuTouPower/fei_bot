# AI Fei Voice 固件

外接 INMP441 数字硅麦的离线唤醒、VAD 断句与 BLE GATT 音频回传固件。纯逻辑位于 `../hid_bridge/audio.h`，由 `tests/unit/test_firmware_audio.py` 的 g++ 探针覆盖。

## 接线

|INMP441|ESP32-S3|
|---|---|
|SCK|GPIO 4|
|WS|GPIO 5|
|SD|GPIO 6|
|PTT 按键（按下拉低）|GPIO 7|

GPIO 26~32 为 N16R8 内部 Octal Flash/PSRAM 保留脚，禁止使用。I2S 以 16 kHz 32 位槽接收并转换为 16 位单声道。

## 构建

```bash
./src/firmware/build_audio.sh
```

需本机 `arduino-cli` 与 `esp32:esp32@4.0.0`，无需 `secrets.h`。

## BLE GATT

设备名 `AI Fei Voice`。服务 `e6e2f001-5c8a-4a0e-9a3d-2f1b0c7d8e11`：

|特征值|UUID|属性|说明|
|---|---|---|---|
|音频流|`e6e2f002-5c8a-4a0e-9a3d-2f1b0c7d8e11`|Notify|分包音频，客户端订阅后开始接收|
|控制|`e6e2f003-5c8a-4a0e-9a3d-2f1b0c7d8e11`|Write|写 `m` 静音、`u` 恢复；静音 15 秒未恢复自动解除|

连接后协商 ATT MTU 517，每包载荷上限 128 字节。包格式：`41 46`（魔数）、`01`（版本）、`flags`（`01` 开始 / `00` 数据 / `02` 结束）、2 字节小端序列号、2 字节小端载荷长度、载荷。ADPCM 编码为 4:1（每 256 样本块含 4 字节头）。

## 行为

唤醒（固定声学包络模板）或 PTT 触发后发送开始帧并持续推送 ADPCM 分包；连续静音超过 350 ms 或单句超过 15 秒发送结束帧并回到待命。BLE 断开、收到静音指令均中止当前录音并清空环形缓冲。
