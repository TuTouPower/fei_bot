"""Native host tests for the 180s BLE pairing window and 8s physical reset button."""

import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
PROBE = Path(__file__).with_name("pairing_window_probe.cpp")


@pytest.fixture(scope="module")
def pairing_probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("pairing_window") / "probe"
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


@pytest.mark.parametrize(
    "scenario",
    [
        "unbound_window_lifecycle",
        "claim_owner_and_reject_stranger",
        "boot_with_stored_owner_and_reopen_wrap",
        "button_reset_threshold_and_voice_guard",
    ],
)
def test_pairing_window_and_reset_button(pairing_probe, scenario):
    result = subprocess.run(
        [str(pairing_probe), scenario], capture_output=True, text=True, timeout=5
    )
    assert result.returncode == 0, result.stderr
