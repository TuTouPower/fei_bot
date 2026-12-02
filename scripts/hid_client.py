#!/usr/bin/env python3
import argparse
import json
import logging
import os
import socket
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
logger = logging.getLogger(__name__)

# Matches aifei::kMaxLineBytes in src/firmware/hid_bridge/protocol.h: the whole
# "<id> <command>" request line, excluding the newline.
MAX_REQUEST_BYTES = 512


class BridgeError(Exception):
    pass


def load_properties():
    values = {}
    path = ROOT / "src" / "local.properties"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values


def bridge_config(host=None, port=None, token=None):
    props = load_properties()
    host = host or os.environ.get("HID_HOST") or props.get("hid.host", "")
    port = port or os.environ.get("HID_PORT") or props.get("hid.port", "7203")
    token = token or os.environ.get("HID_TOKEN") or props.get("hid.token", "")
    if not host or not token:
        raise BridgeError("缺少 hid.host / hid.token，请在 src/local.properties 或环境变量中配置")
    return host, int(port), token


def axis(value):
    return max(0, min(32767, round(float(value) / 1000 * 32767)))


class HidBridge:
    def __init__(self, host, port, token, timeout=8):
        self.host = host
        self.port = port
        self.token = token
        self.timeout = timeout
        self.socket = None
        self.reader = None
        self.next_id = 1

    def __enter__(self):
        self.connect()
        return self

    def __exit__(self, *_):
        self.close()

    def connect(self):
        try:
            self.socket = socket.create_connection((self.host, self.port), timeout=self.timeout)
            self.socket.settimeout(self.timeout)
            self.reader = self.socket.makefile("rb")
            self.socket.sendall(f"hello {self.token}\n".encode("utf-8"))
            reply = self._readline()
            if reply != "ok hello":
                raise BridgeError(f"鉴权失败: {reply}")
        except OSError as error:
            self._close_quietly()
            raise BridgeError(f"HID 连接失败: {error}") from error
        except Exception:
            self._close_quietly()
            raise

    def _close_quietly(self):
        try:
            self.close()
        except Exception as cleanup_error:
            logger.warning("清理 HID 连接失败: %s", cleanup_error)

    def close(self):
        reader, self.reader = self.reader, None
        sock, self.socket = self.socket, None
        error = None
        if reader is not None:
            try:
                reader.close()
            except Exception as close_error:
                error = close_error
        if sock is not None:
            try:
                sock.close()
            except Exception as close_error:
                if error is None:
                    error = close_error
        if error is not None:
            raise error

    def _readline(self):
        try:
            raw = self.reader.readline()
        except OSError as error:
            raise BridgeError(f"HID 读取失败: {error}") from error
        if not raw:
            raise BridgeError("连接已断开")
        return raw.decode("utf-8", "replace").strip()

    def send(self, command):
        if "\n" in command or "\r" in command:
            raise BridgeError("命令不支持换行")
        request_id = self.next_id
        payload = f"{request_id} {command}".encode("utf-8")
        if len(payload) > MAX_REQUEST_BYTES:
            raise BridgeError(
                f"请求行过长: {len(payload)} > {MAX_REQUEST_BYTES} 字节，固件会拒绝"
            )
        if self.socket is None:
            self.connect()
        self.next_id += 1
        try:
            self.socket.sendall(payload + b"\n")
        except OSError as error:
            raise BridgeError(f"HID 通信失败: {error}") from error
        while True:
            line = self._readline()
            if line.startswith("status "):
                continue
            if line.startswith(f"{request_id} "):
                reply = line[len(str(request_id)) + 1 :]
                if reply.startswith("err"):
                    raise BridgeError(reply)
                return reply[3:] if reply.startswith("ok ") else reply
            if line.startswith("warn "):
                continue
            raise BridgeError(f"意外回复: {line}")

    def status(self):
        reply = self.send("status")
        return json.loads(reply)

    def tap(self, x, y):
        return self.send(f"tap {axis(x)} {axis(y)}")

    def swipe(self, x1, y1, x2, y2, duration=350):
        return self.send(f"swipe {axis(x1)} {axis(y1)} {axis(x2)} {axis(y2)} {int(duration)}")

    def hold(self, x, y, ms=650):
        return self.send(f"hold {axis(x)} {axis(y)} {int(ms)}")

    def type_text(self, text):
        if any(ord(char) > 127 for char in text):
            raise BridgeError("HID 固件当前只支持 ASCII；中文需要 Android 输入法")
        if "\n" in text or "\r" in text:
            raise BridgeError("type 不支持换行")
        return self.send("type " + text)


