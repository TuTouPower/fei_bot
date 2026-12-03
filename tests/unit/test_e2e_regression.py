import json
import subprocess
import xml.etree.ElementTree as ET
from types import SimpleNamespace

import pytest

import e2e_agent
from agent_runtime import RunResult, RuntimeConfig
from agent_runtime_common import TEST_APP, AgentRuntimeError
from agent_runtime_model import WorkBuddyClient
from agent_runtime_observation import UiObservation
from e2e_agent import E2EAbort
from hid_client import BridgeError
from run_regression import (
    DEFAULT_SCENARIOS,
    FILLED_FORM,
    HOME,
    LIST,
    MULTI_PAGE,
    RegressionScenario,
    _device_runner_factory,
    build_parser,
    run_scenarios,
    select_scenarios,
)


def test_select_scenarios_filters_by_mode():
    multi = select_scenarios(mode="multi_step")
    vision = select_scenarios(mode="vision_only")
    all_items = select_scenarios(mode="all")

    assert len(multi) >= 1 and all(not s.vision_only for s in multi)
    assert len(vision) >= 1 and all(s.vision_only for s in vision)
    assert len(all_items) == len(DEFAULT_SCENARIOS)


class OfflineTestApp:
    def __init__(self):
        self.page = "home"
        self.form_text = ""
        self.actions = []
        self.after_finish = None
        self.foreground = TEST_APP
        self.list_resource = "tvListTitle"
        self.form_accepts_text = True

    def ui_state(self):
        return UiObservation(self.foreground, True, 1000, 1000)

    def ui_elements(self, width, height):
        nodes = {
            "home": [("tvHomeStatus", "当前页面：首页", "widget.TextView")],
            "list": [(self.list_resource, "列表页", "widget.TextView")],
            "form": [
                ("tvFormTitle", "表单页", "widget.TextView"),
                ("etName", self.form_text, "widget.EditText"),
            ],
            "other": [("tvOtherTitle", "其他页面", "widget.TextView")],
        }
        root = ET.Element("hierarchy")
        for resource, text, widget_class in nodes[self.page]:
            ET.SubElement(root, "node", {
                "package": self.foreground,
                "resource-id": f"{TEST_APP}:id/{resource}",
                "text": text,
                "class": f"android.{widget_class}",
                "bounds": "[20,20][200,90]",
            })
        return e2e_agent.parse_ui_elements(ET.tostring(root, encoding="unicode"), width, height)

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        return SimpleNamespace(
            sequence=min_sequence + 1, width=1000, height=1000,
            jpeg=f"{self.page}:{self.form_text}".encode(),
        )

    def tap(self, nx, ny, width, height):
        self.actions.append(("tap", nx))
        if (self.page, nx) in {("home", 100), ("home", 200), ("list", 200), ("home", 400)}:
            self.page = {100: "list", 200: "form", 400: "other"}[nx]
            self.form_text = ""

    def back(self):
        self.actions.append(("back",))
        self.page = "home"

    def input_text(self, text):
        self.actions.append(("input_text", text))
        if self.page == "form" and self.form_accepts_text:
            self.form_text = text

    def is_unlocked(self):
        return True

    def no_op(self):
        pass

    require_device = ensure_test_app = ensure_accessibility = start_test_app = no_op
    home = stop_sharing = no_op


