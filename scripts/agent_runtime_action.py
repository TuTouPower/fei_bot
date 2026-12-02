"""动作执行与动作后回读判定。"""
import hashlib
import json
import time
from typing import Any, Callable, Optional

from agent_runtime_common import AgentRuntimeError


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


def detect_change(
    vision_only: bool,
    before_frame: Any,
    after_frame: Any,
    before_elements: list[dict[str, Any]],
    after_elements: list[dict[str, Any]],
) -> str:
    """判定动作前后画面是否变化，返回「是」「否」或「未知」。"""
    if not vision_only and before_elements and after_elements:
        return "是" if element_signature(after_elements) != element_signature(before_elements) else "否"
    if getattr(before_frame, "jpeg", None) is not None and getattr(after_frame, "jpeg", None) is not None:
        return "是" if frame_digest(after_frame.jpeg) != frame_digest(before_frame.jpeg) else "否"
    return "未知"
