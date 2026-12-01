import json
import time
from unittest.mock import Mock

import pytest

from e2e_agent import (
    Adb,
    E2EError,
    HidGestures,
    clamp_int,
    describe,
    element_signature,
    frame_is_fresh,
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


def _frame(sequence, age_ms):
    import screen_receiver

    return screen_receiver.FetchedFrame(jpeg=b"", width=1, height=1, sequence=sequence, age_ms=age_ms)


def test_frame_is_fresh_rejects_frames_received_before_the_action():
    action_at = 100.0
    assert not frame_is_fresh(
        _frame(2, 300), min_sequence=1, not_before=action_at, now=action_at + 0.2
    )
    assert frame_is_fresh(
        _frame(2, 100), min_sequence=1, not_before=action_at, now=action_at + 0.2
    )


def test_frame_is_fresh_rejects_stale_sequence_and_expired_frames():
    assert not frame_is_fresh(_frame(1, 10), min_sequence=1, now=100.0)
    assert not frame_is_fresh(_frame(2, 4600), min_sequence=1, now=100.0)


def test_screen_frame_source_forwards_action_time(monkeypatch):
    import e2e_agent

    captured = {}

    def fake_wait_frame(state_dir, pairing, min_sequence=0, timeout=10, not_before=None):
        captured.update(min_sequence=min_sequence, not_before=not_before)
        return _frame(2, 10)

    monkeypatch.setattr(e2e_agent, "wait_frame", fake_wait_frame)
    e2e_agent.ScreenFrameSource("state", {}).capture(min_sequence=1, timeout=3, not_before=99.0)

    assert captured == {"min_sequence": 1, "not_before": 99.0}


def test_adb_ui_state_parses_package_lock_and_geometry():
    adb = Adb()
    adb.shell_text = Mock(
        side_effect=[
            "mWakefulness=Awake",
            "    init=1080x2400 cur=1080x2400\n"
            "    mCurrentFocus=Window{c44ce95 u0 com.aifei.testapp/.TestHomeActivity}\n"
            "    isKeyguardShowing=false",
        ]
    )

    state = adb.ui_state()

    assert state.package == "com.aifei.testapp"
    assert state.unlocked is True
    assert (state.width, state.height) == (1080, 2400)


def test_adb_ui_state_reports_locked_screen():
    adb = Adb()
    adb.shell_text = Mock(
        side_effect=[
            "mWakefulness=Dozing",
            "    cur=1080x2400\n"
            "    mCurrentFocus=Window{c44ce95 u0 NotificationShade}\n"
            "    isKeyguardShowing=true",
        ]
    )

    state = adb.ui_state()

    assert state.unlocked is False
    assert state.width == 1080


def test_wait_frame_skips_frames_received_before_the_action(monkeypatch):
    import e2e_agent

    not_before = time.monotonic() - 0.1
    frames = iter([_frame(2, 500), _frame(2, 20)])
    monkeypatch.setattr(
        e2e_agent.screen_receiver, "fetch_frame", lambda *args, **kwargs: next(frames)
    )
    monkeypatch.setattr(e2e_agent.time, "sleep", lambda seconds: None)

    frame = e2e_agent.wait_frame("state", {}, min_sequence=1, timeout=5, not_before=not_before)

    assert frame.age_ms == 20


def test_wait_frame_reports_failure_when_only_stale_frames_arrive(monkeypatch):
    import e2e_agent

    monkeypatch.setattr(
        e2e_agent.screen_receiver,
        "fetch_frame",
        lambda *args, **kwargs: _frame(2, 500),
    )
    monkeypatch.setattr(e2e_agent.time, "sleep", lambda seconds: None)

    with pytest.raises(E2EError, match="动作后"):
        e2e_agent.wait_frame(
            "state", {}, min_sequence=1, timeout=0.05, not_before=time.monotonic()
        )


@pytest.mark.parametrize(
    ("power", "window"),
    [
        ("", "cur=1080x2400\n    isKeyguardShowing=false"),
        ("mWakefulness=Awake", "cur=1080x2400"),
        ("mWakefulness=Awake", "    isKeyguardShowing=false"),
        ("mWakefulness=", "cur=1080x2400\n    isKeyguardShowing=false"),
        ("mWakefulness=Awake", "cur=1080x2400\n    isKeyguardShowing=maybe"),
    ],
)
def test_adb_ui_state_fails_closed_when_dumpsys_lacks_fields(power, window):
    adb = Adb()
    adb.shell_text = Mock(side_effect=[power, window])

    with pytest.raises(E2EError, match="锁屏或屏幕几何"):
        adb.ui_state()
