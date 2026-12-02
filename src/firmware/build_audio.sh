#!/usr/bin/env bash
# Offline build for the INMP441 + BLE audio firmware.
set -euo pipefail
cd "$(dirname "$0")/audio_bridge"

if ! command -v arduino-cli >/dev/null 2>&1; then
  echo "缺少 arduino-cli。先安装：brew install arduino-cli" >&2
  echo "再安装 ESP32 core：arduino-cli core install esp32:esp32@4.0.0" >&2
  exit 1
fi

FQBN="${FQBN:-esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB}"
arduino-cli compile -b "$FQBN" --output-dir build .
