import time
from dataclasses import dataclass

import pytest

from agent_runtime import AgentRuntime, RuntimeConfig
from agent_runtime_common import AgentRuntimeError
from agent_runtime_observation import UiObservation, detect_high_risk, package_allowed


@dataclass
class FakeFrame:
    width: int
    height: int
    jpeg: bytes
    sequence: int
    age_ms: int = 100


class FakeFrameSource:
    def __init__(self, frames):
        self.frames = list(frames)
        self.index = 0

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        frame = self.frames[min(self.index, len(self.frames) - 1)]
        self.index += 1
        return frame


class FakeActuator:
    def __init__(self):
        self.calls = []

    def tap(self, nx, ny, width, height):
        self.calls.append(("tap", nx, ny))

    def long_press(self, nx, ny, width, height):
        self.calls.append(("long_press", nx, ny))

    def swipe(self, nx, ny, nx2, ny2, duration, width, height):
        self.calls.append(("swipe", nx, ny, nx2, ny2, duration))

    def input_text(self, text):
        self.calls.append(("input_text", text))

    def back(self):
        self.calls.append(("back",))

    def home(self):
        self.calls.append(("home",))

    def recents(self):
        self.calls.append(("recents",))

    def open_app(self, name):
        self.calls.append(("open_app", name))


class FakeObserver:
    def __init__(self, packages, elements_seq):
        self.packages = list(packages)
        self.elements_seq = list(elements_seq)
        self.pkg_idx = 0
        self.el_idx = 0

    def current_package(self):
        val = self.packages[min(self.pkg_idx, len(self.packages) - 1)]
        self.pkg_idx += 1
        return val

    def ui_state(self):
        return UiObservation(
            package=self.current_package(), unlocked=True, width=1080, height=2400
        )

    def ui_elements(self, width, height):
        val = self.elements_seq[min(self.el_idx, len(self.elements_seq) - 1)]
        self.el_idx += 1
        return val


class FakeDecider:
    def __init__(self, decisions):
        self.decisions = list(decisions)
        self.seen_calls = []

    def decide(self, goal, step, max_steps, history, frame, package, elements, vision_only=False):
        self.seen_calls.append(
            {
                "step": step,
                "package": package,
                "elements": elements,
                "vision_only": vision_only,
            }
        )
        return dict(self.decisions[min(step, len(self.decisions) - 1)])


def _el(label):
    return {
        "label": label,
        "class": "Button",
        "clickable": True,
        "editable": False,
        "checked": None,
        "nx": 100,
        "ny": 200,
    }


def test_detect_high_risk_keywords_in_decision_and_elements():
    assert detect_high_risk(decision={"thought": "点击确认支付"}) == "支付"
    assert detect_high_risk(decision={"text": "输入密码"}) == "密码"
    assert detect_high_risk(decision={"reply": "准备转账"}) == "转账"
    assert detect_high_risk(elements=[_el("删除账号")]) == "删除"
    assert detect_high_risk(decision={"thought": "点击列表"}, elements=[_el("打开列表页")]) is None


def test_runtime_single_step_and_multi_step_finish():
    frames = [
        FakeFrame(1080, 2400, b"frame-1", 1),
        FakeFrame(1080, 2400, b"frame-2", 2),
        FakeFrame(1080, 2400, b"frame-3", 3),
    ]
    observer = FakeObserver(
        packages=["com.aifei.testapp"],
        elements_seq=[[_el("首页")], [_el("列表页")], [_el("列表页")]],
    )
    decider = FakeDecider(
        [
            {"action": "tap", "nx": 100, "ny": 200, "thought": "点击列表"},
            {"action": "finish", "reply": "已进入列表页", "thought": "完成"},
        ]
    )
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("打开列表页")
    assert result.status == "finished"
    assert result.reply == "已进入列表页"
    assert result.steps_executed == 2
    assert actuator.calls == [("tap", 100, 200)]


