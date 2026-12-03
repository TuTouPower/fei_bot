"""Native tests for the firmware protocol header.

The ESP32 sketch includes the same header, so these assertions run against the
production line buffering, request splitting and argument validation code without
needing the board attached.
"""

import subprocess
from pathlib import Path

import pytest

import hid_client

ROOT = Path(__file__).resolve().parents[2]
HEADER_DIR = ROOT / "src" / "firmware" / "hid_bridge"
PROBE = Path(__file__).with_name("firmware_protocol_probe.cpp")


@pytest.fixture(scope="session")
def probe(tmp_path_factory):
    binary = tmp_path_factory.mktemp("firmware_protocol") / "probe"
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
        [str(probe), mode],
        input=payload,
        capture_output=True,
        check=True,
        timeout=10,
    )
    return result.stdout.decode("ascii")


def hex_bytes(value):
    return value.encode("utf-8").hex()


def unhex(value):
    return bytes.fromhex(value).decode("utf-8")


def test_line_limit_matches_client_constant(probe):
    assert run_probe(probe, "limits") == "512"
    assert hid_client.MAX_REQUEST_BYTES == 512


@pytest.mark.parametrize("identifier", ["1", "123", "123456"])
def test_line_at_limit_completes_without_overflow(probe, identifier):
    prefix = f"{identifier} type "
    line = prefix + "x" * (512 - len(prefix))
    output = run_probe(probe, "accumulate", (line + "\n").encode())
    assert output.startswith("complete stored=512 ")
    assert f"hex={hex_bytes(line)}" in output


@pytest.mark.parametrize("identifier", ["1", "123", "123456"])
def test_line_one_byte_over_limit_is_overflow(probe, identifier):
    prefix = f"{identifier} type "
    line = prefix + "x" * (513 - len(prefix))
    output = run_probe(probe, "accumulate", (line + "\n").encode())
    # The 513th byte sets the overflow flag; only the first 512 bytes are kept.
    assert output.startswith("overflow stored=512 ")
    assert output.endswith(f"hex={hex_bytes(line[:512])}")


def test_overflow_is_distinct_from_pending(probe):
    output = run_probe(probe, "accumulate", b"x" * 513)
    assert output.startswith("overflow stored=512 ")
    output = run_probe(probe, "accumulate", b"x" * 512)
    assert output.startswith("pending stored=512 ")


def test_accumulator_preserves_bytes_and_ignores_carriage_return(probe):
    line = "12 type a  b\t  "
    output = run_probe(probe, "accumulate", (line + "\r\n").encode())
    assert output.startswith(f"complete stored={len(line)} ")
    assert output.endswith(f"hex={hex_bytes(line)}")


@pytest.mark.parametrize(
    ("line", "identifier", "rest"),
    [
        ("12 type  abc  ", "12", "type  abc  "),
        ("1 type ", "1", "type "),
        ("0 ping", "0", "ping"),
        ("7", "7", ""),
    ],
)
def test_split_request_preserves_payload(probe, line, identifier, rest):
    output = run_probe(probe, "split", line.encode())
    assert output == f"ok id={hex_bytes(identifier)} rest={hex_bytes(rest)}"


@pytest.mark.parametrize("line", ["abc ping", " 12 ping", "12abc ping"])
def test_split_request_rejects_non_numeric_id(probe, line):
    assert run_probe(probe, "split", line.encode()) == "err"


@pytest.mark.parametrize(
    ("line", "kind", "count", "values", "text"),
    [
        ("ping", "ping", 0, "", ""),
        ("status", "status", 0, "", ""),
        ("unpair", "unpair", 0, "", ""),
        ("reset", "reset", 0, "", ""),
        ("home", "home", 0, "", ""),
        ("press", "press", 0, "", ""),
        ("release", "release", 0, "", ""),
        ("click", "click", 0, "", ""),
        ("homescreen", "homescreen", 0, "", ""),
        ("back", "back", 0, "", ""),
        ("abs 0 32767", "abs", 2, "0,32767", ""),
        ("tap 100 200", "tap", 2, "100,200", ""),
        ("hold 10 20 650", "hold", 3, "10,20,650", ""),
        ("hold 10 20", "hold", 2, "10,20", ""),
        ("swipe 0 0 32767 32767 350", "swipe", 5, "0,0,32767,32767,350", ""),
        ("swipe 0 1 2 3", "swipe", 4, "0,1,2,3", ""),
        ("move 5 -5", "move", 2, "5,-5", ""),
        ("move 5 -5 20", "move", 3, "5,-5,20", ""),
        ("flick 5 6 40", "flick", 3, "5,6,40", ""),
        ("press_for 1", "press_for", 1, "1", ""),
        ("scroll -127 127", "scroll", 2, "-127,127", ""),
        ("type hello  world  ", "type", 0, "", "hello  world  "),
        ("type  leading", "type", 0, "", " leading"),
        ("type ", "type", 0, "", ""),
        ("key ctrl+a", "key", 0, "", "ctrl+a"),
        ("result 42", "result", 0, "", "42"),
    ],
)
def test_parse_accepts_valid_commands(probe, line, kind, count, values, text):
    output = run_probe(probe, "parse", line.encode())
    assert output == f"ok kind={kind} count={count} values={values} text={hex_bytes(text)}"


@pytest.mark.parametrize(
    "line",
    [
        "abs 1",
        "abs 1 2 3",
        "abs 1 x",
        "abs -1 0",
        "abs 0 32768",
        "tap 1 2 3",
        "tap 1",
        "hold 1",
        "hold 1 2 99",
        "hold 1 2 5001",
        "swipe 1 2 3",
        "swipe 1 2 3 4 99",
        "swipe 1 2 3 4 2001",
        "move 1",
        "move 1 2 x",
        "move 700 0",
        "move 1 2 0",
        "move 1 2 41",
        "flick 1 2 0",
        "press_for 0",
        "press_for 60001",
        "press_for",
        "scroll 128 0",
        "scroll 0",
        "ping extra",
        "unpair extra",
        "home 1",
        "key",
        "key ctrl + a",
        "result",
        "result 1 2",
        "nope",
        "",
    ],
)
def test_parse_rejects_malformed_commands(probe, line):
    assert run_probe(probe, "parse", line.encode()).startswith("err text=")
