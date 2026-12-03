"""agent_runtime 的共享常量与异常基类。"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

APP = "com.aifei.agent"
MAIN_ACTIVITY = f"{APP}/.ui.MainActivity"
ACCESSIBILITY = f"{APP}/{APP}.service.AiFeiAccessibilityService"
ACCESSIBILITY_LABEL = "AI 飞画面采集"
TEST_APP = "com.aifei.testapp"
TEST_HOME = f"{TEST_APP}/.TestHomeActivity"

APP_ALIASES = {
    "测试App": [TEST_APP],
    "AI飞测试": [TEST_APP],
    "测试": [TEST_APP],
    "设置": ["com.android.settings"],
}

HIGH_RISK_KEYWORDS = ("支付", "转账", "密码", "删除")


class AgentRuntimeError(Exception):
    """运行时编排、配置或协议错误。"""


class StaleObservationError(AgentRuntimeError):
    """动作下发前的界面前台、锁屏或几何已与决策时不同。"""


SYSTEM_UI_PACKAGES = frozenset(
    {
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
    }
)

ALLOWED_PACKAGES = frozenset({TEST_APP}) | SYSTEM_UI_PACKAGES


def load_properties(root: Path = ROOT) -> dict[str, str]:
    """读取 src/local.properties 中的键值对（Mac 侧唯一属性解析实现）。"""
    values: dict[str, str] = {}
    path = root / "src" / "local.properties"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                key, value = line.split("=", 1)
                values[key.strip()] = value.strip()
    return values
