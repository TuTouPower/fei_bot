"""Host tests for USB HID Digitizer Touchscreen descriptor, reports, and wheel separation.

Supersedes retired 6-byte AbsMouse swipe tests formerly in `tests/unit/test_firmware_swipe.py`.
"""

import shutil
import struct
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
FIRMWARE = ROOT / "src" / "firmware" / "hid_bridge"
STUBS = Path(__file__).with_name("firmware_stubs")
PROBE = Path(__file__).with_name("firmware_usb_touch_probe.cpp")


@pytest.fixture(scope="module")
def usb_probe(tmp_path_factory):
    work = tmp_path_factory.mktemp("firmware_usb_touch")
    sketch = work / "sketch.cpp"
    shutil.copyfile(FIRMWARE / "hid_bridge.ino", sketch)
    binary = work / "probe"
    result = subprocess.run(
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
        capture_output=True,
        text=True,
    )
    assert result.returncode == 0, result.stderr
    return binary


def run_probe(probe, scenario):
    res = subprocess.run([str(probe), scenario], capture_output=True, text=True, check=True, timeout=30)
    replies = []
    client_replies = {}
    reports = []
    meta = {}
    for line in res.stdout.splitlines():
        key, _, val = line.partition("=")
        if key == "reply":
            if not val.startswith(("status ", "warn ")):
                replies.append(val)
        elif key == "creply":
            idx_s, _, msg = val.partition(":")
            if not msg.startswith(("status ", "warn ")):
                client_replies.setdefault(int(idx_s), []).append(msg)
        elif key == "report":
            rid_s, at_s, hex_s = val.split(":")
            reports.append({"id": int(rid_s), "at_ms": int(at_s), "data": bytes.fromhex(hex_s)})
        else:
            meta[key] = val
    meta["_client_replies"] = client_replies
    return replies, reports, meta


def parse_touch_report(item):
    assert item["id"] == 10 and len(item["data"]) == 7, f"expected 7-byte TouchReport on id=10, got {item}"
    flags, contact_id, x, y, count = struct.unpack("<BBHHB", item["data"])
    return {
        "id": item["id"],
        "at_ms": item["at_ms"],
        "tip": flags & 1,
        "flags": flags,
        "contact_id": contact_id,
        "x": x,
        "y": y,
        "contact_count": count,
    }


def parse_wheel_report(item):
    assert item["id"] == 12 and len(item["data"]) == 4, f"expected 4-byte WheelReport on id=12, got {item}"
    buttons, rx, ry, wheel = struct.unpack("<Bbbb", item["data"])
    return {"id": item["id"], "buttons": buttons, "x": rx, "y": ry, "wheel": wheel}


def inspect_hid_collections(desc: bytes):
    """Minimal USB HID item walker returning top-level collections & report items."""
    collections = []
    stack = []
    usage_page = 0
    usages = []
    logical_min = 0
    logical_max = 0
    physical_min = 0
    physical_max = 0
    report_size = 0
    report_count = 0
    report_id = 0
    i = 0
    while i < len(desc):
        b = desc[i]
        i += 1
        assert b != 0xFE, "long items unsupported"
        size_code = b & 0x03
        size = 4 if size_code == 3 else size_code
        itype = (b >> 2) & 0x03
        tag = (b >> 4) & 0x0F
        raw = desc[i : i + size]
        i += size
        uval = int.from_bytes(raw, "little", signed=False)
        sval = int.from_bytes(raw, "little", signed=True)
        if itype == 1:  # Global
            if tag == 0:
                usage_page = uval
            elif tag == 1:
                logical_min = sval
            elif tag == 2:
                logical_max = uval if uval == 32767 else sval
            elif tag == 3:
                physical_min = sval
            elif tag == 4:
                physical_max = uval if uval == 32767 else sval
            elif tag == 7:
                report_size = uval
            elif tag == 8:
                report_id = uval
            elif tag == 9:
                report_count = uval
        elif itype == 2:  # Local
            if tag == 0:
                usages.append((usage_page, uval))
        elif itype == 0:  # Main
            if tag == 0xA:  # Collection
                col = {
                    "type": uval,
                    "usage": usages[-1] if usages else (usage_page, 0),
                    "items": [],
                    "children": [],
                }
                if not stack:
                    collections.append(col)
                else:
                    stack[-1]["children"].append(col)
                stack.append(col)
                usages.clear()
            elif tag == 0xC:  # End Collection
                stack.pop()
                usages.clear()
            elif tag in (0x8, 0x9, 0xB):  # Input/Output/Feature
                kind = {0x8: "input", 0x9: "output", 0xB: "feature"}[tag]
                stack[-1]["items"].append(
                    {
                        "kind": kind,
                        "report_id": report_id,
                        "bits": report_size * report_count,
                        "logical": (logical_min, logical_max),
                        "physical": (physical_min, physical_max),
                        "usages": list(usages),
                        "flags": uval,
                    }
                )
                usages.clear()
    return collections


