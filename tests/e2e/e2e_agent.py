#!/usr/bin/env python3
import argparse
import base64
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
import urllib.request
from pathlib import Path
from urllib.parse import urlsplit

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parents[1]
SCRIPTS_DIR = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS_DIR))
import screen_receiver
from hid_client import HidBridge

APP = "com.aifei.agent"
MAIN_ACTIVITY = f"{APP}/.ui.MainActivity"
ACCESSIBILITY = f"{APP}/{APP}.service.AiFeiAccessibilityService"
ACCESSIBILITY_LABEL = "AI 飞画面采集"
NFC_ACTION = "android.nfc.action.NDEF_DISCOVERED"
WAKE_URI = "aifei://wake"
TEST_APP = "com.aifei.testapp"
TEST_HOME = f"{TEST_APP}/.TestHomeActivity"
STATE_DIR = ROOT / ".gradle" / "screen_receiver"
E2E_DIR = ROOT / ".gradle" / "e2e"

APP_ALIASES = {
    "测试App": [TEST_APP],
    "AI飞测试": [TEST_APP],
    "测试": [TEST_APP],
    "设置": ["com.android.settings"],
}

SYSTEM_PROMPT = """
你是通过屏幕截图控制 Android 手机的测试代理。执行器是 ADB，扮演 ESP32 HID 外设。
你每一步只能输出一个 JSON 动作对象，不要输出 Markdown 代码块以外的解释。

坐标规范：
- 所有坐标使用 0..1000 归一化坐标，(0,0) 是屏幕左上角，(1000,1000) 是右下角。
- 只参考当前截图判断界面，不要臆造不存在的按钮。

动作字段：
{
  "thought": "这一步看到什么、准备做什么",
  "action": "tap | long_press | swipe | input_text | back | home | recents | open_app | wait | ask_user | finish",
  "nx": 500,
  "ny": 500,
  "nx2": 500,
  "ny2": 250,
  "durationMs": 350,
  "text": "input_text 时要输入的文字",
  "app": "open_app 时要打开的应用中文名，或 Android 包名",
  "ms": 1200,
  "reply": "finish 或 ask_user 时的简短中文回复",
  "risk_warning": "涉及支付、转账、密码、删除时填写警告，否则留空"
}

执行原则：
1. 只允许操作测试 App「AI飞测试」（包名 com.aifei.testapp）和系统界面（桌面、状态栏、文件选择器、权限弹窗）。禁止打开微信、抖音等任何第三方应用。
2. 测试 App 首页有「打开列表页」「打开表单页」「打开上传页」「打开相机页」四个入口。
3. 点击前确认目标在当前截图中可见；需要滚动时用 swipe。
4. 只能向测试 App 的输入框输入文字；input_text 前先点击目标输入框。其他界面不要输入文字。
5. 最近执行记录会标注「屏幕变化：是/否/未知」。标为「否」说明上一步很可能没生效，不要假设成功，应重点或换方法。
6. 遇到支付、转账、密码、删除等高风险界面，填写 risk_warning 并停止。
7. 任务完成或已读到答案时使用 finish，把结果写进 reply。
8. 需要用户本人决定时使用 ask_user。
9. 允许返回桌面和下拉状态栏，但不要修改系统设置或操作其他应用。
""".strip()


def package_allowed(package):
    if package == TEST_APP or package == "android":
        return True
    return package.startswith(("com.android.", "com.google.android.", "com.meizu."))


class E2EError(Exception):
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


