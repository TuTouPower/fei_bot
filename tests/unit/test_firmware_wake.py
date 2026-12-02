"""Host regressions for the deployed wake selection and audio stream logic."""
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def test_firmware_wake_selection_and_stream(tmp_path):
    probe = tmp_path / "wake_probe"
    subprocess.run(
        [
            "c++", "-std=c++20", "-Wall", "-Wextra", "-Werror",
            "-I", str(ROOT / "src/firmware/hid_bridge"),
            str(ROOT / "tests/unit/firmware_wake_probe.cpp"), "-o", str(probe),
        ],
        check=True,
    )
    subprocess.run([probe], check=True)
