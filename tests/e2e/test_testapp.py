#!/usr/bin/env python3
import argparse
import re
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))
from e2e_agent import Adb, TEST_APP

TESTS = []


def test(name):
    def register(function):
        TESTS.append((name, function))
        return function

    return register


class Node:
    def __init__(self, label, class_name, bounds, clickable):
        self.label = label
        self.class_name = class_name
        self.bounds = bounds
        self.clickable = clickable

    @property
    def center(self):
        x1, y1, x2, y2 = self.bounds
        return (x1 + x2) // 2, (y1 + y2) // 2


class Ui:
    def __init__(self, adb):
        self.adb = adb

    def dump(self):
        last = None
        for _ in range(4):
            try:
                self.adb.shell("uiautomator dump /sdcard/aifei_test_ui.xml")
                xml = self.adb.shell_text("cat /sdcard/aifei_test_ui.xml")
                root = ET.fromstring(xml)
                nodes = []
                for node in root.iter("node"):
                    text = (node.get("text") or "").strip()
                    description = (node.get("content-desc") or "").strip()
                    label = text or description
                    bounds = re.findall(r"\d+", node.get("bounds", ""))
                    if len(bounds) != 4:
                        continue
                    nodes.append(
                        Node(
                            label,
                            node.get("class", ""),
                            tuple(map(int, bounds)),
                            node.get("clickable") == "true",
                        )
                    )
                return nodes
            except (ET.ParseError, RuntimeError) as error:
                last = error
                time.sleep(0.4)
        raise RuntimeError(f"读取界面失败: {last}")

    def find(self, text, contains=False, timeout=0):
        deadline = time.monotonic() + timeout
        while True:
            nodes = self.dump()
            exact = [n for n in nodes if n.label == text]
            if exact:
                return exact[-1]
            if contains:
                partial = [n for n in nodes if text in n.label]
                if partial:
                    return partial[-1]
            if time.monotonic() >= deadline:
                return None
            time.sleep(0.3)

    def find_class(self, class_part, timeout=0):
        deadline = time.monotonic() + timeout
        while True:
            for node in self.dump():
                if class_part in node.class_name:
                    return node
            if time.monotonic() >= deadline:
                return None
            time.sleep(0.3)

    def any_text(self, options, timeout=0):
        deadline = time.monotonic() + timeout
        while True:
            nodes = self.dump()
            for option in options:
                for node in nodes:
                    if node.label == option:
                        return node
            if time.monotonic() >= deadline:
                return None
            time.sleep(0.3)

    def tap(self, text, contains=False, timeout=0):
        node = self.find(text, contains=contains, timeout=timeout)
        if node is None:
            raise AssertionError(f"找不到「{text}」")
        self.tap_node(node)

    def tap_node(self, node):
        x, y = node.center
        self.adb.shell(f"input tap {x} {y}")

    def tap_class(self, class_part):
        node = self.find_class(class_part)
        if node is None:
            raise AssertionError(f"找不到控件 {class_part}")
        x, y = node.center
        self.adb.shell(f"input tap {x} {y}")

    def input(self, text):
        self.adb.input_text(text)

    def wait_text(self, text, timeout=6, contains=True):
        node = self.find(text, contains=contains, timeout=timeout)
        if node is None:
            raise AssertionError(f"等待「{text}」超时")
        return node

    def assert_text(self, text, contains=True):
        if self.find(text, contains=contains, timeout=1) is None:
            raise AssertionError(f"界面没有「{text}」")

    def long_press(self, text, ms=800):
        node = self.find(text)
        if node is None:
            raise AssertionError(f"找不到「{text}」")
        x, y = node.center
        self.adb.shell(f"input swipe {x} {y} {x} {y} {ms}")

    def swipe_node(self, text, dx, dy, ms=300):
        node = self.find(text)
        if node is None:
            raise AssertionError(f"找不到「{text}」")
        x, y = node.center
        self.adb.shell(f"input swipe {x} {y} {x + dx} {y + dy} {ms}")

    def scroll_to(self, text, *, down=True):
        node = self.find(text)
        if node is not None:
            return node
        container = self.find_class("android.widget.ScrollView")
        if container is None:
            raise AssertionError(f"找不到「{text}」或页面滚动容器")
        x, _ = container.center
        _, top, _, bottom = container.bounds
        inset = (bottom - top) // 4
        start, end = bottom - inset, top + inset
        if not down:
            start, end = end, start
        for _ in range(4):
            self.adb.shell(f"input swipe {x} {start} {x} {end} 300")
            node = self.find(text)
            if node is not None:
                return node
        raise AssertionError(f"滚动后找不到「{text}」")

    def back(self):
        self.adb.back()


class Suite:
    def __init__(self, adb):
        self.adb = adb
        self.ui = None

    def start(self):
        self.adb.start_test_app()
        time.sleep(1)
        self.ui = Ui(self.adb)
        self.ui.wait_text("AI 飞测试 App", timeout=5)

    def run(self, cases):
        failures = []
        for name, function in cases:
            try:
                self.start()
                function(self)
                print(f"[PASS] {name}")
            except Exception as error:
                failures.append((name, str(error)))
                print(f"[FAIL] {name}: {error}")
        return failures