def workbuddy_config():
    props = load_properties()
    base = os.environ.get("WORKBUDDY_BASE_URL") or props.get("workbuddy.baseUrl", "")
    key = os.environ.get("WORKBUDDY_API_KEY") or props.get("workbuddy.apiKey", "")
    model = os.environ.get("WORKBUDDY_MODEL") or props.get("workbuddy.model", "")
    if not base or not key or not model:
        raise E2EError("缺少 WorkBuddy 配置，请在 src/local.properties 或环境变量中提供 base URL、API key 和模型")
    return base.rstrip("/"), key, model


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
        result = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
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

    def is_unlocked(self):
        power = self.shell_text("dumpsys power")
        wakefulness = re.search(r"mWakefulness=(\w+)", power)
        window = self.shell_text("dumpsys window")
        keyguard = re.search(r"isKeyguardShowing=(true|false)", window)
        return (
            wakefulness is not None
            and wakefulness.group(1) == "Awake"
            and keyguard is not None
            and keyguard.group(1) == "false"
        )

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

    def input_text(self, text):
        if not text:
            return
        if self.current_package() == TEST_APP:
            self.shell(
                f"am broadcast -a com.aifei.testapp.action.SET_TEXT "
                f"-n {TEST_APP}/.TestTextReceiver --es text {shlex.quote(text)}",
                check=False,
            )
            return
        if any(ord(char) > 127 for char in text):
            raise E2EError("非测试 App 的输入框只支持 ASCII 文本")
        self.shell("input text " + shlex.quote(text.replace(" ", "%s")))

    def key(self, code):
        self.shell(f"input keyevent {code}")

    def home(self):
        self.key("KEYCODE_HOME")

    def back(self):
        self.key("KEYCODE_BACK")

    def recents(self):
        self.key("KEYCODE_APP_SWITCH")

    def open_app(self, name):
        candidates = APP_ALIASES.get(name, [name] if re.fullmatch(r"[A-Za-z][\w.]*", name) else [])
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
        output = self.shell_text("dumpsys window")
        for line in output.splitlines():
            if "mCurrentFocus=" in line or "mFocusedApp=" in line:
                match = re.search(r"u0 ([A-Za-z0-9._]+)/", line)
                if match:
                    return match.group(1)
        return "unknown"

    def start_sharing(self):
        self.shell(
            f"am start -W -a {NFC_ACTION} -d {WAKE_URI} -n {MAIN_ACTIVITY}"
        )

    def ui_elements(self, width, height):
        self.shell(
            f"am broadcast -a com.aifei.testapp.action.DUMP_UI "
            f"-n {TEST_APP}/.TestUiDumpReceiver",
            check=False,
        )
        time.sleep(0.2)
        raw = self.run("exec-out", "run-as", TEST_APP, "cat", "files/ui.json", check=False)
        if not raw.strip():
            return []
        try:
            nodes = json.loads(raw)
        except json.JSONDecodeError:
            return []
        elements = []
        for node in nodes:
            left = int(node.get("left", 0))
            top = int(node.get("top", 0))
            right = int(node.get("right", 0))
            bottom = int(node.get("bottom", 0))
            center_x = (left + right) / 2
            center_y = (top + bottom) / 2
            if not (0 <= center_x < width and 0 <= center_y < height):
                continue
            label = (
                str(node.get("text", "") or node.get("desc", "") or node.get("hint", ""))
                .replace("\n", " ")
                .strip()
            )
            if not label:
                label = str(node.get("class", "控件"))
            elements.append(
                {
                    "label": label,
                    "class": str(node.get("class", "View")),
                    "clickable": bool(node.get("clickable")),
                    "editable": bool(node.get("editable")),
                    "checked": node.get("checked") if isinstance(node.get("checked"), bool) else None,
                    "nx": round(center_x / width * 1000),
                    "ny": round(center_y / height * 1000),
                }
            )
        return elements

    def stop_sharing(self):
        self.shell(f"am force-stop {APP}")
        time.sleep(0.5)
        self.rebind_accessibility()


class HidGestures:
    def __init__(self, adb, bridge):
        self.adb = adb
        self.bridge = bridge

    def tap(self, nx, ny, width, height):
        self.bridge.tap(nx, ny)

    def long_press(self, nx, ny, width, height):
        self.bridge.hold(nx, ny, 650)

    def swipe(self, nx, ny, nx2, ny2, duration, width, height):
        self.bridge.swipe(nx, ny, nx2, ny2, duration)

    def input_text(self, text):
        if any(ord(char) > 127 for char in text) and self.adb.current_package() == TEST_APP:
            self.adb.input_text(text)
            return
        self.bridge.type_text(text)

    def back(self):
        self.bridge.send("back")

    def home(self):
        self.bridge.send("homescreen")

    def recents(self):
        self.adb.recents()

    def open_app(self, name):
        self.adb.open_app(name)


