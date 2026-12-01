#!/usr/bin/env python3
import argparse
import hmac
import ipaddress
import json
import logging
import os
import secrets
import ssl
import subprocess
import sys
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import BoundedSemaphore, Lock
from time import monotonic
from urllib.parse import urlsplit
from urllib.request import HTTPSHandler, ProxyHandler, Request, build_opener


logger = logging.getLogger(__name__)

MAX_FRAME_BYTES = 2 * 1024 * 1024
FRAME_TTL = 5
HANDSHAKE_TIMEOUT = 5.0
CONNECTION_TIMEOUT = 5.0
MAX_HANDSHAKES = 8
HANDSHAKE_LOG_INTERVAL = 1.0
PRIVATE_NETWORKS = tuple(
    ipaddress.ip_network(cidr) for cidr in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8")
)


@dataclass(frozen=True)
class Frame:
    jpeg: bytes
    width: int
    height: int
    sequence: int
    received_at: float


@dataclass(frozen=True)
class FetchedFrame:
    jpeg: bytes
    width: int
    height: int
    sequence: int
    age_ms: int


class Receiver(ThreadingHTTPServer):
    def __init__(
        self,
        address,
        tls,
        token,
        *,
        handshake_timeout=HANDSHAKE_TIMEOUT,
        max_handshakes=MAX_HANDSHAKES,
    ):
        if handshake_timeout <= 0:
            raise ValueError("握手超时必须大于 0")
        if max_handshakes <= 0:
            raise ValueError("并发握手上限必须大于 0")
        self.tls = tls
        self.handshake_timeout = handshake_timeout
        self.handshake_slots = BoundedSemaphore(max_handshakes)
        self.handshake_lock = Lock()
        self._active_handshakes = 0
        self._log_lock = Lock()
        self._last_log_at = None
        self._suppressed_logs = 0
        self.authorization = f"Bearer {token}".encode("ascii")
        self.lock = Lock()
        self.latest = None
        self.sequence = 0
        super().__init__(address, FrameHandler)

    def get_request(self):
        connection, address = super().get_request()
        connection.settimeout(CONNECTION_TIMEOUT)
        return connection, address

    def _log_connection_event(self, message, address):
        now = monotonic()
        with self._log_lock:
            if self._last_log_at is not None and now - self._last_log_at < HANDSHAKE_LOG_INTERVAL:
                self._suppressed_logs += 1
                return
            suppressed, self._suppressed_logs = self._suppressed_logs, 0
            self._last_log_at = now
        suffix = f"，已省略 {suppressed} 条" if suppressed else ""
        logger.info("%s %s%s", message, address, suffix)

    @property
    def active_handshakes(self):
        """当前占用握手槽位的连接数。"""
        with self.handshake_lock:
            return self._active_handshakes

    def process_request_thread(self, request, client_address):
        if not self.handshake_slots.acquire(blocking=False):
            self._log_connection_event("并发握手已满，拒绝", client_address)
            self.shutdown_request(request)
            return
        with self.handshake_lock:
            self._active_handshakes += 1
        try:
            request.settimeout(self.handshake_timeout)
            try:
                tls_socket = self.tls.wrap_socket(request, server_side=True)
            except OSError as error:
                self._log_connection_event(f"TLS 握手失败({error})", client_address)
                self.shutdown_request(request)
                return
        finally:
            with self.handshake_lock:
                self._active_handshakes -= 1
            self.handshake_slots.release()
        tls_socket.settimeout(CONNECTION_TIMEOUT)
        super().process_request_thread(tls_socket, client_address)

    def store_frame(self, jpeg, width, height):
        with self.lock:
            self.sequence += 1
            self.latest = Frame(jpeg, width, height, self.sequence, monotonic())

    def recent_frame(self):
        with self.lock:
            if self.latest is not None and monotonic() - self.latest.received_at >= FRAME_TTL:
                self.latest = None
            return self.latest

    def service_actions(self):
        self.recent_frame()