@pytest.fixture
def run_offline(monkeypatch):
    def run(mode, decisions, *, configure=None, startup_error=None):
        app = OfflineTestApp()
        if configure:
            configure(app)
        pending = iter(decisions)
        prompts = []

        class OfflineWorkBuddy(WorkBuddyClient):
            def check(self):
                if startup_error:
                    raise AgentRuntimeError(startup_error)

            def complete(self, messages, max_tokens):
                prompts.append(messages[-1]["content"][0]["text"])
                decision = next(pending)
                if decision["action"] == "finish" and app.after_finish:
                    app.after_finish(app)
                return json.dumps(decision, ensure_ascii=False)

        monkeypatch.setattr(e2e_agent, "Adb", lambda serial: app)
        monkeypatch.setattr(e2e_agent, "workbuddy_config", lambda: ("", "", ""))
        monkeypatch.setattr(e2e_agent, "WorkBuddy", OfflineWorkBuddy)
        monkeypatch.setattr(e2e_agent, "pairing_config", lambda state_dir: {})
        monkeypatch.setattr(e2e_agent, "receiver_running", lambda pairing: True)
        monkeypatch.setattr(e2e_agent, "ensure_frame_after_start", lambda *args: app.capture())
        monkeypatch.setattr(e2e_agent, "wait_frame", lambda *args, **kwargs: app.capture(**kwargs))
        monkeypatch.setattr(e2e_agent, "ScreenFrameSource", lambda *args: app)
        monkeypatch.setattr(e2e_agent, "time", SimpleNamespace(sleep=lambda _: None))
        monkeypatch.setattr(e2e_agent, "RuntimeConfig", lambda **kwargs: RuntimeConfig(
            post_action_delay=0, input_tap_delay=0, **kwargs,
        ))
        scenarios = select_scenarios(mode=mode)
        args = build_parser().parse_args(["--mode", mode, "--executor", "adb"])
        summary = run_scenarios(scenarios, _device_runner_factory(args), mode=mode)
        return summary.to_dict(), app, prompts

    return run


OPEN_LIST = {"action": "tap", "nx": 100}
OPEN_FORM = {"action": "tap", "nx": 200}
OPEN_OTHER = {"action": "tap", "nx": 400}
BACK = {"action": "back"}
FILL_FORM = {"action": "input_text", "nx": 300, "text": "你好，测试"}
FINISH = {"action": "finish", "reply": "列表页"}


@pytest.mark.parametrize("mode", ["multi_step", "vision_only"])
def test_finish_without_actions_fails(run_offline, mode):
    summary, app, _ = run_offline(mode, [FINISH])

    assert app.actions == []
    assert summary["total"] == summary["failed"] == 1
    assert summary["passed"] == 0
    assert summary["results"][0]["status"] == "oracle_failed"
    assert "列表页" in summary["results"][0]["blocked_reason"]


@pytest.mark.parametrize(
    "decisions,missing",
    [
        ([OPEN_FORM, FILL_FORM, BACK, FINISH], "列表页"),
        ([OPEN_LIST, OPEN_FORM, FILL_FORM, BACK, FINISH], "表单页"),
        ([OPEN_LIST, BACK, FINISH], "表单页"),
        ([OPEN_LIST, BACK, OPEN_FORM, BACK, FINISH], "你好，测试"),
        ([OPEN_LIST, BACK, OPEN_FORM, {**FILL_FORM, "text": "你好，测试 "}, BACK, FINISH], "你好，测试"),
        ([OPEN_LIST, BACK, OPEN_FORM, FILL_FORM, FINISH], "最终首页"),
    ],
)
def test_multi_step_requires_ordered_observed_outcomes(run_offline, decisions, missing):
    summary, _, _ = run_offline("multi_step", decisions)

    assert summary["failed"] == 1
    assert missing in summary["results"][0]["blocked_reason"]


def test_multi_step_accepts_observed_navigation_and_exact_form_value(run_offline):
    summary, app, _ = run_offline("multi_step", [OPEN_LIST, BACK, OPEN_FORM, FILL_FORM, BACK, FINISH])

    assert app.page == "home"
    assert ("input_text", "你好，测试") in app.actions
    assert summary["passed"] == 1
    assert summary["results"][0]["reply"] == FINISH["reply"]