class WorkBuddy:
    def __init__(self, base_url, api_key, model):
        self.base_url = base_url
        self.api_key = api_key
        self.model = model
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def request(self, path, payload=None, timeout=120):
        data = None if payload is None else json.dumps(payload).encode("utf-8")
        request = urllib.request.Request(
            self.base_url + path,
            data=data,
            headers={
                "Authorization": f"Bearer {self.api_key}",
                "Content-Type": "application/json",
            },
        )
        try:
            with self.opener.open(request, timeout=timeout) as response:
                return response.status, json.load(response)
        except urllib.error.HTTPError as error:
            body = error.read().decode("utf-8", "replace")[:300]
            raise E2EError(f"WorkBuddy HTTP {error.code}: {body}") from error
        except urllib.error.URLError as error:
            raise E2EError(f"WorkBuddy 连接失败: {error.reason}") from error

    def check(self):
        _, data = self.request("/models", timeout=10)
        models = {item.get("id") for item in data.get("data", [])}
        if self.model not in models:
            raise E2EError(f"WorkBuddy 模型列表中没有 {self.model}")

    def complete(self, messages, max_tokens):
        payload = {
            "model": self.model,
            "max_tokens": max_tokens,
            "temperature": 0.2,
            "messages": messages,
        }
        _, data = self.request("/chat/completions", payload)
        choices = data.get("choices") or []
        if not choices:
            raise E2EError("WorkBuddy 没有返回 choices")
        return (choices[0].get("message") or {}).get("content", "").strip()

    def decide(self, goal, step, max_steps, history, frame, package, elements):
        recent = "\n".join(history[-8:]) if history else "无"
        prompt = f"""
目标任务：{goal}
当前进度：第 {step + 1}/{max_steps} 步
当前前台包名：{package}
手机原始分辨率：{frame.width}x{frame.height}，坐标使用 0..1000 归一化值。

最近执行记录：
{recent}

当前界面控件（优先直接使用这里的 @(nx,ny) 坐标）：
{format_elements(elements)}

请结合当前截图和控件坐标决定下一步，只输出一个 JSON 对象。
""".strip()
        content = [
            {"type": "text", "text": prompt},
            {
                "type": "image_url",
                "image_url": {
                    "url": "data:image/jpeg;base64," + base64.b64encode(frame.jpeg).decode("ascii")
                },
            },
        ]
        messages = [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": content},
        ]
        raw = self.complete(messages, 1200)
        try:
            return parse_decision(raw)
        except E2EError:
            retry = self.complete(
                messages
                + [
                    {"role": "assistant", "content": raw[:2000]},
                    {"role": "user", "content": "上一次回复不是合法 JSON。请只输出一个 JSON 动作对象，不要解释。"},
                ],
                800,
            )
            return parse_decision(retry)


def parse_decision(raw):
    start = raw.find("{")
    end = raw.rfind("}")
    if start < 0 or end <= start:
        raise E2EError(f"模型未返回 JSON 动作: {raw[:200]}")
    try:
        decision = json.loads(raw[start : end + 1])
    except json.JSONDecodeError as error:
        raise E2EError(f"模型 JSON 解析失败: {error}; 原文: {raw[:200]}") from error
    return normalize_decision(decision)


def normalize_decision(raw):
    action = str(raw.get("action", "wait")).strip().lower()
    aliases = {
        "click": "tap",
        "longpress": "long_press",
        "input": "input_text",
        "type": "input_text",
        "launch": "open_app",
        "scroll": "swipe",
        "done": "finish",
        "ask": "ask_user",
        "sleep": "sleep",
    }
    action = aliases.get(action, action)
    if action == "sleep":
        action = "wait"
    return {
        "thought": str(raw.get("thought", "")).strip(),
        "action": action,
        "nx": clamp_int(raw.get("nx"), 500, 0, 1000),
        "ny": clamp_int(raw.get("ny"), 500, 0, 1000),
        "nx2": clamp_int(raw.get("nx2"), 500, 0, 1000),
        "ny2": clamp_int(raw.get("ny2"), 250, 0, 1000),
        "durationMs": clamp_int(raw.get("durationMs"), 350, 100, 2000),
        "text": str(raw.get("text", "")),
        "app": str(raw.get("app", "")).strip(),
        "ms": clamp_int(raw.get("ms"), 1200, 300, 5000),
        "reply": str(raw.get("reply", "")).strip(),
        "risk_warning": str(raw.get("risk_warning", "")).strip(),
    }