class FrameHandler(BaseHTTPRequestHandler):
    def authorize(self):
        if self.path != "/frame":
            self.send_error(404)
            return False
        authorization = self.headers.get("Authorization", "").encode("latin-1")
        if not hmac.compare_digest(authorization, self.server.authorization):
            self.send_error(401)
            return False
        return True

    def do_POST(self):
        if not self.authorize():
            return
        if self.headers.get_content_type() != "image/jpeg":
            self.send_error(415)
            return
        try:
            length = int(self.headers["Content-Length"])
            width = int(self.headers["X-Screen-Width"])
            height = int(self.headers["X-Screen-Height"])
            if not (0 < length <= MAX_FRAME_BYTES and 0 < width <= 16384 and 0 < height <= 16384):
                raise ValueError
        except (TypeError, ValueError):
            self.send_error(400, "Invalid frame metadata")
            return
        body = self.rfile.read(length)
        if len(body) != length or not (body.startswith(b"\xff\xd8\xff") and body.endswith(b"\xff\xd9")):
            self.send_error(400, "Invalid JPEG frame")
            return
        self.server.store_frame(body, width, height)
        self.send_response(204)
        self.end_headers()

    def do_GET(self):
        self.send_frame(include_body=True)

    def do_HEAD(self):
        self.send_frame(include_body=False)

    def send_frame(self, include_body):
        if not self.authorize():
            return
        frame = self.server.recent_frame()
        if frame is None:
            self.send_error(404, "No recent frame")
            return
        self.send_response(200)
        self.send_header("Content-Type", "image/jpeg")
        self.send_header("Content-Length", str(len(frame.jpeg)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Frame-Sequence", str(frame.sequence))
        self.send_header("X-Frame-Age-Ms", str(int((monotonic() - frame.received_at) * 1000)))
        self.send_header("X-Screen-Width", str(frame.width))
        self.send_header("X-Screen-Height", str(frame.height))
        self.end_headers()
        if include_body:
            self.wfile.write(frame.jpeg)

    def log_request(self, code="-", size="-"):
        if isinstance(code, int) and code >= 400:
            self.log_message("HTTP %s", code)


def lan_address(value):
    address = ipaddress.IPv4Address(value)
    if not any(address in network for network in PRIVATE_NETWORKS):
        raise ValueError("接收端必须绑定到局域网或回环 IPv4 地址")
    return str(address)


def initialize(directory, host, port):
    host = lan_address(host)
    if not 1 <= port <= 65535:
        raise ValueError("端口必须在 1–65535 之间")
    directory.mkdir(mode=0o700, parents=True)
    certificate = directory / "certificate.pem"
    key = directory / "private_key.pem"
    subprocess.run(
        [
            "openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
            "-nodes", "-sha256", "-days", "365", "-subj", "/CN=AI Fei LAN Receiver",
            "-addext", f"subjectAltName=IP:{host}",
            "-addext", "basicConstraints=critical,CA:FALSE",
            "-addext", "extendedKeyUsage=serverAuth",
            "-out", str(certificate), "-keyout", str(key),
        ],
        check=True,
    )
    pairing = {
        "url": f"https://{host}:{port}/frame",
        "token": secrets.token_urlsafe(32),
        "certificate": certificate.read_text(encoding="ascii"),
    }
    path = directory / "aifei_pairing.json"
    with path.open("x", encoding="utf-8") as file:
        json.dump(pairing, file)
    print(f"配对文件已生成。请导入 {path}。")


def serve(directory, pairing):
    url = urlsplit(pairing["url"])
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(directory / "certificate.pem", directory / "private_key.pem")
    with Receiver((lan_address(url.hostname), url.port), context, pairing["token"]) as server:
        print(f"正在接收画面 {pairing['url']}", flush=True)
        server.serve_forever()


def fetch_frame(directory, pairing):
    tls = ssl.create_default_context(cafile=str(directory / "certificate.pem"))
    opener = build_opener(ProxyHandler({}), HTTPSHandler(context=tls))
    request = Request(pairing["url"], headers={"Authorization": f"Bearer {pairing['token']}"})
    with opener.open(request, timeout=5) as response:
        return FetchedFrame(
            jpeg=response.read(),
            width=int(response.headers["X-Screen-Width"]),
            height=int(response.headers["X-Screen-Height"]),
            sequence=int(response.headers["X-Frame-Sequence"]),
            age_ms=int(response.headers["X-Frame-Age-Ms"]),
        )


def fetch(directory, pairing):
    sys.stdout.buffer.write(fetch_frame(directory, pairing).jpeg)


def main():
    parser = argparse.ArgumentParser(description="AI 飞局域网画面接收端")
    parser.add_argument("--state-dir", type=Path, default=Path(".gradle/screen_receiver"))
    commands = parser.add_subparsers(dest="command", required=True)
    setup = commands.add_parser("init", help="生成 Mac 局域网接收端配对文件")
    setup.add_argument("--host", required=True)
    setup.add_argument("--port", default=8443, type=int)
    commands.add_parser("serve", help="启动 HTTPS 接收端")
    commands.add_parser("fetch", help="将最新 JPEG 输出到标准输出")
    args = parser.parse_args()
    directory = args.state_dir
    os.umask(0o077)
    try:
        if args.command == "init":
            initialize(directory, args.host, args.port)
            return
        pairing = json.loads((directory / "aifei_pairing.json").read_text(encoding="utf-8"))
        if args.command == "serve":
            logging.basicConfig(level=logging.INFO, format="%(message)s")
            serve(directory, pairing)
        else:
            fetch(directory, pairing)
    except KeyboardInterrupt:
        return
    except (OSError, ValueError, subprocess.CalledProcessError) as error:
        parser.exit(1, f"{error}\n")


if __name__ == "__main__":
    main()