def test_multi_step_fails_if_device_does_not_apply_valid_input(run_offline):
    summary, app, _ = run_offline(
        "multi_step", [OPEN_LIST, BACK, OPEN_FORM, FILL_FORM, BACK, FINISH],
        configure=lambda app: setattr(app, "form_accepts_text", False),
    )

    assert ("input_text", "你好，测试") in app.actions
    assert summary["failed"] == 1
    assert "你好，测试" in summary["results"][0]["blocked_reason"]


@pytest.mark.parametrize(
    "decisions,missing",
    [
        ([OPEN_LIST, FINISH], "最终首页"),
        ([OPEN_OTHER, BACK, FINISH], "列表页"),
        ([OPEN_LIST, BACK, {"action": "finish", "reply": "标题是表单页"}], "汇报"),
    ],
)
def test_vision_only_checks_observed_page_terminal_state_and_report(run_offline, decisions, missing):
    summary, _, _ = run_offline("vision_only", decisions)

    assert summary["failed"] == 1
    assert missing in summary["results"][0]["blocked_reason"]


@pytest.mark.parametrize(
    "finish",
    [
        pytest.param({"action": "finish", "reply": "标题是表单页，不是列表页"}, id="wrong-title"),
        pytest.param({"action": "finish", "reply": "没看清列表页标题"}, id="no-title"),
        pytest.param({"action": "finish", "thought": "列表页"}, id="missing-reply"),
    ],
)
def test_vision_only_requires_exact_title_in_explicit_reply(run_offline, finish):
    summary, _, _ = run_offline("vision_only", [OPEN_LIST, BACK, finish])

    assert summary["failed"] == 1
    assert summary["results"][0]["status"] == "oracle_failed"
    assert "汇报" in summary["results"][0]["blocked_reason"]
    if not finish.get("reply") and finish.get("thought"):
        # Uniform generic runtime keeps thought fallback in RunResult.reply; regression layer still rejects missing explicit reply
        assert summary["results"][0]["reply"] == finish["thought"]


def test_vision_only_does_not_treat_matching_text_on_another_control_as_page_evidence(run_offline):
    summary, _, _ = run_offline(
        "vision_only", [OPEN_LIST, BACK, FINISH],
        configure=lambda app: setattr(app, "list_resource", "tvOtherTitle"),
    )

    assert summary["failed"] == 1
    assert "列表页" in summary["results"][0]["blocked_reason"]


def test_final_home_is_read_after_model_returns(run_offline):
    summary, _, _ = run_offline(
        "vision_only", [OPEN_LIST, BACK, FINISH],
        configure=lambda app: setattr(app, "after_finish", lambda app: setattr(app, "page", "other")),
    )

    assert summary["failed"] == 1
    assert "最终首页" in summary["results"][0]["blocked_reason"]


def test_vision_only_accepts_observed_outcomes_without_model_control_hints(run_offline):
    summary, app, prompts = run_offline("vision_only", [OPEN_LIST, BACK, FINISH])

    assert app.page == "home"
    assert summary["passed"] == 1
    assert len(prompts) == 3
    for prompt in prompts:
        assert "当前界面控件" not in prompt
        assert "当前页面：首页" not in prompt
        assert "列表页 @" not in prompt
        assert "tvListTitle" not in prompt


def test_run_scenarios_preserves_structured_runtime_error(run_offline):
    summary, _, _ = run_offline("multi_step", [], startup_error="模拟连接失败")

    assert summary["failed"] == 1
    assert summary["results"][0]["status"] == "error"
    assert summary["results"][0]["blocked_reason"] == "模拟连接失败"


