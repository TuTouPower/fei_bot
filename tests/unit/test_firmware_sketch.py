"""End-to-end protocol tests against the real hid_bridge.ino sketch.

The sketch is compiled as native C++ with an Arduino shim so the tests drive
processLine, runCommand, typeText and the byte loop that the board runs.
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
            replies.append(bytes.fromhex(value).decode("utf-8"))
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


def test_unauthenticated_overlong_request_is_auth_failure(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "unauthenticated_overflow")
    assert replies == ["err auth"]
    assert typed == b""
    # Bad auth disconnects, which sends exactly one existing all-zero safety release.
    assert reports == [bytes(6)]
    assert keypresses == b""
    assert release_all == 1
    assert consumer_releases == 1


def test_type_preserves_whitespace_through_the_sketch(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "type_whitespace")
    assert replies == ["ok hello", "1 ok"]
    assert typed == b"a  b   "
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_type_empty_payload_is_valid(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "type_empty")
    assert replies == ["ok hello", "1 ok", "2 ok"]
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


def test_request_line_at_512_bytes_executes(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "boundary_512")
    assert replies == ["ok hello", "1 ok", "2 ok"]
    assert typed == b"y" * 505
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0


def test_request_line_at_513_bytes_is_rejected(probe):
    replies, typed, reports, keypresses, release_all, consumer_releases = run_scenario(probe, "boundary_513")
    assert replies == ["ok hello", "1 err line too long", "2 ok"]
    assert typed == b""
    assert reports == []
    assert keypresses == b""
    assert release_all == 0
    assert consumer_releases == 0
