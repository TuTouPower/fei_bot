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
