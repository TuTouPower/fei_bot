"""Absolute swipe duration tests against the real hid_bridge.ino.

The sketch is compiled with the Arduino shim, whose HID report log records the
fake clock time of every report. Assertions therefore measure press-to-release
wall time and the final pointer position emitted by the production code.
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
def abs_probe(tmp_path_factory):
    work = tmp_path_factory.mktemp("firmware_swipe")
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
    reports = []
    replies = []
    for line in result.stdout.decode("ascii").splitlines():
        key, _, value = line.partition("=")
        if key == "report":
            data = bytes.fromhex(value)
            reports.append(
                {
                    "buttons": data[0],
                    "x": data[1] | (data[2] << 8),
                    "y": data[3] | (data[4] << 8),
                    "wheel": data[5],
                }
            )
        elif key == "report_time":
            reports[-1]["at_ms"] = int(value)
        elif key == "reply":
            reply = bytes.fromhex(value).decode("utf-8")
            if not reply.startswith(("status ", "warn ")):
                replies.append(reply)
    return replies, reports


def press_and_release(reports):
    press_index = next(
        (index for index, report in enumerate(reports) if report["buttons"] == 1), None
    )
    assert press_index is not None, "swipe never pressed the left button"
    release_index = next(
        (
            index
            for index in range(press_index + 1, len(reports))
            if reports[index]["buttons"] == 0
        ),
        None,
    )
    assert release_index is not None, "swipe never released the left button after pressing"
    assert release_index == len(reports) - 1, "swipe sent reports after releasing the button"
    return reports[press_index:release_index], reports[release_index:]


@pytest.mark.parametrize(
    ("scenario", "duration", "target"),
    [
        ("swipe_long_slow", 2000, (1000, 0)),
        ("swipe_zero_distance", 300, (500, 500)),
        ("swipe_min_duration", 100, (100, 0)),
        ("swipe_far_max_duration", 2000, (32767, 0)),
        ("swipe_short_distance_long_duration", 1500, (10, 0)),
        ("swipe_with_report_cost", 2000, (1000, 0)),
        ("swipe_far_min_duration", 100, (32767, 0)),
    ],
)
def test_swipe_press_to_release_matches_requested_duration(abs_probe, scenario, duration, target):
    replies, reports = run_scenario(abs_probe, scenario)
    assert replies[-1] == "1 ok"
    pressed, released = press_and_release(reports)
    interval = released[-1]["at_ms"] - pressed[0]["at_ms"]
    assert abs(interval - duration) <= 2


@pytest.mark.parametrize(
    ("scenario", "target"),
    [
        ("swipe_long_slow", (1000, 0)),
        ("swipe_zero_distance", (500, 500)),
        ("swipe_min_duration", (100, 0)),
        ("swipe_far_max_duration", (32767, 0)),
        ("swipe_short_distance_long_duration", (10, 0)),
        ("swipe_with_report_cost", (1000, 0)),
        ("swipe_far_min_duration", (32767, 0)),
    ],
)
def test_swipe_ends_at_target_and_releases_button(abs_probe, scenario, target):
    _, reports = run_scenario(abs_probe, scenario)
    pressed, _ = press_and_release(reports)
    assert (pressed[-1]["x"], pressed[-1]["y"]) == target
    assert reports[-1]["buttons"] == 0


@pytest.mark.parametrize(
    ("scenario", "start", "target", "minimum_pressed", "has_interior"),
    [
        ("swipe_long_slow", (0, 0), (1000, 0), 2, True),
        ("swipe_min_duration", (0, 0), (100, 0), 1, True),
        ("swipe_far_max_duration", (0, 0), (32767, 0), 2, True),
        ("swipe_short_distance_long_duration", (0, 0), (10, 0), 1, False),
        ("swipe_zero_distance", (500, 500), (500, 500), 1, False),
        ("swipe_far_min_duration", (0, 0), (32767, 0), 2, True),
    ],
)
def test_movement_reports_happen_while_button_is_held(
    abs_probe, scenario, start, target, minimum_pressed, has_interior
):
    _, reports = run_scenario(abs_probe, scenario)
    press_index = next(index for index, report in enumerate(reports) if report["buttons"] == 1)
    release_index = next(
        index
        for index, report in enumerate(reports[press_index + 1 :], start=press_index + 1)
        if report["buttons"] == 0
    )
    assert release_index == len(reports) - 1
    pressed = reports[press_index:release_index]
    assert all(report["buttons"] == 1 for report in pressed)
    assert len(pressed) >= minimum_pressed
    interior = [
        report
        for report in pressed
        if (report["x"], report["y"]) not in {start, target}
    ]
    assert bool(interior) == has_interior
    if scenario in {"swipe_long_slow", "swipe_far_max_duration", "swipe_far_min_duration"}:
        half = len(pressed) // 2
        assert any(report in interior for report in pressed[:half])
        assert any(report in interior for report in pressed[half:])
        halfway = pressed[0]["at_ms"] + (reports[-1]["at_ms"] - pressed[0]["at_ms"]) // 2
        nearest = max(
            (report for report in pressed if report["at_ms"] <= halfway),
            key=lambda report: report["at_ms"],
        )
        progress = (nearest["x"] - start[0]) / (target[0] - start[0])
        assert 0.25 <= progress <= 0.75
    if scenario == "swipe_far_min_duration":
        span = pressed[-1]["at_ms"] - pressed[1]["at_ms"]
        average_interval = span / (len(pressed) - 2)
        assert average_interval >= 1.8