def test_runtime_stuck_triggers_recovery_and_terminates_safely():
    # Always same frame and same elements -> stuck!
    same_frame = FakeFrame(1080, 2400, b"same", 1)
    frames = [FakeFrame(1080, 2400, b"same", i) for i in range(1, 20)]
    observer = FakeObserver(
        packages=["com.aifei.testapp"],
        elements_seq=[[_el("静态按钮")]],
    )
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "重复点击"}])
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(
            max_steps=10,
            stuck_threshold=2,
            max_recoveries=1,
            post_action_delay=0,
        ),
    )

    result = runtime.run("测试卡死恢复")
    assert result.status == "stopped_stuck"
    assert result.stuck_recoveries == 1
    assert ("back",) in actuator.calls


def test_runtime_blocks_high_risk_action_and_interface():
    frames = [FakeFrame(1080, 2400, b"f1", 1)]
    observer = FakeObserver(
        packages=["com.aifei.testapp"],
        elements_seq=[[_el("立即支付")]],
    )
    decider = FakeDecider([{"action": "tap", "nx": 500, "ny": 500, "thought": "点击按钮"}])
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("测试高风险拦截")
    assert result.status == "blocked_risk"
    assert "支付" in result.blocked_reason
    assert actuator.calls == []


def test_runtime_blocks_non_whitelist_package_and_open_app():
    assert not package_allowed("com.tencent.mm")

    frames = [FakeFrame(1080, 2400, b"f1", 1)]
    observer = FakeObserver(packages=["com.tencent.mm"], elements_seq=[[_el("微信")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 100}])
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("测试非白名单拦截")
    assert result.status == "blocked_package"
    assert actuator.calls == []

    # Also test open_app targeting non-whitelist package
    observer2 = FakeObserver(packages=["com.aifei.testapp"], elements_seq=[[_el("首页")]])
    decider2 = FakeDecider([{"action": "open_app", "app": "com.tencent.mm", "thought": "打开微信"}])
    actuator2 = FakeActuator()
    runtime2 = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer2,
        decider=decider2,
        actuator=actuator2,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )
    result2 = runtime2.run("测试 open_app 拦截")
    assert result2.status == "blocked_package"
    assert actuator2.calls == []


def test_package_allowed_uses_explicit_system_interface_allowlist():
    for package in (
        "com.aifei.testapp",
        "android",
        "com.android.systemui",
        "com.android.documentsui",
        "com.google.android.documentsui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.settings",
        "com.android.launcher3",
        "com.meizu.flyme.launcher",
    ):
        assert package_allowed(package), package
    for package in (
        "com.tencent.mm",
        "com.google.android.gms",
        "com.android.systemui.overlay.common",
        "com.android.settings.intelligence",
        "com.android.launcher3.quickstep",
        "com.meizu.flyme.launcher.evil",
        "com.aifei.testapp.evil",
        "com.aifei.testappx",
    ):
        assert not package_allowed(package), package


def test_runtime_rejects_input_text_on_system_ui_before_tap():
    frames = [FakeFrame(1080, 2400, b"frame-sys", 1)]
    observer = FakeObserver(packages=["com.android.systemui"], elements_seq=[[_el("状态栏")]])
    decider = FakeDecider([{"action": "input_text", "nx": 100, "ny": 200, "text": "hello"}])
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("尝试向状态栏输入")

    assert result.status == "blocked_package"
    assert "测试 App" in result.blocked_reason
    assert actuator.calls == []


def test_runtime_allows_input_text_on_test_app():
    frames = [
        FakeFrame(1080, 2400, b"frame-1", 1),
        FakeFrame(1080, 2400, b"frame-2", 2),
    ]
    observer = FakeObserver(
        packages=["com.aifei.testapp"],
        elements_seq=[[_el("输入框")], [_el("输入框")]],
    )
    decider = FakeDecider(
        [
            {"action": "input_text", "nx": 100, "ny": 200, "text": "hello"},
            {"action": "finish", "reply": "输入完成"},
        ]
    )
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("向测试 App 输入")

    assert result.status == "finished"
    assert actuator.calls == [("tap", 100, 200), ("input_text", "hello")]