@test("首页与页面入口")
def test_home(suite):
    ui = suite.ui
    for label in ["打开列表页", "打开表单页", "打开上传页", "打开相机页", "打开输入检测", "打开标签页"]:
        ui.assert_text(label)


@test("标签页与左右滑动")
def test_tabs(suite):
    ui = suite.ui
    ui.tap("打开标签页")
    ui.wait_text("标签页")
    ui.tap("发现")
    ui.wait_text("当前标签：2")
    ui.tap("我的")
    ui.wait_text("当前标签：3")
    ui.tap("返回首页")
    ui.wait_text("AI 飞测试 App")


@test("表单输入与开关")
def test_form(suite):
    ui = suite.ui
    ui.tap("打开表单页")
    ui.wait_text("表单页")
    ui.tap_class("EditText")
    ui.input("Alice")
    ui.wait_text("Alice")
    edit_texts = [node for node in ui.dump() if "EditText" in node.class_name]
    if len(edit_texts) < 2:
        raise AssertionError("表单输入框不足两个")
    x, y = edit_texts[1].center
    suite.adb.shell(f"input tap {x} {y}")
    ui.input("hello")
    ui.wait_text("hello")
    ui.tap("同意测试条款")
    ui.tap("提交表单")
    ui.wait_text("提交成功")


@test("上传页与假上传")
def test_upload(suite):
    ui = suite.ui
    ui.tap("打开上传页")
    ui.wait_text("上传页")
    ui.tap("使用内置示例文件")
    ui.wait_text("已选择文件")
    ui.tap("开始上传")
    ui.wait_text("上传完成")


@test("输入检测页")
def test_input_probe(suite):
    ui = suite.ui
    ui.tap("打开输入检测")
    ui.wait_text("输入检测页")
    pad = ui.find_class("android.view.View")
    if pad is None:
        raise AssertionError("找不到触摸区域")
    x, y = pad.center
    suite.adb.shell(f"input tap {x} {y}")
    ui.wait_text("TOUCHSCREEN", timeout=4)
    probe = suite.adb.run("exec-out", "run-as", TEST_APP, "cat", "files/input_probe.jsonl")
    if "TOUCHSCREEN" not in probe:
        raise AssertionError("input_probe.jsonl 没有记录")


@test("控件、弹窗与系统动作")
def test_controls(suite):
    ui = suite.ui
    ui.tap("打开控件与弹窗")
    ui.wait_text("控件与弹窗")
    ui.tap("打开对话框")
    ui.wait_text("测试对话框")
    ui.tap("确定")
    ui.wait_text("对话框：确定")
    ui.tap("打开底部弹窗")
    ui.wait_text("弹窗选项一")
    ui.tap("弹窗选项一")
    ui.wait_text("底部弹窗：选项一")
    ui.tap("打开弹出菜单")
    ui.wait_text("弹出项二")
    ui.tap("弹出项二")
    ui.wait_text("弹出菜单：弹出项二")
    ui.tap("单选 B")
    ui.wait_text("单选：B")
    ui.tap("开关选项")
    ui.wait_text("开关：开")
    ui.tap("复制到剪贴板")
    ui.wait_text("已复制")
    ui.tap("读取剪贴板")
    ui.wait_text("AI Fei clipboard text")
    ui.tap("发送通知")
    ui.wait_text("已发送通知", timeout=5)
    notifications = suite.adb.shell_text("dumpsys notification --noredact")
    if "AI 飞测试通知" not in notifications:
        raise AssertionError("通知栏没有测试通知")
    ui.tap("选择日期")
    cancel = ui.any_text(["取消", "Cancel"], timeout=4)
    if cancel is not None:
        x, y = cancel.center
        suite.adb.shell(f"input tap {x} {y}")
    else:
        ui.back()
    ui.wait_text("控件与弹窗")
    ui.tap("选择时间")
    cancel = ui.any_text(["取消", "Cancel"], timeout=4)
    if cancel is not None:
        x, y = cancel.center
        suite.adb.shell(f"input tap {x} {y}")
    else:
        ui.back()
    ui.wait_text("控件与弹窗")


@test("高级列表搜索、多选、长按与滑动删除")
def test_advanced_list(suite):
    ui = suite.ui
    ui.tap("打开高级列表")
    ui.wait_text("高级列表")
    ui.tap_class("EditText")
    ui.input("05")
    ui.wait_text("条目 05")
    ui.tap("条目 05")
    ui.wait_text("1 项已选")
    ui.long_press("条目 05")
    ui.wait_text("标记已选")
    ui.tap("标记已选")
    ui.wait_text("项已选")
    ui.swipe_node("条目 05", -500, 0)
    ui.wait_text("已删除", timeout=4)


