#!/usr/bin/env python3
import argparse
import json
import logging
import math
import os
import socket
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
logger = logging.getLogger(__name__)

# Matches aifei::kMaxLineBytes in src/firmware/hid_bridge/protocol.h: the whole
# "<id> <command>" request line, excluding the newline.
MAX_REQUEST_BYTES = 512
DEFAULT_REL_SCREEN_WIDTH = 1080
DEFAULT_REL_SCREEN_HEIGHT = 2400
DEFAULT_REL_GAIN = 2.04167
REL_LINEAR_AXIS_STEP = 4
REL_LINEAR_DIAG_STEP = 2
REL_MAX_AXIS_CHUNK = 600
REL_MAX_DIAG_CHUNK = 300
REL_HOME_DELTA = -656
REL_HOME_STEP = 40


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


def parse_screen_size(text):
    """解析 WIDTHxHEIGHT 格式的屏幕分辨率。"""
    parts = str(text).lower().split("x")
    if len(parts) != 2:
        raise ValueError(f"屏幕分辨率格式应为 WIDTHxHEIGHT: {text!r}")
    width, height = int(parts[0]), int(parts[1])
    if width <= 0 or height <= 0:
        raise ValueError(f"屏幕分辨率必须为正整数: {text!r}")
    return width, height


class RelativePointer:
    """在相对鼠标模式下把归一化目标手势转换为有界步长移动序列。"""

    def __init__(
        self,
        bridge,
        width=DEFAULT_REL_SCREEN_WIDTH,
        height=DEFAULT_REL_SCREEN_HEIGHT,
        gain=None,
        cursor_reader=None,
        tolerance_px=6.0,
        max_corrections=3,
    ):
        if width <= 0 or height <= 0:
            raise ValueError(f"屏幕尺寸必须为正数: {width}x{height}")
        if gain is None:
            raw_gain = os.environ.get("AIFEI_REL_MOUSE_GAIN", "").strip()
            gain = float(raw_gain) if raw_gain else DEFAULT_REL_GAIN
        else:
            gain = float(gain)
        if gain <= 0:
            raise ValueError(f"相对鼠标增益必须大于 0: {gain}")
        self.bridge = bridge
        self.width = int(width)
        self.height = int(height)
        self.gain = gain
        self.cursor_reader = cursor_reader
        self.tolerance_px = float(tolerance_px)
        self.max_corrections = int(max_corrections)
        self._cursor_counts = None
        self._max_counts = (round(self.width / self.gain), round(self.height / self.gain))

    @staticmethod
    def _clamp_norm(value):
        return max(0.0, min(1000.0, float(value)))

    def target_counts(self, nx, ny):
        px = self._clamp_norm(nx) / 1000.0 * self.width
        py = self._clamp_norm(ny) / 1000.0 * self.height
        tx = min(self._max_counts[0], max(0, round(px / self.gain)))
        ty = min(self._max_counts[1], max(0, round(py / self.gain)))
        return tx, ty

    def home(self):
        """用两次大步左上角移动把光标归零到 (0, 0)，避免固件 home 连发溢出 BLE 队列。"""
        self.bridge.send(f"move {REL_HOME_DELTA} {REL_HOME_DELTA} {REL_HOME_STEP}")
        time.sleep(0.03)
        self.bridge.send(f"move {REL_HOME_DELTA} {REL_HOME_DELTA} {REL_HOME_STEP}")
        time.sleep(0.03)
        self._cursor_counts = (0, 0)

    def _move_axis_counts(self, dx, dy, step=REL_LINEAR_AXIS_STEP):
        for axis_name, delta in (("x", dx), ("y", dy)):
            remaining = int(delta)
            while remaining != 0:
                chunk = max(-REL_MAX_AXIS_CHUNK, min(REL_MAX_AXIS_CHUNK, remaining))
                if axis_name == "x":
                    self.bridge.send(f"move {chunk} 0 {step}")
                else:
                    self.bridge.send(f"move 0 {chunk} {step}")
                remaining -= chunk

    def _move_diag_counts(self, dx, dy, step=REL_LINEAR_DIAG_STEP):
        dx = int(dx)
        dy = int(dy)
        if dx == 0 or dy == 0:
            self._move_axis_counts(dx, dy, step=REL_LINEAR_AXIS_STEP)
            return
        segments = max(
            math.ceil(abs(dx) / REL_MAX_DIAG_CHUNK),
            math.ceil(abs(dy) / REL_MAX_DIAG_CHUNK),
        )
        sent_x = 0
        sent_y = 0
        for idx in range(1, segments + 1):
            next_x = round(dx * idx / segments)
            next_y = round(dy * idx / segments)
            self.bridge.send(f"move {next_x - sent_x} {next_y - sent_y} {step}")
            sent_x = next_x
            sent_y = next_y

    def _calibrate(self, tx, ty):
        target_px = (tx * self.gain, ty * self.gain)
        for _ in range(self.max_corrections):
            ax, ay = self.cursor_reader()
            err_x = target_px[0] - ax
            err_y = target_px[1] - ay
            if math.hypot(err_x, err_y) <= self.tolerance_px:
                return
            cdx = round(err_x / self.gain)
            cdy = round(err_y / self.gain)
            if cdx == 0 and cdy == 0:
                break
            self._move_axis_counts(cdx, cdy)
        ax, ay = self.cursor_reader()
        err = math.hypot(target_px[0] - ax, target_px[1] - ay)
        if err > self.tolerance_px:
            self._cursor_counts = None
            raise BridgeError(f"相对鼠标校准超限: 偏差 {err:.1f} px > {self.tolerance_px} px")

    def move_to(self, nx, ny):
        tx, ty = self.target_counts(nx, ny)
        if self._cursor_counts is None:
            self.home()
        dx = tx - self._cursor_counts[0]
        dy = ty - self._cursor_counts[1]
        if dx or dy:
            self._move_axis_counts(dx, dy)
        self._cursor_counts = (tx, ty)
        if self.cursor_reader is not None:
            self._calibrate(tx, ty)

    def _cleanup_held_on_error(self):
        self._cursor_counts = None
        try:
            self.bridge.send("release")
        except (BridgeError, OSError):
            pass

    def tap(self, nx, ny):
        try:
            self.move_to(nx, ny)
            return self.bridge.send("click")
        except (BridgeError, OSError):
            self._cursor_counts = None
            raise

    def hold(self, nx, ny, ms=650):
        pressed = False
        try:
            self.move_to(nx, ny)
            self.bridge.send("press")
            pressed = True
            time.sleep(max(0.0, float(ms) / 1000.0))
            return self.bridge.send("release")
        except (BridgeError, OSError):
            if pressed:
                self._cleanup_held_on_error()
            else:
                self._cursor_counts = None
            raise

    def swipe(self, nx1, ny1, nx2, ny2, duration=350):
        pressed = False
        try:
            self.move_to(nx1, ny1)
            tx2, ty2 = self.target_counts(nx2, ny2)
            sdx = tx2 - self._cursor_counts[0]
            sdy = ty2 - self._cursor_counts[1]
            self.bridge.send("press")
            pressed = True
            if sdx or sdy:
                self._move_diag_counts(sdx, sdy)
            else:
                time.sleep(max(0.0, float(duration) / 1000.0))
            self._cursor_counts = (tx2, ty2)
            return self.bridge.send("release")
        except (BridgeError, OSError):
            if pressed:
                self._cleanup_held_on_error()
            else:
                self._cursor_counts = None
            raise


