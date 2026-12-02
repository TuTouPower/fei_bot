#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/hid_bridge"

if ! command -v arduino-cli >/dev/null 2>&1; then
  echo "缺少 arduino-cli。安装 arduino-cli 和 esp32:esp32@4.0.0。" >&2
  exit 1
fi

download=()
if [[ "${1:-}" == --download-models ]]; then
  download=(--download)
  shift
fi
if [[ $# != 0 ]]; then
  echo "Usage: $0 [--download-models]" >&2
  exit 2
fi

DUAL_MODE="${DUAL_MODE:-1}"
USE_BLE_HID="${USE_BLE_HID:-0}"
ENABLE_WIFI_DEBUG="${ENABLE_WIFI_DEBUG:-0}"
DEFAULT_ABS_MOUSE=1
if [[ "$USE_BLE_HID" == 1 ]]; then
  DUAL_MODE=0
  DEFAULT_ABS_MOUSE=0
fi
if [[ "$ENABLE_WIFI_DEBUG" == 1 && ! -f secrets.h ]]; then
  echo "Wi-Fi 调试需要填写本地 secrets.h。" >&2
  exit 1
fi

FQBN_BASE=esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi
if [[ "$DUAL_MODE" == 1 ]]; then
  ENABLE_VOICE=1
  ENABLE_KEYBOARD="${ENABLE_KEYBOARD:-0}"
  FQBN="${FQBN:-$FQBN_BASE,PartitionScheme=custom}"
  output=build/unified
else
  if [[ "$ENABLE_WIFI_DEBUG" != 1 || ${#download[@]} != 0 ]]; then
    echo "单模 HID 调试构建需要 ENABLE_WIFI_DEBUG=1。" >&2
    exit 2
  fi
  ENABLE_VOICE=0
  ENABLE_KEYBOARD="${ENABLE_KEYBOARD:-1}"
  FQBN="${FQBN:-$FQBN_BASE,PartitionScheme=app3M_fat9M_16MB}"
  output=build/hid_only
fi

DEFS="-DDUAL_MODE=$DUAL_MODE -DUSE_BLE_HID=$USE_BLE_HID -DUSE_ABS_MOUSE=${USE_ABS_MOUSE:-$DEFAULT_ABS_MOUSE}"
DEFS+=" -DENABLE_WIFI_DEBUG=$ENABLE_WIFI_DEBUG -DENABLE_VOICE=$ENABLE_VOICE -DENABLE_KEYBOARD=$ENABLE_KEYBOARD"
arduino-cli compile -b "$FQBN" --build-property "compiler.cpp.extra_flags=$DEFS" \
  --output-dir "$output" .

if [[ "$ENABLE_VOICE" == 1 ]]; then
  python3 ../../../scripts/pack_wake_models.py --cache build/wake_models --build "$output" \
    ${download[@]+"${download[@]}"}
fi
