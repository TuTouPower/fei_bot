import inspect
import itertools
import xml.etree.ElementTree as ET
from types import SimpleNamespace

import pytest

import adb_common
import test_testapp as regression


class DeviceUi(adb_common.AdbBase):
    def __init__(self, defect=None, *, override_size=False):
        self.defect = defect
        self.override_size = override_size
        self.actions = []
        self.page = "home"
        self.scrolled = False
        self.gallery_page = 1
        self.status = "视频已就绪"
        self.controls = {}

    def start_test_app(self):
        assert self.page == "home"

    def shell_text(self, command):
        if command == "wm size":
            if self.override_size:
                return "Physical size: 1200x1600\nOverride size: 600x1000"
            return "Physical size: 600x1000"
        assert command == "cat /sdcard/aifei_test_ui.xml"
        self.controls.clear()
        tree = ET.Element("hierarchy")
        parent = tree
        if self.page == "media":
            parent = ET.SubElement(tree, "node", {
                "class": "android.widget.ScrollView",
                "bounds": "[0,24][600,976]",
            })

        def add(label, *, action=None, bounds=None, description=False, class_name="android.widget.TextView"):
            if bounds is None:
                y = 30 + 60 * len(parent)
                bounds = (20, y, 280, y + 40)
            x1, y1, x2, y2 = bounds
            ET.SubElement(parent, "node", {
                "content-desc" if description else "text": label,
                "class": class_name,
                "bounds": f"[{x1},{y1}][{x2},{y2}]",
                "clickable": "true" if action else "false",
            })
            if action:
                self.controls[((x1 + x2) // 2, (y1 + y2) // 2)] = (label, action)

        if self.page == "home":
            add("AI 飞测试 App")
            add("打开网页页", action="web")
            add("打开媒体页", action="media")
        elif self.page == "web":
            add("网页页")
            add("网页已加载：https://aifei.test/")
            if self.defect != "missing_web_button":
                add("打开网页弹窗", action="dialog")
            if "打开网页弹窗" in self.actions:
                add("网页弹窗：这是网页 JS 弹窗")
        elif self.page == "dialog":
            add("这是网页 JS 弹窗")
            add("确定", action="close_dialog")
        elif self.scrolled:
            add("播放音频", action="audio_play")
            add("暂停音频", action="音频已暂停")
            add("停止音频", action="音频已停止")
            if self.defect != "missing_gallery":
                add(f"画廊第 {self.gallery_page} 页", description=True,
                    class_name="androidx.viewpager.widget.ViewPager", bounds=(50, 400, 550, 760))
                add("图片 2")  # 已附加的相邻页不能代替当前页信号。
        else:
            add("媒体页")
            add(self.status)
            add("播放", action="video_play")
            add("暂停", action="视频已暂停")
        return ET.tostring(tree, encoding="unicode")

    def shell(self, command):
        if command == "uiautomator dump /sdcard/aifei_test_ui.xml":
            return
        operation, action, *values = command.split()
        assert operation == "input"
        if action == "swipe":
            x1, y1, x2, y2, _ = map(int, values)
            if x1 == x2:
                if 0 < x1 < 600 and 24 < min(y1, y2) < max(y1, y2) < 976:
                    self.scrolled = y1 > y2
            else:
                assert self.scrolled and 50 < x2 < x1 < 550 and 400 < y1 == y2 < 760
                self.actions.append("画廊向左滑动")
                if self.defect != "stationary_gallery":
                    self.gallery_page += 1
            return
        assert action == "tap"
        label, effect = self.controls[tuple(map(int, values))]
        self.actions.append(label)
        if effect in {"web", "media"}:
            self.page = effect
        elif effect == "dialog":
            if self.defect != "missing_dialog":
                self.page = effect
        elif effect == "close_dialog":
            if self.defect != "stuck_dialog":
                self.page = "web"
        elif effect == "video_play":
            self.status = {
                "label_only_video": "视频播放中",
                "video_play_error": "视频播放失败",
            }.get(self.defect, "视频播放完成")
        elif effect == "audio_play":
            self.status = {
                "label_only_audio": "音频播放中",
                "audio_play_error": "音频播放失败",
            }.get(self.defect, "音频播放完成")
        else:
            self.status = effect


@pytest.fixture(autouse=True)
def offline_clock(monkeypatch):
    ticks = itertools.count()
    monkeypatch.setattr(regression, "time", SimpleNamespace(monotonic=ticks.__next__, sleep=lambda _: None))


def run_selected(device, selection):
    cases = [(name, function) for name, function in regression.TESTS if selection in name]
    assert len(cases) == 1, cases
    suite = regression.Suite(device)
    # t024 已把选择逻辑移到调用方，接口从 run(only) 变为 run(cases)。
    if "cases" in inspect.signature(suite.run).parameters:
        return suite.run(cases)
    return suite.run(selection)


@pytest.mark.parametrize(
    ("selection", "defect", "message"),
    [
        ("网页加载", "missing_web_button", "打开网页弹窗"),
        ("网页加载", "missing_dialog", "这是网页 JS 弹窗"),
        ("网页加载", "stuck_dialog", "网页页"),
        ("视频、音频", "missing_gallery", "画廊第 1 页"),
        ("视频、音频", "stationary_gallery", "画廊第 2 页"),
        ("视频、音频", "label_only_video", "视频播放完成"),
        ("视频、音频", "label_only_audio", "音频播放完成"),
        ("视频、音频", "video_play_error", "视频播放失败"),
        ("视频、音频", "audio_play_error", "音频播放失败"),
    ],
)
def test_device_regression_rejects_missing_behavior(selection, defect, message):
    device = DeviceUi(defect)

    failures = run_selected(device, selection)

    assert len(failures) == 1
    assert selection in failures[0][0]
    assert message in failures[0][1]


@pytest.mark.parametrize(
    ("selection", "actions"),
    [
        ("网页加载", ["打开网页页", "打开网页弹窗", "确定"]),
        (
            "视频、音频",
            ["打开媒体页", "播放", "播放", "暂停", "播放音频", "播放音频", "暂停音频", "停止音频", "画廊向左滑动"],
        ),
    ],
)
def test_device_regression_accepts_observed_behavior(selection, actions):
    device = DeviceUi()

    assert run_selected(device, selection) == []
    assert device.actions == actions


def test_media_regression_scrolls_inside_the_visible_viewport():
    device = DeviceUi(override_size=True)

    assert run_selected(device, "视频、音频") == []
    assert device.actions[-1] == "画廊向左滑动"
