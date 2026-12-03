import pytest

from chinese_input import (
    ChineseInputError,
    ChineseInputRouter,
    is_ascii_text,
    split_text_segments,
)


def test_is_ascii_text():
    assert is_ascii_text("hello 123!")
    assert not is_ascii_text("你好")
    assert not is_ascii_text("hello，world")


def test_split_text_segments_mixed_chinese_and_punctuation():
    segments = split_text_segments("abc，你好世界123！")
    assert [(seg.kind, seg.text) for seg in segments] == [
        ("ascii", "abc"),
        ("non_ascii", "，你好世界"),
        ("ascii", "123"),
        ("non_ascii", "！"),
    ]


def test_router_uses_fast_ascii_path_for_pure_ascii():
    sent_ascii = []
    sent_keys = []
    router = ChineseInputRouter(
        ascii_sender=sent_ascii.append,
        key_sender=sent_keys.append,
    )
    route = router.dispatch("hello world 42")
    assert route == "ascii_fast"
    assert sent_ascii == ["hello world 42"]
    assert sent_keys == []


def test_router_splits_and_dispatches_chinese_and_punctuation_via_ime_pinyin():
    sent_ascii = []
    sent_keys = []
    router = ChineseInputRouter(
        ascii_sender=sent_ascii.append,
        key_sender=sent_keys.append,
        strategy="ime_pinyin",
    )
    route = router.dispatch("hi，测试！")
    assert route == "ime_pinyin"
    # "hi" -> ascii "hi"; "，" -> ascii ","; "测试" -> pinyin + space; "！" -> ascii "!"
    assert "hi" in sent_ascii
    assert "," in sent_ascii
    assert "ce" in sent_ascii
    assert "shi" in sent_ascii
    assert "!" in sent_ascii
    assert "space" in sent_keys


def test_router_supports_custom_ime_sender_for_non_ascii():
    sent_ascii = []
    sent_ime = []
    router = ChineseInputRouter(
        ascii_sender=sent_ascii.append,
        ime_sender=sent_ime.append,
        strategy="auto",
    )
    route = router.dispatch("A1中文B2")
    assert route == "segmented_ime"
    assert sent_ascii == ["A1", "B2"]
    assert sent_ime == ["中文"]


def test_router_testapp_broadcast_for_testapp_package():
    sent_testapp = []
    sent_ascii = []
    router = ChineseInputRouter(
        ascii_sender=sent_ascii.append,
        testapp_sender=sent_testapp.append,
        strategy="auto",
    )
    route = router.dispatch("你好，测试", package="com.aifei.testapp")
    assert route == "testapp_broadcast"
    assert sent_testapp == ["你好，测试"]
    assert sent_ascii == []


def test_router_rejects_newline():
    router = ChineseInputRouter(ascii_sender=lambda _: None)
    with pytest.raises(ChineseInputError):
        router.dispatch("line1\nline2")


def test_router_keyboardless_testapp_broadcast_routes_ascii_without_hid_keyboard():
    sent_testapp = []
    router = ChineseInputRouter(
        ascii_sender=None,
        key_sender=None,
        testapp_sender=sent_testapp.append,
        strategy="testapp_broadcast",
    )

    assert router.dispatch("Hello 42!", package="com.aifei.testapp") == "testapp_broadcast"
    assert router.dispatch("你好，纯鼠标", package="com.aifei.testapp") == "testapp_broadcast"
    assert sent_testapp == ["Hello 42!", "你好，纯鼠标"]


def test_router_keyboardless_auto_rejects_when_no_non_keyboard_sink_available():
    router = ChineseInputRouter(
        ascii_sender=None,
        key_sender=None,
        testapp_sender=None,
        strategy="auto",
    )
    with pytest.raises(ChineseInputError, match="键盘"):
        router.dispatch("hello", package="com.aifei.testapp")


def test_router_segmented_ime_aborts_atomically_when_ascii_sender_missing():
    sent_ime = []
    router = ChineseInputRouter(
        ascii_sender=None,
        ime_sender=sent_ime.append,
        strategy="auto",
    )
    with pytest.raises(ChineseInputError, match="键盘"):
        router.dispatch("中文abc")
    assert sent_ime == []


def test_lookup_pinyin_prefers_pypinyin_over_builtin_map(monkeypatch):
    import sys
    from types import SimpleNamespace

    from chinese_input import COMMON_PINYIN_MAP, lookup_pinyin

    assert "测" in COMMON_PINYIN_MAP
    calls = []

    def fake_lazy_pinyin(char, style=None):
        calls.append((char, style))
        return ["liboverride"] if char == "测" else [char]

    fake_pypinyin = SimpleNamespace(
        Style=SimpleNamespace(NORMAL="normal"),
        lazy_pinyin=fake_lazy_pinyin,
    )
    monkeypatch.setitem(sys.modules, "pypinyin", fake_pypinyin)
    assert lookup_pinyin("测") == "liboverride"
    assert calls == [("测", "normal")]
    # When pypinyin is installed and returns non-ASCII for a char, do not silently fall back to COMMON_PINYIN_MAP
    assert lookup_pinyin("试") is None

    sent_ascii = []
    sent_keys = []
    router = ChineseInputRouter(
        ascii_sender=sent_ascii.append,
        key_sender=sent_keys.append,
        strategy="ime_pinyin",
    )
    assert router.dispatch("测") == "ime_pinyin"
    assert sent_ascii == ["liboverride"]
    assert sent_keys == ["space"]


def test_lookup_pinyin_falls_back_to_builtin_map_only_when_pypinyin_unavailable(monkeypatch):
    import builtins
    import sys

    from chinese_input import lookup_pinyin

    monkeypatch.delitem(sys.modules, "pypinyin", raising=False)
    real_import = builtins.__import__

    def fail_pypinyin(name, *args, **kwargs):
        if name == "pypinyin":
            raise ImportError("no pypinyin")
        return real_import(name, *args, **kwargs)

    monkeypatch.setattr(builtins, "__import__", fail_pypinyin)
    assert lookup_pinyin("测") == "ce"
    assert lookup_pinyin("龘") is None
