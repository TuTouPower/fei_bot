#!/usr/bin/env python3
"""Mac 侧「取帧 → 决策 → 安全校验 → 执行 → 回读」编排运行时入口。

编排循环保留在本模块；观察复核、动作执行与回读、模型客户端分别位于
agent_runtime_observation / agent_runtime_action / agent_runtime_model，
共享常量与异常在 agent_runtime_common。公开名称在此重新导出以保持导入兼容。
"""
import argparse
import json
import logging
import time
from dataclasses import asdict, dataclass, field
from typing import Any, Optional

from agent_runtime_action import (
    describe,
    detect_change,
    element_signature,
    execute_action,
    frame_digest,
)
from agent_runtime_common import (
    ACCESSIBILITY,
    ACCESSIBILITY_LABEL,
    ALLOWED_PACKAGES,
    APP,
    APP_ALIASES,
    HIGH_RISK_KEYWORDS,
    MAIN_ACTIVITY,
    ROOT,
    SYSTEM_UI_PACKAGES,
    TEST_APP,
    TEST_HOME,
    AgentRuntimeError,
    StaleObservationError,
)
from agent_runtime_model import (
    SYSTEM_PROMPT,
    WorkBuddyClient,
    clamp_int,
    format_elements,
    load_properties,
    normalize_decision,
    parse_decision,
    workbuddy_config,
)
from agent_runtime_observation import (
    ObservationHook,
    UiObservation,
    detect_high_risk,
    input_text_allowed,
    observation_change,
    package_allowed,
    read_ui_state,
    resolve_app_candidates,
)

logger = logging.getLogger(__name__)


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
        return read_ui_state(self.observer)

    def _revalidate(self, before: UiObservation) -> None:
        change = observation_change(before, self._read_ui_state())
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
        return detect_change(
            self.config.vision_only,
            before_frame,
            after_frame,
            before_elements,
            after_elements,
        )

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
