import json
import re
import socket
import sys
import threading
import time
from unittest.mock import Mock

import pytest

import hid_client
from hid_client import MAX_REQUEST_BYTES, BridgeError, HidBridge, axis, bridge_config


class FakeFirmwareServer:
    """In-process TCP server simulating the ESP32-S3 HID bridge line protocol."""

    def __init__(self, handler):
        self.handler = handler
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.bind(("127.0.0.1", 0))
        self.sock.listen(1)
        self.port = self.sock.getsockname()[1]
        self.received_lines = []
        self._thread = threading.Thread(target=self._serve, daemon=True)
        self._thread.start()

    def _serve(self):
        conn, _ = self.sock.accept()
        with conn:
            reader = conn.makefile("rb")
            self.handler(conn, reader, self.received_lines)

    def close(self):
        self.sock.close()
        self._thread.join(timeout=2)


def test_axis_maps_normalized_edges():
    assert axis(0) == 0
    assert axis(1000) == 32767


def test_axis_rounds_midpoint():
    assert axis(500) == 16384


def test_axis_clamps_out_of_range():
    assert axis(-100) == 0
    assert axis(2000) == 32767


def test_axis_accepts_float():
    assert axis(250.0) == pytest.approx(8192, abs=1)


def test_type_text_rejects_non_ascii():
    bridge = HidBridge("127.0.0.1", 1, "token")
    with pytest.raises(BridgeError):
        bridge.type_text("你好")


def test_type_text_rejects_newline():
    bridge = HidBridge("127.0.0.1", 1, "token")
    with pytest.raises(BridgeError):
        bridge.type_text("a\nb")


def test_type_text_rejects_carriage_return():
    bridge = HidBridge("127.0.0.1", 1, "token")
    with pytest.raises(BridgeError):
        bridge.type_text("a\rb")


def test_bridge_config_requires_host_and_token(monkeypatch, tmp_path):
    monkeypatch.setattr(hid_client, "ROOT", tmp_path)
    monkeypatch.delenv("HID_HOST", raising=False)
    monkeypatch.delenv("HID_PORT", raising=False)
    monkeypatch.delenv("HID_TOKEN", raising=False)
    with pytest.raises(BridgeError):
        bridge_config()

    host, port, token = bridge_config(host="192.168.1.9", port="7204", token="sec")
    assert (host, port, token) == ("192.168.1.9", 7204, "sec")


def test_hello_auth_failure_raises_and_closes():
    def handler(conn, reader, lines):
        lines.append(reader.readline().decode("utf-8").strip())
        conn.sendall(b"err auth\n")

    server = FakeFirmwareServer(handler)
    try:
        bridge = HidBridge("127.0.0.1", server.port, "wrong-token", timeout=2)
        with pytest.raises(BridgeError, match="鉴权失败"):
            bridge.connect()
        assert server.received_lines == ["hello wrong-token"]
        assert bridge.socket is None
    finally:
        server.close()


