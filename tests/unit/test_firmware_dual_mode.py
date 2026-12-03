"""Native tests for dual-mode path routing and the BLE GATT control session.

The probe compiles routing.h and control_session.h, which are the same headers
hid_bridge.ino includes, so these assertions exercise production decision code
without a board attached.
"""

import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
PROBE = Path(__file__).with_name("dual_mode_probe.cpp")


@pytest.fixture(scope="module")
def probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("dual_mode") / "probe"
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


def run_probe(probe, *args, payload=b""):
    result = subprocess.run(
        [str(probe), *args], input=payload, capture_output=True, check=True, timeout=10
    )
    return result.stdout.decode("ascii")


# --- AC-002: path selection and absolute-command gating -------------------------


@pytest.mark.parametrize(
    ("usb", "ble", "expected"),
    [
        ("1", "0", "usb_abs"),
        ("1", "1", "usb_abs"),
        ("0", "1", "ble_rel"),
        ("0", "0", "ble_rel"),
    ],
)
def test_active_path_prefers_mounted_usb(probe, usb, ble, expected):
    assert run_probe(probe, "path", usb, ble) == expected


@pytest.mark.parametrize("command", ["abs 1 2", "tap 1 2", "hold 1 2", "swipe 1 2 3 4"])
def test_absolute_commands_allowed_only_on_usb_path(probe, command):
    assert run_probe(probe, "allowed", "1", "0", command) == "1"
    assert run_probe(probe, "allowed", "0", "1", command) == "0"


@pytest.mark.parametrize(
    "command",
    [
        "move 40 -20",
        "flick 40 -20",
        "press",
        "release",
        "click",
        "press_for 200",
        "scroll -3 0",
        "type hello",
        "key enter",
        "homescreen",
        "back",
        "home",
        "status",
        "unpair",
        "ping",
    ],
)
def test_relative_and_utility_commands_allowed_on_ble_path(probe, command):
    assert run_probe(probe, "allowed", "0", "1", command) == "1"


def test_malformed_command_is_not_considered_allowed(probe):
    assert run_probe(probe, "allowed", "1", "0", "tap 1") == "0"


# --- AC-003: GATT session auth, validation and release --------------------------


def session_lines(probe, frames, token="tok3n", timeout="60000"):
    payload = "".join(f"{ms}|{frame}\n" for ms, frame in frames)
    return run_probe(probe, "session", token, timeout, payload=payload.encode())


def test_unauthenticated_input_command_is_rejected_without_command(probe):
    out = session_lines(probe, [(100, "1 ping"), (110, "2 move 40 0")])
    lines = out.strip().splitlines()
    assert lines[0] == (
        f"kind=rejected release=0 reply={b'err auth'.hex()} id= cmd=unknown auth=0 epoch=0"
    )
    assert lines[1] == (
        f"kind=rejected release=0 reply={b'err auth'.hex()} id= cmd=unknown auth=0 epoch=0"
    )


def test_authentication_failure_does_not_echo_the_frame(probe):
    reply = session_lines(probe, [(100, "hello wrong-token")])
    assert f"reply={b'err auth'.hex()} " in reply


def test_wrong_then_correct_hello_authenticates(probe):
    out = session_lines(
        probe,
        [(100, "hello wrong"), (110, "hello tok3n"), (120, "7 ping")],
    )
    lines = out.strip().splitlines()
    assert lines[0].startswith("kind=auth_fail release=0 reply=")
    assert " auth=0 " in lines[0]
    assert lines[1].startswith("kind=hello release=0 reply=")
    assert " auth=1 " in lines[1]
    assert lines[2] == (
        f"kind=command release=0 reply= id={b'7'.hex()} cmd=ping auth=1 epoch=2"
    )


def test_oversized_frame_is_rejected_and_keeps_session(probe):
    long_frame = "1 type " + "x" * 600
    out = session_lines(
        probe,
        [(100, "hello tok3n"), (110, long_frame), (120, "2 ping")],
    )
    lines = out.strip().splitlines()
    assert lines[1] == (
        f"kind=rejected release=0 reply={b'err line too long'.hex()} "
        "id= cmd=unknown auth=1 epoch=1"
    )
    assert lines[2].startswith("kind=command")
    assert "cmd=ping" in lines[2]


def test_bad_request_id_and_bad_parameters_are_rejected(probe):
    out = session_lines(
        probe,
        [
            (100, "hello tok3n"),
            (110, "abc ping"),
            (120, "2 tap 1 2 3"),
            (130, "3 abs 0 32768"),
        ],
    )
    lines = out.strip().splitlines()
    assert lines[1] == (
        f"kind=rejected release=0 reply={b'err missing request id'.hex()} "
        "id= cmd=unknown auth=1 epoch=1"
    )
    assert lines[2].startswith(f"kind=rejected release=0 reply={b'err usage: tap X Y'.hex()}")
    assert lines[3].startswith(f"kind=rejected release=0 reply={b'err usage: abs X Y'.hex()}")


def test_session_timeout_releases_and_deauthenticates(probe):
    out = session_lines(
        probe,
        [(100, "hello tok3n"), (200, "1 ping"), (10200, "2 ping")],
        timeout="5000",
    )
    lines = out.strip().splitlines()
    assert lines[1].startswith("kind=command")
    assert lines[2] == (
        f"kind=timed_out release=1 reply={b'err auth'.hex()} id= cmd=unknown auth=0 epoch=1"
    )


def test_timeout_is_detectable_without_an_incoming_frame(probe):
    assert run_probe(probe, "timeout_check", "tok3n", "60000", "60101") == "1"
    assert run_probe(probe, "timeout_check", "tok3n", "60000", "60100") == "0"


def test_reauth_handover_releases_held_inputs(probe):
    out = session_lines(
        probe,
        [(100, "hello tok3n"), (200, "1 press"), (300, "hello tok3n")],
    )
    lines = out.strip().splitlines()
    assert lines[1].startswith("kind=command")
    assert lines[2].startswith("kind=hello release=1")
    assert " auth=1 " in lines[2]


def test_disconnect_arms_one_release_and_deauthenticates(probe):
    assert run_probe(probe, "disconnect", "tok3n") == "release=1 second=0 auth=0"


def test_unpair_requires_authenticated_gatt_session(probe):
    out = session_lines(
        probe,
        [(100, "1 unpair"), (110, "hello tok3n"), (120, "2 unpair")],
    )
    lines = out.strip().splitlines()
    assert lines[0] == (
        f"kind=rejected release=0 reply={b'err auth'.hex()} id= cmd=unknown auth=0 epoch=0"
    )
    assert lines[2] == (
        f"kind=command release=0 reply= id={b'2'.hex()} cmd=unpair auth=1 epoch=1"
    )
