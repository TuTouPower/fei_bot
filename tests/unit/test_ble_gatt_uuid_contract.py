"""App 侧 BLE GATT 客户端与 t033 固件的 UUID 必须一致。

t036 的客户端先于 t033 固件落地，曾使用一组占位 UUID；固件最终采用
a1fe000* 私有服务。本用例防止任一端单独改动导致真机链路静默失效。
"""

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "src/app/src/main/java/com/aifei/agent/bridge/ble_gatt_transport.kt"
FIRMWARE = ROOT / "src/firmware/hid_bridge/gatt_control.h"


def test_gatt_uuids_match_between_app_and_firmware():
    app = APP.read_text(encoding="utf-8")
    firmware = FIRMWARE.read_text(encoding="utf-8")
    for fw_name, app_key in (
        ("kServiceUuid", "SERVICE_UUID"),
        ("kControlUuid", "WRITE_UUID"),
        ("kStatusUuid", "NOTIFY_UUID"),
    ):
        app_uuid = re.search(rf"val {app_key}: UUID = UUID.fromString\(\"([^\"]+)\"\)", app)
        fw_uuid = re.search(rf"{fw_name} = \"([^\"]+)\"", firmware)
        assert app_uuid, f"app 缺少 {app_key}"
        assert fw_uuid, f"固件缺少 {fw_name}"
        assert app_uuid.group(1) == fw_uuid.group(1), f"{app_key} 与固件不一致"


def test_voice_gatt_uuids_match_between_app_and_firmware():
    app_file = ROOT / "src/app/src/main/java/com/aifei/agent/bridge/ble_voice_gatt.kt"
    fw_file = ROOT / "src/firmware/hid_bridge/voice_service.h"
    assert app_file.exists(), "缺少 App 侧 BLE 语音通道定义 ble_voice_gatt.kt"
    app = app_file.read_text(encoding="utf-8")
    firmware = fw_file.read_text(encoding="utf-8")
    fw_uuids = re.findall(r'BLEUUID\("([^"]+)"\)', firmware)
    assert len(fw_uuids) >= 3, "voice_service.h 缺少语音服务/音频/控制 UUID"
    for idx, app_key in enumerate(("SERVICE_UUID", "AUDIO_UUID", "CONTROL_UUID")):
        m = re.search(rf"val {app_key}: UUID = UUID.fromString\(\"([^\"]+)\"\)", app)
        assert m, f"ble_voice_gatt.kt 缺少 {app_key}"
        assert m.group(1) == fw_uuids[idx], f"语音 {app_key} 与固件不一致"

    audio_h = (ROOT / "src/firmware/hid_bridge/audio.h").read_text(encoding="utf-8")
    for fw_flag, app_flag in (("kData", "FLAG_DATA"), ("kStart", "FLAG_START"), ("kEnd", "FLAG_END")):
        fw_val = re.search(rf"constexpr uint8_t {fw_flag} = (0x[0-9a-fA-F]+|\d+);", audio_h)
        app_val = re.search(rf"const val {app_flag} = (0x[0-9a-fA-F]+|\d+)", app)
        assert fw_val and app_val, f"缺少帧标志定义 {fw_flag}/{app_flag}"
        assert int(fw_val.group(1), 0) == int(app_val.group(1), 0), f"{app_flag} 与 audio.h 不一致"

    for fw_char, app_cmd in (("'m'", "CMD_MUTE"), ("'u'", "CMD_UNMUTE"), ("'l'", "CMD_LISTEN")):
        assert fw_char in firmware, f"voice_service.h 缺少语音控制字节 {fw_char}"
        assert re.search(rf"const val {app_cmd}: Byte = {re.escape(fw_char)}\.code\.toByte\(\)", app), (
            f"ble_voice_gatt.kt 缺少或不一致 {app_cmd}"
        )


def test_ota_gatt_uuids_match_between_app_and_firmware():
    app_file = ROOT / "src/app/src/main/java/com/aifei/agent/bridge/ble_ota_gatt.kt"
    fw_file = ROOT / "src/firmware/hid_bridge/ota_service.h"
    assert app_file.exists(), "缺少 App 侧 BLE OTA 通道定义 ble_ota_gatt.kt"
    assert fw_file.exists(), "缺少固件侧 BLE OTA 服务定义 ota_service.h"
    app = app_file.read_text(encoding="utf-8")
    firmware = fw_file.read_text(encoding="utf-8")
    for fw_name, app_key in (
        ("kServiceUuid", "SERVICE_UUID"),
        ("kDataUuid", "DATA_UUID"),
        ("kNotifyUuid", "NOTIFY_UUID"),
    ):
        app_uuid = re.search(rf"val {app_key}: UUID = UUID.fromString\(\"([^\"]+)\"\)", app)
        fw_uuid = re.search(rf"{fw_name} = \"([^\"]+)\"", firmware)
        assert app_uuid, f"ble_ota_gatt.kt 缺少 {app_key}"
        assert fw_uuid, f"ota_service.h 缺少 {fw_name}"
        assert app_uuid.group(1) == fw_uuid.group(1), f"OTA {app_key} 与固件不一致"
    assert "BLEPermission::WriteEncrypted" in firmware, "ota_service.h 数据特征必须强制加密写入"
    assert "BLEPermission::ReadEncrypted" in firmware, "ota_service.h 通知特征必须强制加密读取"
