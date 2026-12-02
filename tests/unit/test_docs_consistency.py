import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
README = ROOT / "README.md"
HANDOFF = ROOT / "docs" / "handoff.md"


def _read(path):
    return path.read_text(encoding="utf-8")


def _section(text, heading):
    start = text.index(heading)
    rest = text[start + len(heading):]
    end = rest.find("\n## ")
    return rest if end == -1 else rest[:end]


def _between(text, start_marker, end_marker):
    start = text.index(start_marker)
    end = text.index(end_marker, start)
    return text[start:end]


def _git(*args):
    return subprocess.run(
        ["git", "-C", str(ROOT), *args],
        capture_output=True,
        text=True,
        check=False,
    )


def _resolve_branch(name):
    for ref in (f"refs/heads/{name}", f"refs/remotes/origin/{name}"):
        if _git("rev-parse", "--verify", "--quiet", ref).returncode == 0:
            return ref
    return None


def test_readme_testapp_link_points_to_migrated_directory():
    text = _read(README)
    links = [
        target
        for target in re.findall(r"\[[^\]]*\]\(([^)]+)\)", text)
        if target.rstrip("/") == "src/testapp"
    ]

    assert links == ["src/testapp"]
    target = (README.parent / links[0]).resolve()
    assert target.is_dir()
    assert (target / "build.gradle.kts").is_file()


def test_handoff_records_traceable_branch_and_fixed_commit():
    text = _read(HANDOFF)
    branch = re.search(r"^- branch：`([^`]+)`", text, re.MULTILINE)
    commit = re.search(r"^- head_commit：`([0-9a-f]{40})`", text, re.MULTILINE)

    assert branch, "handoff 缺少 branch"
    assert commit, "handoff 缺少 40 位固定 head_commit"
    ref = _resolve_branch(branch.group(1))
    assert ref, f"handoff 分支 {branch.group(1)!r} 无法解析"
    assert _git("cat-file", "-e", f"{commit.group(1)}^{{commit}}").returncode == 0
    assert _git("merge-base", "--is-ancestor", commit.group(1), ref).returncode == 0


def test_readme_firmware_section_separates_offline_build_from_device_work():
    firmware = _section(_read(README), "## ESP32 HID 固件")

    assert "esp32:esp32@4.0.0" in firmware
    assert "brew install arduino-cli" in firmware
    assert "离线" in firmware
    assert "未烧录" in firmware
    assert "3.3" not in firmware
    assert "未编译" not in firmware
    assert "尚未在 N16R8 实机上编译" not in firmware


def test_handoff_distinguishes_delivered_work_from_pending_device_verification():
    text = _read(HANDOFF)
    done = _between(text, "已完成：", "未完成：")
    pending = _between(text, "未完成：", "陷阱：")

    assert "esp32:esp32@4.0.0" in done
    assert "离线" in done
    assert "agent_runtime.py" in done
    assert "未烧录" in pending
    assert "3.3" not in done + pending
    assert "未编译" not in pending
    assert "Mac 决策闭环仍是原型" not in pending
    assert "固件未编译" not in pending
