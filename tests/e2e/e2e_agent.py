#!/usr/bin/env python3
import argparse
import json
import os
import re
import shlex
import shutil
import socket
import subprocess
import sys
import time
import urllib.error
import xml.etree.ElementTree as ET
from pathlib import Path
from urllib.parse import urlsplit

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parents[1]
SCRIPTS_DIR = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS_DIR))

import agent_runtime
import screen_receiver
from agent_runtime import (
    ACCESSIBILITY,
    ACCESSIBILITY_LABEL,
    APP,
    APP_ALIASES,
    MAIN_ACTIVITY,
    SYSTEM_PROMPT,
    TEST_APP,
    TEST_HOME,
    AgentRuntime,
    AgentRuntimeError,
    ObservationHook,
    RuntimeConfig,
    UiObservation,
    WorkBuddyClient,
    clamp_int,
    describe,
    element_signature,
    execute_action as execute,
    format_elements,
    input_text_allowed,
    load_properties,
    normalize_decision,
    package_allowed,
    parse_decision,
    workbuddy_config,
)
from chinese_input import ChineseInputError, ChineseInputRouter
from hid_client import (
    ABSOLUTE_HID_MODES,
    BridgeError,
    HidBridge,
    RelativePointer,
    parse_hid_status,
)

STATE_DIR = ROOT / ".gradle" / "screen_receiver"
E2E_DIR = ROOT / ".gradle" / "e2e"

E2EError = AgentRuntimeError
WorkBuddy = WorkBuddyClient

EXIT_FINISHED = 0
EXIT_INCOMPLETE = 1
EXIT_ASK_USER = 3


class E2EAbort(E2EError):
    """携带结构化运行结果的编排中止，供回归汇总保留状态与步数。"""

    def __init__(self, result):
        self.result = result
        super().__init__(result.blocked_reason or result.status)


def common_fault_message(error):
    """把 HID、I/O 与子进程超时转成可诊断的中文原因。"""
    if isinstance(error, subprocess.TimeoutExpired):
        return f"命令超时: {error.cmd}（{error.timeout} 秒）"
    if isinstance(error, BridgeError):
        detail = str(error)
        if detail.startswith("HID "):
            return detail
        return f"HID 连接失败: {detail}"
    if isinstance(error, OSError):
        return f"I/O 错误: {error}"
    return str(error)


def parse_ui_elements(xml, width, height):
    """解析当前活动窗口的 uiautomator 控件树。"""
    if not xml or not xml.strip():
        raise E2EError("控件树为空响应")
    try:
        root = ET.fromstring(xml)
    except ET.ParseError as error:
        raise E2EError(f"控件树解析失败: {error}") from error
    elements = []
    for node in root.iter("node"):
        bounds = re.findall(r"-?\d+", node.get("bounds", ""))
        if len(bounds) != 4:
            continue
        left, top, right, bottom = map(int, bounds)
        if left >= right or top >= bottom:
            continue
        center_x = (left + right) / 2
        center_y = (top + bottom) / 2
        if not (0 <= center_x < width and 0 <= center_y < height):
            continue
        text = (node.get("text") or "").strip()
        description = (node.get("content-desc") or "").strip()
        class_name = str(node.get("class", ""))
        simple_class = class_name.rsplit(".", 1)[-1] or "View"
        clickable = node.get("clickable") == "true"
        editable = simple_class.endswith("EditText") or simple_class.endswith("AutoCompleteTextView")
        checkable = node.get("checkable") == "true"
        if not (text or description or clickable or editable or checkable):
            continue
        label = text or description or simple_class
        checked = node.get("checked")
        elements.append(
            {
                "label": label.replace("\n", " "),
                "package": node.get("package", ""),
                "resource_id": node.get("resource-id", ""),
                "text": node.get("text", ""),
                "class": simple_class,
                "clickable": clickable,
                "editable": editable,
                "checked": checked == "true"
                if checkable and checked in ("true", "false")
                else None,
                "nx": round(center_x / width * 1000),
                "ny": round(center_y / height * 1000),
            }
        )
    return elements


