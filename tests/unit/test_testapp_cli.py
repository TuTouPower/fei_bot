import sys
from unittest.mock import Mock

import pytest

import test_testapp as cli


def invoke(monkeypatch, *args):
    monkeypatch.setattr(sys, "argv", ["test_testapp.py", *args])
    try:
        cli.main()
    except SystemExit as error:
        return error.code
    return 0


@pytest.fixture
def fake_device(monkeypatch):
    create_adb = Mock()
    start_case = Mock()
    monkeypatch.setattr(cli, "Adb", create_adb)
    monkeypatch.setattr(cli.Suite, "start", start_case)
    return create_adb, start_case


def test_unmatched_filter_fails_before_device_setup(monkeypatch, capsys, fake_device):
    create_adb, start_case = fake_device
    case = Mock()
    monkeypatch.setattr(cli, "TESTS", [("标签页与左右滑动", case)])

    assert invoke(monkeypatch, "--only", "无此用例") == 2

    result = capsys.readouterr()
    assert "未匹配任何测试" in result.err
    assert "无此用例" in result.err
    assert "全部通过" not in result.out
    create_adb.assert_not_called()
    start_case.assert_not_called()
    case.assert_not_called()


def test_matching_filter_reports_single_pass(monkeypatch, capsys, fake_device):
    create_adb, start_case = fake_device
    selected, excluded = Mock(), Mock()
    monkeypatch.setattr(cli, "TESTS", [("首页", excluded), ("标签页与左右滑动", selected)])

    assert invoke(monkeypatch, "--only", "标签页") == 0

    assert "选中 1 项，执行 1 项，通过 1 项，失败 0 项" in capsys.readouterr().out
    create_adb.return_value.require_device.assert_called_once()
    start_case.assert_called_once()
    selected.assert_called_once()
    excluded.assert_not_called()


@pytest.mark.parametrize("args", [(), ("--only", "")])
def test_mixed_results_finish_all_cases_and_exit_nonzero(monkeypatch, capsys, fake_device, args):
    create_adb, start_case = fake_device
    failed = Mock(side_effect=AssertionError("控件缺失"))
    passed = Mock()
    monkeypatch.setattr(cli, "TESTS", [("第一个", failed), ("第二个", passed)])

    assert invoke(monkeypatch, *args) == 1

    output = capsys.readouterr().out
    assert "[FAIL] 第一个: 控件缺失" in output
    assert "[PASS] 第二个" in output
    assert "选中 2 项，执行 2 项，通过 1 项，失败 1 项" in output
    assert start_case.call_count == 2
    failed.assert_called_once()
    passed.assert_called_once()
    create_adb.return_value.ensure_accessibility.assert_called_once()


def test_startup_error_counts_as_executed_failure(monkeypatch, capsys, fake_device):
    _, start_case = fake_device
    start_case.side_effect = RuntimeError("无法打开测试 App")
    case = Mock()
    monkeypatch.setattr(cli, "TESTS", [("首页", case)])

    assert invoke(monkeypatch, "--only", "首页") == 1

    assert "选中 1 项，执行 1 项，通过 0 项，失败 1 项" in capsys.readouterr().out
    start_case.assert_called_once()
    case.assert_not_called()