@test("网页加载、WebView 与网页弹窗")
def test_web(suite):
    ui = suite.ui
    ui.tap("打开网页页")
    ui.wait_text("网页页")
    ui.wait_text("网页已加载", timeout=8)
    ui.tap("打开网页弹窗", contains=True, timeout=3)
    message = "这是网页 JS 弹窗"
    ui.wait_text(message, timeout=4, contains=False)
    confirm = ui.any_text(["确定", "OK"], timeout=4)
    if confirm is None:
        raise AssertionError("找不到网页弹窗确认按钮")
    ui.tap_node(confirm)
    ui.wait_text("网页页", timeout=4, contains=False)
    ui.wait_text(f"网页弹窗：{message}", timeout=4, contains=False)
    if ui.find(message) is not None:
        raise AssertionError("网页弹窗确认后仍然可见")


def play_then_pause(ui, play_label, pause_label):
    play = ui.wait_text(play_label, contains=False)
    pause = ui.wait_text(pause_label, contains=False)
    # 先定位两个按键，避免在短媒体播放期间等待多次控件树。
    ui.tap_node(play)
    time.sleep(0.4)
    ui.tap_node(pause)


def wait_media_status(ui, expected, failure, timeout):
    status = ui.any_text([failure, expected], timeout=timeout)
    if status is None:
        raise AssertionError(f"等待「{expected}」超时")
    if status.label == failure:
        raise AssertionError(failure)


@test("视频、音频与横向画廊")
def test_media(suite):
    ui = suite.ui
    ui.tap("打开媒体页")
    ui.wait_text("媒体页")
    wait_media_status(ui, "视频已就绪", "视频播放失败", timeout=6)
    ui.tap("播放")
    wait_media_status(ui, "视频播放完成", "视频播放失败", timeout=8)
    play_then_pause(ui, "播放", "暂停")
    ui.wait_text("视频已暂停", contains=False)

    ui.tap_node(ui.scroll_to("播放音频"))
    ui.scroll_to("媒体页", down=False)
    wait_media_status(ui, "音频播放完成", "音频播放失败", timeout=8)
    ui.scroll_to("播放音频")
    play_then_pause(ui, "播放音频", "暂停音频")
    ui.scroll_to("媒体页", down=False)
    ui.wait_text("音频已暂停", contains=False)
    ui.tap_node(ui.scroll_to("停止音频"))
    ui.scroll_to("媒体页", down=False)
    ui.wait_text("音频已停止", contains=False)

    gallery = ui.scroll_to("画廊第 1 页")
    left, _, right, _ = gallery.bounds
    _, y = gallery.center
    inset = (right - left) // 8
    suite.adb.shell(f"input swipe {right - inset} {y} {left + inset} {y} 300")
    ui.wait_text("画廊第 2 页", contains=False)


@test("画板绘制、撤销与清空")
def test_canvas(suite):
    ui = suite.ui
    ui.tap("打开画板与手势")
    ui.wait_text("画板与手势")
    canvas = ui.find("画板", contains=True, timeout=2) or ui.find_class("TestCanvasView")
    if canvas is None:
        raise AssertionError("找不到画板")
    x1, y1, x2, y2 = canvas.bounds
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    suite.adb.shell(f"input swipe {cx - 150} {cy} {cx + 150} {cy} 400")
    ui.wait_text("画线")
    ui.tap("撤销")
    ui.wait_text("已撤销")
    ui.tap("清空")
    ui.wait_text("画板已清空")


@test("深链打开页面")
def test_deep_link(suite):
    ui = suite.ui
    suite.adb.shell("am start -a android.intent.action.VIEW -d aifei-test://tabs")
    ui.wait_text("标签页", timeout=5)
    suite.adb.back()
    time.sleep(0.5)
    suite.adb.shell("am start -a android.intent.action.VIEW -d aifei-test://canvas")
    ui.wait_text("画板与手势", timeout=5)


def main():
    parser = argparse.ArgumentParser(description="测试 App 常见能力回归")
    parser.add_argument("--only", help="只跑名称包含该字符串的测试")
    args = parser.parse_args()
    cases = [(name, function) for name, function in TESTS if args.only is None or args.only in name]
    if not cases:
        parser.error("没有已注册的测试" if args.only is None else f"--only {args.only!r} 未匹配任何测试")

    adb = Adb()
    adb.require_device()
    adb.shell("pm grant com.aifei.testapp android.permission.POST_NOTIFICATIONS", check=False)
    suite = Suite(adb)
    try:
        failures = suite.run(cases)
    finally:
        try:
            adb.ensure_accessibility()
        except Exception:
            pass
        adb.shell("am force-stop com.aifei.testapp", check=False)
    count = len(cases)
    failed = len(failures)
    print(f"\n选中 {count} 项，执行 {count} 项，通过 {count - failed} 项，失败 {failed} 项")
    if failed:
        sys.exit(1)
    print("全部通过")


if __name__ == "__main__":
    main()
