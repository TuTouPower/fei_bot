"""Scroll capability tests for both mouse builds.

The sketch is compiled twice: the default absolute build and USE_ABS_MOUSE=0.
The absolute build assertions inspect the real AbsMouse HID reports. The relative
build records the wheel/pan arguments handed to the USBHIDMouse device shim.
"""

import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
FIRMWARE = ROOT / "src" / "firmware" / "hid_bridge"
STUBS = Path(__file__).with_name("firmware_stubs")
PROBE = Path(__file__).with_name("firmware_sketch_probe.cpp")


def build_probe(tmp_path_factory, name, extra_flags):
    work = tmp_path_factory.mktemp(name)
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
            *extra_flags,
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


@pytest.fixture(scope="session")
def abs_probe(tmp_path_factory):
    return build_probe(tmp_path_factory, "scroll_abs", [])


@pytest.fixture(scope="session")
def rel_probe(tmp_path_factory):
    return build_probe(tmp_path_factory, "scroll_rel", ["-DUSE_ABS_MOUSE=0"])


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


def test_absolute_vertical_scroll_emits_vertical_report(abs_probe):
    replies, reports, _ = run_scenario(abs_probe, "scroll_vertical")
    assert replies == ["ok hello", "1 ok"]
    assert abs_wheels(reports) == [-5]
    assert all(report[0] == 0 for report in reports)


def test_absolute_horizontal_scroll_fails_without_hid_report(abs_probe):
    replies, reports, _ = run_scenario(abs_probe, "scroll_horizontal")
    assert replies == ["ok hello", "1 err scroll horizontal unsupported in absolute mode"]
    assert reports == []


def test_absolute_mixed_scroll_fails_instead_of_dropping_horizontal(abs_probe):
    replies, reports, _ = run_scenario(abs_probe, "scroll_mixed")
    assert replies == ["ok hello", "1 err scroll horizontal unsupported in absolute mode"]
    assert reports == []


def test_absolute_zero_scroll_is_ok_without_reports(abs_probe):
    replies, reports, _ = run_scenario(abs_probe, "scroll_zero")
    assert replies == ["ok hello", "1 ok"]
    assert reports == []


def test_relative_vertical_scroll_emits_vertical_component(rel_probe):
    replies, _, wheels = run_scenario(rel_probe, "scroll_vertical")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(-5, 0)]


def test_relative_horizontal_scroll_emits_horizontal_component(rel_probe):
    replies, _, wheels = run_scenario(rel_probe, "scroll_horizontal")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(0, 3)]


def test_relative_mixed_scroll_emits_both_components(rel_probe):
    replies, _, wheels = run_scenario(rel_probe, "scroll_mixed")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == [(-5, 3)]


def test_relative_zero_scroll_is_ok_without_reports(rel_probe):
    replies, _, wheels = run_scenario(rel_probe, "scroll_zero")
    assert replies == ["ok hello", "1 ok"]
    assert wheels == []


def test_readme_documents_the_scroll_support_matrix():
    text = (FIRMWARE / "README.md").read_text(encoding="utf-8")
    assert "|`scroll V H`|" in text
    assert (
        "|absolute (default)|yes|no; returns `err scroll horizontal unsupported in absolute mode`|"
        in text
    )
    assert "|relative (`USE_ABS_MOUSE=0`)|yes|yes|" in text