@pytest.mark.parametrize(
    "error,expected_reason_prefix",
    [
        pytest.param(BridgeError("连接已断开"), "HID 连接失败", id="hid-bridge"),
        pytest.param(OSError("socket 连接被拒绝"), "I/O 错误", id="io-oserror"),
        pytest.param(
            subprocess.TimeoutExpired(cmd="adb", timeout=30), "命令超时", id="adb-timeout"
        ),
    ],
)
def test_run_scenarios_records_common_faults_and_keeps_other_scenarios(
    error, expected_reason_prefix
):
    scenarios = [
        RegressionScenario(name=MULTI_PAGE, goal="first"),
        RegressionScenario(name="faulty", goal="faulty"),
        RegressionScenario(name=MULTI_PAGE, goal="last"),
    ]

    def runner(scenario, observe):
        if scenario.name == "faulty":
            raise error
        state = UiObservation(TEST_APP, True, 1000, 1000)
        for evidence in (HOME, LIST, HOME, FILLED_FORM[0], HOME):
            observe(state, [
                {"package": TEST_APP, "resource_id": resource, "text": text}
                for resource, text in evidence
            ])
        return RunResult(
            status="finished",
            goal=scenario.goal,
            vision_only=False,
            steps_executed=2,
            max_steps=12,
            reply="完成",
        )

    summary = run_scenarios(scenarios, runner)

    assert [item.name for item in summary.results] == [MULTI_PAGE, "faulty", MULTI_PAGE]
    assert [item.status for item in summary.results] == ["finished", "error", "finished"]
    assert [item.passed for item in summary.results] == [True, False, True]
    assert summary.results[1].blocked_reason.startswith(expected_reason_prefix)
    assert summary.total == 3 and summary.failed == 1


@pytest.mark.parametrize(
    "run_result",
    [
        pytest.param(
            RunResult(
                status="blocked_package",
                goal="g",
                vision_only=False,
                steps_executed=3,
                max_steps=12,
                blocked_reason="拒绝打开未授权应用: com.tencent.mm",
            ),
            id="blocked",
        ),
        pytest.param(
            RunResult(
                status="stopped_stuck",
                goal="g",
                vision_only=False,
                steps_executed=5,
                max_steps=12,
                stuck_recoveries=2,
                blocked_reason="连续 3 步画面无变化，已触发 2 次恢复仍未改善，安全终止",
            ),
            id="stopped",
        ),
    ],
)
def test_run_scenarios_preserves_blocked_and_stopped_structured_fields(run_result):
    scenario = RegressionScenario(name="s", goal="g")

    def runner(scenario, observe):
        raise E2EAbort(run_result)

    summary = run_scenarios([scenario], runner)
    item = summary.results[0]

    assert item.passed is False
    assert item.status == run_result.status
    assert item.steps_executed == run_result.steps_executed
    assert item.stuck_recoveries == run_result.stuck_recoveries
    assert item.blocked_reason == run_result.blocked_reason


def test_offline_blocked_scenario_keeps_runtime_status_and_steps(run_offline):
    summary, _, _ = run_offline("multi_step", [{"action": "open_app", "app": "com.tencent.mm"}])

    item = summary["results"][0]
    assert item["status"] == "blocked_package"
    assert item["steps_executed"] == 1
    assert "拒绝打开未授权应用" in item["blocked_reason"]


def test_cleanup_fault_does_not_hide_blocked_runtime_result(run_offline):
    def fail_cleanup(app):
        def stop_sharing():
            raise OSError("接收端关闭失败")

        app.stop_sharing = stop_sharing

    summary, _, _ = run_offline(
        "multi_step",
        [{"action": "open_app", "app": "com.tencent.mm"}],
        configure=fail_cleanup,
    )

    item = summary["results"][0]
    assert item["status"] == "blocked_package"
    assert item["steps_executed"] == 1
    assert "拒绝打开未授权应用" in item["blocked_reason"]


def test_all_modes_aggregate_pass_and_failure_independently(run_offline):
    summary, _, _ = run_offline("all", [OPEN_LIST, BACK, OPEN_FORM, FILL_FORM, BACK, FINISH, FINISH])

    assert summary["mode"] == "all"
    assert summary["total"] == 2
    assert summary["passed"] == summary["failed"] == 1
    assert [(item["mode"], item["status"]) for item in summary["results"]] == [
        ("multi_step", "finished"),
        ("vision_only", "oracle_failed"),
    ]
