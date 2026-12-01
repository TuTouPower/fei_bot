import socket
import ssl
import subprocess
import threading
import time
from contextlib import contextmanager
from time import monotonic
from unittest.mock import Mock

import pytest

from screen_receiver import Receiver, lan_address


def test_lan_address_accepts_private_networks():
    for value in ("192.168.1.10", "10.0.0.5", "172.16.3.4", "127.0.0.1"):
        assert lan_address(value) == value


def test_lan_address_rejects_public_address():
    with pytest.raises(ValueError):
        lan_address("8.8.8.8")


def test_lan_address_rejects_invalid_input():
    with pytest.raises(ValueError):
        lan_address("not-an-ip")


RECEIVER_TOKEN = "test-token-0123456789"
FRAME_BYTES = b"\xff\xd8\xff" + b"frame-body-0123456789" + b"\xff\xd9"


def _certificate(tmp_path):
    certificate = tmp_path / "certificate.pem"
    key = tmp_path / "private_key.pem"
    subprocess.run(
        [
            "openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
            "-nodes", "-sha256", "-days", "1", "-subj", "/CN=127.0.0.1",
            "-addext", "subjectAltName=IP:127.0.0.1",
            "-out", str(certificate), "-keyout", str(key),
        ],
        check=True,
        capture_output=True,
    )
    return certificate, key


@contextmanager
def _receiver(tmp_path, **kwargs):
    certificate, key = _certificate(tmp_path)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(certificate, key)
    server = Receiver(("127.0.0.1", 0), context, RECEIVER_TOKEN, **kwargs)
    thread = threading.Thread(
        target=server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True
    )
    thread.start()
    try:
        yield server
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=3)


def _connect(port):
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname = False
    context.verify_mode = ssl.CERT_NONE
    raw = socket.create_connection(("127.0.0.1", port), timeout=3)
    return context.wrap_socket(raw, server_hostname="127.0.0.1")


def _request(port, method="GET", body=b"", headers=None, token=RECEIVER_TOKEN):
    fields = {"Authorization": f"Bearer {token}", "Connection": "close"}
    fields.update(headers or {})
    if body:
        fields["Content-Length"] = str(len(body))
    head = (
        f"{method} /frame HTTP/1.0\r\nHost: 127.0.0.1\r\n"
        + "".join(f"{name}: {value}\r\n" for name, value in fields.items())
        + "\r\n"
    )
    with _connect(port) as connection:
        connection.sendall(head.encode("ascii") + body)
        chunks = []
        while chunk := connection.recv(4096):
            chunks.append(chunk)
    return b"".join(chunks)


def _closed_by_server(connection, timeout=2.0):
    connection.settimeout(timeout)
    try:
        return connection.recv(1) == b""
    except TimeoutError:
        return False
    except (ConnectionResetError, ssl.SSLError):
        return True


def _wait_for_active_handshakes(server, count, timeout=3.0):
    deadline = monotonic() + timeout
    while server.active_handshakes < count and monotonic() < deadline:
        time.sleep(0.01)
    assert server.active_handshakes >= count


def _post_frame(port):
    return _request(
        port,
        "POST",
        FRAME_BYTES,
        {
            "Content-Type": "image/jpeg",
            "X-Screen-Width": "1080",
            "X-Screen-Height": "2400",
        },
    )


def test_slow_handshake_does_not_block_valid_requests(tmp_path):
    with _receiver(tmp_path, handshake_timeout=5.0) as server:
        port = server.server_address[1]
        stalled = socket.create_connection(("127.0.0.1", port), timeout=3)
        try:
            _wait_for_active_handshakes(server, 1)
            started = monotonic()
            response = _request(port)
            elapsed = monotonic() - started
            assert response.startswith(b"HTTP/1.0 404")
            assert elapsed < 1.5
        finally:
            stalled.close()


def test_authenticated_post_and_get_contract(tmp_path):
    with _receiver(tmp_path, handshake_timeout=1.0) as server:
        port = server.server_address[1]
        assert _post_frame(port).startswith(b"HTTP/1.0 204")

        fetched = _request(port)
        head, _, body = fetched.partition(b"\r\n\r\n")
        assert head.startswith(b"HTTP/1.0 200")
        assert b"X-Frame-Sequence: 1" in head
        assert body == FRAME_BYTES

        unauthorized = _request(port, token="wrong-token")
        assert unauthorized.startswith(b"HTTP/1.0 401")