def test_hello_and_commands_protocol_roundtrip():
    status_payload = {
        "up": 1234,
        "ip": "192.168.1.50",
        "rssi": -42,
        "heap": 210000,
        "mode": "abs",
        "usb": "ok",
    }

    def handler(conn, reader, lines):
        hello = reader.readline().decode("utf-8").strip()
        lines.append(hello)
        conn.sendall(b"ok hello\n")
        for _ in range(10):
            raw = reader.readline()
            if not raw:
                break
            line = raw.decode("utf-8").strip()
            lines.append(line)
            req_id, cmd = line.split(" ", 1)
            # Simulate interleaved async status & slow-command warning lines
            conn.sendall(b'status {"up":999}\n')
            if cmd == "status":
                conn.sendall(f"{req_id} ok {json.dumps(status_payload)}\n".encode("utf-8"))
            else:
                conn.sendall(b"warn slow 1200\n")
                conn.sendall(f"{req_id} ok\n".encode("utf-8"))

    server = FakeFirmwareServer(handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok123", timeout=2) as bridge:
            assert bridge.send("ping") == "ok"
            assert bridge.tap(500, 1000) == "ok"
            assert bridge.swipe(100, 200, 900, 800, duration=450) == "ok"
            assert bridge.hold(0, 500, ms=800) == "ok"
            assert bridge.type_text("abc 123!") == "ok"
            assert bridge.send("key ctrl+a") == "ok"
            assert bridge.send("reset") == "ok"
            assert bridge.send("back") == "ok"
            assert bridge.send("home") == "ok"
            assert bridge.status() == status_payload

        assert server.received_lines == [
            "hello tok123",
            "1 ping",
            "2 tap 16384 32767",
            "3 swipe 3277 6553 29490 26214 450",
            "4 hold 0 16384 800",
            "5 type abc 123!",
            "6 key ctrl+a",
            "7 reset",
            "8 back",
            "9 home",
            "10 status",
        ]
    finally:
        server.close()


def test_firmware_err_reply_and_unexpected_id_raise():
    def handler(conn, reader, lines):
        reader.readline()
        conn.sendall(b"ok hello\n")
        line1 = reader.readline().decode("utf-8").strip()
        lines.append(line1)
        req_id = line1.split(" ", 1)[0]
        conn.sendall(f"{req_id} err phone usb asleep\n".encode("utf-8"))

        line2 = reader.readline().decode("utf-8").strip()
        lines.append(line2)
        conn.sendall(b"999 ok\n")

    server = FakeFirmwareServer(handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            with pytest.raises(BridgeError, match="err phone usb asleep"):
                bridge.send("home")
            with pytest.raises(BridgeError, match="意外回复"):
                bridge.send("ping")
    finally:
        server.close()


def test_disconnected_stream_raises():
    def handler(conn, reader, lines):
        reader.readline()
        conn.sendall(b"ok hello\n")
        reader.readline()
        # Close without replying

    server = FakeFirmwareServer(handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            with pytest.raises(BridgeError, match="连接已断开"):
                bridge.send("ping")
    finally:
        server.close()


def test_connect_socket_timeout_is_reported_as_hid_error(monkeypatch):
    def timeout(*args, **kwargs):
        raise TimeoutError("timed out")

    monkeypatch.setattr(hid_client.socket, "create_connection", timeout)

    with pytest.raises(BridgeError, match="HID 连接失败"):
        HidBridge("127.0.0.1", 7203, "tok", timeout=0.1).connect()


def test_read_timeout_is_reported_as_hid_error():
    def handler(conn, reader, lines):
        lines.append(reader.readline().decode("utf-8").strip())
        conn.sendall(b"ok hello\n")
        reader.readline()
        time.sleep(0.5)  # 不回包也不断开，让客户端等到 socket 读超时

    server = FakeFirmwareServer(handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=0.1) as bridge:
            with pytest.raises(BridgeError, match="HID 读取失败"):
                bridge.send("ping")
    finally:
        server.close()


def test_cli_press_for_maps_to_firmware_underscore_command(monkeypatch, capsys):
    def handler(conn, reader, lines):
        lines.append(reader.readline().decode("utf-8").strip())
        conn.sendall(b"ok hello\n")
        lines.append(reader.readline().decode("utf-8").strip())
        conn.sendall(b"1 ok\n")

    server = FakeFirmwareServer(handler)
    try:
        monkeypatch.setattr(
            sys,
            "argv",
            [
                "hid_client.py",
                "--host",
                "127.0.0.1",
                "--port",
                str(server.port),
                "--token",
                "cli-tok",
                "press-for",
                "250",
            ],
        )
        hid_client.main()
        captured = capsys.readouterr()
        assert captured.out.strip() == "ok"
        assert server.received_lines == ["hello cli-tok", "1 press_for 250"]
    finally:
        server.close()


def _recording_handler(conn, reader, lines):
    hello = reader.readline()
    lines.append(hello.rstrip(b"\r\n").decode("utf-8"))
    conn.sendall(b"ok hello\n")
    while True:
        raw = reader.readline()
        if not raw:
            break
        line = raw.rstrip(b"\r\n").decode("utf-8")
        lines.append(line)
        request_id = line.split(" ", 1)[0]
        conn.sendall(f"{request_id} ok\n".encode("utf-8"))


def test_send_rejects_request_line_over_firmware_limit():
    server = FakeFirmwareServer(_recording_handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            with pytest.raises(BridgeError, match="过长"):
                bridge.send("x" * (MAX_REQUEST_BYTES - 1))
        assert server.received_lines == ["hello tok"]
    finally:
        server.close()


def test_send_allows_request_line_at_firmware_limit():
    server = FakeFirmwareServer(_recording_handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            assert bridge.send("x" * (MAX_REQUEST_BYTES - 2)) == "ok"
        assert server.received_lines == ["hello tok", "1 " + "x" * (MAX_REQUEST_BYTES - 2)]
    finally:
        server.close()


def test_limit_accounts_for_growing_request_id():
    server = FakeFirmwareServer(_recording_handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            for _ in range(9):
                assert bridge.send("ping") == "ok"
            assert bridge.next_id == 10
            with pytest.raises(BridgeError, match="过长"):
                bridge.send("x" * (MAX_REQUEST_BYTES - 2))
            assert bridge.send("x" * (MAX_REQUEST_BYTES - 3)) == "ok"
        assert server.received_lines[-1] == "10 " + "x" * (MAX_REQUEST_BYTES - 3)
    finally:
        server.close()


def test_type_text_preserves_trailing_spaces_on_the_wire():
    server = FakeFirmwareServer(_recording_handler)
    try:
        with HidBridge("127.0.0.1", server.port, "tok", timeout=2) as bridge:
            assert bridge.type_text("a  b   ") == "ok"
        assert server.received_lines == ["hello tok", "1 type a  b   "]
    finally:
        server.close()


def test_send_rejects_embedded_newline():
    bridge = HidBridge("127.0.0.1", 1, "tok")
    with pytest.raises(BridgeError, match="换行"):
        bridge.send("ping\nreset")
    assert bridge.socket is None


def test_send_rejects_embedded_carriage_return():
    bridge = HidBridge("127.0.0.1", 1, "tok")
    with pytest.raises(BridgeError, match="换行"):
        bridge.send("ping\rreset")
    assert bridge.socket is None


def _run_cli(monkeypatch, argv):
    monkeypatch.setattr(sys, "argv", ["hid_client.py", *argv])


def test_cli_raw_body_with_spaces_is_sent_verbatim_once(monkeypatch, capsys):
    server = FakeFirmwareServer(_recording_handler)
    try:
        _run_cli(
            monkeypatch,
            [
                "--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok",
                "raw", "tap 500 500",
            ],
        )
        hid_client.main()
        captured = capsys.readouterr()
        assert captured.out.strip() == "ok"
        assert server.received_lines == ["hello cli-tok", "1 tap 500 500"]
    finally:
        server.close()


def test_cli_raw_body_matching_subcommand_is_not_dispatched(monkeypatch, capsys):
    server = FakeFirmwareServer(_recording_handler)
    try:
        _run_cli(
            monkeypatch,
            [
                "--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok",
                "raw", "status",
            ],
        )
        hid_client.main()
        captured = capsys.readouterr()
        assert captured.out.strip() == "ok"
        assert server.received_lines == ["hello cli-tok", "1 status"]
    finally:
        server.close()


def test_cli_raw_body_keeps_internal_whitespace(monkeypatch, capsys):
    server = FakeFirmwareServer(_recording_handler)
    try:
        _run_cli(
            monkeypatch,
            [
                "--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok",
                "raw", "type  two  spaces ",
            ],
        )
        hid_client.main()
        captured = capsys.readouterr()
        assert captured.out.strip() == "ok"
        assert server.received_lines == ["hello cli-tok", "1 type  two  spaces "]
    finally:
        server.close()


def test_firmware_readme_raw_example_parses_with_cli():
    text = (hid_client.ROOT / "src" / "firmware" / "hid_bridge" / "README.md").read_text(
        encoding="utf-8"
    )
    assert '--raw' not in text
    assert 'python3 scripts/hid_client.py raw "..."' in text

    examples = re.findall(r'python3 scripts/hid_client\.py raw "([^"]+)"', text)
    concrete = [body for body in examples if body != "..." and " " in body]
    assert concrete, "README 缺少可复制的 raw 正文示例"
    body = concrete[0]
    args = hid_client.build_parser().parse_args(["raw", body])
    assert args.command == "raw"
    assert args.raw_text == body


def test_connection_closed_during_hello_raises_and_closes():
    def handler(conn, reader, lines):
        lines.append(reader.readline().decode("utf-8").strip())

    server = FakeFirmwareServer(handler)
    try:
        bridge = HidBridge("127.0.0.1", server.port, "tok", timeout=2)
        with pytest.raises(BridgeError, match="连接已断开"):
            bridge.connect()
        assert server.received_lines == ["hello tok"]
        assert bridge.socket is None
        assert bridge.reader is None
        bridge.close()
        assert bridge.socket is None
        assert bridge.reader is None
    finally:
        server.close()


def test_connect_cleanup_failure_keeps_original_error_and_resets_members(monkeypatch, caplog):
    class _FailingReader:
        def readline(self):
            return b""

        def close(self):
            raise OSError("reader close failed")

    class _FailingSocket:
        def settimeout(self, timeout):
            pass

        def makefile(self, mode):
            return _FailingReader()

        def sendall(self, payload):
            pass

        def close(self):
            raise OSError("socket close failed")

    monkeypatch.setattr(hid_client.socket, "create_connection", lambda *args, **kwargs: _FailingSocket())
    bridge = HidBridge("127.0.0.1", 1, "tok")

    with pytest.raises(BridgeError, match="连接已断开"):
        bridge.connect()

    assert bridge.reader is None
    assert bridge.socket is None
    assert "清理 HID 连接失败: reader close failed" in caplog.text


def test_close_releases_socket_when_reader_close_fails():
    bridge = HidBridge("127.0.0.1", 1, "tok")
    reader = Mock()
    reader.close.side_effect = OSError("reader close failed")
    sock = Mock()
    bridge.reader = reader
    bridge.socket = sock

    with pytest.raises(OSError, match="reader close failed"):
        bridge.close()

    sock.close.assert_called_once_with()
    assert bridge.reader is None
    assert bridge.socket is None

    bridge.close()
    sock.close.assert_called_once_with()


def _fake_rel_bridge():
    bridge = Mock()
    bridge.status.return_value = {
        "mode": "ble_rel",
        "ble": "ok",
        "ble_abs": True,
        "path_guard": True,
        "keyboard": False,
    }
    sent = []

    def send(cmd):
        sent.append(cmd)
        return "ok"

    bridge.send.side_effect = send
    return bridge, sent


def test_parse_hid_status_enforces_unified_three_path_and_required_booleans():
    assert hid_client.parse_hid_status(
        {"mode": "usb_abs", "ble_abs": True, "path_guard": True, "keyboard": False}
    ) == {"mode": "usb_abs", "ble_abs": True, "path_guard": True, "keyboard": False}
    assert hid_client.parse_hid_status(
        {"mode": "ble_abs", "ble_abs": True, "path_guard": True, "keyboard": False}
    ) == {"mode": "ble_abs", "ble_abs": True, "path_guard": True, "keyboard": False}
    assert hid_client.parse_hid_status(
        {"mode": "ble_rel", "ble_abs": True, "path_guard": True, "keyboard": True}
    ) == {"mode": "ble_rel", "ble_abs": True, "path_guard": True, "keyboard": True}

    for bad in (
        {"mode": "abs", "ble_abs": True, "path_guard": True, "keyboard": False},
        {"mode": "rel", "ble_abs": False, "path_guard": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "path_guard": True},
        {"mode": "usb_abs", "path_guard": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": "true", "path_guard": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "path_guard": "true", "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "path_guard": True, "keyboard": "false"},
        [],
        None,
    ):
        with pytest.raises(BridgeError):
            hid_client.parse_hid_status(bad)


def test_parse_hid_status_validates_and_preserves_optional_pairing_fields():
    assert hid_client.parse_hid_status(
        {
            "mode": "ble_abs",
            "ble_abs": True,
            "path_guard": True,
            "keyboard": False,
            "ble_paired": False,
            "pairing_window_open": True,
            "pairing_window_remaining_sec": 175,
        }
    ) == {
        "mode": "ble_abs",
        "ble_abs": True,
        "path_guard": True,
        "keyboard": False,
        "ble_paired": False,
        "pairing_window_open": True,
        "pairing_window_remaining_sec": 175,
    }

    for bad in (
        {
            "mode": "ble_abs",
            "ble_abs": True,
            "path_guard": True,
            "keyboard": False,
            "ble_paired": "yes",
        },
        {
            "mode": "ble_abs",
            "ble_abs": True,
            "path_guard": True,
            "keyboard": False,
            "pairing_window_open": 1,
        },
        {
            "mode": "ble_abs",
            "ble_abs": True,
            "path_guard": True,
            "keyboard": False,
            "pairing_window_remaining_sec": -1,
        },
        {
            "mode": "ble_abs",
            "ble_abs": True,
            "path_guard": True,
            "keyboard": False,
            "pairing_window_remaining_sec": True,
        },
    ):
        with pytest.raises(BridgeError):
            hid_client.parse_hid_status(bad)


def test_relative_pointer_uses_firmware_home_and_guarded_in_mode_commands(monkeypatch):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    bridge, sent = _fake_rel_bridge()
    pointer = hid_client.RelativePointer(bridge, width=1080, height=2400, gain=2.0)

    pointer.tap(500, 500)
    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 270 0 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel click",
    ]

    sent.clear()
    pointer.tap(-50, 1200)
    assert sent == [
        "in_mode ble_rel move -270 0 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel click",
    ]


def test_relative_pointer_chunks_large_guarded_moves_within_firmware_limits(monkeypatch):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    bridge, sent = _fake_rel_bridge()
    pointer = hid_client.RelativePointer(bridge, width=1080, height=2400, gain=1.0)

    pointer.tap(1000, 1000)
    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 600 0 4",
        "in_mode ble_rel move 480 0 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel move 0 600 4",
        "in_mode ble_rel click",
    ]


def test_relative_pointer_guarded_hold_and_diagonal_swipe(monkeypatch):
    sleeps = []
    monkeypatch.setattr(hid_client.time, "sleep", sleeps.append)
    bridge, sent = _fake_rel_bridge()
    pointer = hid_client.RelativePointer(bridge, width=1000, height=2000, gain=2.0)

    pointer.hold(500, 500, ms=700)
    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 250 0 4",
        "in_mode ble_rel move 0 500 4",
        "in_mode ble_rel press",
        "in_mode ble_rel release",
    ]
    assert pytest.approx(0.7, rel=1e-3) in sleeps

    sent.clear()
    pointer.swipe(500, 500, 750, 1000)
    assert sent[:3] == [
        "in_mode ble_rel press",
        "in_mode ble_rel move 62 250 2",
        "in_mode ble_rel move 63 250 2",
    ]
    assert sent[3] == "in_mode ble_rel release"


def test_relative_pointer_error_releases_and_rehomes_via_firmware_home(monkeypatch):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    bridge = Mock()
    sent = []

    def send(cmd):
        sent.append(cmd)
        if cmd == "in_mode ble_rel move 108 300 2" or "move 108" in cmd:
            raise BridgeError("err hid unavailable")
        return "ok"

    bridge.send.side_effect = send
    pointer = hid_client.RelativePointer(bridge, width=1000, height=2000, gain=2.0)

    with pytest.raises(BridgeError, match="err hid unavailable"):
        pointer.swipe(100, 100, 750, 1000)

    assert "in_mode ble_rel press" in sent
    assert sent[-1] == "release"

    bridge.send.side_effect = lambda cmd: sent.append(cmd) or "ok"
    sent.clear()
    pointer.tap(500, 500)
    assert sent[0] == "in_mode ble_rel home"


def test_relative_pointer_closed_loop_correction_and_limit_with_path_guard(monkeypatch):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    bridge, sent = _fake_rel_bridge()
    readings = iter([(490.0, 990.0), (500.0, 1000.0)])
    pointer = hid_client.RelativePointer(
        bridge,
        width=1000,
        height=2000,
        gain=2.0,
        cursor_reader=lambda: next(readings),
        tolerance_px=4.0,
        max_corrections=3,
    )
    pointer.tap(500, 500)
    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 250 0 4",
        "in_mode ble_rel move 0 500 4",
        "in_mode ble_rel move 5 0 4",
        "in_mode ble_rel move 0 5 4",
        "in_mode ble_rel click",
    ]

    sent.clear()
    bad_pointer = hid_client.RelativePointer(
        bridge,
        width=1000,
        height=2000,
        gain=2.0,
        cursor_reader=lambda: (0.0, 0.0),
        tolerance_px=4.0,
        max_corrections=2,
    )
    with pytest.raises(BridgeError, match="校准超限"):
        bad_pointer.tap(500, 500)
    assert "in_mode ble_rel click" not in sent

    sent.clear()
    subcount_pointer = hid_client.RelativePointer(
        bridge,
        width=1000,
        height=2000,
        gain=2.0,
        cursor_reader=lambda: (499.2, 1000.0),
        tolerance_px=0.5,
        max_corrections=2,
    )
    with pytest.raises(BridgeError, match="校准超限"):
        subcount_pointer.tap(500, 500)
    assert "in_mode ble_rel click" not in sent


def test_relative_pointer_press_failure_invalidates_origin_without_spurious_release_guarded(monkeypatch):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    bridge = Mock()
    sent = []

    def send(cmd):
        sent.append(cmd)
        if cmd == "in_mode ble_rel press":
            raise BridgeError("err hid unavailable")
        return "ok"

    bridge.send.side_effect = send
    pointer = hid_client.RelativePointer(bridge, width=1000, height=2000, gain=2.0)

    with pytest.raises(BridgeError, match="err hid unavailable"):
        pointer.hold(500, 500)

    assert sent[-1] == "in_mode ble_rel press"
    assert "release" not in sent
    assert "in_mode ble_rel release" not in sent
    assert pointer._cursor_counts is None


def test_cli_tap_in_ble_rel_mode_uses_firmware_home_and_in_mode_guard(monkeypatch, capsys):
    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)

    def handler(conn, reader, lines):
        while raw := reader.readline():
            line = raw.decode("utf-8").strip()
            lines.append(line)
            if line.startswith("hello "):
                conn.sendall(b"ok hello\n")
                continue
            req_id, _, cmd = line.partition(" ")
            if cmd == "status":
                conn.sendall(
                    (
                        f'{req_id} ok {{"mode": "ble_rel", "ble": "ok", '
                        '"ble_abs": true, "path_guard": true, "keyboard": false}\n'
                    ).encode("utf-8")
                )
            else:
                conn.sendall(f"{req_id} ok\n".encode("utf-8"))

    server = FakeFirmwareServer(handler)
    try:
        _run_cli(
            monkeypatch,
            [
                "--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok",
                "--screen", "1000x2000",
                "tap", "500", "500",
            ],
        )
        monkeypatch.setenv("AIFEI_REL_MOUSE_GAIN", "2.0")
        hid_client.main()
        captured = capsys.readouterr()
        assert captured.out.strip() == "ok"
        assert server.received_lines == [
            "hello cli-tok",
            "1 status",
            "2 in_mode ble_rel home",
            "3 in_mode ble_rel move 250 0 4",
            "4 in_mode ble_rel move 0 500 4",
            "5 in_mode ble_rel click",
        ]
    finally:
        server.close()


def test_cli_tap_in_unified_abs_modes_uses_in_mode_and_rejects_legacy_or_unguarded_status(
    monkeypatch, capsys
):
    for mode in ("usb_abs", "ble_abs"):
        def abs_handler(conn, reader, lines, current_mode=mode):
            while raw := reader.readline():
                line = raw.decode("utf-8").strip()
                lines.append(line)
                if line.startswith("hello "):
                    conn.sendall(b"ok hello\n")
                    continue
                req_id, _, cmd = line.partition(" ")
                if cmd == "status":
                    conn.sendall(
                        (
                            f'{req_id} ok {{"mode": "{current_mode}", "ble_abs": true, '
                            '"path_guard": true, "keyboard": false}\n'
                        ).encode("utf-8")
                    )
                else:
                    conn.sendall(f"{req_id} ok\n".encode("utf-8"))

        server = FakeFirmwareServer(abs_handler)
        try:
            _run_cli(
                monkeypatch,
                ["--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok", "tap", "500", "500"],
            )
            hid_client.main()
            assert capsys.readouterr().out.strip() == "ok"
            assert server.received_lines == [
                "hello cli-tok",
                "1 status",
                f"2 in_mode {mode} tap 16384 16384",
            ]
        finally:
            server.close()

    for bad_payload, expected_msg in (
        ('{"mode": "abs", "ble_abs": true, "path_guard": true, "keyboard": false}', "无法识别的 HID 模式"),
        ('{"mode": "usb_abs", "ble_abs": true, "path_guard": false, "keyboard": false}', "路径保护"),
        ("[]", "无法识别的 HID 模式"),
    ):
        def bad_handler(conn, reader, lines, payload=bad_payload):
            while raw := reader.readline():
                line = raw.decode("utf-8").strip()
                lines.append(line)
                if line.startswith("hello "):
                    conn.sendall(b"ok hello\n")
                    continue
                req_id, _, _ = line.partition(" ")
                conn.sendall(f"{req_id} ok {payload}\n".encode("utf-8"))

        bad_server = FakeFirmwareServer(bad_handler)
        try:
            _run_cli(
                monkeypatch,
                ["--host", "127.0.0.1", "--port", str(bad_server.port), "--token", "cli-tok", "tap", "500", "500"],
            )
            with pytest.raises(SystemExit) as excinfo:
                hid_client.main()
            assert expected_msg in str(excinfo.value)
        finally:
            bad_server.close()


def test_cli_unpair_sends_authenticated_unpair_command(monkeypatch, capsys):
    def unpair_handler(conn, reader, lines):
        while raw := reader.readline():
            line = raw.decode("utf-8").strip()
            lines.append(line)
            if line.startswith("hello "):
                conn.sendall(b"ok hello\n")
                continue
            req_id, _, cmd = line.partition(" ")
            assert cmd == "unpair"
            conn.sendall(f"{req_id} ok\n".encode("utf-8"))

    server = FakeFirmwareServer(unpair_handler)
    try:
        _run_cli(
            monkeypatch,
            ["--host", "127.0.0.1", "--port", str(server.port), "--token", "cli-tok", "unpair"],
        )
        hid_client.main()
        assert capsys.readouterr().out.strip() == "ok"
        assert server.received_lines == ["hello cli-tok", "1 unpair"]
    finally:
        server.close()
