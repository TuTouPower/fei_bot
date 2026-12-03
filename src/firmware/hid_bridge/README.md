# AI Fei ESP32-S3 firmware

One ESP32-S3-DevKitC-1 N16R8 provides USB absolute pointer, Bluetooth direct absolute touchscreen (`ble_abs`) with zero-re-pair relative mouse fallback (`ble_rel`), Android Home/Back consumer keys, and microphone capture. Default unified builds (`ENABLE_KEYBOARD=0`, `ENABLE_BLE_TOUCH=1`) omit the USB and BLE keyboard descriptors and advertise `BLE_APPEARANCE_HID_MOUSE` (`0x03C2`) so Android keeps the on-screen soft keyboard available while the device stays connected. Pair the phone with `AI Fei Bluetooth HID` (remove any prior bond first when upgrading from an older HID descriptor so Android refreshes the cached GATT HID report map). The same encrypted BLE connection carries numbered input commands and private voice notifications. Android retains its usual microphone, media and call audio routing.

## Wiring and power

|N16R8 GPIO|Connection|
|---|---|
|4|INMP441 SCK|
|5|INMP441 WS|
|6|INMP441 SD|
|7|Push-to-talk button to GND, internal pull-up|

Power the INMP441 from 3.3 V and connect GND and L/R to GND. Leave GPIO 26–32 reserved for flash/PSRAM. Use the board's native USB port for USB HID, or power the board independently for Bluetooth.

## Build and flash

Install `arduino-cli` and `esp32:esp32@4.0.0`. Set a user-supplied `HID_TOKEN` in the ignored `secrets.h` next to the sketch and use the same token on the phone. The Wi-Fi fields may be omitted. A credential-free build can verify the offline toolchain and packages its models, with authenticated input unavailable until a token is supplied at build time.

```bash
./src/firmware/build.sh --download-models
./src/firmware/build.sh
```

