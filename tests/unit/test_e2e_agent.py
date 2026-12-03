import json
import subprocess
import sys
import time
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, call

import pytest

import e2e_agent

from agent_runtime_action import describe, element_signature
from agent_runtime_common import TEST_APP
from agent_runtime_model import WorkBuddyClient, clamp_int, normalize_decision
from agent_runtime_observation import UiObservation, package_allowed
from hid_client import BridgeError

from e2e_agent import (
    Adb,
    E2EError,
    HidGestures,
    frame_is_fresh,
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


# 旧契约测试 test_adb_input_text_allowed_on_test_app 已整体移除：
# 测试 App 上走 `adb shell input text` 会被第三方中文输入法（如微信输入法）吞入拼音缓冲，
# Adb.input_text 仅面向 com.aifei.testapp，已统一改为 TestTextReceiver 广播注入。
def test_adb_input_text_routes_ascii_and_chinese_via_testapp_broadcast():
    adb = Adb()
    adb.shell = Mock()
    adb.current_package = Mock(return_value="com.aifei.testapp")

    adb.input_text("Alice")
    adb.input_text("你好 world")

    calls = [call.args[0] for call in adb.shell.call_args_list]
    assert calls == [
        "am broadcast -a com.aifei.testapp.action.SET_TEXT -n com.aifei.testapp/.TestTextReceiver --es text Alice",
        "am broadcast -a com.aifei.testapp.action.SET_TEXT -n com.aifei.testapp/.TestTextReceiver --es text '你好 world'",
    ]
    assert not any(cmd.startswith("input text ") for cmd in calls)


def test_hid_input_text_enforces_testapp_guard_and_explicit_keyboard_flag():
    adb = Adb()
    adb.current_package = Mock(return_value="com.android.systemui")
    adb._send_testapp_text = Mock()
    bridge = Mock()
    bridge.status.return_value = {
        "mode": "usb_abs",
        "ble_abs": True,
        "path_guard": True,
        "keyboard": True,
    }

    with pytest.raises(E2EError, match="测试 App"):
        HidGestures(adb, bridge).input_text("hello")

    bridge.type_text.assert_not_called()
    bridge.send.assert_not_called()
    adb._send_testapp_text.assert_not_called()

    adb.current_package = Mock(return_value="com.aifei.testapp")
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


ACTIVITY_WINDOW_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node class="android.widget.TextView" package="com.aifei.testapp" text="底层页面" clickable="false" checked="false" bounds="[0,0][1080,200]" />
  <node class="android.widget.Button" package="com.aifei.testapp" text="打开列表页" clickable="true" checked="false" bounds="[40,300][500,420]" />
</hierarchy>"""

DIALOG_WINDOW_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node class="android.widget.TextView" package="com.aifei.testapp" text="测试对话框" clickable="false" checked="false" bounds="[80,800][1000,900]" />
  <node class="android.widget.Button" package="com.aifei.testapp" text="确定" clickable="true" checked="false" bounds="[640,1200][900,1300]" />
  <node class="android.widget.Button" package="com.aifei.testapp" text="取消" clickable="true" checked="false" bounds="[200,1200][500,1300]" />
</hierarchy>"""

SYSTEM_WINDOW_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node class="android.widget.TextView" package="com.android.permissioncontroller" text="允许 AI飞测试 访问相机？" clickable="false" checked="false" bounds="[80,700][1000,820]" />
  <node class="android.widget.Button" package="com.android.permissioncontroller" text="允许" clickable="true" checked="false" bounds="[640,1200][900,1300]" />
</hierarchy>"""

SHEET_WINDOW_XML = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node class="android.widget.Button" package="com.aifei.testapp" text="底部弹窗：选项一" clickable="true" checked="false" bounds="[80,1500][1000,1620]" />
</hierarchy>"""


def _labels(elements):
    return [element["label"] for element in elements]


def test_parse_ui_elements_separates_activity_and_dialog_windows():
    from e2e_agent import parse_ui_elements

    # uiautomator dump 只输出当前活动窗口：对话框夹具不含底层 Activity 节点。
    dialog = parse_ui_elements(DIALOG_WINDOW_XML, 1080, 2400)
    activity = parse_ui_elements(ACTIVITY_WINDOW_XML, 1080, 2400)

    assert _labels(dialog) == ["测试对话框", "确定", "取消"]
    assert _labels(activity) == ["底层页面", "打开列表页"]


def test_parse_ui_elements_covers_system_window_and_bottom_sheet():
    from e2e_agent import parse_ui_elements

    assert _labels(parse_ui_elements(SYSTEM_WINDOW_XML, 1080, 2400)) == [
        "允许 AI飞测试 访问相机？",
        "允许",
    ]
    assert _labels(parse_ui_elements(SHEET_WINDOW_XML, 1080, 2400)) == ["底部弹窗：选项一"]


def test_parse_ui_elements_reports_editable_and_checked_nodes():
    from e2e_agent import parse_ui_elements

    xml = """<hierarchy rotation="0">
      <node class="android.widget.EditText" package="com.aifei.testapp" text="" clickable="true" checked="false" bounds="[40,300][500,420]" />
      <node class="androidx.appcompat.widget.AppCompatEditText" package="com.aifei.testapp" text="" clickable="true" checked="false" bounds="[40,650][500,770]" />
      <node class="android.widget.CheckBox" package="com.aifei.testapp" text="同意" clickable="true" checkable="true" checked="true" bounds="[40,500][500,620]" />
      <node class="android.widget.Button" package="com.aifei.testapp" text="普通按钮" clickable="true" checkable="false" checked="false" bounds="[40,900][500,1020]" />
      <node class="android.widget.CheckBox" package="com.aifei.testapp" text="未同意" clickable="true" checkable="true" checked="false" bounds="[40,1100][500,1220]" />
    </hierarchy>"""

    elements = parse_ui_elements(xml, 1080, 2400)

    assert elements[0]["editable"] is True
    assert elements[1]["editable"] is True
    assert elements[2]["checked"] is True
    assert elements[3]["checked"] is None
    assert elements[4]["checked"] is False


def test_parse_ui_elements_skips_nodes_outside_the_frame():
    from e2e_agent import parse_ui_elements

    xml = """<hierarchy rotation="0">
      <node class="android.widget.Button" package="com.aifei.testapp" text="屏幕外" clickable="true" bounds="[2000,2000][2200,2200]" />
    </hierarchy>"""

    assert parse_ui_elements(xml, 1080, 2400) == []


def test_parse_ui_elements_keeps_clipped_nodes_with_negative_bounds():
    from e2e_agent import parse_ui_elements

    xml = """<hierarchy rotation="0">
      <node class="android.widget.Button" package="com.aifei.testapp" text="裁切按钮" clickable="true" bounds="[-100,300][400,420]" />
    </hierarchy>"""

    elements = parse_ui_elements(xml, 1080, 2400)

    assert _labels(elements) == ["裁切按钮"]
    assert elements[0]["nx"] == round(150 / 1080 * 1000)


def test_parse_ui_elements_drops_layout_noise_but_keeps_clickable_containers():
    from e2e_agent import parse_ui_elements

    xml = """<hierarchy rotation="0">
      <node class="android.widget.FrameLayout" package="com.aifei.testapp" text="" clickable="false" checkable="false" bounds="[0,0][1080,2400]" />
      <node class="android.widget.LinearLayout" package="com.aifei.testapp" text="" clickable="true" checkable="false" bounds="[0,1200][1080,1400]" />
    </hierarchy>"""

    elements = parse_ui_elements(xml, 1080, 2400)

    assert _labels(elements) == ["LinearLayout"]
    assert elements[0]["clickable"] is True


def test_parse_ui_elements_accepts_empty_tree_and_rejects_malformed_xml():
    from e2e_agent import parse_ui_elements

    assert parse_ui_elements('<hierarchy rotation="0" />', 1080, 2400) == []
    with pytest.raises(E2EError, match="控件树为空响应"):
        parse_ui_elements("   ", 1080, 2400)
    with pytest.raises(E2EError, match="控件树"):
        parse_ui_elements("not xml", 1080, 2400)


def test_adb_ui_elements_uses_active_window_dump():
    adb = Adb()
    adb.shell_text = Mock(return_value=DIALOG_WINDOW_XML)

    elements = adb.ui_elements(1080, 2400)

    command = adb.shell_text.call_args.args[0]
    assert "uiautomator dump" in command
    assert "cat " in command
    assert "am broadcast" not in command
    assert "ui.json" not in command
    assert _labels(elements) == ["测试对话框", "确定", "取消"]
    assert elements[1]["nx"] == round(((640 + 900) / 2) / 1080 * 1000)


def test_adb_ui_elements_propagates_observation_failure():
    adb = Adb()
    adb.shell_text = Mock(side_effect=E2EError("uiautomator dump 失败"))

    with pytest.raises(E2EError, match="uiautomator dump 失败"):
        adb.ui_elements(1080, 2400)


def test_adb_run_wraps_command_timeouts(monkeypatch):
    import e2e_agent

    def timeout(*args, **kwargs):
        raise subprocess.TimeoutExpired(cmd="adb", timeout=30)

    monkeypatch.setattr(e2e_agent.subprocess, "run", timeout)
    adb = Adb()

    with pytest.raises(E2EError, match="超时"):
        adb.run("shell", "uiautomator dump")


def _bridge_with_mode(mode, *, path_guard=True, keyboard=False, ble_abs=True):
    bridge = Mock()
    bridge.status.return_value = {
        "mode": mode,
        "ble_abs": ble_abs,
        "path_guard": path_guard,
        "keyboard": keyboard,
    }
    return bridge


def test_hid_gestures_unified_abs_refreshes_mode_per_gesture_with_path_guard():
    adb = Adb()
    bridge = _bridge_with_mode("usb_abs")
    gestures = HidGestures(adb, bridge)

    gestures.tap(250, 500, 1080, 2400)
    gestures.long_press(250, 500, 1080, 2400)
    gestures.swipe(100, 200, 800, 900, 450, 1080, 2400)

    # 1 status on init + 1 status refresh before each of the 3 gestures
    assert bridge.status.call_count == 4
    bridge.tap.assert_called_once_with(250, 500, mode="usb_abs")
    bridge.hold.assert_called_once_with(250, 500, 650, mode="usb_abs")
    bridge.swipe.assert_called_once_with(100, 200, 800, 900, 450, mode="usb_abs")


@pytest.mark.parametrize(
    "status",
    [
        {},
        {"mode": "abs", "ble_abs": True, "path_guard": True, "keyboard": False},
        {"mode": "rel", "ble_abs": False, "path_guard": True, "keyboard": False},
        {"mode": "unknown", "ble_abs": True, "path_guard": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "path_guard": False, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": True, "path_guard": True},
        {"mode": "usb_abs", "path_guard": True, "keyboard": False},
        {"mode": "usb_abs", "ble_abs": "true", "path_guard": True, "keyboard": False},
        None,
        {"mode": ["usb_abs"], "ble_abs": True, "path_guard": True, "keyboard": False},
    ],
)
def test_hid_gestures_rejects_legacy_unknown_or_unguarded_status(status):
    adb = Adb()
    bridge = Mock()
    bridge.status.return_value = status

    with pytest.raises(E2EError, match="HID 固件"):
        HidGestures(adb, bridge)

    bridge.tap.assert_not_called()
    bridge.hold.assert_not_called()
    bridge.swipe.assert_not_called()


@pytest.mark.parametrize(
    "error", [BridgeError("连接已断开"), TimeoutError("timeout"), ValueError("bad json")]
)
def test_hid_gestures_reports_unified_status_query_failure(error):
    adb = Adb()
    bridge = Mock()
    bridge.status.side_effect = error

    with pytest.raises(E2EError, match="无法读取或校验 HID 固件状态"):
        HidGestures(adb, bridge)


@pytest.mark.parametrize(
    "error,expected",
    [
        pytest.param(BridgeError("连接已断开"), "HID 连接失败: 连接已断开", id="hid-bridge"),
        pytest.param(
            BridgeError("HID 读取失败: timed out"), "HID 读取失败: timed out", id="hid-prefixed"
        ),
        pytest.param(OSError("socket 连接被拒绝"), "I/O 错误", id="io-oserror"),
        pytest.param(subprocess.TimeoutExpired(cmd="adb", timeout=30), "命令超时", id="adb-timeout"),
    ],
)
def test_main_reports_common_faults_as_diagnostic_errors_without_traceback(
    monkeypatch, capsys, error, expected
):
    import e2e_agent

    def fail(args):
        raise error

    monkeypatch.setattr(e2e_agent, "command_run", fail)
    monkeypatch.setattr(sys, "argv", ["e2e_agent.py", "run", "--goal", "x"])

    with pytest.raises(SystemExit) as excinfo:
        e2e_agent.main()

    assert excinfo.value.code == 1
    stderr = capsys.readouterr().err
    assert expected in stderr
    assert "HID 连接失败: HID " not in stderr
    assert "Traceback" not in stderr


def test_mock_bridge_reports_unified_usb_abs_status_and_enforces_in_mode_and_mouse_only():
    import json

    from mock_hid_bridge import MockBridge

    adb = Mock()
    adb.screen_size.return_value = (1080, 2400)
    bridge = MockBridge(adb)
    reply = bridge.run("status")
    assert reply.startswith("ok ")
    status = json.loads(reply[3:])
    assert status["mode"] == "usb_abs"
    assert status["path_guard"] is True
    assert status["keyboard"] is False
    assert bridge.run("in_mode ble_rel tap 100 100") == "err pointer path changed"
    assert bridge.run("in_mode usb_abs tap 16384 16384") == "ok"
    assert bridge.run("type hello") == "err keyboard disabled"
    assert bridge.run("key ctrl+v") == "err keyboard disabled"
    adb.type_text.assert_not_called()
    adb.key.assert_not_called()


class _StartupAdb:
    def __init__(self, stop_error=None):
        self.stop_error = stop_error
        self.calls = []

    def require_device(self):
        pass

    def is_unlocked(self):
        return True

    def ensure_test_app(self):
        pass

    def ensure_accessibility(self):
        pass

    def _send_testapp_text(self, text):
        return "ok"

    def stop_sharing(self):
        self.calls.append("stop_sharing")
        if self.stop_error is not None:
            raise self.stop_error


class _StartupBridge:
    def __init__(self, connect_error=None, close_error=None):
        self.connect_error = connect_error
        self.close_error = close_error
        self.calls = []

    def connect(self):
        self.calls.append("connect")
        if self.connect_error is not None:
            raise self.connect_error

    def status(self):
        self.calls.append("status")
        return {"mode": "usb_abs", "ble_abs": True, "path_guard": True, "keyboard": False}

    def type_text(self, text):
        return "ok"

    def send(self, command):
        return "ok"

    def close(self):
        self.calls.append("close")
        if self.close_error is not None:
            raise self.close_error


class _StartupReceiver:
    def __init__(self, terminate_error=None, wait_error=None):
        self.terminate_error = terminate_error
        self.wait_error = wait_error
        self.calls = []

    def terminate(self):
        self.calls.append("terminate")
        if self.terminate_error is not None:
            raise self.terminate_error

    def wait(self, timeout=None):
        self.calls.append(("wait", timeout))
        if self.wait_error is not None:
            raise self.wait_error


def _startup_args(**overrides):
    values = {
        "goal": "打开测试 App",
        "max_steps": 1,
        "stuck_threshold": 3,
        "max_recoveries": 1,
        "vision_only": False,
        "serial": None,
        "state_dir": Path("state"),
        "keep_current": True,
        "keep_sharing": False,
        "allow_risky": False,
        "executor": "hid",
        "hid_host": "127.0.0.1",
        "hid_port": 1,
        "hid_token": "tok",
        "summary_json": None,
    }
    values.update(overrides)
    return SimpleNamespace(**values)


def _install_startup_stubs(
    monkeypatch,
    *,
    adb=None,
    bridge=None,
    receiver=None,
    borrowed=False,
    start_error=None,
    wait_error=None,
    ensure_error=None,
):
    import e2e_agent

    adb = adb or _StartupAdb()
    bridge = bridge or _StartupBridge()
    receiver = receiver or _StartupReceiver()
    starts = []

    class _WorkBuddy:
        def __init__(self, *args, **kwargs):
            pass

        def check(self):
            pass

    monkeypatch.setattr(e2e_agent, "Adb", lambda serial: adb)
    monkeypatch.setattr(e2e_agent, "workbuddy_config", lambda: ("", "", ""))
    monkeypatch.setattr(e2e_agent, "WorkBuddy", _WorkBuddy)
    monkeypatch.setattr(e2e_agent, "pairing_config", lambda state_dir: {})
    monkeypatch.setattr(e2e_agent, "receiver_running", lambda pairing: borrowed)
    monkeypatch.setattr(e2e_agent, "hid_config", lambda args: ("127.0.0.1", 1, "tok"))
    monkeypatch.setattr(e2e_agent, "HidBridge", lambda *args: bridge)

    def start(state_dir):
        starts.append(state_dir)
        if start_error is not None:
            raise start_error
        return receiver

    def wait(pairing):
        if wait_error is not None:
            raise wait_error

    def frame_after_start(*args):
        if ensure_error is not None:
            raise ensure_error
        return SimpleNamespace(sequence=0)

    monkeypatch.setattr(e2e_agent, "start_receiver", start)
    monkeypatch.setattr(e2e_agent, "wait_receiver", wait)
    monkeypatch.setattr(e2e_agent, "ensure_frame_after_start", frame_after_start)
    return SimpleNamespace(adb=adb, bridge=bridge, receiver=receiver, starts=starts)


def test_receiver_ready_failure_releases_connected_hid_and_owned_receiver(monkeypatch):
    import e2e_agent

    harness = _install_startup_stubs(monkeypatch, wait_error=E2EError("接收端没有启动"))

    with pytest.raises(E2EError, match="接收端没有启动"):
        e2e_agent.execute_goal(_startup_args())

    assert harness.bridge.calls == ["connect", "status", "close"]
    assert harness.receiver.calls == ["terminate", ("wait", 5)]
    assert harness.adb.calls == ["stop_sharing"]


def test_receiver_spawn_failure_releases_connected_hid_without_touching_receiver(monkeypatch):
    import e2e_agent

    harness = _install_startup_stubs(monkeypatch, start_error=OSError("spawn failed"))

    with pytest.raises(OSError, match="spawn failed"):
        e2e_agent.execute_goal(_startup_args())

    assert harness.starts == [Path("state")]
    assert harness.bridge.calls == ["connect", "status", "close"]
    assert harness.receiver.calls == []


def test_hid_connection_failure_skips_receiver_and_closes_bridge(monkeypatch):
    import e2e_agent

    bridge = _StartupBridge(connect_error=BridgeError("鉴权失败: err auth"))
    harness = _install_startup_stubs(monkeypatch, bridge=bridge)

    with pytest.raises(BridgeError, match="鉴权失败"):
        e2e_agent.execute_goal(_startup_args())

    assert harness.starts == []
    assert bridge.calls == ["connect", "close"]
    assert harness.receiver.calls == []


def test_borrowed_receiver_is_not_terminated_when_startup_fails(monkeypatch):
    import e2e_agent

    harness = _install_startup_stubs(
        monkeypatch, borrowed=True, ensure_error=E2EError("没有收到新画面")
    )

    with pytest.raises(E2EError, match="没有收到新画面"):
        e2e_agent.execute_goal(_startup_args())

    assert harness.starts == []
    assert harness.receiver.calls == []
    assert harness.bridge.calls == ["connect", "status", "close"]


def test_cleanup_failures_keep_original_error_and_attempt_every_resource(monkeypatch):
    import e2e_agent

    adb = _StartupAdb(stop_error=OSError("stop sharing failed"))
    bridge = _StartupBridge(close_error=OSError("bridge close failed"))
    receiver = _StartupReceiver(terminate_error=OSError("terminate failed"))
    harness = _install_startup_stubs(
        monkeypatch,
        adb=adb,
        bridge=bridge,
        receiver=receiver,
        wait_error=E2EError("接收端没有启动"),
    )

    with pytest.raises(E2EError, match="接收端没有启动"):
        e2e_agent.execute_goal(_startup_args())

    assert adb.calls == ["stop_sharing"]
    assert bridge.calls == ["connect", "status", "close"]
    assert receiver.calls == ["terminate", ("wait", 5)]
    assert harness.starts == [Path("state")]


def test_cleanup_failure_without_startup_error_is_visible_and_keeps_result(monkeypatch, capsys):
    import e2e_agent

    bridge = _StartupBridge(close_error=OSError("bridge close failed"))

    class _Runtime:
        def __init__(self, **kwargs):
            pass

        def run(self, goal, initial_frame=None):
            return SimpleNamespace(status="finished", reply="完成")

    harness = _install_startup_stubs(monkeypatch, bridge=bridge)
    monkeypatch.setattr(e2e_agent, "AgentRuntime", _Runtime)

    result = e2e_agent.execute_goal(_startup_args())

    assert result.status == "finished"
    assert "关闭 HID失败: bridge close failed" in capsys.readouterr().err
    assert harness.bridge.calls == ["connect", "status", "close"]
    assert harness.receiver.calls == ["terminate", ("wait", 5)]
    assert harness.adb.calls == ["stop_sharing"]


class _CliRuntimeApp:
    """驱动 execute_goal 的最小离线设备替身。"""

    def __init__(self):
        self._sequence = 0

    def ui_state(self):
        return UiObservation(TEST_APP, True, 1000, 1000)

    def ui_elements(self, width, height):
        return [
            {
                "label": "当前页面：首页",
                "package": TEST_APP,
                "resource_id": "",
                "text": "当前页面：首页",
                "class": "TextView",
                "clickable": False,
                "editable": False,
                "checked": None,
                "nx": 500,
                "ny": 100,
            }
        ]

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        self._sequence += 1
        return SimpleNamespace(
            sequence=max(self._sequence, min_sequence + 1),
            width=1000,
            height=1000,
            jpeg=b"frame",
        )

    def is_unlocked(self):
        return True

    require_device = ensure_test_app = ensure_accessibility = home = start_test_app = stop_sharing = lambda self: None


class _CliWorkBuddy(WorkBuddyClient):
    def __init__(self, *args, **kwargs):
        pass

    def check(self):
        pass

    def complete(self, messages, max_tokens):
        return json.dumps({"action": "wait", "ms": 0})


@pytest.fixture
def cli_runtime(monkeypatch):
    app = _CliRuntimeApp()
    monkeypatch.setattr(e2e_agent, "Adb", lambda serial: app)
    monkeypatch.setattr(e2e_agent, "workbuddy_config", lambda: ("", "", ""))
    monkeypatch.setattr(e2e_agent, "WorkBuddy", _CliWorkBuddy)
    monkeypatch.setattr(e2e_agent, "pairing_config", lambda state_dir: {})
    monkeypatch.setattr(e2e_agent, "receiver_running", lambda pairing: True)
    monkeypatch.setattr(e2e_agent, "ensure_frame_after_start", lambda *args: app.capture())
    monkeypatch.setattr(e2e_agent, "wait_frame", lambda *args, **kwargs: app.capture(**kwargs))
    monkeypatch.setattr(e2e_agent, "ScreenFrameSource", lambda *args: app)
    return app


def _cli_args(state_dir, **overrides):
    values = dict(
        goal="等待一步",
        max_steps=1,
        stuck_threshold=3,
        max_recoveries=2,
        vision_only=False,
        serial=None,
        state_dir=state_dir,
        keep_current=True,
        keep_sharing=True,
        allow_risky=False,
        executor="adb",
        hid_host=None,
        hid_port=None,
        hid_token=None,
        summary_json=str(state_dir / "summary.json"),
    )
    values.update(overrides)
    return SimpleNamespace(**values)


def test_execute_goal_max_steps_reports_incomplete_and_keeps_summary(
    cli_runtime, tmp_path, capsys
):
    result = e2e_agent.execute_goal(_cli_args(tmp_path))

    assert result.status == "max_steps"
    summary = json.loads((tmp_path / "summary.json").read_text(encoding="utf-8"))
    assert summary["status"] == "max_steps"
    assert summary["max_steps"] == 1
    stdout = capsys.readouterr().out
    assert "未完成" in stdout
    assert "最大步数 1" in stdout


def test_command_run_maps_terminal_status_to_exit_code(monkeypatch):
    expectations = {"finished": 0, "max_steps": 1, "ask_user": 3}
    for status, code in expectations.items():
        monkeypatch.setattr(
            e2e_agent,
            "execute_goal",
            lambda args, status=status: SimpleNamespace(status=status, reply=""),
        )
        assert e2e_agent.command_run(SimpleNamespace()) == code


@pytest.mark.parametrize("value", ["0", "-1", "-9"])
def test_main_rejects_non_positive_max_steps_before_touching_device(monkeypatch, value):
    calls = []
    monkeypatch.setattr(e2e_agent, "execute_goal", lambda args: calls.append(args))

    with pytest.raises(SystemExit) as exit_info:
        e2e_agent.main(["run", "--goal", "目标", "--max-steps", value])

    assert exit_info.value.code == 2
    assert calls == []


@pytest.mark.parametrize(("status", "code"), [("finished", 0), ("ask_user", 3)])
def test_main_propagates_terminal_status_exit_code(monkeypatch, status, code):
    monkeypatch.setattr(
        e2e_agent,
        "execute_goal",
        lambda args: SimpleNamespace(status=status, reply="回复"),
    )

    with pytest.raises(SystemExit) as exit_info:
        e2e_agent.main(["run", "--goal", "目标"])

    assert exit_info.value.code == code


def test_main_real_blocked_runtime_exits_one(cli_runtime, monkeypatch, tmp_path, capsys):
    risk_elements = [
        {
            "label": "确认支付",
            "package": TEST_APP,
            "resource_id": "",
            "text": "确认支付",
            "class": "Button",
            "clickable": True,
            "editable": False,
            "checked": None,
            "nx": 500,
            "ny": 500,
        }
    ]
    monkeypatch.setattr(cli_runtime, "ui_elements", lambda width, height: risk_elements)

    with pytest.raises(SystemExit) as exit_info:
        e2e_agent.main(
            [
                "run",
                "--goal",
                "确认支付",
                "--max-steps",
                "1",
                "--keep-current",
                "--keep-sharing",
                "--state-dir",
                str(tmp_path),
            ]
        )

    assert exit_info.value.code == 1
    assert "高风险" in capsys.readouterr().err


def test_hid_gestures_ble_rel_uses_firmware_home_and_path_guard(monkeypatch):
    import hid_client

    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    monkeypatch.setenv("AIFEI_REL_MOUSE_GAIN", "2.0")
    adb = Adb()
    bridge = _bridge_with_mode("ble_rel")
    sent = []
    bridge.send.side_effect = lambda cmd: sent.append(cmd) or "ok"

    gestures = HidGestures(adb, bridge)
    gestures.tap(500, 500, 1000, 2000)
    gestures.long_press(500, 500, 1000, 2000)
    gestures.swipe(500, 500, 500, 250, 450, 1000, 2000)

    assert bridge.status.call_count == 4
    bridge.tap.assert_not_called()
    bridge.hold.assert_not_called()
    bridge.swipe.assert_not_called()
    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 250 0 4",
        "in_mode ble_rel move 0 500 4",
        "in_mode ble_rel click",
        "in_mode ble_rel press",
        "in_mode ble_rel release",
        "in_mode ble_rel press",
        "in_mode ble_rel move 0 -250 4",
        "in_mode ble_rel release",
    ]


def test_hid_gestures_hotplug_mode_switch_invalidates_relative_cache_and_guards_path(monkeypatch):
    import hid_client

    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    monkeypatch.setenv("AIFEI_REL_MOUSE_GAIN", "2.0")
    adb = Adb()
    bridge = Mock()
    modes = iter(["ble_rel", "ble_rel", "usb_abs", "ble_rel"])
    bridge.status.side_effect = lambda: {
        "mode": next(modes),
        "ble_abs": True,
        "path_guard": True,
        "keyboard": False,
    }
    sent = []
    bridge.send.side_effect = lambda cmd: sent.append(cmd) or "ok"

    gestures = HidGestures(adb, bridge)
    gestures.tap(500, 500, 1000, 2000)
    assert sent[0] == "in_mode ble_rel home"

    # Hotplug USB -> dispatches guarded usb_abs tap and clears relative cache
    sent.clear()
    gestures.tap(250, 250, 1000, 2000)
    bridge.tap.assert_called_once_with(250, 250, mode="usb_abs")
    assert sent == []

    # Unplug USB back to ble_rel -> MUST re-home via firmware home
    gestures.tap(500, 500, 1000, 2000)
    assert sent[0] == "in_mode ble_rel home"
    assert sent[-1] == "in_mode ble_rel click"


def test_hid_gestures_ble_rel_cleans_up_on_error_and_rehomes_via_firmware_home(monkeypatch):
    import hid_client

    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    monkeypatch.setenv("AIFEI_REL_MOUSE_GAIN", "2.0")
    adb = Adb()
    bridge = _bridge_with_mode("ble_rel")
    sent = []

    def send(cmd):
        sent.append(cmd)
        if cmd == "in_mode ble_rel move 0 -250 4":
            raise BridgeError("err disconnected")
        return "ok"

    bridge.send.side_effect = send
    gestures = HidGestures(adb, bridge)

    with pytest.raises(BridgeError, match="err disconnected"):
        gestures.swipe(500, 500, 500, 250, 350, 1000, 2000)

    assert "in_mode ble_rel press" in sent
    assert sent[-1] == "release"

    sent.clear()
    bridge.send.side_effect = lambda cmd: sent.append(cmd) or "ok"
    gestures.tap(250, 250, 1000, 2000)
    assert sent[0] == "in_mode ble_rel home"


def test_unified_three_path_pointer_contract_documented():
    from pathlib import Path

    root = Path(__file__).resolve().parents[2]
    readme = (root / "README.md").read_text(encoding="utf-8")
    firmware = (root / "src" / "firmware" / "hid_bridge" / "README.md").read_text(encoding="utf-8")
    architecture = (root / "docs" / "blueprint" / "architecture.md").read_text(encoding="utf-8")
    testing = (root / "docs" / "blueprint" / "testing.md").read_text(encoding="utf-8")

    for doc in (readme, firmware, architecture):
        assert "usb_abs" in doc
        assert "ble_abs" in doc
        assert "ble_rel" in doc
        assert "in_mode" in doc
    assert "err keyboard disabled" in firmware
    assert "firmware_flash.py" in firmware
    assert "firmware_flash.py" in testing
    assert "USE_ABS_MOUSE=0" not in readme
    assert "USE_BLE_HID=1" not in readme
    assert "ENABLE_KEYBOARD" not in readme


def test_hid_gestures_ble_rel_executes_execute_action_input_text_with_keyboard_flag(monkeypatch):
    import hid_client
    from agent_runtime_action import execute_action

    monkeypatch.setattr(hid_client.time, "sleep", lambda *_: None)
    monkeypatch.setenv("AIFEI_REL_MOUSE_GAIN", "2.0")
    adb = Mock()
    adb.current_package.return_value = TEST_APP
    bridge = _bridge_with_mode("ble_rel", keyboard=True)
    sent = []
    bridge.send.side_effect = lambda cmd: sent.append(cmd) or "ok"

    gestures = HidGestures(adb, bridge)
    frame = SimpleNamespace(width=1000, height=2000)
    execute_action(
        gestures,
        {"action": "input_text", "nx": 500, "ny": 500, "text": "Fei 42!"},
        frame,
        input_tap_delay=0,
    )

    assert sent == [
        "in_mode ble_rel home",
        "in_mode ble_rel move 250 0 4",
        "in_mode ble_rel move 0 500 4",
        "in_mode ble_rel click",
    ]
    bridge.type_text.assert_called_once_with("Fei 42!")


@pytest.mark.parametrize("mode", ["usb_abs", "ble_abs", "ble_rel"])
def test_hid_gestures_unified_three_path_mouse_only_never_sends_keyboard_commands(mode):
    adb = Adb()
    adb.current_package = Mock(return_value="com.aifei.testapp")
    adb._send_testapp_text = Mock()
    bridge = _bridge_with_mode(mode, keyboard=False)

    gestures = HidGestures(adb, bridge)
    gestures.input_text("Hello 123")
    gestures.input_text("你好，测试")

    assert adb._send_testapp_text.call_args_list == [
        call("Hello 123"),
        call("你好，测试"),
    ]
    bridge.type_text.assert_not_called()
    bridge.send.assert_not_called()
