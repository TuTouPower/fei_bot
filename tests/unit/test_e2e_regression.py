from agent_runtime import AgentRuntimeError, RunResult
from run_regression import (
    DEFAULT_SCENARIOS,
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


def test_run_scenarios_produces_structured_summary():
    scenarios = select_scenarios(mode="all")

    def fake_runner(scenario):
        if scenario.vision_only:
            return RunResult(
                status="finished",
                goal=scenario.goal,
                vision_only=True,
                steps_executed=4,
                max_steps=scenario.max_steps,
                reply="纯视觉通过",
            )
        raise AgentRuntimeError("模拟连接失败")

    summary = run_scenarios(scenarios, fake_runner, mode="all")
    data = summary.to_dict()

    assert data["total"] == len(scenarios)
    assert data["passed"] == 1
    assert data["failed"] == len(scenarios) - 1
    assert any(item["vision_only"] and item["passed"] for item in data["results"])
    assert any(item["status"] == "error" and "模拟连接失败" in item["blocked_reason"] for item in data["results"])
