"""Native host tests for t040 BLE absolute touch HID, 3-path routing, and fallback."""

import shutil
import subprocess
from pathlib import Path
from secrets import token_hex

import pytest

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
PROBE = Path(__file__).with_name("dual_mode_probe.cpp")
HARNESS = Path(__file__).with_name("hid_session")


@pytest.fixture(scope="module")
def routing_probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("ble_touch_routing") / "probe"
    subprocess.run(
        [
            "g++",
            "-std=c++17",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-I",
            str(HEADER_DIR),
            str(PROBE),
            "-o",
            str(binary),
        ],
        check=True,
        capture_output=True,
    )
    return binary


def run_routing(probe, *args):
    result = subprocess.run(
        [str(probe), *args], capture_output=True, check=True, timeout=10
    )
    return result.stdout.decode("ascii")


@pytest.mark.parametrize(
    ("usb", "ble", "ble_abs", "expected"),
    [
        ("1", "0", "1", "usb_abs"),
        ("1", "1", "1", "usb_abs"),
        ("1", "1", "0", "usb_abs"),
        ("0", "1", "1", "ble_abs"),
        ("0", "0", "1", "ble_abs"),
        ("0", "1", "0", "ble_rel"),
        ("0", "0", "0", "ble_rel"),
    ],
)
def test_three_path_routing_prefers_usb_then_ble_abs_then_ble_rel(
    routing_probe, usb, ble, ble_abs, expected
):
    assert run_routing(routing_probe, "path3", usb, ble, ble_abs) == expected


@pytest.mark.parametrize("command", ["abs 1 2", "tap 16384 10240", "hold 100 200 500", "swipe 1 2 300 400 350"])
def test_absolute_commands_allowed_on_usb_abs_and_ble_abs_only(routing_probe, command):
    assert run_routing(routing_probe, "allowed3", "1", "0", "1", command) == "1"
    assert run_routing(routing_probe, "allowed3", "0", "1", "1", command) == "1"
    assert run_routing(routing_probe, "allowed3", "0", "1", "0", command) == "0"


@pytest.mark.parametrize(
    ("line", "expected"),
    [
        ("ble_mode abs", "ok:ble_mode:abs"),
        ("ble_mode rel", "ok:ble_mode:rel"),
        ("ble_mode", "err:usage: ble_mode abs|rel"),
        ("ble_mode usb", "err:usage: ble_mode abs|rel"),
        ("ble_mode abs extra", "err:usage: ble_mode abs|rel"),
        ("tap -1 100", "err:usage: tap X Y"),
        ("tap 32768 100", "err:usage: tap X Y"),
        ("hold 100 32768 500", "err:usage: hold X Y [ms]"),
        ("swipe 0 0 32768 100 300", "err:usage: swipe X1 Y1 X2 Y2 [duration]"),
    ],
)
def test_ble_mode_and_absolute_coordinate_bounds_validation(routing_probe, line, expected):
    assert run_routing(routing_probe, "parse", line) == expected


@pytest.fixture(scope="module")
def dual_touch_probe(tmp_path_factory):
    compiler = shutil.which("c++")
    assert compiler is not None, "firmware host tests require a C++20 compiler"

    directory = tmp_path_factory.mktemp("hid_ble_touch")
    for filename in (
        "hid_bridge.ino",
        "abs_mouse.h",
        "protocol.h",
        "routing.h",
        "control_session.h",
        "ble_hid.h",
        "dual_hid.h",
        "gatt_control.h",
        "ota_session.h",
        "ota_service.h",
        "pairing_window.h",
    ):
        shutil.copyfile(HEADER_DIR / filename, directory / filename)
    stubs_dir = Path(__file__).with_name("firmware_stubs")
    for ota_stub in ("esp_ota_ops.h", "esp_system.h"):
        shutil.copyfile(stubs_dir / ota_stub, directory / ota_stub)
    (directory / "Preferences.h").write_text('#include "arduino_stubs.h"\n')
    (directory / "freertos").mkdir()
    for header in ("FreeRTOS.h", "portmacro.h"):
        (directory / "freertos" / header).write_text('#include "arduino_stubs.h"\n')
    for header in (
        "Arduino.h",
        "WiFi.h",
        "ESPmDNS.h",
        "esp_task_wdt.h",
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
    executable = directory / "session_cases"
    result = subprocess.run(
        [
            compiler,
            "-std=c++20",
            "-DENABLE_VOICE=0",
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


@pytest.mark.parametrize(
    "scenario",
    [
        "dual_relative_without_touch_subscription",
        "dual_raw_mouse_sequences_keep_one_backend",
        "dual_gatt_commands_refresh_path_before_dispatch",
        "dual_guard_rejects_relative_click_after_hotplug",
        "dual_authenticated_reset_interrupts_touch",
        "dual_ble_abs_touch_gestures_and_bounds",
        "dual_ble_mode_switch_and_usb_hotplug_release",
        "dual_ble_abs_hotplug_and_disconnect_release",
    ],
)
def test_dual_mode_ble_absolute_touch_runtime(dual_touch_probe, scenario):
    result = subprocess.run(
        [dual_touch_probe, scenario], capture_output=True, text=True, timeout=5
    )
    assert result.returncode == 0, result.stderr
