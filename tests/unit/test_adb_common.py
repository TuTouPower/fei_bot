import subprocess
from unittest.mock import Mock

import pytest

import adb_common
import agent_runtime
import agent_runtime_common
import agent_runtime_model
import e2e_agent
import hid_client
import mock_hid_bridge
import test_testapp
from agent_runtime import AgentRuntime, RuntimeConfig
from agent_runtime_observation import UiObservation


def test_load_properties_is_single_shared_implementation(tmp_path, monkeypatch):
    assert hid_client.load_properties is agent_runtime_common.load_properties
    assert agent_runtime_model.load_properties is agent_runtime_common.load_properties
    assert e2e_agent.load_properties is agent_runtime_common.load_properties

    props_file = tmp_path / "src" / "local.properties"
    props_file.parent.mkdir(parents=True)
    props_file.write_text(
        "# comment\n"
        "hid.host=127.0.0.1\n"
        "hid.port=7209\n"
        "hid.token=secret-hid\n"
        "workbuddy.baseUrl=https://vlm.example.com/\n"
        "workbuddy.apiKey=secret-wb\n"
        "workbuddy.model=vlm-1\n",
        encoding="utf-8",
    )
    assert agent_runtime_common.load_properties(tmp_path) == {
        "hid.host": "127.0.0.1",
        "hid.port": "7209",
        "hid.token": "secret-hid",
        "workbuddy.baseUrl": "https://vlm.example.com/",
        "workbuddy.apiKey": "secret-wb",
        "workbuddy.model": "vlm-1",
    }

    for env_key in ("HID_HOST", "HID_PORT", "HID_TOKEN", "WORKBUDDY_BASE_URL", "WORKBUDDY_API_KEY", "WORKBUDDY_MODEL"):
        monkeypatch.delenv(env_key, raising=False)
    monkeypatch.setattr(hid_client, "ROOT", tmp_path)
    assert hid_client.bridge_config() == ("127.0.0.1", 7209, "secret-hid")
    assert agent_runtime_model.workbuddy_config(tmp_path) == (
        "https://vlm.example.com",
        "secret-wb",
        "vlm-1",
    )


def test_agent_runtime_and_e2e_agent_do_not_reexport_split_module_symbols():
    for retired in (
        "TEST_APP",
        "WorkBuddyClient",
        "load_properties",
        "workbuddy_config",
        "UiObservation",
        "package_allowed",
        "execute_action",
        "describe",
    ):
        assert not hasattr(agent_runtime, retired), f"agent_runtime 不应再兼容导出 {retired}"
    for retired_e2e in (
        "APP_ALIASES",
        "SYSTEM_PROMPT",
        "clamp_int",
        "describe",
        "element_signature",
        "execute",
        "format_elements",
        "normalize_decision",
        "parse_decision",
    ):
        assert not hasattr(e2e_agent, retired_e2e), f"e2e_agent 不应保留未使用的兼容转发 {retired_e2e}"
    assert not hasattr(RuntimeConfig(), "finish_reply_only")


@pytest.mark.parametrize("vision_only", [False, True])
def test_runtime_uniform_finish_preserves_raw_reply_on_step_record(vision_only):
    frame = Mock(width=1000, height=2000, jpeg=b"img", sequence=1)
    frame_source = Mock()
    frame_source.capture.return_value = frame
    observer = Mock()
    observer.ui_state.return_value = UiObservation("com.aifei.testapp", True, 1000, 2000)
    observer.ui_elements.return_value = [
        {"label": "首页", "package": "com.aifei.testapp", "text": "首页"}
    ]
    decider = Mock()
    decider.decide.return_value = {"action": "finish", "thought": "列表页", "reply": ""}
    actuator = Mock()

    runtime = AgentRuntime(
        frame_source=frame_source,
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=2, vision_only=vision_only, post_action_delay=0),
    )
    result = runtime.run("读取标题", initial_frame=frame)
    assert result.status == "finished"
    assert result.reply == "列表页"
    assert result.history[-1].action == "finish"
    assert result.history[-1].reply == ""
    assert result.history[-1].thought == "列表页"


def test_e2e_mock_bridge_and_testapp_share_adb_common_layer(monkeypatch):
    assert issubclass(e2e_agent.Adb, adb_common.AdbBase)
    assert issubclass(mock_hid_bridge.Adb, adb_common.AdbBase)

    assert (
        adb_common.parse_foreground_package(
            "mFocusedApp=AppWindowToken{abc u0 com.aifei.testapp/.FormActivity}\n"
        )
        == "com.aifei.testapp"
    )
    assert adb_common.parse_foreground_package("unrelated output") == "unknown"

    calls = []

    def fake_run(cmd, capture_output=True, text=True, timeout=30):
        calls.append(cmd)
        if "dumpsys window" in cmd[-1]:
            return subprocess.CompletedProcess(
                cmd, 0, "mCurrentFocus=Window{1 u0 com.aifei.testapp/.FormActivity}\n", ""
            )
        return subprocess.CompletedProcess(cmd, 0, "ok\n", "")

    monkeypatch.setattr(adb_common.subprocess, "run", fake_run)

    e2e_adb = e2e_agent.Adb(serial="SER-1")
    assert e2e_adb.current_package() == "com.aifei.testapp"
    e2e_adb.input_text("你好 world")
    e2e_adb.tap_pixel(120, 340)
    e2e_adb.swipe_pixel(10, 20, 30, 40, 250)
    e2e_adb.keyevent("KEYCODE_BACK")

    mock_adb = mock_hid_bridge.Adb(serial="SER-2")
    assert mock_adb.current_package() == "com.aifei.testapp"
    mock_adb.type_text("你好 world")
    mock_adb.input_ascii_text("a b")

    # TestApp deterministic UI helpers route through shared AdbBase pixel operations
    ui = test_testapp.Ui(e2e_adb)
    node = test_testapp.Node("按钮", "android.widget.Button", (100, 200, 300, 400), True)
    ui.tap_node(node)
    ui.find = lambda text, contains=False, timeout=0: node
    ui.long_press("按钮", ms=700)
    ui.swipe_node("按钮", -50, 10, ms=300)

    expected_broadcast = (
        "am broadcast -a com.aifei.testapp.action.SET_TEXT "
        "-n com.aifei.testapp/.TestTextReceiver --es text '你好 world'"
    )
    shell_cmds = [cmd[-1] for cmd in calls if "shell" in cmd]
    assert shell_cmds.count(expected_broadcast) == 2
    assert "input tap 120 340" in shell_cmds
    assert "input swipe 10 20 30 40 250" in shell_cmds
    assert "input keyevent KEYCODE_BACK" in shell_cmds
    assert "input text a%sb" in shell_cmds
    assert "input tap 200 300" in shell_cmds
    assert "input swipe 200 300 200 300 700" in shell_cmds
    assert "input swipe 200 300 150 310 300" in shell_cmds
    assert any(cmd[1:3] == ["-s", "SER-1"] for cmd in calls)
    assert any(cmd[1:3] == ["-s", "SER-2"] for cmd in calls)
