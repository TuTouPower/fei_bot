#!/usr/bin/env python3
import argparse
import json
import subprocess
import sys
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any, Callable, Optional

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parents[1]
SCRIPTS_DIR = ROOT / "scripts"
for path in (SCRIPTS_DIR, SCRIPT_DIR):
    if str(path) not in sys.path:
        sys.path.insert(0, str(path))

from agent_runtime import RunResult
from agent_runtime_common import TEST_APP, AgentRuntimeError
from agent_runtime_observation import ObservationHook, UiObservation
from e2e_agent import STATE_DIR, E2EAbort, common_fault_message, execute_goal
from hid_client import BridgeError


@dataclass(frozen=True)
class RegressionScenario:
    """回归测试场景定义。"""

    name: str
    goal: str
    max_steps: int = 12
    vision_only: bool = False
    mode: str = "multi_step"  # "multi_step" | "vision_only"


MULTI_PAGE = "multi_page_navigation_and_chinese_form"
VISION_LIST = "vision_only_list_and_back"
LIST_TITLE = "列表页"
FORM_TEXT = "你好，测试"

DEFAULT_SCENARIOS = [
    RegressionScenario(
        name=MULTI_PAGE,
        goal=(
            "在测试 App 中先打开列表页查看内容，再返回首页，"
            f"接着打开表单页并在输入框中输入中文「{FORM_TEXT}」，最后返回首页并 finish 汇报结果"
        ),
        max_steps=14,
        vision_only=False,
        mode="multi_step",
    ),
    RegressionScenario(
        name=VISION_LIST,
        goal="在纯视觉模式下打开测试 App 的列表页，确认页面标题后返回首页并 finish，reply 只填写页面标题",
        max_steps=10,
        vision_only=True,
        mode="vision_only",
    ),
]


@dataclass
class ScenarioResult:
    """单个场景回归结果。"""

    name: str
    mode: str
    vision_only: bool
    passed: bool
    status: str
    steps_executed: int
    stuck_recoveries: int
    duration_ms: int
    reply: str = ""
    blocked_reason: str = ""


@dataclass
class RegressionSummary:
    """E2E 回归结构化汇总报告。"""

    mode: str
    total: int
    passed: int
    failed: int
    results: list[ScenarioResult] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


def select_scenarios(
    mode: str = "all",
    scenario_name: Optional[str] = None,
    scenarios: Optional[list[RegressionScenario]] = None,
) -> list[RegressionScenario]:
    """按模式或名称筛选回归场景。"""
    pool = list(scenarios or DEFAULT_SCENARIOS)
    if mode != "all":
        pool = [item for item in pool if item.mode == mode]
    if scenario_name:
        pool = [item for item in pool if item.name == scenario_name]
    return pool


PageEvidence = set[tuple[str, str]]
HOME = {(f"{TEST_APP}:id/tvHomeStatus", "当前页面：首页")}
LIST = {(f"{TEST_APP}:id/tvListTitle", LIST_TITLE)}
FORM = {(f"{TEST_APP}:id/tvFormTitle", "表单页")}
FILLED_FORM = tuple(FORM | {(f"{TEST_APP}:id/{field_id}", FORM_TEXT)} for field_id in ("etName", "etNote"))


def _test_app_evidence(state: UiObservation, elements: list[dict[str, Any]]) -> PageEvidence:
    if state.package != TEST_APP or not state.unlocked:
        return set()
    return {
        (element["resource_id"], element["text"])
        for element in elements
        if element["package"] == TEST_APP
    }


def _explicit_finish_reply(run_result: RunResult) -> str:
    """提取纯视觉回归所需的显式 finish reply（不接受 thought 回退）。"""
    for record in reversed(run_result.history):
        if record.action == "finish":
            return record.reply
    return run_result.reply


def _oracle_failure(scenario: RegressionScenario, observations: list[PageEvidence], run_result: RunResult) -> str:
    if scenario.name not in (MULTI_PAGE, VISION_LIST):
        return "场景未配置独立验收判据"

    milestones = [("初始首页", (HOME,)), ("列表页", (LIST,))]
    if scenario.name == MULTI_PAGE:
        milestones.extend([
            ("列表页后返回首页", (HOME,)),
            (f"表单页输入框内容「{FORM_TEXT}」", FILLED_FORM),
        ])

    # The last sample is taken after finish, separately from the decision-time samples.
    before_finish = iter(observations[:-1])
    for name, alternatives in milestones:
        if not any(any(expected <= evidence for expected in alternatives) for evidence in before_finish):
            return f"未按顺序观察到{name}"

    if not HOME <= observations[-1]:
        return "未观察到最终首页"
    if scenario.name == VISION_LIST and _explicit_finish_reply(run_result) != LIST_TITLE:
        return f"模型未汇报观察到的列表标题「{LIST_TITLE}」"
    return ""