def flatten_items(col):
    items = list(col["items"])
    for child in col["children"]:
        items.extend(flatten_items(child))
    return items


def test_usb_hid_descriptor_uses_digitizer_touchscreen_with_separated_wheel_and_no_keyboard(usb_probe):
    _, _, meta = run_probe(usb_probe, "descriptor")
    desc = bytes.fromhex(meta["desc"])
    assert int(meta["added_desc_len"]) == len(desc)
    cols = inspect_hid_collections(desc)
    assert len(cols) == 2
    touch_col, wheel_col = cols

    # Top-level Digitizers / Touch Screen (0x0D / 0x04) Application collection
    assert touch_col["type"] == 0x01
    assert touch_col["usage"] == (0x0D, 0x04)
    touch_items = flatten_items(touch_col)
    touch_usages = [u for it in touch_items for u in it["usages"]]
    assert (0x0D, 0x42) in touch_usages  # Tip Switch
    assert (0x0D, 0x51) in touch_usages  # Contact Identifier
    assert (0x01, 0x30) in touch_usages  # X
    assert (0x01, 0x31) in touch_usages  # Y
    assert (0x0D, 0x54) in touch_usages  # Contact Count
    assert (0x0D, 0x55) in touch_usages  # Contact Count Maximum
    assert (0x01, 0x38) not in touch_usages  # Wheel MUST NOT pollute Touchscreen
    assert (0x01, 0x02) not in touch_usages

    xy_item = next(it for it in touch_items if (0x01, 0x30) in it["usages"])
    assert xy_item["logical"] == (0, 32767)
    assert xy_item["physical"] == (0, 32767)
    assert xy_item["flags"] == 0x02  # Data, Var, Abs
    assert sum(it["bits"] for it in touch_items if it["report_id"] == 10 and it["kind"] == "input") == 56

    feat_item = next(it for it in touch_items if it["report_id"] == 11 and it["kind"] == "feature")
    assert feat_item["bits"] == 8 and feat_item["logical"][1] >= 2
    assert meta["feat11"] == "1:2"
    assert meta["feat_rejects"] == "0,0,0"

    # Separated Consumer Control Application wrapping Mouse Physical + Relative Wheel
    assert wheel_col["type"] == 0x01
    assert wheel_col["usage"] == (0x0C, 0x01)
    assert len(wheel_col["children"]) == 1
    mouse_phys = wheel_col["children"][0]
    assert mouse_phys["type"] == 0x00 and mouse_phys["usage"] == (0x01, 0x02)
    wheel_items = flatten_items(wheel_col)
    assert sum(it["bits"] for it in wheel_items if it["report_id"] == 12 and it["kind"] == "input") == 32
    wheel_usages = [u for it in wheel_items for u in it["usages"]]
    assert (0x01, 0x38) in wheel_usages
    wheel_axes_item = next(it for it in wheel_items if (0x01, 0x38) in it["usages"])
    assert wheel_axes_item["flags"] == 0x06  # Data, Var, Rel
    assert wheel_axes_item["logical"] == (-127, 127)

    # No Keyboard (0x01/0x06 or Usage Page 0x07) anywhere
    all_usages = [c["usage"] for c in cols] + touch_usages + wheel_usages
    assert all(u[0] != 0x07 and u != (0x01, 0x06) for u in all_usages)


def test_usb_touch_tap_bounds_guard_and_keyboard_rejection(usb_probe):
    replies, reports, meta = run_probe(usb_probe, "tap_bounds")
    assert replies == [
        "ok hello",
        "1 ok",
        "2 ok",
        "3 ok",
        "4 err pointer path changed",
        "5 err keyboard disabled",
        "6 err keyboard disabled",
    ]
    assert meta["typed"] == ""
    assert meta["keyboard_presses"] == ""
    touch = [parse_touch_report(r) for r in reports]
    assert [(r["tip"], r["contact_id"], r["x"], r["y"], r["contact_count"]) for r in touch] == [
        (1, 0, 0, 0, 1),
        (0, 0, 0, 0, 1),
        (1, 0, 32767, 32767, 1),
        (0, 0, 32767, 32767, 1),
    ]