def pairing_config(state_dir):
    path = state_dir / "aifei_pairing.json"
    if not path.exists():
        raise E2EError(f"缺少配对文件 {path}，先运行 scripts/screen_receiver.py init")
    return json.loads(path.read_text(encoding="utf-8"))


class Adb:
    def __init__(self, serial=None):
        self.binary = shutil.which("adb") or "/opt/homebrew/bin/adb"
        self.serial = serial or os.environ.get("ANDROID_SERIAL")

    def run(self, *args, timeout=30, check=True):
        command = [self.binary]
        if self.serial:
            command.extend(["-s", self.serial])
        command.extend(args)
        try:
            result = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
        except subprocess.TimeoutExpired as error:
            raise E2EError(f"adb 命令超时: {' '.join(args)}") from error
        if check and result.returncode != 0:
            raise E2EError(result.stderr.strip() or result.stdout.strip() or f"adb 命令失败: {' '.join(args)}")
        return result.stdout

    def shell(self, command, timeout=30, check=True):
        return self.run("shell", command, timeout=timeout, check=check)

    def shell_text(self, command, timeout=30, check=True):
        return self.shell(command, timeout=timeout, check=check).strip()

    def require_device(self):
        state = self.run("get-state").strip()
        if state != "device":
            raise E2EError(f"ADB 设备状态为 {state}，请先连接并授权")

    def installed_version(self, package=APP):
        output = self.shell_text(f"dumpsys package {package}")
        match = re.search(r"versionName=(\S+)", output)
        return match.group(1) if match else "unknown"

    def ensure_test_app(self):
        if not self.shell_text(f"pm path {TEST_APP}").startswith("package:"):
            raise E2EError("测试 App 未安装，请先运行 cd src && ./gradlew :testapp:installDebug")
        self.shell(f"pm grant {TEST_APP} android.permission.CAMERA", check=False)

    def start_test_app(self):
        self.shell(f"am force-stop {TEST_APP}")
        time.sleep(0.3)
        self.shell(f"am start -W -n {TEST_HOME}")
        for _ in range(10):
            if self.current_package() == TEST_APP:
                return
            time.sleep(0.3)
        raise E2EError("测试 App 未能进入前台")

    @staticmethod
    def _parse_focus(window):
        for line in window.splitlines():
            if "mCurrentFocus=" in line or "mFocusedApp=" in line:
                match = re.search(r"u0 ([A-Za-z0-9._]+)/", line)
                if match:
                    return match.group(1)
        return "unknown"

    @staticmethod
    def _parse_unlocked(power, window):
        wakefulness = re.search(r"mWakefulness=(\w+)", power)
        keyguard = re.search(r"isKeyguardShowing=(true|false)", window)
        if wakefulness is None or keyguard is None:
            return None
        return wakefulness.group(1) == "Awake" and keyguard.group(1) == "false"

    @staticmethod
    def _parse_screen_size(window):
        size = re.search(r"\bcur=(\d+)x(\d+)", window)
        return (int(size.group(1)), int(size.group(2))) if size else None

    def is_unlocked(self):
        power = self.shell_text("dumpsys power")
        window = self.shell_text("dumpsys window")
        return bool(self._parse_unlocked(power, window))

    def accessibility_enabled(self):
        services = self.shell_text("settings get secure enabled_accessibility_services")
        return ACCESSIBILITY in services.split(":")

    def accessibility_bound(self):
        return ACCESSIBILITY_LABEL in self.shell_text("dumpsys accessibility")

    def rebind_accessibility(self):
        services = self.shell_text("settings get secure enabled_accessibility_services")
        enabled = [item for item in services.split(":") if item]
        if ACCESSIBILITY not in enabled:
            enabled.append(ACCESSIBILITY)
        without = ":".join(item for item in enabled if item != ACCESSIBILITY)
        self.shell(f"settings put secure enabled_accessibility_services {shlex.quote(without)}")
        time.sleep(0.5)
        self.shell(
            "settings put secure enabled_accessibility_services "
            + shlex.quote(":".join(enabled))
        )
        self.shell("settings put secure accessibility_enabled 1")
        for _ in range(10):
            time.sleep(0.5)
            if self.accessibility_bound():
                return
        raise E2EError("无障碍服务仍未绑定，请在系统设置中手动关闭再开启「AI 飞画面采集」")

    def ensure_accessibility(self):
        if not self.accessibility_enabled() or not self.accessibility_bound():
            print("无障碍服务未启用或未绑定，正在重新绑定……")
            self.rebind_accessibility()

    def pixel(self, nx, ny, width, height):
        return round(nx / 1000 * width), round(ny / 1000 * height)

    def tap(self, nx, ny, width, height):
        x, y = self.pixel(nx, ny, width, height)
        self.shell(f"input tap {x} {y}")

    def long_press(self, nx, ny, width, height):
        x, y = self.pixel(nx, ny, width, height)
        self.shell(f"input swipe {x} {y} {x} {y} 650")

    def swipe(self, nx, ny, nx2, ny2, duration, width, height):
        x1, y1 = self.pixel(nx, ny, width, height)
        x2, y2 = self.pixel(nx2, ny2, width, height)
        self.shell(f"input swipe {x1} {y1} {x2} {y2} {duration}")

    def _send_testapp_text(self, text):
        self.shell(
            f"am broadcast -a com.aifei.testapp.action.SET_TEXT "
            f"-n {TEST_APP}/.TestTextReceiver --es text {shlex.quote(text)}",
            check=False,
        )

    def input_text(self, text):
        if not text:
            return
        package = self.current_package()
        if not input_text_allowed(package):
            raise E2EError(f"拒绝向 {package} 输入文字，仅测试 App 允许输入")
        router = ChineseInputRouter(
            ascii_sender=lambda chunk: self.shell("input text " + shlex.quote(chunk.replace(" ", "%s"))),
            key_sender=lambda combo: self.key({"space": "KEYCODE_SPACE", "enter": "KEYCODE_ENTER"}.get(combo, "KEYCODE_SPACE")),
            testapp_sender=self._send_testapp_text,
            strategy="auto",
        )
        try:
            router.dispatch(text, package=package)
        except ChineseInputError as error:
            raise E2EError(str(error)) from error

    def key(self, code):
        self.shell(f"input keyevent {code}")

    def home(self):
        self.key("KEYCODE_HOME")

    def back(self):
        self.key("KEYCODE_BACK")

    def recents(self):
        self.key("KEYCODE_APP_SWITCH")

    def open_app(self, name):
        candidates = agent_runtime.resolve_app_candidates(name)
        if not candidates:
            raise E2EError(f"没有「{name}」的包名映射")
        for package in candidates:
            if not package_allowed(package):
                raise E2EError(f"拒绝打开未授权应用: {package}")
            if self.shell_text(f"pm path {shlex.quote(package)}").startswith("package:"):
                self.shell(
                    "am start -W -a android.intent.action.MAIN "
                    f"-c android.intent.category.LAUNCHER -p {shlex.quote(package)}"
                )
                time.sleep(1)
                return
        raise E2EError(f"未安装应用「{name}」")

    def current_package(self):
        return self._parse_focus(self.shell_text("dumpsys window"))

    def ui_state(self):
        power = self.shell_text("dumpsys power")
        window = self.shell_text("dumpsys window")
        size = self._parse_screen_size(window)
        unlocked = self._parse_unlocked(power, window)
        if unlocked is None or size is None:
            raise E2EError("无法从 dumpsys 解析锁屏或屏幕几何，拒绝在无法复核时下发动作")
        return UiObservation(
            package=self._parse_focus(window),
            unlocked=unlocked,
            width=size[0],
            height=size[1],
        )

    def start_sharing(self):
        self.shell(f"am start -W -n {MAIN_ACTIVITY}")
        xml = self.shell_text(
            'xml=$(mktemp /data/local/tmp/aifei-share.XXXXXX) || exit 1; '
            'trap \'rm -f "$xml"\' EXIT; '
            'uiautomator dump "$xml" >/dev/null && cat "$xml"'
        )
        missing = "无法点击「开始共享画面」，请确认取屏 App 在前台、已配对并启用取屏权限"
        try:
            view = ET.fromstring(xml)
        except ET.ParseError as error:
            raise E2EError(missing) from error

        for node in view.iter("node"):
            if node.get("resource-id") != f"{APP}:id/btnShare" or node.get("package") != APP:
                continue
            if node.get("text") == "停止共享":
                return
            if (
                node.get("text") != "开始共享画面"
                or node.get("enabled") != "true"
                or node.get("clickable") != "true"
            ):
                break
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
            if bounds and self.current_package() == APP:
                left, top, right, bottom = map(int, bounds.groups())
                if left < right and top < bottom:
                    self.shell(f"input tap {(left + right) // 2} {(top + bottom) // 2}")
                    return
            break
        raise E2EError(missing)

    def ui_elements(self, width, height):
        xml = self.shell_text(
            'xml=$(mktemp /data/local/tmp/aifei-ui.XXXXXX) || exit 1; '
            'trap \'rm -f "$xml"\' EXIT; '
            'uiautomator dump "$xml" >/dev/null && cat "$xml"'
        )
        return parse_ui_elements(xml, width, height)

    def stop_sharing(self):
        self.shell(f"am force-stop {APP}")
        time.sleep(0.5)
        self.rebind_accessibility()


