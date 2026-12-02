# d001 ESP-SR 2.6.2 WakeNet9 量化模型的 `clean()` 存在越界崩溃

- 来源：t039 task
- 结论：Arduino `esp32:esp32@4.0.0` 内置的 ESP-SR 2.6.2 中，`wakenet9_quantized` 与 `wakenet9l_quantized` 的 `model_clean()` 对 6 槽位队列数组循环清空 `0..8`（共 9 次），必然越界读取堆哨兵 `0xbaad5678` 并在 `dl_convq_queue_bzero()` 触发 Core 0 `LoadProhibited` 崩溃；复位模型状态不得调用 `api->clean()`，应采用延迟标记并在下次 `detect()` 前经 `destroy()` + `create()` 重建实例。
- 证据：ESP32-S3 N16R8 真机 BLE 连接实测复现 Core 0 panic（`EXCVADDR: 0xbaad567c`，`A2: 0xbaad5678`）；`xtensa-esp32s3-elf-addr2line` 与 `objdump` 反汇编证实 `model_destroy` 对 `model+32` 队列数组释放 6 项（`blti a7, 6`），而 `model_clean` 循环 9 项（`movi.n a8, 8; bge a8, a7`）。改用延迟重建后，魅族 20 真机 BLE 直连、切换三套模型、硬件重启恢复与同连接 HID 控制全部通过且零崩溃。
- 影响：`src/firmware/hid_bridge/voice_service.h` 及所有后续在 ESP32-S3 上调用 ESP-SR 2.6.2 WakeNet9 模型的固件任务。
- 现状：有效