def test_usb_touch_move_and_axis_clamping(usb_probe):
    _, direct_reports, _ = run_probe(usb_probe, "abs_mouse_direct_bounds")
    direct_touch = [parse_touch_report(r) for r in direct_reports]
    assert [(r["tip"], r["x"], r["y"]) for r in direct_touch] == [
        (1, 0, 32767),
        (1, 10, 20),
        (1, 0, 0),
        (1, 32767, 32767),
        (1, 0, 32767),
        (0, 0, 32767),
    ]

    replies, reports, _ = run_probe(usb_probe, "usb_abs_move_and_clamp")
    assert replies == ["ok hello", "1 ok", "2 ok", "3 ok", "4 ok", "5 ok"]
    touch = [parse_touch_report(r) for r in reports]
    assert [(r["tip"], r["x"], r["y"], r["contact_count"]) for r in touch] == [
        (1, 100, 200, 1),
        (1, 600, 1200, 1),
        (1, 0, 32767, 1),
        (0, 0, 32767, 1),
    ]


def test_usb_touch_hold_and_reset_releases_active_contact(usb_probe):
    replies, reports, _ = run_probe(usb_probe, "hold_release_and_reset")
    assert replies == ["ok hello", "1 ok", "2 ok", "3 ok", "4 ok"]
    touch = [parse_touch_report(r) for r in reports]
    assert [(r["tip"], r["x"], r["y"], r["contact_count"]) for r in touch] == [
        (1, 1234, 5678, 1),
        (0, 1234, 5678, 1),
        (1, 999, 888, 1),
        (0, 999, 888, 1),
    ]
    assert touch[1]["at_ms"] - touch[0]["at_ms"] >= 120
    assert touch[3]["at_ms"] == touch[2]["at_ms"]


def test_usb_wheel_channel_separated_and_horizontal_rejected(usb_probe):
    replies, reports, _ = run_probe(usb_probe, "scroll_and_wheel")
    assert replies == [
        "ok hello",
        "1 ok",
        "2 err scroll horizontal unsupported in absolute mode",
        "3 err scroll horizontal unsupported in absolute mode",
        "4 ok",
    ]
    assert len(reports) == 1
    wheel = parse_wheel_report(reports[0])
    assert wheel == {"id": 12, "buttons": 0, "x": 0, "y": 0, "wheel": -5}


def test_unauthenticated_overlong_request_is_auth_failure_and_releases_touch_and_consumer(usb_probe):
    replies, reports, meta = run_probe(usb_probe, "unauth_overflow_release")
    assert replies == ["err auth"]
    assert meta["typed"] == ""
    assert meta["keyboard_presses"] == ""
    assert int(meta["consumer_releases"]) == 1
    assert len(reports) == 1
    touch = [parse_touch_report(r) for r in reports]
    assert [(r["tip"], r["contact_id"], r["x"], r["y"], r["contact_count"]) for r in touch] == [
        (0, 0, 0, 0, 1)
    ]


def test_usb_hold_interrupted_by_disconnect_releases_touch_early(usb_probe):
    replies, reports, meta = run_probe(usb_probe, "hold_interrupted_by_disconnect")
    assert replies == ["ok hello", "1 err disconnected"]
    assert int(meta["consumer_releases"]) == 1
    touch = [parse_touch_report(r) for r in reports]
    assert [(r["tip"], r["contact_id"], r["x"], r["y"], r["contact_count"]) for r in touch] == [
        (1, 0, 4000, 5000, 1),
        (0, 0, 4000, 5000, 1),
        (0, 0, 4000, 5000, 1),
    ]
    assert touch[1]["at_ms"] - touch[0]["at_ms"] < 200


def test_usb_swipe_interrupted_by_disconnect_releases_touch_early(usb_probe):
    replies, reports, meta = run_probe(usb_probe, "swipe_interrupted_by_disconnect")
    assert replies == ["ok hello", "1 err disconnected"]
    assert int(meta["consumer_releases"]) == 1
    touch = [parse_touch_report(r) for r in reports]
    assert touch[0]["tip"] == 1 and (touch[0]["x"], touch[0]["y"]) == (100, 200)
    assert any(r["tip"] == 1 and 100 < r["x"] < 10000 and 200 < r["y"] < 12000 for r in touch)
    assert max(r["x"] for r in touch) < 10000
    assert max(r["y"] for r in touch) < 12000
    assert touch[-1]["tip"] == 0 and touch[-1]["contact_count"] == 1
    assert touch[-1]["at_ms"] - touch[0]["at_ms"] < 500


