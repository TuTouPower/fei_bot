"""Native tests for BLE OTA state machine, header checks, SHA-256 and HID locking."""

import hashlib
import struct
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
STUB_DIR = Path(__file__).with_name("firmware_stubs")
STUB_CPP = STUB_DIR / "stubs.cpp"
PROBE = Path(__file__).with_name("firmware_ota_probe.cpp")


def make_esp32s3_image(size: int = 1024, *, magic: int = 0xE9, segments: int = 4, chip_id: int = 0x0009) -> bytes:
    buf = bytearray(b"\x5a" * size)
    buf[0] = magic
    buf[1] = segments
    struct.pack_into("<H", buf, 12, chip_id)
    struct.pack_into("<I", buf, 32, 0xABCD5432)
    return bytes(buf)


@pytest.fixture(scope="module")
def probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("firmware_ota") / "probe"
    subprocess.run(
        [
            "g++",
            "-std=c++17",
            "-Wall",
            "-Wextra",
            "-Werror",
            "-I",
            str(STUB_DIR),
            "-I",
            str(HEADER_DIR),
            str(PROBE),
            str(STUB_CPP),
            "-o",
            str(binary),
        ],
        check=True,
        capture_output=True,
    )
    return binary


def run_probe(probe, *args, payload: bytes = b"") -> str:
    result = subprocess.run(
        [str(probe), *args], input=payload, capture_output=True, check=True, timeout=10
    )
    return result.stdout.decode("ascii")


def test_ota_protocol_commands_parse_and_validate(probe):
    sha = "a" * 64
    assert run_probe(probe, "parse", "ota_info") == "ok:ota_info:0:0:"
    assert run_probe(probe, "parse", "ota_end") == "ok:ota_end:0:0:"
    assert run_probe(probe, "parse", "ota_abort") == "ok:ota_abort:0:0:"
    assert run_probe(probe, "parse", f"ota_begin 1024 {sha}") == f"ok:ota_begin:1024:4096:{sha}"
    assert run_probe(probe, "parse", f"ota_begin 1024 {sha} 2048") == f"ok:ota_begin:1024:2048:{sha}"
    assert run_probe(probe, "parse", "ota_begin 1024 badsha").startswith("err:usage: ota_begin")
    assert run_probe(probe, "parse", f"ota_begin 0 {sha}").startswith("err:usage: ota_begin")
    assert run_probe(probe, "parse", "in_mode ble_abs ota_abort").startswith("err:usage: in_mode")


def test_sha256_matches_python_hashlib(probe):
    payload = b"hello-ota-esp32s3-" * 17
    got = run_probe(probe, "sha256", payload=payload.hex().encode("ascii"))
    assert got == hashlib.sha256(payload).hexdigest()


def test_ota_active_blocks_hid_and_wake_switch_while_allowing_control_and_reset(probe):
    out = run_probe(probe, "blocks_input")
    rows = dict(line.split("=") for line in out.strip().splitlines())
    for blocked in ("tap 100 200", "move 10 20", "click", "scroll -1 0", "home", "back", "wake_set s", "ble_mode rel"):
        assert rows[blocked] == "1", f"expected {blocked} blocked during OTA"
    for allowed in ("ping", "status", "ota_info", "ota_abort", "ota_end", "reset"):
        assert rows[allowed] == "0", f"expected {allowed} allowed during OTA"


def test_ota_session_happy_path_with_windowed_acks(probe):
    image = make_esp32s3_image(1000)
    sha = hashlib.sha256(image).hexdigest()
    lines = [
        f"begin {len(image)} {sha} 3145728 480 0 7",
        f"chunk 0 7 {image[:400].hex()}",
        f"chunk 400 7 {image[400:800].hex()}",
        f"chunk 800 7 {image[800:].hex()}",
        "end",
    ]
    out = run_probe(probe, "session", payload=("\n".join(lines) + "\n").encode("ascii")).splitlines()
    assert out[0] == "begin=ok active=1"
    assert out[1] == "chunk=ok ack=0 rx=400 active=1"
    assert out[2] == "chunk=ok ack=1 rx=800 active=1"
    assert out[3] == "chunk=ok ack=1 rx=1000 active=1"
    assert out[4] == "end=ok active=1"