def _read_hid_status(bridge):
    try:
        info = parse_hid_status(bridge.status())
    except (BridgeError, OSError, ValueError) as error:
        raise E2EError(f"无法读取或校验 HID 固件状态: {error}") from error
    if not info["path_guard"]:
        raise E2EError("HID 固件不支持路径保护（path_guard=false），拒绝执行")
    return info


class HidGestures:
    def __init__(self, adb, bridge):
        self.adb = adb
        self.bridge = bridge
        info = _read_hid_status(bridge)
        self.mode = info["mode"]
        self.keyboard_enabled = info["keyboard"]
        self._relative: RelativePointer | None = None

    def _refresh_status(self):
        info = _read_hid_status(self.bridge)
        if info["mode"] != self.mode:
            self._relative = None
        self.mode = info["mode"]
        self.keyboard_enabled = info["keyboard"]
        return info

    def _router_for(self, keyboard_enabled):
        if keyboard_enabled:
            return ChineseInputRouter(
                ascii_sender=self.bridge.type_text,
                key_sender=lambda combo: self.bridge.send(f"key {combo}"),
                testapp_sender=self.adb._send_testapp_text,
                strategy="auto",
            )
        return ChineseInputRouter(
            ascii_sender=None,
            key_sender=None,
            testapp_sender=self.adb._send_testapp_text,
            strategy="testapp_broadcast",
        )

    def _pointer(self, width, height, mode):
        if (
            self._relative is None
            or (self._relative.width, self._relative.height) != (int(width), int(height))
            or self._relative.guarded_mode != mode
        ):
            self._relative = RelativePointer(
                self.bridge, width=width, height=height, guarded_mode=mode
            )
        return self._relative

    def tap(self, nx, ny, width, height):
        mode = self._refresh_status()["mode"]
        if mode in ABSOLUTE_HID_MODES:
            self.bridge.tap(nx, ny, mode=mode)
        else:
            self._pointer(width, height, mode).tap(nx, ny)

    def long_press(self, nx, ny, width, height):
        mode = self._refresh_status()["mode"]
        if mode in ABSOLUTE_HID_MODES:
            self.bridge.hold(nx, ny, 650, mode=mode)
        else:
            self._pointer(width, height, mode).hold(nx, ny, 650)

    def swipe(self, nx, ny, nx2, ny2, duration, width, height):
        mode = self._refresh_status()["mode"]
        if mode in ABSOLUTE_HID_MODES:
            self.bridge.swipe(nx, ny, nx2, ny2, duration, mode=mode)
        else:
            self._pointer(width, height, mode).swipe(nx, ny, nx2, ny2, duration)

    def input_text(self, text):
        package = self.adb.current_package()
        if not input_text_allowed(package):
            raise E2EError(f"拒绝向 {package} 输入文字，仅测试 App 允许输入")
        keyboard_enabled = self._refresh_status()["keyboard"]
        try:
            self._router_for(keyboard_enabled).dispatch(text, package=package)
        except ChineseInputError as error:
            raise E2EError(str(error)) from error

    def back(self):
        self.bridge.send("back")

    def home(self):
        self.bridge.send("homescreen")

    def recents(self):
        self.adb.recents()

    def open_app(self, name):
        self.adb.open_app(name)