def test_usb_suspend_releases_contact_on_wakeup_and_guards_pending_auth(usb_probe):
    _, reports, meta = run_probe(usb_probe, "suspend_release_and_wakeup")
    clients = meta["_client_replies"]
    assert clients[0] == ["ok hello", "1 ok"]
    assert clients[1] == ["err usb release pending"]
    assert clients[2] == ["ok hello", "3 ok"]
    assert int(meta["pressed_reports"]) == 1
    assert int(meta["reports_while_suspended"]) == 1
    assert int(meta["reports_after_reject"]) == 1
    assert int(meta["usb_wakeups"]) >= 1
    assert int(meta["consumer_releases"]) >= 1

    touch = [parse_touch_report(r) for r in reports]
    assert len(touch) == 2
    assert touch[0]["tip"] == 1 and touch[0]["contact_id"] == 0 and touch[0]["contact_count"] == 1
    assert touch[1]["tip"] == 0 and (touch[1]["x"], touch[1]["y"], touch[1]["contact_count"]) == (0, 0, 1)
    assert touch[1]["at_ms"] >= int(meta["wake_at_ms"])


def test_usb_mode_switch_releases_active_contact(usb_probe):
    replies, reports, meta = run_probe(usb_probe, "mode_switch_releases_touch")
    assert replies == ["ok hello", "1 ok"]
    assert int(meta["reports_while_suspended"]) == 1
    assert int(meta["consumer_releases"]) >= 1
    touch = [parse_touch_report(r) for r in reports]
    assert len(touch) == 2
    assert touch[0]["tip"] == 1
    assert touch[1]["tip"] == 0 and (touch[1]["x"], touch[1]["y"], touch[1]["contact_count"]) == (0, 0, 1)
    assert touch[1]["at_ms"] >= int(meta["wake_at_ms"])


@pytest.mark.parametrize(
    ("scenario", "duration", "start", "target", "minimum_pressed", "has_interior"),
    [
        ("swipe_long_slow", 2000, (0, 0), (1000, 0), 2, True),
        ("swipe_zero_distance", 300, (500, 500), (500, 500), 1, False),
        ("swipe_min_duration", 100, (0, 0), (100, 0), 1, True),
        ("swipe_far_max_duration", 2000, (0, 0), (32767, 0), 2, True),
        ("swipe_short_distance_long_duration", 1500, (0, 0), (10, 0), 1, False),
        ("swipe_with_report_cost", 2000, (0, 0), (1000, 0), 2, True),
        ("swipe_far_min_duration", 100, (0, 0), (32767, 0), 2, True),
        ("swipe_diagonal", 1000, (100, 200), (10100, 12200), 2, True),
        ("swipe_vertical_only", 1000, (500, 100), (500, 1100), 2, True),
    ],
)
def test_usb_touch_swipe_duration_and_trajectory(
    usb_probe, scenario, duration, start, target, minimum_pressed, has_interior
):
    replies, reports, _ = run_probe(usb_probe, scenario)
    assert replies == ["ok hello", "1 ok"]
    touch = [parse_touch_report(r) for r in reports]
    assert touch[0]["tip"] == 1 and (touch[0]["x"], touch[0]["y"]) == start
    assert touch[-1]["tip"] == 0 and (touch[-1]["x"], touch[-1]["y"]) == target
    pressed = touch[:-1]
    assert all(r["tip"] == 1 and r["contact_id"] == 0 and r["contact_count"] == 1 for r in pressed)
    assert len(pressed) >= minimum_pressed
    assert (pressed[-1]["x"], pressed[-1]["y"]) == target
    interval = touch[-1]["at_ms"] - touch[0]["at_ms"]
    assert abs(interval - duration) <= 2
    interior = [r for r in pressed if (r["x"], r["y"]) not in {start, target}]
    assert bool(interior) == has_interior
    if scenario in {"swipe_long_slow", "swipe_far_max_duration", "swipe_far_min_duration", "swipe_diagonal", "swipe_vertical_only"}:
        half = len(pressed) // 2
        assert any(r in interior for r in pressed[:half])
        assert any(r in interior for r in pressed[half:])
        halfway = touch[0]["at_ms"] + interval // 2
        nearest = max((r for r in pressed if r["at_ms"] <= halfway), key=lambda r: r["at_ms"])
        if target[0] != start[0]:
            progress_x = (nearest["x"] - start[0]) / (target[0] - start[0])
            assert 0.25 <= progress_x <= 0.75
        if target[1] != start[1]:
            progress_y = (nearest["y"] - start[1]) / (target[1] - start[1])
            assert 0.25 <= progress_y <= 0.75
    if scenario == "swipe_far_min_duration":
        span = pressed[-1]["at_ms"] - pressed[1]["at_ms"]
        assert span / (len(pressed) - 2) >= 1.8
