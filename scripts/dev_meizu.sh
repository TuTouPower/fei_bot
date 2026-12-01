#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
APK_PATH="$ROOT_DIR/src/app/build/outputs/apk/debug/app-debug.apk"

if ! adb get-state >/dev/null 2>&1; then
  echo "请通过 USB 或无线 ADB 连接一台已授权的安卓设备。"
  exit 1
fi

if [ ! -f "$APK_PATH" ]; then
  echo "请先运行 cd src && ./gradlew assembleDebug 构建 Debug APK。"
  exit 1
fi

if ! install_result=$(adb install -r "$APK_PATH" 2>&1); then
  echo "$install_result" >&2
  if [[ "$install_result" == *INSTALL_FAILED_USER_RESTRICTED* ]]; then
    echo "系统拒绝安装。请在手机上检查开发者选项的安装权限，并确认安装提示。" >&2
  fi
  exit 1
fi

echo "$install_result"
adb shell am start -n com.aifei.agent/.ui.MainActivity
