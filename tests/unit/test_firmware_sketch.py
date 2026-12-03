"""End-to-end protocol tests against the real unified hid_bridge.ino sketch.

The sketch is compiled as native C++ with an Arduino/BLE shim so the tests drive
processLine, runCommand, path guard enforcement and the byte loop that the board runs.

Retired legacy tests removed in t047 (replaced below by unified pointer-only tests):
- test_type_preserves_whitespace_through_the_sketch / test_type_empty_payload_is_valid /
  test_request_line_at_512_bytes_executes / test_unauthenticated_overlong_request_is_auth_failure:
  depended on the retired USB physical keyboard HID descriptor and `type` execution contract.
"""

import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
FIRMWARE = ROOT / "src" / "firmware" / "hid_bridge"
STUBS = Path(__file__).with_name("firmware_stubs")
PROBE = Path(__file__).with_name("firmware_sketch_probe.cpp")


@pytest.fixture(scope="session")
def probe(tmp_path_factory):
    work = tmp_path_factory.mktemp("firmware_sketch")
    sketch = work / "sketch.cpp"
    shutil.copyfile(FIRMWARE / "hid_bridge.ino", sketch)
    binary = work / "probe"
    subprocess.run(
        [
            "g++",
            "-std=c++17",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-Wno-unused-parameter",
            "-Wno-unused-const-variable",
            "-DENABLE_WIFI_DEBUG=1",
            "-DENABLE_VOICE=0",
            "-I",
            str(STUBS),
            "-I",
            str(FIRMWARE),
            str(sketch),
            str(STUBS / "stubs.cpp"),
            str(PROBE),
            "-o",
            str(binary),
        ],
        check=True,
        capture_output=True,
    )
    return binary


def run_scenario(probe, scenario):
    result = subprocess.run([str(probe), scenario], capture_output=True, check=True, timeout=30)
    replies = []
    typed = b""
    reports = []
    keypresses = b""
    release_all = 0
    consumers = b""
    consumer_releases = 0
    for line in result.stdout.decode("ascii").splitlines():
        key, _, value = line.partition("=")
        if key == "reply":
            reply = bytes.fromhex(value).decode("utf-8")
            if not reply.startswith("status "):
                replies.append(reply)
        elif key == "typed":
            typed = bytes.fromhex(value)
        elif key == "report":
            reports.append(bytes.fromhex(value))
        elif key == "keypress":
            keypresses = bytes.fromhex(value)
        elif key == "release_all":
            release_all = int(value)
        elif key == "consumer":
            consumers = bytes.fromhex(value)
        elif key == "consumer_release":
            consumer_releases = int(value)
        elif key == "stalled":
            raise AssertionError(f"sketch stalled with {value} pending bytes")
    assert consumers == b""
    return replies, typed, reports, keypresses, release_all, consumer_releases


def test_overlong_request_fails_with_id_and_runs_no_hid(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "overflow_with_id")
    assert replies == ["ok hello", "7 err line too long", "2 ok"]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_overlong_request_without_id_fails_and_keeps_link(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "overflow_without_id")
    assert replies == ["ok hello", "err line too long", "2 ok"]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_unauthenticated_overlong_request_is_auth_failure_and_releases_pointer_and_consumer(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "unauthenticated_overflow")
    assert replies == ["err auth"]
    assert typed == b""
    # Bad auth disconnects and sends one safety release across pointer + consumer (no physical keyboard).
    assert reports == [bytes(6)]
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 1