class ScreenFrameSource:
    def __init__(self, state_dir, pairing):
        self.state_dir = state_dir
        self.pairing = pairing

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        return wait_frame(
            self.state_dir,
            self.pairing,
            min_sequence=min_sequence,
            timeout=timeout,
            not_before=not_before,
        )


FRAME_MAX_AGE_MS = 4500


def frame_is_fresh(frame, min_sequence=0, not_before=None, now=None):
    """判断帧是否晚于动作、序号足够且未过期。"""
    if frame.sequence <= min_sequence:
        return False
    if frame.age_ms >= FRAME_MAX_AGE_MS:
        return False
    if not_before is not None:
        if now is None:
            now = time.monotonic()
        if frame.age_ms >= int((now - not_before) * 1000):
            return False
    return True


def wait_frame(state_dir, pairing, min_sequence=0, timeout=10, not_before=None):
    deadline = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < deadline:
        # 请求前取时刻，保证接受的帧在动作下发之后才到达接收端。
        requested_at = time.monotonic()
        try:
            frame = screen_receiver.fetch_frame(state_dir, pairing)
            if frame_is_fresh(frame, min_sequence, not_before, requested_at):
                return frame
        except (urllib.error.URLError, OSError, KeyError, ValueError) as error:
            last_error = error
        time.sleep(0.4)
    detail = last_error or "超时"
    if not_before is not None:
        raise E2EError(f"没有收到动作后采集的新画面: {detail}")
    raise E2EError(f"没有收到新画面: {detail}")


