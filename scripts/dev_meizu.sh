#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APK_PATH="$ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"

echo "1. 检查 ADB 连接的设备..."
adb devices -l

if ! adb get-state >/dev/null 2>&1; then
  echo "未检测到已授权的安卓设备：请在魅族 20 上打开「开发者选项 -> USB 调试」并点击信任此电脑。"
  exit 1
fi

echo "2. 建立端口转发（workbuddy :7864 与代理 :7890）..."
adb reverse tcp:7864 tcp:7864
adb reverse tcp:7890 tcp:7890

if [ ! -f "$APK_PATH" ]; then
  echo "未找到 APK，先编译 Debug 包..."
  JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home" \
  ANDROID_HOME="/opt/homebrew/share/android-commandlinetools" \
  "$ROOT_DIR/gradlew" -p "$ROOT_DIR" assembleDebug
fi

echo "3. 安装 Debug APK..."
adb install -r "$APK_PATH"

echo "4. 授予无障碍自愈与录音权限..."
adb shell pm grant com.aifei.agent android.permission.WRITE_SECURE_SETTINGS || true
adb shell pm grant com.aifei.agent android.permission.RECORD_AUDIO || true

echo "5. 启动 AI 飞助手..."
adb shell am start -n com.aifei.agent/.ui.MainActivity
echo "完成！请在手机上点击「开启无障碍」和「开启悬浮窗」。"
