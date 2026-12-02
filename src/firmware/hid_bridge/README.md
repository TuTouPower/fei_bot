# AI Fei HID bridge

ESP32-S3 firmware that acts as the Android phone's USB or Bluetooth mouse and keyboard. The Mac sends commands over Wi-Fi TCP; the board executes HID input and reports status.

## Hardware

- ESP32-S3 board with native USB and PSRAM. The test target is `ESP32-S3-DevKitC-1 N16R8`.
- Use the board's native USB port for the phone; the UART port can stay for serial logs.
- For USB HID, the phone powers the board over USB. For Bluetooth HID, power the board separately and pair the phone to `AI Fei Bluetooth HID` in Android settings. Wi-Fi must be a 2.4 GHz network both the Mac and the board can reach.

## Configure and build

```bash
cp src/firmware/hid_bridge/secrets.example.h src/firmware/hid_bridge/secrets.h
# edit WIFI_SSID, WIFI_PASS, HID_TOKEN, HID_PORT
./src/firmware/build.sh
```

`FQBN` can be overridden, for example:

```bash
FQBN="esp32:esp32:esp32s3:USBMode=default,CDCOnBoot=cdc,FlashSize=16M,PSRAM=opi,PartitionScheme=app3M_fat9M_16MB" ./src/firmware/build.sh
```

The exact partition option depends on the installed ESP32 core. If the board is 8 MB flash, use that core's 8 MB option instead. Verify the FQBN and read the serial output on first boot.

The default is a USB absolute mouse build. Use `USE_ABS_MOUSE=0 ./src/firmware/build.sh` for a USB relative mouse or `USE_BLE_HID=1 ./src/firmware/build.sh` for a Bluetooth relative mouse. On a board connected to the Mac through its UART port, use `CDCOnBoot=default` in `FQBN` to route diagnostic output there.

`./src/firmware/build.sh` builds a single dual-mode firmware by default (`DUAL_MODE=1`): USB absolute HID and BLE relative HID are both enabled, and the active path is chosen at runtime from the OTG mount state. `status.mode` reports `usb_abs` when USB is mounted and ready, otherwise `ble_rel`. Absolute commands (`abs` / `tap` / `swipe` / `hold`) are rejected with `err absolute commands require usb` on the relative path; relative moves, buttons, keyboard and Consumer Control work on both paths. The legacy single-mode builds remain available with `DUAL_MODE=0` (optionally with `USE_ABS_MOUSE=0` or `USE_BLE_HID=1`) for the Mac debug orchestrator, which still expects `mode: abs` / `mode: rel`.

The dual-mode firmware also exposes a private BLE GATT control service (UUID `a1fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01`) alongside the Wi-Fi TCP channel. Its control characteristic accepts the same `<id> <command>` frames and returns the same replies; the status characteristic notifies the same JSON. Every session starts with `hello <HID_TOKEN>` on an encrypted link. Frames over 512 bytes, bad request IDs and invalid arguments are rejected without producing a HID report. A new `hello`, BLE disconnection or a 10-second session timeout releases every held mouse button, keyboard key and media key. Device-side enumeration and USB/BLE hot-plug behaviour still need real hardware verification (tracked in `docs/pending/p033_t033_dual_mode_device_verify.md`).

The Bluetooth build reports `mode: rel` and `ble: ok` or `ble: unavailable`. Start with `move`, then use `click`, `press` / `release`, `flick` or `scroll`. The phone moves and displays a regular mouse cursor. The keyboard and Android Home / Back commands use the same Mac client. Disconnecting the phone causes input commands to return an error until it reconnects and the bridge sends neutral mouse, keyboard and consumer reports. `ping` and `status` remain available over Wi-Fi.

The bridge remembers the first bonded phone across restarts. An unfinished pairing times out, and other phones cannot receive HID input after the bridge has an owner. Reassigning the bridge requires clearing its saved Bluetooth bond and owner settings.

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
|`reset`|release all mouse/keyboard/consumer keys|
|`status`|status JSON|
|`result ID`|repeat one of the last 8 replies|
|`home`|move pointer to the top-left corner|
|`abs X Y`|absolute position, 0–32767 (absolute build)|
|`tap X Y`|move, wait 60 ms, left click (absolute build)|
|`swipe X1 Y1 X2 Y2 [duration]`|press, glide, release (absolute build)|
|`hold X Y [ms]`|press and hold at a point, auto-release (absolute build)|
|`move DX DY [step]`|relative move|
|`flick DX DY [step]`|press, relative move, release|
|`press` / `release` / `click`|mouse buttons|
|`press_for MS`|hold left button, auto-release after 1–60000 ms|
|`scroll V H`|wheel; see the support matrix below|
|`type TEXT`|type ASCII one byte at a time, 4 s budget|
|`key COMBO`|e.g. `enter`, `esc`, `ctrl+a`|
|`homescreen` / `back`|Android Home / Back via Consumer Control|

Scroll support by build:

|Build|Vertical (`V`)|Horizontal (`H`)|
|---|---|---|
|absolute (default)|yes|no; returns `err scroll horizontal unsupported in absolute mode`|
|relative (`USE_ABS_MOUSE=0`)|yes|yes|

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