def clamp_int(value, default, low, high):
    try:
        number = int(value)
    except (TypeError, ValueError):
        number = default
    return max(low, min(high, number))


def element_signature(elements):
    return json.dumps(
        [
            (
                element["label"],
                element["class"],
                element["clickable"],
                element["editable"],
                element["checked"],
                element["nx"],
                element["ny"],
            )
            for element in elements
        ],
        ensure_ascii=False,
    )


def format_elements(elements):
    if not elements:
        return "(未读取到控件树，请参考截图)"
    lines = []
    for element in elements[:60]:
        flags = []
        if element["clickable"]:
            flags.append("可点")
        if element["editable"]:
            flags.append("可输")
        if element["checked"] is not None:
            flags.append("已选中" if element["checked"] else "未选中")
        suffix = f" {'/'.join(flags)}" if flags else ""
        lines.append(
            f'- "{element["label"]}" {element["class"]}{suffix} @({element["nx"]},{element["ny"]})'
        )
    return "\n".join(lines)


def describe(decision):
    action = decision["action"]
    if action == "tap":
        return f"点击 ({decision['nx']},{decision['ny']})"
    if action == "long_press":
        return f"长按 ({decision['nx']},{decision['ny']})"
    if action == "swipe":
        return f"滑动 ({decision['nx']},{decision['ny']}) → ({decision['nx2']},{decision['ny2']})"
    if action == "input_text":
        return f"输入 {decision['text']!r}"
    if action == "open_app":
        return f"打开 {decision['app']}"
    if action == "wait":
        return f"等待 {decision['ms']}ms"
    return {"back": "返回", "home": "回桌面", "recents": "最近任务"}.get(action, action)


def execute(actuator, decision, frame):
    action = decision["action"]
    if action == "tap":
        actuator.tap(decision["nx"], decision["ny"], frame.width, frame.height)
    elif action == "long_press":
        actuator.long_press(decision["nx"], decision["ny"], frame.width, frame.height)
    elif action == "swipe":
        actuator.swipe(
            decision["nx"],
            decision["ny"],
            decision["nx2"],
            decision["ny2"],
            decision["durationMs"],
            frame.width,
            frame.height,
        )
    elif action == "input_text":
        actuator.tap(decision["nx"], decision["ny"], frame.width, frame.height)
        time.sleep(0.3)
        actuator.input_text(decision["text"])
    elif action == "back":
        actuator.back()
    elif action == "home":
        actuator.home()
    elif action == "recents":
        actuator.recents()
    elif action == "open_app":
        actuator.open_app(decision["app"])
    elif action == "wait":
        time.sleep(decision["ms"] / 1000)
    else:
        raise E2EError(f"未知动作: {action}")


def wait_frame(state_dir, pairing, min_sequence=0, timeout=10):
    deadline = time.monotonic() + timeout
    last_error = None
    while time.monotonic() < deadline:
        try:
            frame = screen_receiver.fetch_frame(state_dir, pairing)
            if frame.sequence > min_sequence and frame.age_ms < 4500:
                return frame
        except (urllib.error.URLError, OSError, KeyError, ValueError) as error:
            last_error = error
        time.sleep(0.4)
    raise E2EError(f"没有收到新画面: {last_error or '超时'}")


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
        [sys.executable, str(SCRIPT_DIR / "screen_receiver.py"), "--state-dir", str(state_dir), "serve"],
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


