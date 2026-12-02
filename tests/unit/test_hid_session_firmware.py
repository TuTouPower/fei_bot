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

    directory = tmp_path_factory.mktemp("hid_session")
    for filename in ("hid_bridge.ino", "abs_mouse.h", "protocol.h", "routing.h", "control_session.h"):
        shutil.copyfile(FIRMWARE / filename, directory / filename)
    flags = {
        "ble": ["-DUSE_BLE_HID=1"],
        "dual": ["-DDUAL_MODE=1"],
        "dual_kbd": ["-DDUAL_MODE=1", "-DENABLE_KEYBOARD=1"],
    }.get(request.param, [f"-DUSE_ABS_MOUSE={request.param}"])
    if request.param in ("ble", "dual", "dual_kbd"):
        shutil.copyfile(FIRMWARE / "ble_hid.h", directory / "ble_hid.h")
        (directory / "Preferences.h").write_text('#include "arduino_stubs.h"\n')
    if request.param in ("ble", "dual_kbd"):
        (directory / "keyboardLayout").mkdir()
        (directory / "keyboardLayout/KeyboardLayout.h").write_text('#include "arduino_stubs.h"\n')
    if request.param in ("dual", "dual_kbd"):
        for filename in ("dual_hid.h", "gatt_control.h"):
            shutil.copyfile(FIRMWARE / filename, directory / filename)
        (directory / "freertos").mkdir()
        for header in ("FreeRTOS.h", "portmacro.h"):
            (directory / "freertos" / header).write_text('#include "arduino_stubs.h"\n')
    headers = [
        "Arduino.h", "WiFi.h", "ESPmDNS.h", "esp_task_wdt.h", "USB.h", "USBHID.h",
        "USBHIDMouse.h", "USBHIDConsumerControl.h", "tusb.h",
    ]
    if request.param != "dual":
        headers.append("USBHIDKeyboard.h")
    for header in headers:
        (directory / header).write_text('#include "arduino_stubs.h"\n')
    # The harness never opens a socket. These definitions only satisfy sketch compilation.
    (directory / "secrets.h").write_text(
        f'#define HID_TOKEN "{token_hex(16)}"\n'
        '#define WIFI_SSID ""\n#define WIFI_PASS ""\n#define HID_PORT 0\n'
    )
    executable = directory / "session_cases"
    result = subprocess.run(
        [
            compiler, "-std=c++20", *flags,
            "-I", str(directory), "-I", str(HARNESS),
            str(HARNESS / "session_cases.cpp"), "-o", str(executable),
        ],
        capture_output=True,
        text=True,
        timeout=30,
    )
    assert result.returncode == 0, result.stderr
    return executable


SESSION_CASES = (
    "tcp_close", "wifi_drop", "wifi_and_tcp_drop", "pending_auth", "rejected_auth",
    "auth_timeout", "verified_handover",
)
USB_CASES = ("usb_suspended", "reset_while_suspended")
BLE_CASES = (
    "ble_reconnect", "ble_unavailable_at_auth", "ble_partial_subscription", "ble_notify_failure",
    "ble_owner_and_timeout", "ble_home_burst",
)


@pytest.mark.parametrize(
    ("session_probe", "scenario"),
    [(mode, case) for mode in (0, 1) for case in SESSION_CASES + USB_CASES]
    + [("ble", case) for case in SESSION_CASES + BLE_CASES]
    + [
        # Superseded by t040: dual_mouse_only_no_keyboard_descriptor and
        # dual_ble_arms_after_subscription asserted the pre-t040 2/3-report BLE map
        # without BLE Touch Screen (Report ID 4) and TouchMax (Report ID 5).
        # Replaced here by dual_touch_and_mouse_without_keyboard and
        # dual_kbd_ble_arms_before_touch_subscription covering all prior + t040 contracts.
        ("dual", "dual_touch_and_mouse_without_keyboard"),
        ("dual", "dual_mouse_only_rejects_keyboard_when_hid_unavailable"),
        ("dual", "dual_gatt_disconnect_releases_usb_hid"),
        ("dual", "dual_gatt_hold_disconnect_releases_usb_hid"),
        ("dual_kbd", "dual_kbd_ble_arms_before_touch_subscription"),
        ("dual_kbd", "dual_gatt_disconnect_releases_usb_hid"),
        ("dual_kbd", "dual_gatt_hold_disconnect_releases_usb_hid"),
    ],
    indirect=["session_probe"],
)
def test_firmware_input_session(session_probe, scenario):
    result = subprocess.run([session_probe, scenario], capture_output=True, text=True, timeout=5)
    assert result.returncode == 0, result.stderr