def test_keyboard_commands_rejected_without_hid_output(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "keyboard_disabled")
    assert replies == [
        "ok hello",
        "1 err keyboard disabled",
        "2 err keyboard disabled",
        "3 ok",
    ]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_tcp_in_mode_enforces_active_path_guard(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "tcp_in_mode_guard")
    assert replies == ["ok hello", "1 err pointer path changed", "2 ok"]
    assert typed == b""
    assert [report.hex() for report in reports] == [
        "006400c80000",
        "016400c80000",
        "006400c80000",
    ]
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_malformed_in_mode_commands_return_usage_without_hid_output(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "malformed_in_mode")
    usage = "err usage: in_mode usb_abs|ble_abs|ble_rel POINTER_COMMAND"
    assert replies == [
        "ok hello",
        f"1 {usage}",
        f"2 {usage}",
        f"3 {usage}",
        "4 ok",
    ]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_malformed_commands_reply_usage_and_touch_no_hid(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "malformed")
    assert replies == [
        "ok hello",
        "1 err usage: tap X Y",
        "2 err usage: tap X Y",
        "3 err usage: abs X Y",
        "4 err usage: hold X Y [ms]",
        "5 err usage: scroll V H",
        "6 err usage: move DX DY [step]",
        "7 ok",
    ]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_valid_tap_emits_move_press_release(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "valid_tap")
    assert replies == ["ok hello", "1 ok"]
    assert typed == b""
    assert [report.hex() for report in reports] == [
        "006400c80000",
        "016400c80000",
        "006400c80000",
    ]
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_request_line_at_512_bytes_executes_ping_without_overflow(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "boundary_512_ping")
    assert replies == ["ok hello", "1 ok", "2 ok"]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_request_line_at_513_bytes_is_rejected(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "boundary_513_ping")
    assert replies == ["ok hello", "1 err line too long", "2 ok"]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_sketch_gatt_ota_upgrade_releases_hid_blocks_input_and_commits_slot(probe):
    result = subprocess.run(
        [str(probe), "gatt_ota_happy_and_input_lock"], capture_output=True, check=True, timeout=30
    )
    lines = result.stdout.decode("utf-8").splitlines()
    gatt = [line[5:] for line in lines if line.startswith("gatt=")]
    assert "ctrl|ok hello" in gatt
    assert "ctrl|1 ok" in gatt
    assert any(item.startswith("ctrl|2 ok {") and '"slot":"app1"' in item for item in gatt)
    assert "ctrl|3 err ota in progress" in gatt
    assert "ota|ack 256" in gatt
    assert "ota|ack 512" in gatt
    assert 'ctrl|4 ok {"slot":"app1","reboot":true}' in gatt
    assert (
        "boot_slot=1 ota_open=0 written=512 restarts=1 mouse_events=press:1,release:1 last_buttons=0 sha_match=1 nvs_phone=aa:bb:cc:dd:ee:01"
        in lines
    )


def test_sketch_gatt_ota_abort_and_disconnect_preserve_boot_slot_and_restore_hid(probe):
    result = subprocess.run(
        [str(probe), "gatt_ota_disconnect_and_abort_unlock"], capture_output=True, check=True, timeout=30
    )
    lines = result.stdout.decode("utf-8").splitlines()
    gatt = [line[5:] for line in lines if line.startswith("gatt=")]
    assert "ctrl|2 ok" in gatt
    assert "ctrl|3 ok" in gatt
    assert any(item.startswith("ctrl|4 ok {") and '"slot":"app1"' in item for item in gatt)
    assert "ctrl|5 ok" in gatt
    assert any(item.startswith("ctrl|6 ok {") and '"slot":"app1"' in item for item in gatt)
    assert 'ctrl|7 ok {"slot":"app1","reboot":true}' in gatt
    assert "disc_slot=0 aborts=2 disc_open=0 final_slot=1" in lines


def test_sketch_gatt_ota_rejects_unencrypted_unauth_tcp_and_preserves_reboot_grace(probe):
    result = subprocess.run(
        [str(probe), "gatt_ota_auth_and_security_guards"], capture_output=True, check=True, timeout=30
    )
    lines = result.stdout.decode("utf-8").splitlines()
    gatt = [line[5:] for line in lines if line.startswith("gatt=")]
    replies = [bytes.fromhex(line[6:]).decode("utf-8") for line in lines if line.startswith("reply=")]
    assert gatt.count("ctrl|err auth") == 6
    assert "ctrl|ok hello" in gatt
    assert 'ctrl|7 ok {"slot":"app1","reboot":true}' in gatt
    assert "ctrl|8 err ota rebooting" in gatt
    assert "1 err ota requires ble" in replies
    assert "2 err ota requires ble" in replies
    assert "3 err ota requires ble" in replies
    assert "rejected_unenc=3 unenc_open=0 unauth_open=0 boot_slot=1 restarts=1" in lines


def test_sketch_boot_selftest_defers_confirmation_and_reports_rollback(probe):
    result = subprocess.run(
        [str(probe), "ota_boot_confirm_and_rollback_report"], capture_output=True, check=True, timeout=30
    )
    lines = result.stdout.decode("utf-8").splitlines()
    assert "confirm_before=0 confirm_after=1" in lines
    gatt = [line[5:] for line in lines if line.startswith("gatt=")]
    assert any(
        item.startswith("ctrl|1 ok ")
        and '"slot":"app0"' in item
        and '"rollback_detected":true' in item
        and '"last_invalid":"app1"' in item
        for item in gatt
    )
