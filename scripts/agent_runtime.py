#!/usr/bin/env python3
import argparse
import base64
import hashlib
import json
import logging
import os
import re
import time
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any, Callable, Optional

logger = logging.getLogger(__name__)

ROOT = Path(__file__).resolve().parent.parent

APP = "com.aifei.agent"
MAIN_ACTIVITY = f"{APP}/.ui.MainActivity"
ACCESSIBILITY = f"{APP}/{APP}.service.AiFeiAccessibilityService"
ACCESSIBILITY_LABEL = "AI 飞画面采集"
TEST_APP = "com.aifei.testapp"
TEST_HOME = f"{TEST_APP}/.TestHomeActivity"

APP_ALIASES = {
    "测试App": [TEST_APP],
    "AI飞测试": [TEST_APP],
    "测试": [TEST_APP],
    "设置": ["com.android.settings"],
}

HIGH_RISK_KEYWORDS = ("支付", "转账", "密码", "删除")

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


class AgentRuntimeError(Exception):
    """运行时编排、配置或协议错误。"""


class StaleObservationError(AgentRuntimeError):
    """动作下发前的界面前台、锁屏或几何已与决策时不同。"""


@dataclass(frozen=True)
class UiObservation:
    """一次可比较的界面观察快照。"""

    package: str
    unlocked: bool
    width: int
    height: int


ObservationHook = Callable[[UiObservation, list[dict[str, Any]]], None]


SYSTEM_UI_PACKAGES = frozenset(
    {
        "android",
        "com.android.systemui",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.settings",
        "com.android.launcher3",
        "com.meizu.flyme.launcher",
    }
)

ALLOWED_PACKAGES = frozenset({TEST_APP}) | SYSTEM_UI_PACKAGES


def package_allowed(package: str) -> bool:
    """判断包名是否为测试 App 或明确支持的系统界面。"""
    return package in ALLOWED_PACKAGES


def input_text_allowed(package: str) -> bool:
    """只有测试 App 的输入框允许接收文字输入。"""
    return package == TEST_APP


def resolve_app_candidates(name: str) -> list[str]:
    """将应用中文别名或包名解析为候选包名列表。"""
    if name in APP_ALIASES:
        return list(APP_ALIASES[name])
    if re.fullmatch(r"[A-Za-z][\w.]*", name):
        return [name]
    return []


def detect_high_risk(
    decision: Optional[dict[str, Any]] = None,
    elements: Optional[list[dict[str, Any]]] = None,
    extra_texts: Optional[list[str]] = None,
) -> Optional[str]:
    """检查动作决策或界面内容是否命中高风险关键词或风险警告。"""
    if decision:
        risk_warning = str(decision.get("risk_warning", "")).strip()
        if risk_warning:
            return risk_warning
        for field_name in ("thought", "text", "reply", "app"):
            value = str(decision.get(field_name, ""))
            for keyword in HIGH_RISK_KEYWORDS:
                if keyword in value:
                    return keyword

    if elements:
        for element in elements:
            label = str(element.get("label", ""))
            for keyword in HIGH_RISK_KEYWORDS:
                if keyword in label:
                    return keyword

    if extra_texts:
        for text in extra_texts:
            for keyword in HIGH_RISK_KEYWORDS:
                if keyword in str(text):
                    return keyword

    return None


def load_properties(root: Path = ROOT) -> dict[str, str]:
    """读取 src/local.properties 中的键值对。"""
    values: dict[str, str] = {}
    path = root / "src" / "local.properties"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values


def workbuddy_config(root: Path = ROOT) -> tuple[str, str, str]:
    """获取 WorkBuddy 服务配置。"""
    props = load_properties(root)
    base = os.environ.get("WORKBUDDY_BASE_URL") or props.get("workbuddy.baseUrl", "")
    key = os.environ.get("WORKBUDDY_API_KEY") or props.get("workbuddy.apiKey", "")
    model = os.environ.get("WORKBUDDY_MODEL") or props.get("workbuddy.model", "")
    if not base or not key or not model:
        raise AgentRuntimeError(
            "缺少 WorkBuddy 配置，请在 src/local.properties 或环境变量中提供 base URL、API key 和模型"
        )
    return base.rstrip("/"), key, model