def receiver_running(pairing):
    url = urlsplit(pairing["url"])
    try:
        with socket.create_connection((url.hostname, url.port), timeout=1):
            return True
    except OSError:
        return False


def start_receiver(state_dir):
    E2E_DIR.mkdir(parents=True, exist_ok=True)
    log = (E2E_DIR / "receiver.log").open("a", encoding="utf-8")
    process = subprocess.Popen(
        [sys.executable, str(SCRIPTS_DIR / "screen_receiver.py"), "--state-dir", str(state_dir), "serve"],
        cwd=ROOT,
        stdout=log,
        stderr=subprocess.STDOUT,
    )
    return process


def wait_receiver(pairing, timeout=8):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if receiver_running(pairing):
            return
        time.sleep(0.3)
    log_path = E2E_DIR / "receiver.log"
    detail = log_path.read_text(encoding="utf-8", errors="replace")[-500:] if log_path.exists() else ""
    raise E2EError(f"接收端没有启动: {detail.strip()}")


def ensure_frame_after_start(adb, state_dir, pairing):
    try:
        current = screen_receiver.fetch_frame(state_dir, pairing)
        min_sequence = current.sequence
    except (urllib.error.URLError, OSError):
        min_sequence = 0
    adb.start_sharing()
    return wait_frame(state_dir, pairing, min_sequence=min_sequence, timeout=12)