def test_handshake_timeout_releases_slot(tmp_path):
    with _receiver(tmp_path, handshake_timeout=0.2, max_handshakes=1) as server:
        port = server.server_address[1]
        stalled = socket.create_connection(("127.0.0.1", port), timeout=2)
        try:
            _wait_for_active_handshakes(server, 1)
            assert _closed_by_server(stalled)
        finally:
            stalled.close()
        assert _request(port).startswith(b"HTTP/1.0 404")


def test_failed_handshake_releases_slot_and_keeps_frame_contract(tmp_path):
    with _receiver(tmp_path, handshake_timeout=1.0, max_handshakes=1) as server:
        port = server.server_address[1]
        bad = socket.create_connection(("127.0.0.1", port), timeout=2)
        bad.sendall(b"not a tls client\r\n")
        try:
            assert _closed_by_server(bad)
        finally:
            bad.close()
        assert _post_frame(port).startswith(b"HTTP/1.0 204")
        fetched = _request(port)
        assert fetched.startswith(b"HTTP/1.0 200")
        assert FRAME_BYTES in fetched


def test_handshake_slot_limit_rejects_stalled_connections(tmp_path):
    with _receiver(tmp_path, handshake_timeout=3.0, max_handshakes=1) as server:
        port = server.server_address[1]
        first = socket.create_connection(("127.0.0.1", port), timeout=3)
        second = None
        try:
            _wait_for_active_handshakes(server, 1)
            second = socket.create_connection(("127.0.0.1", port), timeout=3)
            assert _closed_by_server(second, timeout=1.5)
        finally:
            if second is not None:
                second.close()
            first.close()
        assert _request(port).startswith(b"HTTP/1.0 404")


def test_handshake_limit_keeps_other_connections_served(tmp_path):
    with _receiver(tmp_path, handshake_timeout=3.0, max_handshakes=2) as server:
        port = server.server_address[1]
        first = socket.create_connection(("127.0.0.1", port), timeout=3)
        second = None
        third = None
        try:
            _wait_for_active_handshakes(server, 1)
            assert _request(port).startswith(b"HTTP/1.0 404")
            second = socket.create_connection(("127.0.0.1", port), timeout=3)
            _wait_for_active_handshakes(server, 2)
            third = socket.create_connection(("127.0.0.1", port), timeout=3)
            assert _closed_by_server(third, timeout=1.5)
        finally:
            for connection in (third, second, first):
                if connection is not None:
                    connection.close()
        assert _request(port).startswith(b"HTTP/1.0 404")


def test_handshake_failure_logs_are_rate_limited(monkeypatch, caplog):
    import logging

    import screen_receiver

    ticks = iter([0.0, 0.2, 1.5])
    monkeypatch.setattr(screen_receiver, "monotonic", lambda: next(ticks))
    server = Receiver(("127.0.0.1", 0), object(), RECEIVER_TOKEN)
    try:
        with caplog.at_level(logging.INFO, logger="screen_receiver"):
            server._log_connection_event("TLS 握手失败(a)", ("192.0.2.1", 1))
            server._log_connection_event("TLS 握手失败(b)", ("192.0.2.2", 2))
            server._log_connection_event("TLS 握手失败(c)", ("192.0.2.3", 3))
    finally:
        server.server_close()

    messages = [record.message for record in caplog.records]
    assert len(messages) == 2
    assert "TLS 握手失败(a)" in messages[0]
    assert "TLS 握手失败(c)" in messages[1]
    assert "已省略 1 条" in messages[1]


def test_failed_handshake_is_logged_from_connection_thread(caplog):
    import logging

    class FailingTls:
        def wrap_socket(self, connection, server_side=True):
            raise OSError("握手失败")

    server = Receiver(
        ("127.0.0.1", 0), FailingTls(), RECEIVER_TOKEN, handshake_timeout=1.0, max_handshakes=1
    )
    try:
        with caplog.at_level(logging.INFO, logger="screen_receiver"):
            server.process_request_thread(Mock(), ("192.0.2.9", 1234))
    finally:
        server.server_close()

    messages = [record.message for record in caplog.records]
    assert any("TLS 握手失败" in message for message in messages)


@pytest.mark.parametrize(
    "kwargs",
    [
        {"handshake_timeout": 0},
        {"handshake_timeout": -1},
        {"max_handshakes": 0},
        {"max_handshakes": -1},
    ],
)
def test_receiver_rejects_invalid_handshake_limits(kwargs):
    with pytest.raises(ValueError):
        Receiver(("127.0.0.1", 0), object(), RECEIVER_TOKEN, **kwargs)