The first command downloads and checksums 13 brand-free [Espressif WakeNet9 models](https://github.com/espressif/esp-sr/tree/bb552f1a559396a17681299cb3e199a0f1a4520a/model/wakenet_model). Subsequent builds use the verified cache under `build/wake_models` and can run offline. `build/unified/hid_bridge.ino.merged.bin` uses the custom 16 MiB `partitions.csv` layout and places the model image at flash offset `0x9F0000` (6 MiB capacity).

> Note: `arduino-cli upload` with `PartitionScheme=custom` does not flash `srmodels.bin`. Flash with `esptool` so both the firmware and the `0x9F0000` model partition are written. Back up the flash before changing the partition layout.

For a fresh board (writes bootloader, partition table, app, and models in one image; overwrites NVS):

```bash
esptool --chip esp32s3 --port <serial-port> --baud 460800 \
  write-flash -z --flash-mode dio --flash-freq 80m --flash-size 16MB \
  0x0 src/firmware/hid_bridge/build/unified/hid_bridge.ino.merged.bin
```

To preserve existing NVS pairing data at `0x9000` (when updating a board that already has `nvs` at `0x9000` size `0x5000`), write the segments individually:

```bash
esptool --chip esp32s3 --port <serial-port> --baud 460800 \
  write-flash -z --flash-mode dio --flash-freq 80m --flash-size 16MB \
  0x0 src/firmware/hid_bridge/build/unified/hid_bridge.ino.bootloader.bin \
  0x8000 src/firmware/hid_bridge/build/unified/hid_bridge.ino.partitions.bin \
  0x10000 src/firmware/hid_bridge/build/unified/hid_bridge.ino.bin \
  0x9F0000 src/firmware/hid_bridge/build/unified/srmodels.bin
```

Use `ENABLE_WIFI_DEBUG=1` to enable the Mac's trusted-LAN TCP channel. Set the local Wi-Fi and port fields when enabling it. Pass `ENABLE_KEYBOARD=1` only when building an optional keyboard-enabled test image. For the Mac client's single-mode HID builds, use `DUAL_MODE=0 ENABLE_WIFI_DEBUG=1` and optionally `USE_ABS_MOUSE=0` or `USE_BLE_HID=1`.

## BLE control and voice

- The numbered control service UUID is `a1fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01`. Subscribe to control replies, then send `hello <HID_TOKEN>` on the encrypted connection. `status.mode` reports `usb_abs` with native USB mounted and ready, `ble_abs` when the phone subscribes to the enabled touchscreen report, or `ble_rel` when the phone skips that subscription or the controller selects `ble_mode rel`; `status.ble_abs` reports whether the firmware supports BLE absolute touch (`true` in default unified builds), and `status.keyboard` reports `false` in the default non-keyboard build (`type` and `key` immediately reply `err keyboard disabled`). Re-authentication, a 10-second idle control session, USB/BLE mode switching, or BLE disconnection releases all held touch/mouse/consumer inputs. During an active GATT gesture, an authenticated `reset` interrupts the gesture and cancels queued motion. Relative mouse reports and consumer keys can arm without a touchscreen subscription. A host that sees `status.path_guard=true` can send `in_mode PATH POINTER_COMMAND` over GATT to require the selected path for each step. A mismatch returns `err pointer path changed` without dispatching the command.
- Send `<id> wake_list` for `<id> ok {"active":"nihaoxiaozhi","words":["nihaoxiaozhi","sophia","hiandy","hijason","hijoy","hitelly","hijolly","xiaoyutongxue","haixiaoou","haixiaoxiang","haixiaowu","hixiaoxing","himiaomiao"]}` when all models are flashed. The IDs map to 你好小智, Sophia, Hi Andy, Hi Jason, Hi Joy, Hi Telly, Hi Jolly, 小宇同学, 嗨小欧, 嗨小象, Hi 小巫, Hi 小星 and Hi 喵喵. An empty model partition yields `active: null` and an empty list. Push-to-talk remains available.
- Send `<id> wake_set <word-id>` to select a model. An `ok` reply confirms it was loaded and saved in NVS. Unknown or missing IDs, loading errors and storage failures preserve the active choice. After power loss the firmware loads the last saved choice.
- Discover voice service `e6e2f001-5c8a-4a0e-9a3d-2f1b0c7d8e11`. Subscribe to the `e6e2f002` audio characteristic and negotiate ATT MTU of at least 143 bytes. Frames start with `AF`, version 1, flags, little-endian sequence and payload length. Flags 1 and 2 mark start and end. Each data frame (flag 0) contains one independently decodable high-nibble-first IMA ADPCM block at 16 kHz mono.
- Write byte `m` to the `e6e2f003` voice control characteristic before phone playback, then byte `u` to resume, or byte `l` to unmute and open a one-shot 6-second wake-free follow-up capture window (used after `ask_user` prompts). Muting ends any active recording and suspends wake and push-to-talk for up to 15 seconds. BLE disconnection discards the current utterance.

## Protocol

TCP port from `HID_PORT` (default `7203`). One client at a time. The first line is:

```
hello <HID_TOKEN>
```

then numbered commands. The channel is plain TCP with a token handshake, not TLS; use it only on a trusted LAN. A production setup should add TLS or an encrypted link.

```
<id> <command>
```

Replies are `<id> ok` / `<id> err <reason>`. A `status {...}` JSON line is sent roughly once per second.

A request line (`<id> <command>`, excluding the newline) is limited to 512 bytes, request ID included. An oversized line is discarded as a whole and answered with `<id> err line too long`; no HID action runs. If no request ID can be parsed from the oversized line, the reply is the bare `err line too long`. The Mac client enforces the same limit before sending.

Numeric arguments must be complete: missing, non-numeric, extra, or out-of-range values return `err usage: ...` and produce no HID report. Ranges: absolute coordinates 0–32767; `move`/`flick` ±656 with step 1–40; `scroll` ±127; `hold` 100–5000 ms; `swipe` 100–2000 ms; `press_for` 1–60000 ms. `type` takes the rest of the line verbatim, so leading, trailing, and repeated spaces are typed as sent. `swipe` holds the left button for the requested duration (100–2000 ms) measured from press to release, including zero-distance swipes, and finishes exactly at the target coordinate. The report count is capped so each report keeps at least 2 ms of headroom, which keeps the gesture duration accurate even when the USB HID send itself takes about 1 ms.

Commands:

|Command|Meaning|
|---|---|
|`ping`|health check|
|`reset`|release all touch/mouse/keyboard/consumer inputs|
|`ble_mode abs\|rel`|switch active BLE pointer mode between `ble_abs` (direct touchscreen) and `ble_rel` (relative mouse fallback), releasing held inputs first|
|`status`|status JSON (`mode`, `usb`, `ble`, `ble_abs`, `keyboard`)|
|`result ID`|repeat one of the last 8 replies|
|`home`|move pointer to the top-left corner|
|`abs X Y`|absolute position, 0–32767 (USB hover or current BLE touch position)|
|`tap X Y`|move, wait 60 ms, left click (absolute build)|
|`swipe X1 Y1 X2 Y2 [duration]`|press, glide, release (absolute build)|
|`hold X Y [ms]`|press and hold at a point, auto-release (absolute build)|
|`move DX DY [step]`|relative move|
|`flick DX DY [step]`|press, relative move, release|
|`press` / `release` / `click`|mouse buttons. BLE coordinate gestures use `tap`, `hold` and `swipe`|
|`press_for MS`|hold left button, auto-release after 1–60000 ms|
|`scroll V H`|wheel; see the support matrix below|
|`type TEXT`|type ASCII one byte at a time, 4 s budget (only when `ENABLE_KEYBOARD=1`; default build returns `err keyboard disabled`)|
|`key COMBO`|e.g. `enter`, `esc`, `ctrl+a` (only when `ENABLE_KEYBOARD=1`; default build returns `err keyboard disabled`)|
|`homescreen` / `back`|Android Home / Back via Consumer Control|

Scroll support by build:

|Build|Vertical (`V`)|Horizontal (`H`)|
|---|---|---|
|absolute (default)|yes|no; returns `err scroll horizontal unsupported in absolute mode`|
|relative (`USE_ABS_MOUSE=0`)|yes|yes|
|dual-mode BLE (`ble_abs` / `ble_rel`)|yes|yes|

A request that includes an unsupported component fails without sending a partial wheel report, so a mixed `scroll V H` never silently drops `H`.

Relative `move`/`flick` run under a 1500 ms budget (8 ms per report). A request whose estimate exceeds it is rejected before any report with `err move exceeds budget` / `err flick exceeds budget`; if the budget is exceeded while moving, the remaining reports stop and the command returns `err move exceeds budget` / `err flick exceeds budget`. If the TCP link drops mid-move, movement stops, the command returns `err disconnected`, and `releaseAll()` releases any held button/key so the next session starts clean.

A relative build (USB or Bluetooth) omits `tap`/`hold`/`swipe`; those commands reply `err unknown command`. When `status.mode` reports `rel`, `scripts/hid_client.py` (`tap`/`hold`/`swipe`) and the Mac orchestrator (`tests/e2e/e2e_agent.py`) automatically translate normalized target coordinates into bounded relative `move` steps (`RelativePointer`) followed by `click` or `press`/`release`, while rejecting unknown or missing modes. Manual `move` is available in every build. `scroll` is vertical-only in the absolute build.

Safety behavior: `reset` releases everything; a lost TCP client releases everything; `press_for` cannot leave the button held; `type` keeps feeding the 8-second watchdog; only idempotent commands should be retried after a lost reply.

The bridge keeps the active controller while a separate connection authenticates. A candidate has up to 3 seconds to authenticate. A successful handover releases all inputs before acknowledging the new controller. Losing the active TCP connection or Wi-Fi also releases all inputs. If USB is temporarily unavailable, the bridge defers release until USB is ready and rejects handover with `err usb release pending` until then.

## Mac client

Add the bridge to `src/local.properties` (ignored by git):

```properties
hid.host=192.168.1.50
hid.port=7203
hid.token=THE_SAME_TOKEN
```

Then:

```bash
python3 scripts/hid_client.py ping
python3 scripts/hid_client.py tap 500 500
python3 scripts/hid_client.py swipe 500 800 500 300
python3 scripts/hid_client.py type hello
python3 scripts/hid_client.py homescreen
```

Coordinates are normalized 0–1000. The client converts them to 0–32767. Use `python3 scripts/hid_client.py raw "..."` for untouched board commands, for example `python3 scripts/hid_client.py raw "hold 500 500 650"`. The body is sent exactly once without being parsed as another subcommand.

For a Bluetooth or USB relative mouse, move the cursor, then click:

```bash
python3 scripts/hid_client.py move 40 -20
python3 scripts/hid_client.py click
python3 scripts/hid_client.py scroll -3 0
```

`type` is ASCII-only here. The Bluetooth keyboard leaves time between characters for Android input methods, so split longer text into short `type` commands to stay within the 4 s budget. Chinese text still needs an Android input method; the test app uses its own text injection for E2E.
