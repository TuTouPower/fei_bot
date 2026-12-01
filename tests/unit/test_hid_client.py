import pytest

from hid_client import BridgeError, HidBridge, axis


def test_axis_maps_normalized_edges():
    assert axis(0) == 0
    assert axis(1000) == 32767


def test_axis_rounds_midpoint():
    assert axis(500) == 16384


def test_axis_clamps_out_of_range():
    assert axis(-100) == 0
    assert axis(2000) == 32767


def test_axis_accepts_float():
    assert axis(250.0) == pytest.approx(8192, abs=1)


def test_type_text_rejects_non_ascii():
    bridge = HidBridge("127.0.0.1", 1, "token")
    with pytest.raises(BridgeError):
        bridge.type_text("你好")


def test_type_text_rejects_newline():
    bridge = HidBridge("127.0.0.1", 1, "token")
    with pytest.raises(BridgeError):
        bridge.type_text("a\nb")
