"""Scroll capability tests across usb_abs and ble_rel paths on the single unified firmware."""

import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
FIRMWARE = ROOT / "src" / "firmware" / "hid_bridge"
STUBS = Path(__file__).with_name("firmware_stubs")
PROBE = Path(__file__).with_name("firmware_sketch_probe.cpp")


@pytest.fixture(scope="session")
def unified_probe(tmp_path_factory):
    work = tmp_path_factory.mktemp("scroll_unified")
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
    reports = []
    wheels = []
    for line in result.stdout.decode("ascii").splitlines():
        key, _, value = line.partition("=")
        if key == "reply":
            reply = bytes.fromhex(value).decode("utf-8")
            if not reply.startswith(("status ", "warn ")):
                replies.append(reply)
        elif key == "report":
            reports.append(bytes.fromhex(value))
        elif key == "wheel":
            vertical, horizontal = value.split(",")
            wheels.append((int(vertical), int(horizontal)))
    return replies, reports, wheels


def signed_byte(value):
    return value - 256 if value >= 128 else value


def abs_wheels(reports):
    return [signed_byte(report[5]) for report in reports]


def test_absolute_vertical_scroll_emits_vertical_report(unified_probe):
    replies, reports, _ = run_scenario(unified_probe, "scroll_vertical")
    assert replies == ["ok hello", "1 ok"]
    assert abs_wheels(reports) == [-5]
    assert all(report[0] == 0 for report in reports)


def test_absolute_horizontal_scroll_fails_without_hid_report(unified_probe):
    replies, reports, _ = run_scenario(unified_probe, "scroll_horizontal")
    assert replies == ["ok hello", "1 err scroll horizontal unsupported in absolute mode"]
    assert reports == []


def test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal(unified_probe):
    replies, reports, _ = run_scenario(unified_probe, "scroll_mixed")
    assert replies == ["ok hello", "1 err scroll horizontal unsupported in absolute mode"]
    assert reports == []


def test_absolute_zero_scroll_is_ok_without_reports(unified_probe):
    replies, reports, _ = run_scenario(unified_probe, "scroll_zero")
    assert replies == ["ok hello", "1 ok"]
    assert reports == []


def test_ble_relative_vertical_scroll_emits_vertical_component(unified_probe):
    replies, _, wheels = run_scenario(unified_probe, "ble_scroll_vertical")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(-5, 0)]


def test_ble_relative_horizontal_scroll_emits_horizontal_component(unified_probe):
    replies, _, wheels = run_scenario(unified_probe, "ble_scroll_horizontal")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(0, 3)]


def test_ble_relative_mixed_scroll_emits_both_components(unified_probe):
    replies, _, wheels = run_scenario(unified_probe, "ble_scroll_mixed")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(-5, 3)]


def test_ble_relative_zero_scroll_is_ok_without_reports(unified_probe):
    replies, _, wheels = run_scenario(unified_probe, "ble_scroll_zero")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == []


def test_readme_documents_unified_scroll_support_matrix():
    text = (FIRMWARE / "README.md").read_text(encoding="utf-8")
    assert "|`scroll V H`|" in text
    assert "|`usb_abs`|yes|no; returns `err scroll horizontal unsupported in absolute mode`|" in text
    assert "|`ble_abs` / `ble_rel`|yes|yes|" in text
