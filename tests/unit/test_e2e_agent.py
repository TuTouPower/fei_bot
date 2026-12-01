import json
from unittest.mock import Mock

import pytest

from e2e_agent import (
    Adb,
    E2EError,
    HidGestures,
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


def test_adb_input_text_rejected_on_system_ui_before_sending():
    adb = Adb()
    adb.shell = Mock()
    adb.current_package = Mock(return_value="com.android.systemui")

    with pytest.raises(E2EError, match="测试 App"):
        adb.input_text("hello")

    assert adb.shell.call_count == 0


def test_adb_input_text_allowed_on_test_app():
    adb = Adb()
    adb.shell = Mock()
    adb.current_package = Mock(return_value="com.aifei.testapp")

    adb.input_text("hello")

    assert adb.shell.call_args.args == ("input text hello",)


def test_hid_input_text_rejected_on_system_ui_before_sending():
    adb = Adb()
    adb.current_package = Mock(return_value="com.android.systemui")
    adb._send_testapp_text = Mock()
    bridge = Mock()

    with pytest.raises(E2EError, match="测试 App"):
        HidGestures(adb, bridge).input_text("hello")

    bridge.type_text.assert_not_called()
    bridge.send.assert_not_called()
    adb._send_testapp_text.assert_not_called()


def test_hid_input_text_allowed_on_test_app():
    adb = Adb()
    adb.current_package = Mock(return_value="com.aifei.testapp")
    bridge = Mock()

    HidGestures(adb, bridge).input_text("hello")

    bridge.type_text.assert_called_once_with("hello")
