import shutil
import subprocess
from pathlib import Path
from secrets import token_hex

import pytest


FIRMWARE = Path(__file__).resolve().parents[2] / "src/firmware/hid_bridge"
HARNESS = Path(__file__).with_name("hid_session")


@pytest.fixture(scope="module", params=[0, 1], ids=["relative", "absolute"])
def session_probe(tmp_path_factory, request):
    compiler = shutil.which("c++")
    assert compiler is not None, "firmware host tests require a C++20 compiler"

    directory = tmp_path_factory.mktemp("hid_session")
    for filename in ("hid_bridge.ino", "abs_mouse.h", "protocol.h"):
        shutil.copyfile(FIRMWARE / filename, directory / filename)
    for header in (
        "Arduino.h", "WiFi.h", "ESPmDNS.h", "esp_task_wdt.h", "USB.h", "USBHID.h",
        "USBHIDKeyboard.h", "USBHIDMouse.h", "USBHIDConsumerControl.h", "tusb.h",
    ):
        (directory / header).write_text('#include "arduino_stubs.h"\n')
    # The harness never opens a socket. These definitions only satisfy sketch compilation.
    (directory / "secrets.h").write_text(
        f'#define HID_TOKEN "{token_hex(16)}"\n'
        '#define WIFI_SSID ""\n#define WIFI_PASS ""\n#define HID_PORT 0\n'
    )
    executable = directory / "session_cases"
    result = subprocess.run(
        [
            compiler, "-std=c++20", f"-DUSE_ABS_MOUSE={request.param}",
            "-I", str(directory), "-I", str(HARNESS),
            str(HARNESS / "session_cases.cpp"), "-o", str(executable),
        ],
        capture_output=True,
        text=True,
        timeout=30,
    )
    assert result.returncode == 0, result.stderr
    return executable


@pytest.mark.parametrize(
    "scenario",
    [
        "tcp_close", "wifi_drop", "wifi_and_tcp_drop", "usb_suspended",
        "reset_while_suspended", "pending_auth", "rejected_auth", "auth_timeout",
        "verified_handover",
    ],
)
def test_firmware_input_session(session_probe, scenario):
    result = subprocess.run([session_probe, scenario], capture_output=True, text=True, timeout=5)
    assert result.returncode == 0, result.stderr
