from pathlib import Path
from xml.etree import ElementTree

ANDROID = "{http://schemas.android.com/apk/res/android}"
ROOT = Path(__file__).resolve().parents[2]
TESTAPP = ROOT / "src" / "testapp" / "src"

TEXT_ACTION = "com.aifei.testapp.action.SET_TEXT"
DUMP_ACTION = "com.aifei.testapp.action.DUMP_UI"


def manifest(source_set: str) -> ElementTree.Element:
    return ElementTree.parse(TESTAPP / source_set / "AndroidManifest.xml").getroot()


def receivers_by_action(source_set: str) -> dict[str, list[dict[str, str]]]:
    found: dict[str, list[dict[str, str]]] = {}
    for receiver in manifest(source_set).iter("receiver"):
        for action in receiver.iter("action"):
            found.setdefault(action.get(f"{ANDROID}name"), []).append(
                {
                    "name": receiver.get(f"{ANDROID}name", ""),
                    "exported": receiver.get(f"{ANDROID}exported", ""),
                }
            )
    return found


def test_release_variants_ship_no_broadcast_receivers() -> None:
    for source_set in ("main", "release"):
        path = TESTAPP / source_set / "AndroidManifest.xml"
        if not path.exists():
            continue
        assert not list(manifest(source_set).iter("receiver")), source_set


def test_debug_manifest_keeps_the_authorized_receivers() -> None:
    debug = manifest("debug")

    assert len(list(debug.iter("receiver"))) == 2
    by_action = receivers_by_action("debug")
    assert by_action[TEXT_ACTION] == [
        {"name": ".TestTextReceiver", "exported": "true"}
    ]
    assert by_action[DUMP_ACTION] == [
        {"name": ".TestUiDumpReceiver", "exported": "true"}
    ]