def test_ota_session_rejects_bad_header_offset_overflow_wrong_epoch_and_bad_sha(probe):
    bad_magic = make_esp32s3_image(512, magic=0x00)
    out = run_probe(
        probe,
        "session",
        payload=f"begin 512 {hashlib.sha256(bad_magic).hexdigest()} 3145728 480 0 1\nchunk 0 1 {bad_magic[:256].hex()}\n".encode(),
    ).splitlines()
    assert "err ota invalid image header" in out[1] and "active=0" in out[1]

    bad_chip = make_esp32s3_image(512, chip_id=0x0000)
    out = run_probe(
        probe,
        "session",
        payload=f"begin 512 {hashlib.sha256(bad_chip).hexdigest()} 3145728 480 0 1\nchunk 0 1 {bad_chip[:256].hex()}\n".encode(),
    ).splitlines()
    assert "err ota invalid image header" in out[1] and "active=0" in out[1]

    good = make_esp32s3_image(600)
    good_sha = hashlib.sha256(good).hexdigest()
    bad_sha = ("0" if good_sha[0] != "0" else "1") + good_sha[1:]
    lines = [
        f"begin 600 {good_sha} 3145728 480 0 2",
        f"chunk 10 2 {good[:300].hex()}",
        f"begin 600 {good_sha} 3145728 480 0 2",
        f"chunk 0 9 {good[:300].hex()}",
        "abort",
        f"begin 600 {bad_sha} 3145728 480 0 2",
        f"chunk 0 2 {good[:300].hex()}",
        f"chunk 300 2 {good[300:].hex()}",
        "end",
        "begin 600 " + good_sha + " 3145728 480 1 2",
        "begin 4000000 " + good_sha + " 3145728 480 0 2",
    ]
    out = run_probe(probe, "session", payload=("\n".join(lines) + "\n").encode("ascii")).splitlines()
    assert "err ota offset mismatch" in out[1] and "active=0" in out[1]
    assert "err ota session changed" in out[3] and "active=0" in out[3]
    assert "err ota sha256 mismatch" in out[8] and "active=0" in out[8]
    assert "err ota pending verify" in out[9] and "active=0" in out[9]
    assert "err ota invalid size" in out[10] and "active=0" in out[10]


def test_ota_session_rejects_zero_oversized_and_tail_overflow_chunks(probe):
    good = make_esp32s3_image(600)
    good_sha = hashlib.sha256(good).hexdigest()
    oversized = ("5a" * 497)
    lines = [
        f"begin 600 {good_sha} 3145728 480 0 3",
        f"chunk 0 3 {oversized}",
        f"begin 600 {good_sha} 3145728 480 0 3",
        f"chunk 0 3 {good[:400].hex()}",
        f"chunk 400 3 {good[:201].hex()}",
        f"begin 600 {good_sha} 3145728 480 0 3",
        "chunk 0 3 ",
    ]
    out = run_probe(probe, "session", payload=("\n".join(lines) + "\n").encode("ascii")).splitlines()
    assert "err ota invalid chunk size" in out[1] and "active=0" in out[1]
    assert "err ota size overflow" in out[4] and "active=0" in out[4]
    assert "err ota invalid chunk size" in out[6] and "active=0" in out[6]


def test_ota_service_boot_confirm_and_rollback_triggers(probe):
    out = run_probe(probe, "boot_confirm_and_rollback").splitlines()
    assert "c1_inv=1 c1_val=0 c1_slot=0" in out
    assert "c2_mid=0/0 c2_inv=1 c2_val=0 c2_slot=0" in out
    assert "c3_early=0 c3_val=1 pending=0" in out


def test_ota_service_edges_permissions_ring_and_rebooting_guard(probe):
    line = run_probe(probe, "service_edges").strip()
    assert "unauth=err auth" in line
    assert "malformed=err ota invalid chunk size" in line
    assert "overflow=err ota buffer overflow" in line
    assert "end_fail=err ota invalid image" in line
    assert "fail_slot=0" in line
    assert "rebooting=1" in line
    assert "end_reboot=err ota rebooting" in line
    assert "still_rebooting=1" in line
    assert "tap_blocked=1" in line
    assert "restarted=1" in line
