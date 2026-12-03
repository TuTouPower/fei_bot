"""Unified firmware HID session host tests (production BLE-only and Wi-Fi debug builds).

Retired legacy test matrix removed in t047:
- Single-mode USE_ABS_MOUSE=0/1, USE_BLE_HID=1 (and its ble_* error-string cases),
  and ENABLE_KEYBOARD=1 (`dual_kbd`, `dual_kbd_ble_arms_before_touch_subscription`)
  were removed because t047 retired all legacy single-mode and physical-keyboard
  compilation contracts in favor of the single unified pointer-only firmware.
"""

import shutil
import subprocess
from pathlib import Path
from secrets import token_hex

import pytest


FIRMWARE = Path(__file__).resolve().parents[2] / "src/firmware/hid_bridge"
HARNESS = Path(__file__).with_name("hid_session")


@pytest.fixture(scope="module")
def session_probe(tmp_path_factory, request):
    compiler = shutil.which("c++")
    assert compiler is not None, "firmware host tests require a C++20 compiler"

    directory = tmp_path_factory.mktemp(f"hid_session_{request.param}")
    for filename in (
        "hid_bridge.ino",
        "abs_mouse.h",
        "audio.h",
        "protocol.h",
        "routing.h",
        "control_session.h",
        "ble_hid.h",
        "dual_hid.h",
        "gatt_control.h",
        "ota_session.h",
        "ota_service.h",
        "pairing_window.h",
        "voice_service.h",
        "voice_session.h",
        "wake_selection.h",
    ):
        shutil.copyfile(FIRMWARE / filename, directory / filename)
    stubs_dir = Path(__file__).with_name("firmware_stubs")
    for ota_stub in ("esp_ota_ops.h", "esp_system.h"):
        shutil.copyfile(stubs_dir / ota_stub, directory / ota_stub)
    (directory / "Preferences.h").write_text('#include "arduino_stubs.h"\n')
    (directory / "freertos").mkdir()
    for header in ("FreeRTOS.h", "portmacro.h"):
        (directory / "freertos" / header).write_text('#include "arduino_stubs.h"\n')
    for header in (
        "Arduino.h",
        "ESP_I2S.h",
        "WiFi.h",
        "ESPmDNS.h",
        "esp_heap_caps.h",
        "esp_partition.h",
        "esp_task_wdt.h",
        "esp_wn_models.h",
        "model_path.h",
        "USB.h",
        "USBHID.h",
        "USBHIDMouse.h",
        "USBHIDConsumerControl.h",
        "tusb.h",
    ):
        (directory / header).write_text('#include "arduino_stubs.h"\n')
    (directory / "secrets.h").write_text(
        f'#define HID_TOKEN "{token_hex(16)}"\n'
        '#define WIFI_SSID ""\n#define WIFI_PASS ""\n#define HID_PORT 0\n'
    )
    flags = {
        "prod": ["-DENABLE_VOICE=0"],
        "voice_prod": ["-DENABLE_VOICE=1", "-DARDUINO_RUNNING_CORE=1"],
        "wifi_debug": ["-DENABLE_VOICE=0", "-DENABLE_WIFI_DEBUG=1"],
    }[request.param]
    executable = directory / "session_cases"
    result = subprocess.run(
        [
            compiler,
            "-std=c++20",
            *flags,
            "-I",
            str(directory),
            "-I",
            str(HARNESS),
            str(HARNESS / "session_cases.cpp"),
            "-o",
            str(executable),
        ],
        capture_output=True,
        text=True,
        timeout=30,
    )
    assert result.returncode == 0, result.stderr
    return executable


SESSION_CASES = (
    "tcp_close",
    "wifi_drop",
    "wifi_and_tcp_drop",
    "pending_auth",
    "rejected_auth",
    "auth_timeout",
    "verified_handover",
    "tcp_in_mode_guard_and_unified_home",
    "tcp_unpair_clears_owner_and_reports_clear_failure",
)
USB_CASES = ("usb_suspended", "reset_while_suspended")
UNIFIED_BLE_CASES = (
    "unified_ble_reconnect",
    "unified_ble_unavailable_at_auth",
    "unified_ble_partial_subscription",
    "unified_ble_notify_failure",
    "unified_ble_owner_and_timeout",
    "unified_ble_home_burst",
)
UNIFIED_GATT_CASES = (
    "dual_touch_and_mouse_without_keyboard",
    "dual_mouse_only_rejects_keyboard_when_hid_unavailable",
    "dual_gatt_disconnect_releases_usb_hid",
    "dual_gatt_hold_disconnect_releases_usb_hid",
    "unified_usb_suspended_wakes_on_command",
    "unified_release_clears_ble_state_when_usb_suspended",
    "unified_ble_home_and_move_interrupted_by_gatt_reset",
    "pairing_window_closes_at_180s_when_unbound",
    "pairing_within_180s_binds_owner_and_persists_after_timeout",
    "pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window",
    "pairing_button_long_press_unpairs_and_reopens_window",
    "pairing_recovers_dropped_advertising_and_unpair_stays_discoverable",
    "pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control",
    "pairing_unpair_persistence_failure_reports_error_and_keeps_owner",
    "pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup",
    "pairing_handshake_timestamp_underflow_does_not_drop_connection",
    "usb_abs_hold_and_swipe_interrupted_by_gatt_reset",
    "usb_abs_gatt_idle_timeout_releases_touch",
)
VOICE_CASES = (
    "pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort",
)


@pytest.mark.parametrize(
    ("session_probe", "scenario"),
    [("prod", case) for case in UNIFIED_GATT_CASES]
    + [("voice_prod", case) for case in UNIFIED_GATT_CASES + VOICE_CASES]
    + [
        ("wifi_debug", case)
        for case in SESSION_CASES + USB_CASES + UNIFIED_BLE_CASES + UNIFIED_GATT_CASES
    ],
    indirect=["session_probe"],
)
def test_unified_firmware_input_session(session_probe, scenario):
    result = subprocess.run([session_probe, scenario], capture_output=True, text=True, timeout=5)
    assert result.returncode == 0, result.stderr
