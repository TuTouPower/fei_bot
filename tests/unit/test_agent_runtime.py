from dataclasses import dataclass

from agent_runtime import (
    AgentRuntime,
    RuntimeConfig,
    detect_high_risk,
    package_allowed,
)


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

    def capture(self, min_sequence=0, timeout=10):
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