def command_run(args):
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
    if args.executor == "hid":
        host, port, token = hid_config(args)
        bridge = HidBridge(host, port, token)
        bridge.connect()
        gestures = HidGestures(adb, bridge)
        print(f"执行器: HID {host}:{port}")
    else:
        gestures = adb
        print("执行器: ADB")

    receiver = None
    if not receiver_running(pairing):
        print("启动 Mac 接收端……")
        receiver = start_receiver(args.state_dir)
        wait_receiver(pairing)
    else:
        print("接收端已在运行")

    try:
        frame = ensure_frame_after_start(adb, args.state_dir, pairing)
        if not args.keep_current:
            adb.home()
            time.sleep(1)
            adb.start_test_app()
            time.sleep(1)
            frame = wait_frame(args.state_dir, pairing, min_sequence=frame.sequence, timeout=8)
        print(f"开始执行: {args.goal}")
        history = []
        last_sequence = frame.sequence
        for step in range(args.max_steps):
            package = adb.current_package()
            if not package_allowed(package):
                raise E2EError(f"当前前台应用 {package} 不在允许列表，已停止")
            elements = adb.ui_elements(frame.width, frame.height)
            decision = buddy.decide(
                args.goal, step, args.max_steps, history, frame, package, elements
            )
            print(f"[{step + 1}/{args.max_steps}] {describe(decision)}")
            if decision["thought"]:
                print(f"  模型: {decision['thought'][:160]}")
            if decision["risk_warning"] and not args.allow_risky:
                raise E2EError(f"高风险操作已拦截: {decision['risk_warning']}")
            if decision["action"] in ("finish", "ask_user"):
                print(f"结果: {decision['reply'] or decision['thought'] or '完成'}")
                return
            execute(gestures, decision, frame)
            time.sleep(1)
            frame = wait_frame(args.state_dir, pairing, min_sequence=last_sequence, timeout=10)
            last_sequence = frame.sequence
            after_elements = adb.ui_elements(frame.width, frame.height)
            if not elements or not after_elements:
                changed = "未知"
            else:
                changed = "是" if element_signature(after_elements) != element_signature(elements) else "否"
            history.append(
                f"第{step + 1}步: {describe(decision)}；屏幕变化: {changed}；"
                f"模型说明: {decision['thought'][:120]}"
            )
        print(f"达到最大步数 {args.max_steps}，停止")
    finally:
        if not args.keep_sharing:
            try:
                adb.stop_sharing()
                print("已停止共享")
            except E2EError as error:
                print(f"停止共享失败: {error}", file=sys.stderr)
        if bridge is not None:
            bridge.close()
        if receiver is not None:
            receiver.terminate()
            receiver.wait(timeout=5)


def build_parser():
    parser = argparse.ArgumentParser(description="ADB 模拟 ESP32 的端到端手机操作测试")
    sub = parser.add_subparsers(dest="command", required=True)

    doctor = sub.add_parser("doctor", help="检查 ADB、无障碍、接收端和 WorkBuddy")
    doctor.add_argument("--serial")
    doctor.add_argument("--state-dir", type=Path, default=STATE_DIR)
    doctor.set_defaults(func=command_doctor)

    run = sub.add_parser("run", help="执行模型决策与 ADB 操作的完整循环")
    run.add_argument("--goal", required=True)
    run.add_argument("--max-steps", type=int, default=8)
    run.add_argument("--serial")
    run.add_argument("--state-dir", type=Path, default=STATE_DIR)
    run.add_argument("--keep-current", action="store_true", help="保留当前界面，不回到测试 App 首页")
    run.add_argument("--keep-sharing", action="store_true", help="结束后不停止共享")
    run.add_argument("--allow-risky", action="store_true", help="允许模型标记的高风险操作")
    run.add_argument("--executor", choices=["adb", "hid"], default="adb", help="手势执行器")
    run.add_argument("--hid-host")
    run.add_argument("--hid-port")
    run.add_argument("--hid-token")
    run.set_defaults(func=command_run)
    return parser


def main():
    parser = build_parser()
    args = parser.parse_args()
    try:
        args.func(args)
    except E2EError as error:
        parser.exit(1, f"{error}\n")
    except KeyboardInterrupt:
        parser.exit(130, "已中断\n")


if __name__ == "__main__":
    main()
