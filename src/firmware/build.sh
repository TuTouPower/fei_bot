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

ENABLE_WIFI_DEBUG="${ENABLE_WIFI_DEBUG:-0}"
if [[ "$ENABLE_WIFI_DEBUG" != 0 && "$ENABLE_WIFI_DEBUG" != 1 ]]; then
  echo "ENABLE_WIFI_DEBUG 只能为 0 或 1。" >&2
  exit 2
fi
if [[ "$ENABLE_WIFI_DEBUG" == 1 && ! -f secrets.h ]]; then
  echo "Wi-Fi 调试需要填写本地 secrets.h。" >&2
  exit 1
fi

FQBN="${FQBN:-esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi,PartitionScheme=custom}"
output=build/unified
DEFS="-DENABLE_WIFI_DEBUG=$ENABLE_WIFI_DEBUG -DENABLE_VOICE=1"

arduino-cli compile -b "$FQBN" --build-property "compiler.cpp.extra_flags=$DEFS" \
  --output-dir "$output" .

python3 ../../../scripts/pack_wake_models.py --cache build/wake_models --build "$output" \
  ${download[@]+"${download[@]}"}