def build_parser():
    parser = argparse.ArgumentParser(description="AI Fei ESP32 HID bridge client")
    parser.add_argument("--host")
    parser.add_argument("--port")
    parser.add_argument("--token")
    parser.add_argument("--screen", default=f"{DEFAULT_REL_SCREEN_WIDTH}x{DEFAULT_REL_SCREEN_HEIGHT}")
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


_SIMPLE_CLI_COMMANDS = frozenset(
    {"ping", "reset", "home", "homescreen", "back", "press", "release", "click"}
)


def _dispatch_gesture(bridge, args):
    status = bridge.status()
    mode = status.get("mode") if isinstance(status, dict) else None
    if mode == "abs":
        target = bridge
    elif mode == "rel":
        width, height = parse_screen_size(args.screen)
        target = RelativePointer(bridge, width=width, height=height)
    else:
        raise BridgeError(f"无法识别的 HID 模式: {status!r}")
    if args.command == "tap":
        return target.tap(args.x, args.y)
    if args.command == "swipe":
        return target.swipe(args.x1, args.y1, args.x2, args.y2, args.duration)
    return target.hold(args.x, args.y, args.ms)


def _run_cli_command(bridge, args):
    if args.command in _SIMPLE_CLI_COMMANDS:
        return bridge.send(args.command)
    if args.command == "status":
        return json.dumps(bridge.status(), ensure_ascii=False, indent=2)
    if args.command in ("tap", "swipe", "hold"):
        return _dispatch_gesture(bridge, args)
    if args.command == "move":
        return bridge.send(f"move {args.dx} {args.dy}")
    if args.command == "press-for":
        return bridge.send(f"press_for {args.ms}")
    if args.command == "scroll":
        return bridge.send(f"scroll {args.v} {args.h}")
    if args.command == "type":
        return bridge.type_text(args.text)
    if args.command == "key":
        return bridge.send(f"key {args.combo}")
    return bridge.send(args.raw_text)


def main():
    args = build_parser().parse_args()
    try:
        host, port, token = bridge_config(args.host, args.port, args.token)
        with HidBridge(host, port, token) as bridge:
            print(_run_cli_command(bridge, args))
    except (BridgeError, OSError, ValueError) as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