def build_parser():
    parser = argparse.ArgumentParser(description="AI Fei ESP32 HID bridge client")
    parser.add_argument("--host")
    parser.add_argument("--port")
    parser.add_argument("--token")
    sub = parser.add_subparsers(dest="command", required=True)

    for name in ("ping", "reset", "status", "home", "homescreen", "back", "press", "release", "click"):
        sub.add_parser(name)

    tap = sub.add_parser("tap")
    tap.add_argument("x", type=float)
    tap.add_argument("y", type=float)

    swipe = sub.add_parser("swipe")
    swipe.add_argument("x1", type=float)
    swipe.add_argument("y1", type=float)
    swipe.add_argument("x2", type=float)
    swipe.add_argument("y2", type=float)
    swipe.add_argument("--duration", type=int, default=350)

    hold = sub.add_parser("hold")
    hold.add_argument("x", type=float)
    hold.add_argument("y", type=float)
    hold.add_argument("--ms", type=int, default=650)

    move = sub.add_parser("move")
    move.add_argument("dx", type=int)
    move.add_argument("dy", type=int)

    hold = sub.add_parser("press-for")
    hold.add_argument("ms", type=int)

    scroll = sub.add_parser("scroll")
    scroll.add_argument("v", type=int)
    scroll.add_argument("h", type=int)

    text = sub.add_parser("type")
    text.add_argument("text")

    key = sub.add_parser("key")
    key.add_argument("combo")

    raw = sub.add_parser("raw")
    raw.add_argument("raw_text")
    return parser


def main():
    args = build_parser().parse_args()
    try:
        host, port, token = bridge_config(args.host, args.port, args.token)
        with HidBridge(host, port, token) as bridge:
            if args.command == "ping":
                print(bridge.send("ping"))
            elif args.command == "status":
                print(json.dumps(bridge.status(), ensure_ascii=False, indent=2))
            elif args.command == "reset":
                print(bridge.send("reset"))
            elif args.command == "home":
                print(bridge.send("home"))
            elif args.command == "homescreen":
                print(bridge.send("homescreen"))
            elif args.command == "back":
                print(bridge.send("back"))
            elif args.command == "press":
                print(bridge.send("press"))
            elif args.command == "release":
                print(bridge.send("release"))
            elif args.command == "click":
                print(bridge.send("click"))
            elif args.command == "tap":
                print(bridge.tap(args.x, args.y))
            elif args.command == "swipe":
                print(bridge.swipe(args.x1, args.y1, args.x2, args.y2, args.duration))
            elif args.command == "hold":
                print(bridge.hold(args.x, args.y, args.ms))
            elif args.command == "move":
                print(bridge.send(f"move {args.dx} {args.dy}"))
            elif args.command == "press-for":
                print(bridge.send(f"press_for {args.ms}"))
            elif args.command == "scroll":
                print(bridge.send(f"scroll {args.v} {args.h}"))
            elif args.command == "type":
                print(bridge.type_text(args.text))
            elif args.command == "key":
                print(bridge.send(f"key {args.combo}"))
            elif args.command == "raw":
                print(bridge.send(args.raw_text))
    except (BridgeError, OSError, ValueError) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
