import json

from e2e_agent import (
    clamp_int,
    describe,
    element_signature,
    normalize_decision,
    package_allowed,
)


def test_clamp_int_bounds():
    assert clamp_int(500, 0, 0, 100) == 100
    assert clamp_int(-5, 0, 0, 100) == 0
    assert clamp_int("bad", 42, 0, 100) == 42


def test_normalize_decision_maps_aliases():
    decision = normalize_decision({"action": "click", "nx": 10, "ny": 20})
    assert decision["action"] == "tap"
    assert decision["nx"] == 10
    assert decision["ny"] == 20


def test_normalize_decision_clamps_coordinates():
    decision = normalize_decision({"action": "tap", "nx": 9999, "ny": -50})
    assert decision["nx"] == 1000
    assert decision["ny"] == 0


def test_normalize_decision_sleep_becomes_wait():
    assert normalize_decision({"action": "sleep", "ms": 500})["action"] == "wait"


def test_package_allowed_only_test_app_and_system():
    assert package_allowed("com.aifei.testapp")
    assert package_allowed("com.android.settings")
    assert not package_allowed("com.tencent.mm")


def test_describe_renders_known_actions():
    assert "点击" in describe({"action": "tap", "nx": 1, "ny": 2})
    assert "打开" in describe({"action": "open_app", "app": "测试App"})


def test_element_signature_is_stable():
    elements = [
        {
            "label": "开始共享",
            "class": "Button",
            "clickable": True,
            "editable": False,
            "checked": None,
            "nx": 500,
            "ny": 200,
        }
    ]
    first = element_signature(elements)
    second = element_signature(elements)
    assert first == second
    assert json.loads(first)[0][0] == "开始共享"
