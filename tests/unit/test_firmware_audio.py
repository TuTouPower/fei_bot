"""Native tests for the INMP441 audio logic the firmware runs.

The firmware includes the same audio.h header; these assertions run against
that production code with a g++ probe so no ESP32 board is needed.
"""

import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
PROBE = Path(__file__).with_name("firmware_audio_probe.cpp")


@pytest.fixture(scope="session")
def probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("firmware_audio") / "probe"
    subprocess.run(
        [
            "g++",
            "-std=c++17",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-I",
            str(HEADER_DIR),
            "-o",
            str(binary),
            str(PROBE),
        ],
        check=True,
        capture_output=True,
    )
    return binary


def run_probe(probe, mode, payload=b""):
    result = subprocess.run(
        [str(probe), mode], input=payload, capture_output=True, check=True, timeout=10
    )
    return result.stdout.decode("ascii")


def test_wiring_uses_offline_compatible_pins(probe):
    output = run_probe(probe, "limits")
    assert "rate=16000" in output
    assert "channels=1" in output
    assert "bits=16" in output
    assert "frame=160" in output
    assert "pins=4,5,6,7" in output
    assert "reserved=0" in output


def test_adpcm_roundtrip_is_lossy_but_bounded_and_compresses_about_four_to_one(probe):
    output = run_probe(probe, "adpcm_roundtrip")
    fields = dict(field.split("=") for field in output.split())
    assert int(fields["samples"]) == 256
    assert int(fields["decoded"]) == 256
    assert 3.5 <= float(fields["ratio"]) <= 4.1
    assert 0 <= int(fields["max_error"]) < 1500


def test_adpcm_truncation_keeps_header_and_counts_decoded_samples(probe):
    output = run_probe(probe, "adpcm_truncate")
    fields = dict(field.split("=") for field in output.split())
    assert int(fields["encoded"]) == 20
    assert int(fields["decoded"]) == 32
    assert len(fields["hex"]) == 40


def test_pcm_ring_drops_oldest_samples_and_reports_count(probe):
    output = run_probe(probe, "ring")
    fields = dict(field.split("=") for field in output.split())
    assert int(fields["dropped"]) == 4
    assert int(fields["size"]) == 0
    assert int(fields["popped"]) == 8
    values = fields["values"].strip(",").split(",")
    assert values == [str(100 + i) for i in range(4, 12)]


def run_vad(probe, commands):
    output = run_probe(probe, "vad", ("\n".join(commands) + "\n").encode("ascii"))
    return [dict(field.split("=") for field in line.split()) for line in output.splitlines()]


def test_vad_starts_on_ptt_and_ends_after_silence(probe):
    rows = run_vad(
        probe,
        ["trigger 0", "feed 250 10", "feed 0 100", "feed 0 250", "feed 0 450"],
    )
    assert rows[0]["event"] == "start"
    assert rows[0]["recording"] == "1"
    assert rows[1]["event"] == "none"
    assert rows[2]["event"] == "none"
    assert rows[3]["event"] == "none"
    assert rows[4]["event"] == "silence_end"
    assert rows[4]["recording"] == "0"


def test_vad_ends_at_max_utterance_duration(probe):
    rows = run_vad(probe, ["trigger 0", "feed 250 1000", "feed 250 2100"])
    assert rows[0]["event"] == "start"
    assert rows[1]["event"] == "none"
    assert rows[2]["event"] == "max_end"
    assert rows[2]["recording"] == "0"


def test_vad_mute_aborts_recording_and_explicit_unmute_restores_trigger(probe):
    rows = run_vad(
        probe,
        ["trigger 0", "mute 100", "feed 250 200", "unmute 300", "trigger 400"],
    )
    assert rows[0]["event"] == "start"
    assert rows[1]["recording"] == "0"
    assert rows[1]["muted"] == "1"
    assert rows[2]["event"] == "none"
    assert rows[3]["muted"] == "0"
    assert rows[4]["event"] == "start"


def test_vad_mute_auto_recovers_without_unmute_command(probe):
    rows = run_vad(probe, ["mute 0", "feed 0 15000", "trigger 15001"])
    assert rows[1]["muted"] == "0"
    assert rows[2]["event"] == "start"


def test_wake_template_matches_envelope_and_rejects_silence(probe):
    output = run_probe(probe, "wake", b"200 200 10 10\n0 0 0 200 200 10 10\n10 10 10 10\n")
    assert output.splitlines() == ["DETECT", "NONE"]


def test_abort_audio_session_clears_recording_buffer_and_framer(probe):
    output = run_probe(probe, "abort")
    fields = dict(field.split("=") for field in output.split())
    assert fields == {"recording": "0", "ring": "0", "vad": "0", "seq": "0"}


def test_audio_framer_marks_boundaries_and_truncates_payload(probe):
    output = run_probe(probe, "framer")
    fields = dict(field.split("=") for field in output.split())
    start = fields["start"].split(":", 1)[1]
    data = fields["data"].split(":", 1)[1]
    end = fields["end"].split(":", 1)[1]
    assert int(fields["start"].split(":", 1)[0]) == 8
    assert start.startswith("41460101")  # magic, version, flags=start
    assert data.startswith("41460100")  # flags=data
    assert int(fields["data"].split(":", 1)[0]) == 10
    assert data.endswith("dead")  # 2 of 4 payload bytes copied
    assert end.startswith("41460102")  # flags=end
    assert int(fields["seq"]) == 3


def test_audio_framer_null_payload_declares_zero_length(probe):
    output = run_probe(probe, "framer_null")
    fields = dict(field.split("=") for field in output.split())
    assert int(fields["bytes"]) == 8
    assert fields["hex"].endswith("0000")
