#!/usr/bin/env python3
import argparse
import json
import logging
import sys
from dataclasses import dataclass
from typing import Callable, Optional

logger = logging.getLogger(__name__)

TEST_APP_PACKAGE = "com.aifei.testapp"

CHINESE_PUNCTUATION_MAP = {
    "，": ",",
    "。": ".",
    "！": "!",
    "？": "?",
    "；": ";",
    "：": ":",
    "（": "(",
    "）": ")",
    "【": "[",
    "】": "]",
    "《": "<",
    "》": ">",
    "、": "\\",
    "“": '"',
    "”": '"',
    "‘": "'",
    "’": "'",
    "—": "-",
    "…": "...",
    "·": ".",
    "　": " ",
}

# 常用 UI / 测试汉字拼音映射（无第三方依赖时兜底）
COMMON_PINYIN_MAP = {
    "你": "ni",
    "好": "hao",
    "世": "shi",
    "界": "jie",
    "测": "ce",
    "试": "shi",
    "输": "shu",
    "入": "ru",
    "确": "que",
    "定": "ding",
    "认": "ren",
    "取": "qu",
    "消": "xiao",
    "返": "fan",
    "回": "hui",
    "首": "shou",
    "页": "ye",
    "列": "lie",
    "表": "biao",
    "单": "dan",
    "上": "shang",
    "传": "chuan",
    "相": "xiang",
    "机": "ji",
    "媒": "mei",
    "体": "ti",
    "画": "hua",
    "板": "ban",
    "设": "she",
    "置": "zhi",
    "打": "da",
    "开": "kai",
    "关": "guan",
    "闭": "bi",
    "保": "bao",
    "存": "cun",
    "发": "fa",
    "送": "song",
    "搜": "sou",
    "索": "suo",
    "登": "deng",
    "录": "lu",
    "名": "ming",
    "字": "zi",
    "文": "wen",
    "本": "ben",
    "中": "zhong",
    "英": "ying",
    "提": "ti",
    "交": "jiao",
    "完": "wan",
    "成": "cheng",
    "下": "xia",
    "一": "yi",
    "步": "bu",
    "点": "dian",
    "击": "ji",
    "滑": "hua",
    "动": "dong",
    "备": "bei",
    "注": "zhu",
    "号": "hao",
    "码": "ma",
    "手": "shou",
    "邮": "you",
    "箱": "xiang",
    "地": "di",
    "址": "zhi",
    "标": "biao",
    "题": "ti",
    "内": "nei",
    "容": "rong",
    "飞": "fei",
    "智": "zhi",
    "能": "neng",
    "助": "zhu",
    "是": "shi",
    "的": "de",
    "了": "le",
    "在": "zai",
    "和": "he",
    "与": "yu",
    "请": "qing",
    "选": "xuan",
    "择": "ze",
    "项": "xiang",
    "目": "mu",
    "新": "xin",
    "增": "zeng",
    "编": "bian",
    "辑": "ji",
    "查": "cha",
    "看": "kan",
    "详": "xiang",
    "情": "qing",
    "全": "quan",
    "空": "kong",
    "清": "qing",
    "除": "chu",
    "重": "chong",
    "复": "fu",
    "制": "zhi",
    "粘": "zhan",
    "贴": "tie",
}


class ChineseInputError(Exception):
    """中文/非 ASCII 输入路由或拆分失败。"""


@dataclass(frozen=True)
class TextSegment:
    """文本分段结果。"""

    kind: str  # "ascii" | "non_ascii"
    text: str


def is_ascii_text(text: str) -> bool:
    """判断文本是否全部由 ASCII 字符组成。"""
    return all(ord(char) <= 127 for char in text)


def split_text_segments(text: str) -> list[TextSegment]:
    """将混合文本按连续 ASCII 与非 ASCII 分段。"""
    if not text:
        return []
    segments: list[TextSegment] = []
    current_kind = "ascii" if ord(text[0]) <= 127 else "non_ascii"
    buffer = [text[0]]
    for char in text[1:]:
        kind = "ascii" if ord(char) <= 127 else "non_ascii"
        if kind == current_kind:
            buffer.append(char)
        else:
            segments.append(TextSegment(current_kind, "".join(buffer)))
            current_kind = kind
            buffer = [char]
    segments.append(TextSegment(current_kind, "".join(buffer)))
    return segments


def lookup_pinyin(char: str, custom_lookup: Optional[Callable[[str], Optional[str]]] = None) -> Optional[str]:
    """查询单个汉字的拼音（不含声调）。"""
    if custom_lookup is not None:
        result = custom_lookup(char)
        if result:
            return result
    if char in COMMON_PINYIN_MAP:
        return COMMON_PINYIN_MAP[char]
    try:
        from pypinyin import Style, lazy_pinyin  # type: ignore

        items = lazy_pinyin(char, style=Style.NORMAL)
        if items and items[0] and items[0].isascii():
            return items[0].lower()
    except ImportError:
        pass
    return None