def clamp_int(value: Any, default: int, low: int, high: int) -> int:
    """将值安全转换为整数并钳制在 [low, high] 区间。"""
    try:
        number = int(value)
    except (TypeError, ValueError):
        number = default
    return max(low, min(high, number))


def normalize_decision(raw: dict[str, Any]) -> dict[str, Any]:
    """归一化模型输出的动作 JSON。"""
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


def parse_decision(raw: str) -> dict[str, Any]:
    """从模型响应文本中提取并归一化 JSON 动作对象。"""
    start = raw.find("{")
    end = raw.rfind("}")
    if start < 0 or end <= start:
        raise AgentRuntimeError(f"模型未返回 JSON 动作: {raw[:200]}")
    try:
        decision = json.loads(raw[start : end + 1])
    except json.JSONDecodeError as error:
        raise AgentRuntimeError(f"模型 JSON 解析失败: {error}; 原文: {raw[:200]}") from error
    return normalize_decision(decision)


def element_signature(elements: list[dict[str, Any]]) -> str:
    """生成界面控件树的稳定签名，用于前后帧变化对比。"""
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


def frame_digest(jpeg_bytes: bytes) -> str:
    """计算图像帧字节的 SHA-256 摘要，用于纯视觉模式的画面变化检测。"""
    return hashlib.sha256(jpeg_bytes).hexdigest()


def format_elements(elements: list[dict[str, Any]]) -> str:
    """将控件树格式化为提示词文本。"""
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


def describe(decision: dict[str, Any]) -> str:
    """将归一化动作渲染为可读中文描述。"""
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


def execute_action(
    actuator: Any,
    decision: dict[str, Any],
    frame: Any,
    input_tap_delay: float = 0.3,
    before_input: Optional[Callable[[], None]] = None,
) -> None:
    """通过执行器执行单步动作。"""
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
        if input_tap_delay > 0:
            time.sleep(input_tap_delay)
        if before_input is not None:
            before_input()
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
        raise AgentRuntimeError(f"未知动作: {action}")


class WorkBuddyClient:
    """WorkBuddy 多模态决策客户端。"""

    def __init__(self, base_url: str, api_key: str, model: str):
        self.base_url = base_url
        self.api_key = api_key
        self.model = model
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def request(self, path: str, payload: Optional[dict[str, Any]] = None, timeout: int = 120) -> tuple[int, dict[str, Any]]:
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
            raise AgentRuntimeError(f"WorkBuddy HTTP {error.code}: {body}") from error
        except urllib.error.URLError as error:
            raise AgentRuntimeError(f"WorkBuddy 连接失败: {error.reason}") from error

    def check(self) -> None:
        _, data = self.request("/models", timeout=10)
        models = {item.get("id") for item in data.get("data", [])}
        if self.model not in models:
            raise AgentRuntimeError(f"WorkBuddy 模型列表中没有 {self.model}")

    def complete(self, messages: list[dict[str, Any]], max_tokens: int) -> str:
        payload = {
            "model": self.model,
            "max_tokens": max_tokens,
            "temperature": 0.2,
            "messages": messages,
        }
        _, data = self.request("/chat/completions", payload)
        choices = data.get("choices") or []
        if not choices:
            raise AgentRuntimeError("WorkBuddy 没有返回 choices")
        return (choices[0].get("message") or {}).get("content", "").strip()

    def decide(
        self,
        goal: str,
        step: int,
        max_steps: int,
        history: list[str],
        frame: Any,
        package: str,
        elements: list[dict[str, Any]],
        vision_only: bool = False,
    ) -> dict[str, Any]:
        recent = "\n".join(history[-8:]) if history else "无"
        if vision_only:
            prompt = f"""
目标任务：{goal}
当前进度：第 {step + 1}/{max_steps} 步
当前前台包名：{package}
手机原始分辨率：{frame.width}x{frame.height}，坐标使用 0..1000 归一化值。
当前为纯视觉模式，不提供控件树坐标，请直接根据截图中的视觉元素位置决策。

最近执行记录：
{recent}

请结合当前截图决定下一步，只输出一个 JSON 对象。
""".strip()
        else:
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
        except AgentRuntimeError:
            retry = self.complete(
                messages
                + [
                    {"role": "assistant", "content": raw[:2000]},
                    {"role": "user", "content": "上一次回复不是合法 JSON。请只输出一个 JSON 动作对象，不要解释。"},
                ],
                800,
            )
            return parse_decision(retry)