def command_doctor(args):
    adb = Adb(args.serial)
    base, key, model = workbuddy_config()
    adb.require_device()
    adb.ensure_test_app()
    print("ADB 设备: 已连接")
    print(f"取屏 App 版本: {adb.installed_version()}")
    print(f"测试 App 版本: {adb.installed_version(TEST_APP)}")
    print(f"手机解锁: {'是' if adb.is_unlocked() else '否'}")
    print(f"无障碍启用: {'是' if adb.accessibility_enabled() else '否'}")
    print(f"无障碍绑定: {'是' if adb.accessibility_bound() else '否'}")
    pairing = pairing_config(args.state_dir)
    print(f"配对文件: {args.state_dir / 'aifei_pairing.json'}")
    print(f"接收端运行: {'是' if receiver_running(pairing) else '否'}")
    WorkBuddy(base, key, model).check()
    print(f"WorkBuddy 模型: {model} 可用")
    if not adb.is_unlocked():
        raise E2EError("手机未解锁，端到端测试需要解锁并保持亮屏")


def hid_config(args):
    props = load_properties()
    host = args.hid_host or os.environ.get("HID_HOST") or props.get("hid.host", "")
    port = args.hid_port or os.environ.get("HID_PORT") or props.get("hid.port", "7203")
    token = args.hid_token or os.environ.get("HID_TOKEN") or props.get("hid.token", "")
    if not host or not token:
        raise E2EError("缺少 hid.host / hid.token，用于 --executor hid")
    return host, int(port), token


def _print_step(record, max_steps):
    print(f"[{record.step}/{max_steps}] {record.description}")
    if record.thought:
        print(f"  模型: {record.thought[:160]}")


def _release_execution_resources(adb, bridge, receiver, *, keep_sharing):
    failures = []
    if not keep_sharing:
        try:
            adb.stop_sharing()
            print("已停止共享")
        except Exception as error:
            failures.append(("停止共享", error))
    if bridge is not None:
        try:
            bridge.close()
        except Exception as error:
            failures.append(("关闭 HID", error))
    if receiver is not None:
        try:
            receiver.terminate()
        except Exception as error:
            failures.append(("终止接收端", error))
        try:
            receiver.wait(timeout=5)
        except Exception as error:
            failures.append(("等待接收端退出", error))
    for label, error in failures:
        print(f"{label}失败: {error}", file=sys.stderr)
    return failures