class ChineseInputRouter:
    """按文本内容与目标环境选择 ASCII 直通、测试广播或分段 IME 输入策略。"""

    VALID_STRATEGIES = ("auto", "ascii_only", "ime_pinyin", "testapp_broadcast")

    def __init__(
        self,
        ascii_sender: Optional[Callable[[str], None]] = None,
        key_sender: Optional[Callable[[str], None]] = None,
        ime_sender: Optional[Callable[[str], None]] = None,
        testapp_sender: Optional[Callable[[str], None]] = None,
        strategy: str = "auto",
        pinyin_lookup: Optional[Callable[[str], Optional[str]]] = None,
        commit_key: str = "space",
    ):
        if strategy not in self.VALID_STRATEGIES:
            raise ValueError(f"不支持的中文输入策略: {strategy}")
        self.ascii_sender = ascii_sender
        self.key_sender = key_sender
        self.ime_sender = ime_sender
        self.testapp_sender = testapp_sender
        self.strategy = strategy
        self.pinyin_lookup = pinyin_lookup
        self.commit_key = commit_key

    def dispatch(self, text: str, package: Optional[str] = None) -> str:
        """按策略拆分并下发文本，返回实际使用的路由名称。"""
        if not text:
            return "empty"
        if "\n" in text or "\r" in text:
            raise ChineseInputError("输入文本不支持换行符")

        if self._should_use_testapp_broadcast(package):
            return self._dispatch_testapp(text)

        if is_ascii_text(text):
            return self._dispatch_ascii_fast(text)

        if self.strategy == "ascii_only":
            raise ChineseInputError("当前策略 ascii_only 不支持非 ASCII 文本")

        if self.strategy == "auto" and package == TEST_APP_PACKAGE and self.testapp_sender is not None:
            return self._dispatch_testapp(text)

        segments = split_text_segments(text)
        if self.strategy == "auto" and self.ime_sender is not None:
            return self._dispatch_segmented_ime(segments)

        if self.ascii_sender is None:
            raise ChineseInputError("纯鼠标模式下无外设键盘，且缺少免键盘文本输入通道")
        return self._dispatch_ime_pinyin(segments)

    def _should_use_testapp_broadcast(self, package: Optional[str]) -> bool:
        if self.strategy == "testapp_broadcast":
            return True
        return (
            self.strategy == "auto"
            and self.ascii_sender is None
            and package == TEST_APP_PACKAGE
            and self.testapp_sender is not None
        )

    def _dispatch_testapp(self, text: str) -> str:
        if self.testapp_sender is None:
            raise ChineseInputError("缺少 testapp_sender，无法使用 testapp_broadcast")
        self.testapp_sender(text)
        return "testapp_broadcast"

    def _dispatch_ascii_fast(self, text: str) -> str:
        if self.ascii_sender is None:
            raise ChineseInputError("纯鼠标模式下无外设键盘，无法发送 ASCII 键入指令")
        self.ascii_sender(text)
        return "ascii_fast"

    def _dispatch_segmented_ime(self, segments: list[TextSegment]) -> str:
        if self.ascii_sender is None and any(seg.kind == "ascii" for seg in segments):
            raise ChineseInputError("纯鼠标模式下无外设键盘，无法发送分段 ASCII 指令")
        for seg in segments:
            if seg.kind == "ascii":
                assert self.ascii_sender is not None
                self.ascii_sender(seg.text)
            else:
                assert self.ime_sender is not None
                self.ime_sender(seg.text)
        return "segmented_ime"

    def _dispatch_ime_pinyin(self, segments: list[TextSegment]) -> str:
        for seg in segments:
            if seg.kind == "ascii":
                self.ascii_sender(seg.text)
                continue
            for char in seg.text:
                if char in CHINESE_PUNCTUATION_MAP:
                    self.ascii_sender(CHINESE_PUNCTUATION_MAP[char])
                    continue
                pinyin = lookup_pinyin(char, self.pinyin_lookup)
                if not pinyin:
                    raise ChineseInputError(f"无法将字符 {char!r} 映射为拼音")
                self.ascii_sender(pinyin)
                if self.key_sender is not None:
                    self.key_sender(self.commit_key)
                else:
                    logger.debug("未配置 key_sender，跳过候选词上屏按键 %s", self.commit_key)
        return "ime_pinyin"


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="中文/非 ASCII 文本拆分与输入策略检查工具")
    parser.add_argument("--text", required=True, help="待检查的输入文本")
    parser.add_argument("--strategy", default="auto", choices=ChineseInputRouter.VALID_STRATEGIES)
    parser.add_argument("--package", default=None, help="当前前台包名")
    return parser


def main() -> None:
    args = build_parser().parse_args()
    events: list[tuple[str, str]] = []
    router = ChineseInputRouter(
        ascii_sender=lambda v: events.append(("ascii", v)),
        key_sender=lambda k: events.append(("key", k)),
        testapp_sender=(
            (lambda v: events.append(("testapp_broadcast", v)))
            if args.package == TEST_APP_PACKAGE
            else None
        ),
        strategy=args.strategy,
    )
    try:
        route = router.dispatch(args.text, package=args.package)
    except ChineseInputError as error:
        sys.exit(str(error))
    print(
        json.dumps(
            {
                "route": route,
                "segments": [{"kind": s.kind, "text": s.text} for s in split_text_segments(args.text)],
                "events": [{"type": kind, "value": val} for kind, val in events],
            },
            ensure_ascii=False,
            indent=2,
        )
    )


if __name__ == "__main__":
    main()