@dataclass
class RuntimeConfig:
    """编排运行时配置。"""

    max_steps: int = 8
    stuck_threshold: int = 3
    max_recoveries: int = 2
    vision_only: bool = False
    allow_risky: bool = False
    post_action_delay: float = 1.0
    input_tap_delay: float = 0.3
    frame_timeout: float = 10.0
    finish_reply_only: bool = False


@dataclass
class StepRecord:
    """单步执行记录。"""

    step: int
    package: str
    action: str
    description: str
    thought: str
    changed: str
    recovery_triggered: bool = False
    blocked_reason: str = ""


@dataclass
class RunResult:
    """多步编排运行的结构化结果。"""

    status: str  # finished | ask_user | blocked_risk | blocked_package | blocked_stale | stopped_stuck | max_steps
    goal: str
    vision_only: bool
    steps_executed: int
    max_steps: int
    stuck_recoveries: int = 0
    reply: str = ""
    blocked_reason: str = ""
    history: list[StepRecord] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


class AgentRuntime:
    """独立的 Mac 侧「取帧 → 决策 → 安全校验 → 执行 → 回读」编排运行时。"""

    def __init__(
        self,
        frame_source: Any,
        observer: Any,
        decider: Any,
        actuator: Any,
        config: Optional[RuntimeConfig] = None,
        on_step: Optional[Any] = None,
        on_observation: Optional[ObservationHook] = None,
    ):
        self.frame_source = frame_source
        self.observer = observer
        self.decider = decider
        self.actuator = actuator
        self.config = config or RuntimeConfig()
        self.on_step = on_step
        self.on_observation = on_observation
        self._last_observation: Optional[UiObservation] = None

    def _read_ui_state(self) -> UiObservation:
        reader = getattr(self.observer, "ui_state", None)
        if not callable(reader):
            raise StaleObservationError(
                "观察器缺少 ui_state()，无法在动作前复核前台、锁屏和屏幕几何"
            )
        try:
            state = reader()
        except AgentRuntimeError as error:
            raise StaleObservationError(f"无法复核界面状态：{error}") from error
        if state is None:
            raise StaleObservationError("观察器 ui_state() 未返回观察快照，无法复核界面状态")
        return state

    @staticmethod
    def _observation_change(before: UiObservation, after: UiObservation) -> Optional[str]:
        if after.package != before.package:
            return f"当前前台从 {before.package} 变为 {after.package}，观察已过期"
        if after.unlocked != before.unlocked:
            return "锁屏状态在动作下发前发生变化，观察已过期"
        if (after.width, after.height) != (before.width, before.height):
            return (
                f"屏幕几何从 {before.width}x{before.height} 变为 {after.width}x{after.height}，"
                "观察已过期"
            )
        return None

    def _revalidate(self, before: UiObservation) -> None:
        change = self._observation_change(before, self._read_ui_state())
        if change:
            raise StaleObservationError(change)

    def _validate_open_app(self, app_name: str) -> Optional[str]:
        candidates = resolve_app_candidates(app_name)
        if not candidates:
            return f"没有「{app_name}」的包名映射"
        for pkg in candidates:
            if not package_allowed(pkg):
                return f"拒绝打开未授权应用: {pkg}"
        return None

    def _blocked_record(
        self,
        step_index: int,
        package: str,
        decision: dict[str, Any],
        reason: str,
    ) -> StepRecord:
        return self._failure_record(
            step_index,
            package,
            reason,
            action=decision["action"],
            description=describe(decision),
            thought=decision["thought"],
            changed="否",
        )

    def _detect_change(
        self,
        before_frame: Any,
        after_frame: Any,
        before_elements: list[dict[str, Any]],
        after_elements: list[dict[str, Any]],
    ) -> str:
        if not self.config.vision_only and before_elements and after_elements:
            return "是" if element_signature(after_elements) != element_signature(before_elements) else "否"
        if getattr(before_frame, "jpeg", None) is not None and getattr(after_frame, "jpeg", None) is not None:
            return "是" if frame_digest(after_frame.jpeg) != frame_digest(before_frame.jpeg) else "否"
        return "未知"

    def _trigger_recovery(
        self, recovery_index: int, before: Optional[UiObservation]
    ) -> None:
        if recovery_index % 2 == 1:
            if before is not None:
                self._revalidate(before)
            self.actuator.back()
        else:
            time.sleep(0.5 if self.config.post_action_delay > 0 else 0)

    def _observe(
        self, step_index: int, frame: Any
    ) -> tuple[Optional[UiObservation], Optional[tuple[StepRecord, Any, str, str]]]:
        try:
            observed = self._read_ui_state()
        except StaleObservationError as error:
            return None, self._observation_block(
                step_index, "unknown", str(error), frame, description="观察失败"
            )
        self._last_observation = observed
        return observed, None

    def _failure_record(
        self,
        step_index: int,
        package: str,
        reason: str,
        *,
        action: str = "blocked",
        description: str = "控件观察失败",
        thought: str = "",
        changed: str = "未知",
    ) -> StepRecord:
        return StepRecord(
            step=step_index + 1,
            package=package,
            action=action,
            description=description,
            thought=thought,
            changed=changed,
            blocked_reason=reason,
        )

    def _observation_block(
        self,
        step_index: int,
        package: str,
        reason: str,
        frame: Any,
        *,
        action: str = "blocked",
        description: str = "控件观察失败",
        thought: str = "",
    ) -> tuple[StepRecord, Any, str, str]:
        record = self._failure_record(
            step_index,
            package,
            reason,
            action=action,
            description=description,
            thought=thought,
        )
        return record, frame, "blocked_stale", reason

    def _decision_gate(
        self, step_index: int, package: str, decision: dict[str, Any]
    ) -> Optional[tuple[StepRecord, str, str]]:
        if not self.config.allow_risky:
            decision_risk = detect_high_risk(decision=decision)
            if decision_risk:
                reason = f"高风险操作已拦截: {decision_risk}"
                record = self._blocked_record(step_index, package, decision, reason)
                return record, "blocked_risk", reason
        if decision["action"] == "open_app":
            app_error = self._validate_open_app(decision["app"])
            if app_error:
                record = self._blocked_record(step_index, package, decision, app_error)
                return record, "blocked_package", app_error
        if decision["action"] == "input_text" and not input_text_allowed(package):
            reason = f"当前前台 {package} 不允许输入文字，仅测试 App 可输入"
            record = self._blocked_record(step_index, package, decision, reason)
            return record, "blocked_package", reason
        return None

    def _execute_and_readback(
        self,
        step_index: int,
        package: str,
        decision: dict[str, Any],
        frame: Any,
        observed: UiObservation,
        elements: list[dict[str, Any]],
    ) -> tuple[StepRecord, Any, Optional[str], str]:
        try:
            self._revalidate(observed)
            before_input = None
            if decision["action"] == "input_text":
                before_input = lambda: self._revalidate(observed)
            execute_action(
                self.actuator,
                decision,
                frame,
                input_tap_delay=self.config.input_tap_delay,
                before_input=before_input,
            )
        except StaleObservationError as error:
            reason = str(error)
            record = self._blocked_record(step_index, package, decision, reason)
            return record, frame, "blocked_stale", reason

        action_finished_at = time.monotonic()
        if self.config.post_action_delay > 0:
            time.sleep(self.config.post_action_delay)

        try:
            next_frame = self.frame_source.capture(
                min_sequence=getattr(frame, "sequence", 0),
                timeout=self.config.frame_timeout,
                not_before=action_finished_at,
            )
        except AgentRuntimeError as error:
            reason = f"动作后未获得可证明新鲜的画面：{error}"
            record = self._failure_record(
                step_index,
                package,
                reason,
                action=decision["action"],
                description=describe(decision),
                thought=decision["thought"],
            )
            return record, frame, "blocked_stale", reason

        after_elements: list[dict[str, Any]] = []
        if not self.config.vision_only:
            try:
                after_elements = self.observer.ui_elements(next_frame.width, next_frame.height)
            except AgentRuntimeError as error:
                return self._observation_block(
                    step_index,
                    package,
                    f"回读控件树失败：{error}",
                    frame,
                    action=decision["action"],
                    description=describe(decision),
                    thought=decision["thought"],
                )
        record = StepRecord(
            step=step_index + 1,
            package=package,
            action=decision["action"],
            description=describe(decision),
            thought=decision["thought"],
            changed=self._detect_change(frame, next_frame, elements, after_elements),
        )
        return record, next_frame, None, ""

    def step(
        self,
        goal: str,
        step_index: int,
        history_lines: list[str],
        frame: Any,
    ) -> tuple[StepRecord, Any, Optional[str], str]:
        """执行单步观察、决策、安全拦截与动作下发。

        返回 `(StepRecord, next_frame, terminal_status, terminal_detail)`。
        """
        observed, blocked = self._observe(step_index, frame)
        if blocked is not None:
            return blocked
        package = observed.package
        if not package_allowed(package):
            reason = f"当前前台应用 {package} 不在允许列表，已停止"
            record = self._failure_record(
                step_index, package, reason, description="包名拦截", changed="否"
            )
            return record, frame, "blocked_package", reason

        try:
            elements = self.observer.ui_elements(frame.width, frame.height)
        except AgentRuntimeError as error:
            return self._observation_block(
                step_index, package, f"无法读取当前窗口控件树：{error}", frame
            )
        if not elements:
            return self._observation_block(
                step_index, package, "当前窗口控件树为空，无法判断界面风险", frame
            )
        if not self.config.allow_risky:
            ui_risk = detect_high_risk(elements=elements)
            if ui_risk:
                reason = f"界面命中高风险关键词「{ui_risk}」，已阻断"
                record = self._failure_record(
                    step_index, package, reason, description="高风险界面拦截", changed="否"
                )
                return record, frame, "blocked_risk", reason

        if self.on_observation is not None:
            self.on_observation(observed, elements)

        decision = normalize_decision(
            self.decider.decide(
                goal,
                step_index,
                self.config.max_steps,
                history_lines,
                frame,
                package,
                [] if self.config.vision_only else elements,
                vision_only=self.config.vision_only,
            )
        )

        gated = self._decision_gate(step_index, package, decision)
        if gated is not None:
            record, status, reason = gated
            return record, frame, status, reason

        if decision["action"] in ("finish", "ask_user"):
            detail = decision["reply"]
            if not detail and (decision["action"] != "finish" or not self.config.finish_reply_only):
                detail = decision["thought"] or "完成"
            record = StepRecord(
                step=step_index + 1,
                package=package,
                action=decision["action"],
                description=describe(decision),
                thought=decision["thought"],
                changed="否",
            )
            return record, frame, decision["action"], detail

        return self._execute_and_readback(step_index, package, decision, frame, observed, elements)

    def run(self, goal: str, initial_frame: Any = None) -> RunResult:
        """运行完整的多步编排循环，含卡死检测、恢复与安全终止。"""
        frame = initial_frame or self.frame_source.capture(min_sequence=0, timeout=self.config.frame_timeout)
        history_lines: list[str] = []
        records: list[StepRecord] = []
        consecutive_unchanged = 0
        stuck_recoveries = 0

        for step_index in range(self.config.max_steps):
            record, frame, terminal_status, terminal_detail = self.step(
                goal, step_index, history_lines, frame
            )
            records.append(record)
            if self.on_step is not None:
                self.on_step(record, self.config.max_steps)

            if terminal_status in ("finish", "ask_user"):
                status = "finished" if terminal_status == "finish" else "ask_user"
                return RunResult(
                    status=status,
                    goal=goal,
                    vision_only=self.config.vision_only,
                    steps_executed=len(records),
                    max_steps=self.config.max_steps,
                    stuck_recoveries=stuck_recoveries,
                    reply=terminal_detail,
                    history=records,
                )

            if terminal_status in ("blocked_risk", "blocked_package", "blocked_stale"):
                return RunResult(
                    status=terminal_status,
                    goal=goal,
                    vision_only=self.config.vision_only,
                    steps_executed=len(records),
                    max_steps=self.config.max_steps,
                    stuck_recoveries=stuck_recoveries,
                    blocked_reason=terminal_detail,
                    history=records,
                )

            if record.changed == "否":
                consecutive_unchanged += 1
            else:
                consecutive_unchanged = 0

            history_line = (
                f"第{record.step}步: {record.description}；屏幕变化: {record.changed}；"
                f"模型说明: {record.thought[:120]}"
            )

            if self.config.stuck_threshold > 0 and consecutive_unchanged >= self.config.stuck_threshold:
                if stuck_recoveries >= self.config.max_recoveries:
                    reason = (
                        f"连续 {consecutive_unchanged} 步画面无变化，已触发 {stuck_recoveries} 次恢复仍未改善，安全终止"
                    )
                    return RunResult(
                        status="stopped_stuck",
                        goal=goal,
                        vision_only=self.config.vision_only,
                        steps_executed=len(records),
                        max_steps=self.config.max_steps,
                        stuck_recoveries=stuck_recoveries,
                        blocked_reason=reason,
                        history=records,
                    )
                next_recoveries = stuck_recoveries + 1
                try:
                    self._trigger_recovery(next_recoveries, self._last_observation)
                except StaleObservationError as error:
                    logger.warning("第 %d 次恢复被观察复核拦截", next_recoveries)
                    return RunResult(
                        status="blocked_stale",
                        goal=goal,
                        vision_only=self.config.vision_only,
                        steps_executed=len(records),
                        max_steps=self.config.max_steps,
                        stuck_recoveries=stuck_recoveries,
                        blocked_reason=str(error),
                        history=records,
                    )
                stuck_recoveries = next_recoveries
                record.recovery_triggered = True
                logger.warning("连续 %d 步无变化，已触发第 %d 次恢复", consecutive_unchanged, stuck_recoveries)
                recovery_finished_at = time.monotonic()
                try:
                    frame = self.frame_source.capture(
                        min_sequence=getattr(frame, "sequence", 0),
                        timeout=self.config.frame_timeout,
                        not_before=recovery_finished_at,
                    )
                except AgentRuntimeError as error:
                    reason = f"恢复后未获得可证明新鲜的画面：{error}"
                    return RunResult(
                        status="blocked_stale",
                        goal=goal,
                        vision_only=self.config.vision_only,
                        steps_executed=len(records),
                        max_steps=self.config.max_steps,
                        stuck_recoveries=stuck_recoveries,
                        blocked_reason=reason,
                        history=records,
                    )
                consecutive_unchanged = 0
                history_line += f"；已触发第{stuck_recoveries}次卡死恢复"

            history_lines.append(history_line)

        return RunResult(
            status="max_steps",
            goal=goal,
            vision_only=self.config.vision_only,
            steps_executed=len(records),
            max_steps=self.config.max_steps,
            stuck_recoveries=stuck_recoveries,
            history=records,
        )


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="AI 飞 Mac 侧决策编排运行时")
    parser.add_argument("--check-config", action="store_true", help="检查 WorkBuddy 配置并退出")
    return parser


def main() -> None:
    args = build_parser().parse_args()
    if args.check_config:
        try:
            base, _, model = workbuddy_config()
            print(json.dumps({"base_url": base, "model": model}, ensure_ascii=False))
        except AgentRuntimeError as error:
            raise SystemExit(str(error)) from error
        return
    print("agent_runtime 模块就绪；请通过 tests/e2e/e2e_agent.py 或库接口调用。")


if __name__ == "__main__":
    main()