def run_scenarios(
    scenarios: list[RegressionScenario],
    runner: Callable[[RegressionScenario, ObservationHook], RunResult],
    mode: str = "all",
) -> RegressionSummary:
    """依次执行回归场景并生成结构化汇总。"""
    results: list[ScenarioResult] = []
    for scenario in scenarios:
        started = time.monotonic()
        observations: list[PageEvidence] = []

        def observe(state: UiObservation, elements: list[dict[str, Any]]) -> None:
            observations.append(_test_app_evidence(state, elements))

        try:
            run_result = runner(scenario, observe)
            status = run_result.status
            reason = run_result.blocked_reason
            if status == "finished":
                reason = _oracle_failure(scenario, observations, run_result)
                if reason:
                    status = "oracle_failed"
            duration_ms = round((time.monotonic() - started) * 1000)
            results.append(
                ScenarioResult(
                    name=scenario.name,
                    mode=scenario.mode,
                    vision_only=scenario.vision_only,
                    passed=status == "finished",
                    status=status,
                    steps_executed=run_result.steps_executed,
                    stuck_recoveries=run_result.stuck_recoveries,
                    duration_ms=duration_ms,
                    reply=run_result.reply,
                    blocked_reason=reason,
                )
            )
        except E2EAbort as aborted:
            run_result = aborted.result
            duration_ms = round((time.monotonic() - started) * 1000)
            results.append(
                ScenarioResult(
                    name=scenario.name,
                    mode=scenario.mode,
                    vision_only=scenario.vision_only,
                    passed=False,
                    status=run_result.status,
                    steps_executed=run_result.steps_executed,
                    stuck_recoveries=run_result.stuck_recoveries,
                    duration_ms=duration_ms,
                    reply=run_result.reply,
                    blocked_reason=run_result.blocked_reason,
                )
            )
        except (AgentRuntimeError, BridgeError, OSError, subprocess.TimeoutExpired) as error:
            duration_ms = round((time.monotonic() - started) * 1000)
            results.append(
                ScenarioResult(
                    name=scenario.name,
                    mode=scenario.mode,
                    vision_only=scenario.vision_only,
                    passed=False,
                    status="error",
                    steps_executed=0,
                    stuck_recoveries=0,
                    duration_ms=duration_ms,
                    blocked_reason=common_fault_message(error),
                )
            )

    passed_count = sum(1 for item in results if item.passed)
    return RegressionSummary(
        mode=mode,
        total=len(results),
        passed=passed_count,
        failed=len(results) - passed_count,
        results=results,
    )


def _device_runner_factory(args: argparse.Namespace) -> Callable[[RegressionScenario, ObservationHook], RunResult]:
    def _run(scenario: RegressionScenario, observe: ObservationHook) -> RunResult:
        run_args = argparse.Namespace(
            goal=scenario.goal,
            max_steps=scenario.max_steps,
            stuck_threshold=args.stuck_threshold,
            max_recoveries=args.max_recoveries,
            vision_only=scenario.vision_only,
            serial=args.serial,
            state_dir=args.state_dir,
            keep_current=False,
            keep_sharing=args.keep_sharing,
            allow_risky=False,
            executor=args.executor,
            hid_host=args.hid_host,
            hid_port=args.hid_port,
            hid_token=args.hid_token,
            summary_json=None,
        )
        return execute_goal(
            run_args,
            on_observation=observe,
        )

    return _run


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="多步长任务与纯视觉模式 E2E 回归入口")
    parser.add_argument("--mode", choices=["all", "multi_step", "vision_only"], default="all")
    parser.add_argument("--scenario", help="仅运行指定名称的场景")
    parser.add_argument("--executor", choices=["adb", "hid"], default="hid")
    parser.add_argument("--serial")
    parser.add_argument("--state-dir", type=Path, default=STATE_DIR)
    parser.add_argument("--stuck-threshold", type=int, default=3)
    parser.add_argument("--max-recoveries", type=int, default=2)
    parser.add_argument("--keep-sharing", action="store_true")
    parser.add_argument("--hid-host")
    parser.add_argument("--hid-port")
    parser.add_argument("--hid-token")
    parser.add_argument("--output", type=Path, help="写入结构化 JSON 汇总的路径")
    parser.add_argument("--list", action="store_true", help="列出预设场景并退出")
    return parser


def main() -> None:
    parser = build_parser()
    args = parser.parse_args()
    scenarios = select_scenarios(mode=args.mode, scenario_name=args.scenario)
    if args.list:
        print(json.dumps([asdict(s) for s in scenarios], ensure_ascii=False, indent=2))
        return
    if not scenarios:
        parser.exit(1, "没有匹配的回归场景\n")

    summary = run_scenarios(scenarios, _device_runner_factory(args), mode=args.mode)
    payload = json.dumps(summary.to_dict(), ensure_ascii=False, indent=2)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(payload, encoding="utf-8")
    print(payload)
    if summary.failed > 0:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