def test_runtime_open_app_rejects_prefix_similar_system_package():
    frames = [FakeFrame(1080, 2400, b"frame-open", 1)]
    observer = FakeObserver(packages=["com.aifei.testapp"], elements_seq=[[_el("首页")]])
    decider = FakeDecider(
        [{"action": "open_app", "app": "com.android.systemui.overlay.common", "thought": "打开"}]
    )
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=5, post_action_delay=0),
    )

    result = runtime.run("打开前缀相似包")

    assert result.status == "blocked_package"
    assert actuator.calls == []


def test_runtime_vision_only_does_not_inject_elements():
    frames = [
        FakeFrame(1080, 2400, b"frame-a", 1),
        FakeFrame(1080, 2400, b"frame-b", 2),
    ]
    observer = FakeObserver(
        packages=["com.aifei.testapp"],
        elements_seq=[[_el("不应该注入的控件")]],
    )
    decider = FakeDecider([{"action": "finish", "reply": "纯视觉完成"}])
    actuator = FakeActuator()
    runtime = AgentRuntime(
        frame_source=FakeFrameSource(frames),
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(max_steps=3, vision_only=True, post_action_delay=0),
    )

    result = runtime.run("纯视觉任务")
    assert result.status == "finished"
    assert result.vision_only is True
    assert decider.seen_calls[0]["vision_only"] is True
    assert decider.seen_calls[0]["elements"] == []


def _state(package="com.aifei.testapp", unlocked=True, width=1080, height=2400):
    return UiObservation(package=package, unlocked=unlocked, width=width, height=height)


class StatefulObserver(FakeObserver):
    def __init__(self, states, elements_seq):
        super().__init__([state.package for state in states], elements_seq)
        self.states = list(states)
        self.state_idx = 0

    def ui_state(self):
        state = self.states[min(self.state_idx, len(self.states) - 1)]
        self.state_idx += 1
        return state


class FailingReadbackFrameSource(FakeFrameSource):
    def capture(self, min_sequence=0, timeout=10, not_before=None):
        if not_before is not None:
            raise AgentRuntimeError("没有收到动作后采集的新画面")
        return super().capture(min_sequence=min_sequence, timeout=timeout)


class RecoveryFrameSource(FakeFrameSource):
    def __init__(self, frames):
        super().__init__(frames)
        self.fresh_reads = 0

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        if not_before is not None:
            self.fresh_reads += 1
            if self.fresh_reads > 1:
                raise AgentRuntimeError("恢复后没有收到新画面")
        return super().capture(min_sequence=min_sequence, timeout=timeout)


def _tap_runtime(observer, decider, actuator, frame_source, **config):
    return AgentRuntime(
        frame_source=frame_source,
        observer=observer,
        decider=decider,
        actuator=actuator,
        config=RuntimeConfig(post_action_delay=0, input_tap_delay=0, **config),
    )


