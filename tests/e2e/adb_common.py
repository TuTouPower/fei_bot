#!/usr/bin/env python3
"""E2E 编排、确定性测试与模拟桥共享的 ADB 基础封装、前台解析与 TestApp 文本协议。"""

from __future__ import annotations

import os
import re
import shlex
import shutil
import subprocess
import sys
from pathlib import Path

_SCRIPT_DIR = Path(__file__).resolve().parent
_SCRIPTS_DIR = _SCRIPT_DIR.parents[1] / "scripts"
if str(_SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(_SCRIPTS_DIR))

from agent_runtime_common import TEST_APP

TEST_APP_SET_TEXT_ACTION = "com.aifei.testapp.action.SET_TEXT"
TEST_APP_TEXT_RECEIVER = f"{TEST_APP}/.TestTextReceiver"


def parse_foreground_package(window_dump: str) -> str:
    """从 `dumpsys window` 输出解析当前前台应用包名（共享唯一实现）。"""
    for line in window_dump.splitlines():
        if "mCurrentFocus=" in line or "mFocusedApp=" in line:
            match = re.search(r"u0 ([A-Za-z0-9._]+)/", line)
            if match:
                return match.group(1)
    return "unknown"


def build_testapp_set_text_command(text: str) -> str:
    """构造 TestApp 文本广播注入命令（与 `TestTextReceiver.kt` 协议对齐）。"""
    return (
        f"am broadcast -a {TEST_APP_SET_TEXT_ACTION} "
        f"-n {TEST_APP_TEXT_RECEIVER} --es text {shlex.quote(text)}"
    )


class AdbBase:
    """共享的 ADB 子进程调用、像素手势、前台观察与 TestApp 文本广播基类。"""

    def __init__(
        self,
        serial: str | None = None,
        *,
        binary: str | None = None,
        error_cls: type[Exception] = RuntimeError,
    ):
        self.binary = binary or shutil.which("adb") or "/opt/homebrew/bin/adb"
        self.serial = serial or os.environ.get("ANDROID_SERIAL") or None
        self._error_cls = error_cls

    def run(self, *args: str, timeout: int = 30, check: bool = True) -> str:
        command = [self.binary]
        if self.serial:
            command.extend(["-s", self.serial])
        command.extend(args)
        try:
            result = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
        except subprocess.TimeoutExpired as error:
            raise self._error_cls(f"adb 命令超时: {' '.join(args)}") from error
        if check and result.returncode != 0:
            raise self._error_cls(
                result.stderr.strip() or result.stdout.strip() or f"adb 命令失败: {' '.join(args)}"
            )
        return result.stdout

    def shell(self, command: str, timeout: int = 30, check: bool = True) -> str:
        return self.run("shell", command, timeout=timeout, check=check)

    def shell_text(self, command: str, timeout: int = 30, check: bool = True) -> str:
        return self.shell(command, timeout=timeout, check=check).strip()

    def current_package(self) -> str:
        return parse_foreground_package(self.shell_text("dumpsys window"))

    def send_testapp_text(self, text: str, *, check: bool = True) -> str:
        return self.shell(build_testapp_set_text_command(text), check=check)

    def input_ascii_text(self, text: str) -> str:
        return self.shell("input text " + shlex.quote(text.replace(" ", "%s")))

    def tap_pixel(self, x: int, y: int) -> None:
        self.shell(f"input tap {int(x)} {int(y)}")

    def swipe_pixel(self, x1: int, y1: int, x2: int, y2: int, duration: int) -> None:
        self.shell(f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration)}")

    def keyevent(self, code: str) -> None:
        self.shell(f"input keyevent {code}")
