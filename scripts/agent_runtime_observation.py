"""界面观察复核与访问范围策略。"""
import re
from dataclasses import dataclass
from typing import Any, Callable, Optional

from agent_runtime_common import (
    ALLOWED_PACKAGES,
    APP_ALIASES,
    HIGH_RISK_KEYWORDS,
    TEST_APP,
    AgentRuntimeError,
    StaleObservationError,
)


@dataclass(frozen=True)
class UiObservation:
    """一次可比较的界面观察快照。"""

    package: str
    unlocked: bool
    width: int
    height: int


ObservationHook = Callable[[UiObservation, list[dict[str, Any]]], None]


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


def read_ui_state(observer: Any) -> UiObservation:
    """读取观察器的界面快照，缺失或失败时抛出观察过期错误。"""
    reader = getattr(observer, "ui_state", None)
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


def observation_change(before: UiObservation, after: UiObservation) -> Optional[str]:
    """比较两次观察快照，返回过期原因或 None。"""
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