@pytest.mark.parametrize(
    ("changed", "reason"),
    [
        (_state(package="com.tencent.mm"), "com.tencent.mm"),
        (_state(unlocked=False), "锁屏"),
        (_state(width=2400, height=1080), "几何"),
    ],
)
def test_runtime_discards_action_when_observation_changes_after_decision(changed, reason):
    observer = StatefulObserver([_state(), changed], [[_el("首页")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击"}])
    actuator = FakeActuator()
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("观察已过期")

    assert result.status == "blocked_stale"
    assert reason in result.blocked_reason
    assert actuator.calls == []


def test_runtime_rechecks_before_sending_segmented_input():
    observer = StatefulObserver(
        [_state(), _state(), _state(unlocked=False)],
        [[_el("输入框")]],
    )
    decider = FakeDecider([{"action": "input_text", "nx": 100, "ny": 200, "text": "hello"}])
    actuator = FakeActuator()
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("输入前锁屏")

    assert result.status == "blocked_stale"
    assert "锁屏" in result.blocked_reason
    assert actuator.calls == [("tap", 100, 200)]


def test_runtime_reports_failure_when_readback_frame_is_not_fresh():
    observer = StatefulObserver([_state()], [[_el("首页")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击"}])
    actuator = FakeActuator()
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        FailingReadbackFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("无法证明回读新鲜")

    assert result.status == "blocked_stale"
    assert "画面" in result.blocked_reason
    assert len(decider.seen_calls) == 1


def test_recovery_back_is_rejected_when_foreground_changes():
    states = [_state(), _state(), _state(package="com.tencent.mm")]
    observer = StatefulObserver(states, [[_el("首页")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击"}])
    actuator = FakeActuator()
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        FakeFrameSource(
            [
                FakeFrame(1080, 2400, b"frame-1", 1),
                FakeFrame(1080, 2400, b"frame-1", 2),
            ]
        ),
        stuck_threshold=1,
        max_recoveries=1,
    )

    result = runtime.run("恢复前前台变化")

    assert result.status == "blocked_stale"
    assert "com.tencent.mm" in result.blocked_reason
    assert ("back",) not in actuator.calls
    assert result.stuck_recoveries == 0
    assert result.history[-1].recovery_triggered is False
    assert len(decider.seen_calls) == 1


def test_recovery_reports_failure_when_readback_frame_is_not_fresh():
    observer = StatefulObserver([_state()], [[_el("首页")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击"}])
    actuator = FakeActuator()
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        RecoveryFrameSource(
            [
                FakeFrame(1080, 2400, b"frame-1", 1),
                FakeFrame(1080, 2400, b"frame-1", 2),
            ]
        ),
        stuck_threshold=1,
        max_recoveries=1,
    )

    result = runtime.run("恢复后无新画面")

    assert result.status == "blocked_stale"
    assert "画面" in result.blocked_reason
    assert ("back",) in actuator.calls
    assert len(decider.seen_calls) == 1


class TimedActuator(FakeActuator):
    def __init__(self):
        super().__init__()
        self.tap_at = None
        self.back_at = None

    def tap(self, nx, ny, width, height):
        self.tap_at = time.monotonic()
        super().tap(nx, ny, width, height)

    def back(self):
        self.back_at = time.monotonic()
        super().back()


class RecordingFrameSource(FakeFrameSource):
    def __init__(self, frames):
        super().__init__(frames)
        self.not_before_values = []

    def capture(self, min_sequence=0, timeout=10, not_before=None):
        self.not_before_values.append(not_before)
        return super().capture(min_sequence=min_sequence, timeout=timeout)


def test_readback_watermark_starts_after_the_action_completed():
    observer = StatefulObserver([_state()], [[_el("首页")]])
    decider = FakeDecider(
        [
            {"action": "tap", "nx": 100, "ny": 200, "thought": "点击"},
            {"action": "finish", "reply": "完成"},
        ]
    )
    actuator = TimedActuator()
    frames = [
        FakeFrame(1080, 2400, b"frame-1", 1),
        FakeFrame(1080, 2400, b"frame-2", 2),
    ]
    source = RecordingFrameSource(frames)
    runtime = _tap_runtime(observer, decider, actuator, source)

    result = runtime.run("回读水位")

    assert result.status == "finished"
    assert source.not_before_values[0] is None
    assert isinstance(source.not_before_values[1], float)
    assert source.not_before_values[1] >= actuator.tap_at


def test_runtime_requires_observer_observation_capability():
    class PackageOnlyObserver:
        def current_package(self):
            return "com.aifei.testapp"

        def ui_elements(self, width, height):
            return []

    runtime = _tap_runtime(
        PackageOnlyObserver(),
        FakeDecider([{"action": "tap", "nx": 100, "ny": 200}]),
        FakeActuator(),
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("缺少观察能力")

    assert result.status == "blocked_stale"
    assert "ui_state" in result.blocked_reason


def test_recovery_readback_watermark_starts_after_back():
    observer = StatefulObserver([_state()], [[_el("首页")]])
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击"}])
    actuator = TimedActuator()
    frames = [
        FakeFrame(1080, 2400, b"frame-1", 1),
        FakeFrame(1080, 2400, b"frame-1", 2),
        FakeFrame(1080, 2400, b"frame-1", 3),
    ]
    source = RecordingFrameSource(frames)
    runtime = _tap_runtime(
        observer,
        decider,
        actuator,
        source,
        max_steps=1,
        stuck_threshold=1,
        max_recoveries=1,
    )

    result = runtime.run("恢复回读水位")

    assert result.status == "max_steps"
    assert actuator.back_at is not None
    assert source.not_before_values[2] >= actuator.back_at


def test_runtime_blocks_when_observer_observation_fails():
    class FailingUiStateObserver(FakeObserver):
        def ui_state(self):
            raise AgentRuntimeError("dumpsys 读取失败")

    actuator = FakeActuator()
    runtime = _tap_runtime(
        FailingUiStateObserver(["com.aifei.testapp"], [[_el("首页")]]),
        FakeDecider([{"action": "tap", "nx": 100, "ny": 200}]),
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("观察失败")

    assert result.status == "blocked_stale"
    assert "无法复核界面状态" in result.blocked_reason
    assert "dumpsys 读取失败" in result.blocked_reason
    assert actuator.calls == []


def test_runtime_blocks_when_ui_observation_fails():
    class FailingElementsObserver(FakeObserver):
        def ui_elements(self, width, height):
            raise AgentRuntimeError("uiautomator dump 失败")

    actuator = FakeActuator()
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200}])
    runtime = _tap_runtime(
        FailingElementsObserver(["com.aifei.testapp"], [[_el("首页")]]),
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("控件观察失败")

    assert result.status == "blocked_stale"
    assert "控件" in result.blocked_reason
    assert decider.seen_calls == []
    assert actuator.calls == []


@pytest.mark.parametrize("allow_risky", [False, True])
def test_runtime_blocks_on_empty_ui_tree_even_with_risky_override(allow_risky):
    actuator = FakeActuator()
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200}])
    runtime = _tap_runtime(
        FakeObserver(["com.aifei.testapp"], [[]]),
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
        allow_risky=allow_risky,
    )

    result = runtime.run("空控件树")

    assert result.status == "blocked_stale"
    assert "控件树为空" in result.blocked_reason
    assert decider.seen_calls == []
    assert actuator.calls == []


def test_runtime_checks_ui_risk_in_vision_only_mode():
    actuator = FakeActuator()
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200}])
    runtime = _tap_runtime(
        FakeObserver(["com.aifei.testapp"], [[_el("立即支付")]]),
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
        vision_only=True,
    )

    result = runtime.run("纯视觉风险")

    assert result.status == "blocked_risk"
    assert "支付" in result.blocked_reason
    assert decider.seen_calls == []
    assert actuator.calls == []


def test_runtime_detects_popup_change_from_element_signature():
    actuator = FakeActuator()
    decider = FakeDecider(
        [
            {"action": "tap", "nx": 100, "ny": 200},
            {"action": "finish", "reply": "完成"},
        ]
    )
    frames = [
        FakeFrame(1080, 2400, b"same-frame", 1),
        FakeFrame(1080, 2400, b"same-frame", 2),
    ]
    observer = FakeObserver(
        ["com.aifei.testapp"],
        [[_el("打开列表页")], [_el("测试对话框"), _el("确定")]],
    )
    runtime = _tap_runtime(observer, decider, actuator, FakeFrameSource(frames))

    result = runtime.run("弹窗变化")

    assert result.status == "finished"
    assert result.history[0].changed == "是"


def test_runtime_blocks_when_readback_ui_observation_fails():
    class ReadbackFailingObserver(FakeObserver):
        def __init__(self):
            super().__init__(["com.aifei.testapp"], [[_el("打开列表页")]])
            self.ui_calls = 0

        def ui_elements(self, width, height):
            self.ui_calls += 1
            if self.ui_calls > 1:
                raise AgentRuntimeError("uiautomator dump 失败")
            return super().ui_elements(width, height)

    actuator = FakeActuator()
    decider = FakeDecider([{"action": "tap", "nx": 100, "ny": 200, "thought": "点击列表"}])
    runtime = _tap_runtime(
        ReadbackFailingObserver(),
        decider,
        actuator,
        FakeFrameSource([FakeFrame(1080, 2400, b"frame-1", 1)]),
    )

    result = runtime.run("回读控件树失败")

    assert result.status == "blocked_stale"
    assert "回读控件树失败" in result.blocked_reason
    assert result.history[-1].changed == "未知"
    assert result.history[-1].thought == "点击列表"
    assert actuator.calls == [("tap", 100, 200)]
