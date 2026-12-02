"""WorkBuddy 模型客户端与决策协议解析。"""
import base64
import json
import os
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Optional

from agent_runtime_common import ROOT, AgentRuntimeError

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
