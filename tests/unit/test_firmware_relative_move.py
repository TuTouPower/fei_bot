"""Unified firmware BLE relative-mouse tests for the move/flick execution budget.

Compiles the unified hid_bridge.ino with ENABLE_WIFI_DEBUG=1 and drives the real
ble_rel execution path (USB unmounted, BLE paired without touchscreen subscription).

Retired legacy tests removed in t047 (replaced by unified ble_rel equivalents below):
- test_relative_flick_after_peer_close_never_presses /
  test_relative_move_stops_when_session_drops_and_next_session_works /
  test_relative_flick_releases_held_button_when_session_drops:
  depended on the retired single-mode USE_ABS_MOUSE=0 USB keyboard (`release_all==1`)
  and USBHIDMouse (`release:255`) contract.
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
def rel_probe(tmp_path_factory):
    work = tmp_path_factory.mktemp("firmware_relative")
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
    result = subprocess.run([str(probe), scenario], capture_output=True, check=True, timeout=60)
    replies = []
    moves = []
    events = []
    clock = None
    release_all = None
    keypresses = b""
    consumer_releases = None
    for line in result.stdout.decode("ascii").splitlines():
        key, _, value = line.partition("=")
        if key == "reply":
            reply = bytes.fromhex(value).decode("utf-8")
            if not reply.startswith(("status ", "warn ")):
                replies.append(reply)
        elif key == "move":
            dx, dy = value.split(",")
            moves.append((int(dx), int(dy)))
        elif key == "event":
            events.append(value)
        elif key == "clock":
            clock = int(value)
        elif key == "release_all":
            release_all = int(value)
        elif key == "keypress":
            keypresses = bytes.fromhex(value)
        elif key == "consumer_release":
            consumer_releases = int(value)
    return replies, moves, events, clock, release_all, keypresses, consumer_releases


def test_relative_move_within_budget_moves_and_replies_ok(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_move_ok")
    assert replies == ["ok hello", "1 ok", "2 ok"]
    assert moves == [(10, 10)] * 10
    assert events == []


def test_relative_move_over_budget_is_rejected_without_hid_output(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_move_over_budget")
    assert replies == ["ok hello", "1 err move exceeds budget", "2 ok"]
    assert moves == []
    assert events == []


def test_relative_move_budget_boundary_accepts_1200ms(rel_probe):
    replies, moves, _, clock, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_move_edge_ok")
    assert replies == ["ok hello", "1 ok"]
    assert moves == [(2, 0)] * 150
    assert clock == 1200


def test_relative_move_budget_boundary_rejects_1600ms(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_move_edge_over")
    assert replies == ["ok hello", "1 err move exceeds budget"]
    assert moves == []
    assert events == []


def test_relative_flick_within_budget_presses_moves_and_releases(rel_probe):
    replies, moves, events, _, release_all, keypresses, _ = run_scenario(rel_probe, "rel_flick_ok")
    assert replies == ["ok hello", "1 ok"]
    assert moves == [(10, 10)] * 10
    assert events == ["press:1", "release:1"]
    assert release_all == 0
    assert keypresses == b""


def test_unified_ble_rel_flick_after_peer_close_never_presses(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(
        rel_probe, "rel_flick_after_peer_close"
    )
    assert "press:1" not in events
    assert events == ["release:neutral"]
    assert replies == [
        "ok hello",
        "1 err disconnected",
        "2 err disconnected",
        "ok hello",
        "9 ok",
    ]
    assert 0 < len(moves) < 10
    assert release_all == 0
    assert keypresses == b""
    assert consumer_releases == 1


def test_relative_move_stops_when_reports_exceed_wall_clock_budget(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_move_runtime_overrun")
    assert replies == ["ok hello", "1 err move exceeds budget"]
    assert 0 < len(moves) < 30
    assert "press" not in events


def test_relative_flick_over_budget_never_presses(rel_probe):
    replies, moves, events, _, release_all, keypresses, consumer_releases = run_scenario(rel_probe, "rel_flick_over_budget")
    assert replies == ["ok hello", "1 err flick exceeds budget"]
    assert moves == []
    assert events == []


def test_unified_ble_rel_move_stops_when_session_drops_and_next_session_works(rel_probe):
    replies, moves, events, clock, release_all, keypresses, consumer_releases = run_scenario(
        rel_probe, "rel_move_interrupted"
    )
    assert 0 < len(moves) < 20
    assert events == ["release:neutral"]
    assert release_all == 0
    assert keypresses == b""
    assert consumer_releases == 1
    assert clock >= 25
    assert replies == ["ok hello", "1 err disconnected", "ok hello", "9 ok"]


def test_unified_ble_rel_flick_releases_held_button_when_session_drops(rel_probe):
    replies, moves, events, clock, release_all, keypresses, consumer_releases = run_scenario(
        rel_probe, "rel_flick_interrupted"
    )
    assert 0 < len(moves) < 20
    assert events == ["press:1", "release:1"]
    assert release_all == 0
    assert keypresses == b""
    assert consumer_releases == 1
    assert clock >= 25
    assert replies == ["ok hello", "1 err disconnected", "ok hello", "9 ok"]
