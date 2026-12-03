#!/usr/bin/env python3
import argparse
import json
import re
import shlex
import socket
import subprocess
import sys

ADB_BIN = "adb"


class Adb:
    def __init__(self, serial=None):
        self.serial = serial or None
        self.screen = None
        self.last_pixel = (0, 0)

    def command(self, *args, check=True):
        command = [ADB_BIN]
        if self.serial:
            command.extend(["-s", self.serial])
        command.extend(args)
        result = subprocess.run(command, capture_output=True, text=True, timeout=30)
        if check and result.returncode != 0:
            raise RuntimeError(result.stderr.strip() or result.stdout.strip())
        return result.stdout.strip()

    def shell(self, command):
        return self.command("shell", command)

    def screen_size(self):
        if self.screen is None:
            output = self.shell("wm size")
            match = re.search(r"Physical size:\s*(\d+)x(\d+)", output) or re.search(r"(\d+)x(\d+)", output)
            if not match:
                raise RuntimeError("无法读取屏幕分辨率")
            self.screen = (int(match.group(1)), int(match.group(2)))
        return self.screen

    def pixel(self, x, y):
        width, height = self.screen_size()
        px = round(int(x) / 32767 * width)
        py = round(int(y) / 32767 * height)
        self.last_pixel = (px, py)
        return px, py

    def tap(self, x, y):
        px, py = self.pixel(x, y)
        self.shell(f"input tap {px} {py}")

    def swipe(self, x1, y1, x2, y2, duration):
        px1, py1 = self.pixel(x1, y1)
        px2, py2 = self.pixel(x2, y2)
        self.shell(f"input swipe {px1} {py1} {px2} {py2} {int(duration)}")

    def hold(self, x, y, ms):
        px, py = self.pixel(x, y)
        self.shell(f"input swipe {px} {py} {px} {py} {int(ms)}")

    def current_package(self):
        output = self.shell("dumpsys window")
        for line in output.splitlines():
            if "mCurrentFocus=" in line or "mFocusedApp=" in line:
                match = re.search(r"u0 ([A-Za-z0-9._]+)/", line)
                if match:
                    return match.group(1)
        return "unknown"

    def type_text(self, text):
        if self.current_package() == "com.aifei.testapp":
            self.command(
                "shell",
                f"am broadcast -a com.aifei.testapp.action.SET_TEXT "
                f"-n com.aifei.testapp/.TestTextReceiver --es text {shlex.quote(text)}",
            )
            return
        if any(ord(char) > 127 for char in text):
            raise RuntimeError("mock 非测试 App 只支持 ASCII")
        self.shell("input text " + shlex.quote(text.replace(" ", "%s")))

    def key(self, combo):
        mapping = {
            "enter": "KEYCODE_ENTER",
            "return": "KEYCODE_ENTER",
            "esc": "KEYCODE_ESCAPE",
            "tab": "KEYCODE_TAB",
            "backspace": "KEYCODE_DEL",
            "space": "KEYCODE_SPACE",
            "up": "KEYCODE_DPAD_UP",
            "down": "KEYCODE_DPAD_DOWN",
            "left": "KEYCODE_DPAD_LEFT",
            "right": "KEYCODE_DPAD_RIGHT",
            "home": "KEYCODE_HOME",
            "back": "KEYCODE_BACK",
        }
        name = mapping.get(combo.lower().strip())
        if not name:
            raise RuntimeError(f"mock 不支持按键 {combo}")
        self.shell(f"input keyevent {name}")

    def click(self):
        px, py = self.last_pixel
        self.shell(f"input tap {px} {py}")


class MockBridge:
    def __init__(self, adb, keyboard_enabled=False):
        self.adb = adb
        self.keyboard_enabled = bool(keyboard_enabled)

    def run(self, command):
        if command.startswith("in_mode "):
            rest = command[len("in_mode ") :]
            expected_mode, sep, inner = rest.partition(" ")
            if not sep or not expected_mode:
                return "err usage: in_mode PATH COMMAND"
            if expected_mode != "usb_abs":
                return "err pointer path changed"
            command = inner
        parts = command.split(" ", 1)
        name = parts[0]
        arg = parts[1] if len(parts) > 1 else ""
        if name == "ping":
            return "ok"
        if name == "reset":
            return "ok"
        if name == "home":
            return "ok"
        if name == "status":
            width, height = self.adb.screen_size()
            return "ok " + json.dumps(
                {
                    "mock": True,
                    "screen": f"{width}x{height}",
                    "mode": "usb_abs",
                    "ble_abs": False,
                    "path_guard": True,
                    "keyboard": self.keyboard_enabled,
                }
            )
        if name == "tap":
            x, y = arg.split()[:2]
            self.adb.tap(x, y)
            return "ok"
        if name == "swipe":
            values = arg.split()
            if len(values) < 4:
                return "err usage: swipe X1 Y1 X2 Y2 [duration]"
            duration = values[4] if len(values) > 4 else "350"
            self.adb.swipe(values[0], values[1], values[2], values[3], duration)
            return "ok"
        if name == "hold":
            values = arg.split()
            if len(values) < 2:
                return "err usage: hold X Y [ms]"
            self.adb.hold(values[0], values[1], values[2] if len(values) > 2 else "650")
            return "ok"
        if name == "type":
            if not self.keyboard_enabled:
                return "err keyboard disabled"
            self.adb.type_text(arg)
            return "ok"
        if name == "key":
            if not self.keyboard_enabled:
                return "err keyboard disabled"
            self.adb.key(arg)
            return "ok"
        if name == "homescreen":
            self.adb.shell("input keyevent KEYCODE_HOME")
            return "ok"
        if name == "back":
            self.adb.shell("input keyevent KEYCODE_BACK")
            return "ok"
        if name == "click":
            self.adb.click()
            return "ok"
        if name == "move":
            return "err mock supports absolute tap/swipe only"
        return "err unknown command"


def serve(host, port, token, adb, keyboard_enabled=False):
    bridge = MockBridge(adb, keyboard_enabled=keyboard_enabled)
    server = socket.socket()
    server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    server.bind((host, port))
    server.listen(1)
    print(f"mock HID bridge on {host}:{port}", flush=True)
    while True:
        connection, address = server.accept()
        print(f"client {address[0]}:{address[1]}", flush=True)
        reader = connection.makefile("rb")
        try:
            hello = reader.readline().decode("utf-8", "replace").strip()
            if hello != f"hello {token}":
                connection.sendall(b"err auth\n")
            else:
                connection.sendall(b"ok hello\n")
                for raw in reader:
                    line = raw.decode("utf-8", "replace").strip()
                    if not line:
                        continue
                    request_id, _, command = line.partition(" ")
                    print(f"{request_id} {command}", flush=True)
                    try:
                        reply = bridge.run(command)
                    except Exception as error:
                        reply = f"err {error}"
                    connection.sendall(f"{request_id} {reply}\n".encode("utf-8"))
        except OSError:
            pass
        finally:
            reader.close()
            connection.close()


def main():
    parser = argparse.ArgumentParser(description="用 ADB 执行 HID 命令的模拟桥")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=7203)
    parser.add_argument("--token", default="test-token")
    parser.add_argument("--serial")
    parser.add_argument("--enable-keyboard", action="store_true", help="显式开启模拟外设键盘指令（默认纯鼠标模式）")
    args = parser.parse_args()
    serve(args.host, args.port, args.token, Adb(args.serial), keyboard_enabled=args.enable_keyboard)


if __name__ == "__main__":
    sys.exit(main())