def execute_goal(args, *, on_observation: ObservationHook | None = None, finish_reply_only: bool = False):
    adb = Adb(args.serial)
    base, key, model = workbuddy_config()
    adb.require_device()
    if not adb.is_unlocked():
        raise E2EError("手机未解锁，请先解锁并保持亮屏")
    adb.ensure_test_app()
    adb.ensure_accessibility()
    pairing = pairing_config(args.state_dir)
    buddy = WorkBuddy(base, key, model)
    buddy.check()

    bridge = None
    receiver = None
    try:
        if args.executor == "hid":
            host, port, token = hid_config(args)
            bridge = HidBridge(host, port, token)
            bridge.connect()
            gestures = HidGestures(adb, bridge)
            print(f"执行器: HID {host}:{port}（{gestures.mode} 模式）")
        else:
            gestures = adb
            print("执行器: ADB")

        if not receiver_running(pairing):
            print("启动 Mac 接收端……")
            receiver = start_receiver(args.state_dir)
            wait_receiver(pairing)
        else:
            print("接收端已在运行")

        frame = ensure_frame_after_start(adb, args.state_dir, pairing)
        if not args.keep_current:
            adb.home()
            time.sleep(1)
            adb.start_test_app()
            time.sleep(1)
            frame = wait_frame(args.state_dir, pairing, min_sequence=frame.sequence, timeout=8)
        print(f"开始执行: {args.goal}")
        runtime = AgentRuntime(
            frame_source=ScreenFrameSource(args.state_dir, pairing),
            observer=adb,
            decider=buddy,
            actuator=gestures,
            config=RuntimeConfig(
                max_steps=args.max_steps,
                stuck_threshold=args.stuck_threshold,
                max_recoveries=args.max_recoveries,
                vision_only=args.vision_only,
                allow_risky=args.allow_risky,
                finish_reply_only=finish_reply_only,
            ),
            on_step=_print_step,
            on_observation=on_observation,
        )
        result = runtime.run(args.goal, initial_frame=frame)
        if on_observation is not None and result.status == "finished":
            # Sample the terminal page after the model has returned and before cleanup.
            state = adb.ui_state()
            elements = []
            if state.unlocked and state.package == TEST_APP:
                elements = adb.ui_elements(state.width, state.height)
            on_observation(state, elements)
        if args.summary_json:
            Path(args.summary_json).write_text(
                json.dumps(result.to_dict(), ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
        if result.status in ("blocked_risk", "blocked_package", "blocked_stale", "stopped_stuck"):
            raise E2EAbort(result)
        if result.status == "finished":
            print(f"结果: {result.reply or '完成'}")
        elif result.status == "ask_user":
            print(f"等待用户处理: {result.reply or '需要用户确认'}")
        elif result.status == "max_steps":
            print(f"未完成：达到最大步数 {args.max_steps}，停止")
        return result
    finally:
        _release_execution_resources(
            adb, bridge, receiver, keep_sharing=args.keep_sharing
        )


def positive_int(value):
    try:
        number = int(value)
    except ValueError as error:
        raise argparse.ArgumentTypeError(f"需要整数: {value}") from error
    if number <= 0:
        raise argparse.ArgumentTypeError("步数必须为正整数")
    return number


def command_run(args):
    result = execute_goal(args)
    return {
        "finished": EXIT_FINISHED,
        "ask_user": EXIT_ASK_USER,
    }.get(result.status, EXIT_INCOMPLETE)


def build_parser():
    parser = argparse.ArgumentParser(description="ADB 模拟 ESP32 的端到端手机操作测试")
    sub = parser.add_subparsers(dest="command", required=True)

    doctor = sub.add_parser("doctor", help="检查 ADB、无障碍、接收端和 WorkBuddy")
    doctor.add_argument("--serial")
    doctor.add_argument("--state-dir", type=Path, default=STATE_DIR)
    doctor.set_defaults(func=command_doctor)

    run = sub.add_parser("run", help="执行模型决策与 ADB 操作的完整循环")
    run.add_argument("--goal", required=True)
    run.add_argument("--max-steps", type=positive_int, default=8)
    run.add_argument("--stuck-threshold", type=int, default=3)
    run.add_argument("--max-recoveries", type=int, default=2)
    run.add_argument("--vision-only", action="store_true", help="纯视觉模式，不注入控件树提示")
    run.add_argument("--serial")
    run.add_argument("--state-dir", type=Path, default=STATE_DIR)
    run.add_argument("--keep-current", action="store_true", help="保留当前界面，不回到测试 App 首页")
    run.add_argument("--keep-sharing", action="store_true", help="结束后不停止共享")
    run.add_argument("--allow-risky", action="store_true", help="允许模型标记的高风险操作")
    run.add_argument("--executor", choices=["adb", "hid"], default="adb", help="手势执行器")
    run.add_argument("--hid-host")
    run.add_argument("--hid-port")
    run.add_argument("--hid-token")
    run.add_argument("--summary-json", help="输出结构化运行摘要 JSON 文件路径")
    run.set_defaults(func=command_run)
    return parser


def main(argv=None):
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        code = args.func(args)
    except (E2EError, BridgeError, OSError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"{common_fault_message(error)}\n")
    except KeyboardInterrupt:
        parser.exit(130, "已中断\n")
    parser.exit(code if code is not None else EXIT_FINISHED)


if __name__ == "__main__":
    main()
