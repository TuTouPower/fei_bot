#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/hid_bridge"

if ! command -v arduino-cli >/dev/null 2>&1; then
  echo "缺少 arduino-cli。先安装：brew install arduino-cli" >&2
  echo "再安装 ESP32 core：arduino-cli core install esp32:esp32@4.0.0" >&2
  exit 1
fi
if [[ ! -f secrets.h ]]; then
  echo "缺少 secrets.h。先执行：cp secrets.example.h secrets.h 并填写 Wi-Fi 与 token。" >&2
  exit 1
fi

FQBN="${FQBN:-esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB}"
DUAL_MODE="${DUAL_MODE:-1}"
USE_BLE_HID="${USE_BLE_HID:-0}"
DEFAULT_ABS_MOUSE=1
if [[ "$USE_BLE_HID" == 1 ]]; then
  DUAL_MODE=0
  DEFAULT_ABS_MOUSE=0
fi
DEFS="-DDUAL_MODE=$DUAL_MODE -DUSE_BLE_HID=$USE_BLE_HID -DUSE_ABS_MOUSE=${USE_ABS_MOUSE:-$DEFAULT_ABS_MOUSE}"
arduino-cli compile \
  -b "$FQBN" \
  --build-property "compiler.cpp.extra_flags=$DEFS" \
  --output-dir build \
  .
