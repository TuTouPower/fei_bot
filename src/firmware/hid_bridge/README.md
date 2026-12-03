# AI Fei ESP32-S3 unified firmware

One ESP32-S3-DevKitC-1 N16R8 runs a single unified pointer-only firmware providing USB HID Digitizers Multi-Touch Touchscreen (`usb_abs`: `0x0D/0x04`, `0..32767`, Report ID 10 input + Feature Report ID 11 `Contact Count Maximum = 2` alongside a separated Consumer-wrapped Mouse Physical wheel channel, Report ID 12), Bluetooth direct absolute touchscreen (`ble_abs`) with zero-re-pair relative mouse fallback (`ble_rel`), Android Home/Back consumer keys, and microphone capture. The unified image never registers USB or BLE keyboard HID descriptors and always advertises `BLE_APPEARANCE_HID_MOUSE` (`0x03C2`) so Android keeps the on-screen soft keyboard available while the device stays connected. Pair the phone with `AI Fei Bluetooth HID` (remove any prior bond first when upgrading from an older HID descriptor so Android refreshes the cached GATT HID report map). The same encrypted BLE connection carries numbered input commands and private voice notifications. Android retains its usual microphone, media and call audio routing.

## Wiring and power

|N16R8 GPIO|Connection|
|---|---|
|4|INMP441 SCK|
|5|INMP441 WS|
|6|INMP441 SD|
|7|Push-to-talk button to GND, internal pull-up|

Power the INMP441 from 3.3 V and connect GND and L/R to GND. Leave GPIO 26–32 reserved for flash/PSRAM. Use the board's native USB port for USB HID, or power the board independently for Bluetooth.

## Build, verified backup, flash and rollback

Install `arduino-cli` and `esp32:esp32@4.0.0`. Set a user-supplied `HID_TOKEN` in the ignored `secrets.h` next to the sketch and use the same token on the phone. The Wi-Fi fields may be omitted unless enabling `ENABLE_WIFI_DEBUG=1`. A credential-free build can verify the offline toolchain and packages its models, with authenticated input unavailable until a token is supplied at build time.

```bash
./src/firmware/build.sh --download-models
./src/firmware/build.sh
```

The first command downloads and checksums 13 brand-free [Espressif WakeNet9 models](https://github.com/espressif/esp-sr/tree/bb552f1a559396a17681299cb3e199a0f1a4520a/model/wakenet_model). Subsequent builds use the verified cache under `build/wake_models` and can run offline. `build/unified/hid_bridge.ino.merged.bin` uses the custom 16 MiB `partitions.csv` layout (`nvs` at `0x9000` size `0x5000`, `app0` at `0x10000`, `model` at `0x9F0000` with 6 MiB capacity).

> Note: `arduino-cli upload` with `PartitionScheme=custom` does not flash `srmodels.bin`. Always use `scripts/firmware_flash.py` (wrapping `esptool`) so backup verification, partition-layout guards, and rollback checks are enforced.

### 1. Back up and verify existing flash before changing firmware

For any non-blank board (e.g. a board that already stores BLE pairing or wake-word NVS state), take a full 16 MiB backup and verify its SHA-256 manifest and `0x8000` ESP32 partition table first:

```bash
python3 scripts/firmware_flash.py backup --port <serial-port> --output local/esp32_backup.bin
python3 scripts/firmware_flash.py verify-backup --backup local/esp32_backup.bin
```

`verify-backup` verifies exact 16 MiB size, SHA-256 against `local/esp32_backup.bin.meta.json`, partition table magic/MD5 at `0x8000`, and whether the existing board has a compatible `nvs` partition (`0x9000`, size `0x5000`).

### 2. Flash the unified image with preconditions enforced

- **Existing board with compatible NVS layout (`preserve-nvs`)**: writes bootloader (`0x0`), partition table (`0x8000`), app (`0x10000`), and models (`0x9F0000`) while preserving `0x9000` NVS; refused if the verified backup does not match the `0x9000`/`0x5000` `nvs` layout:

```bash
python3 scripts/firmware_flash.py flash --port <serial-port> --mode preserve-nvs --backup local/esp32_backup.bin
```

- **Full flash (`fresh`, overwrites NVS)**: requires either a verified `--backup` or explicit `--blank-board` for a factory-blank board:

```bash
python3 scripts/firmware_flash.py flash --port <serial-port> --mode fresh --backup local/esp32_backup.bin
# Or for a brand-new blank board:
python3 scripts/firmware_flash.py flash --port <serial-port> --mode fresh --blank-board
```

### 3. Verified rollback to previous flash

To restore the previous board image and partition table after a failed upgrade or rollback drill:

```bash
python3 scripts/firmware_flash.py rollback --port <serial-port> --backup local/esp32_backup.bin
```

`rollback` re-verifies the backup SHA-256 and partition table first, writes the full 16 MiB image back from `0x0`, and runs `esptool verify-flash 0x0 <backup>` to confirm byte-for-byte recovery.

Use `ENABLE_WIFI_DEBUG=1 ./src/firmware/build.sh` to enable the Mac's trusted-LAN TCP channel on the same unified firmware image (requires Wi-Fi and port fields in local `secrets.h`).

## BLE control and voice

- The numbered control service UUID is `a1fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01`. Subscribe to control replies, then send `hello <HID_TOKEN>` on the encrypted connection. `status` always reports the unified schema: `"mode"` (`usb_abs` with native USB mounted and ready, `ble_abs` when the phone subscribes to the enabled touchscreen report, or `ble_rel` when the phone skips that subscription or the controller selects `ble_mode rel`), `"ble_abs":true`, `"path_guard":true`, and `"keyboard":false`, plus BLE pairing-window state (`"ble_paired"`, `"pairing_window_open"`, `"pairing_window_remaining_sec"`). When unbound at power-on, the board opens a 180-second BLE pairing window and locks to the first bonded+encrypted owner in NVS (`"phone"`); after 180 seconds or owner binding, stranger connections are rejected and unauthorized bonds are pruned. Only an authenticated `unpair` command or holding the physical button (GPIO 7) continuously for 8 seconds while not actively recording speech clears the stored owner and BLE bonds, releases held inputs, and reopens a fresh 180-second pairing window. `type` and `key` always immediately reply `err keyboard disabled` without emitting any HID report. Re-authentication, a 10-second idle control session, USB/BLE mode switching, or BLE disconnection releases all held touch/mouse/consumer inputs. During an active GATT gesture, an authenticated `reset` interrupts the gesture and cancels queued motion. Relative mouse reports and consumer keys can arm without a touchscreen subscription. Both BLE GATT and debug TCP enforce `in_mode PATH POINTER_COMMAND`: a path mismatch returns `err pointer path changed` without dispatching the command.
- Send `<id> wake_list` for `<id> ok {"active":"nihaoxiaozhi","words":["nihaoxiaozhi","sophia","hiandy","hijason","hijoy","hitelly","hijolly","xiaoyutongxue","haixiaoou","haixiaoxiang","haixiaowu","hixiaoxing","himiaomiao"]}` when all models are flashed. The IDs map to 你好小智, Sophia, Hi Andy, Hi Jason, Hi Joy, Hi Telly, Hi Jolly, 小宇同学, 嗨小欧, 嗨小象, Hi 小巫, Hi 小星 and Hi 喵喵. An empty model partition yields `active: null` and an empty list; clients report empty/failed catalogs explicitly instead of substituting built-in defaults. Push-to-talk remains available.
- Send `<id> wake_set <word-id>` to select a model. An `ok` reply confirms it was loaded and saved in NVS. Unknown or missing IDs, loading errors and storage failures preserve the active choice. After power loss the firmware loads the last saved choice.
- Discover voice service `e6e2f001-5c8a-4a0e-9a3d-2f1b0c7d8e11`. Subscribe to the `e6e2f002` audio characteristic and negotiate ATT MTU of at least 143 bytes. Frames start with `AF`, version 1, flags, little-endian sequence and payload length. Flags 1 and 2 mark start and end. Each data frame (flag 0) contains one independently decodable high-nibble-first IMA ADPCM block at 16 kHz mono.
- Write byte `m` to the `e6e2f003` voice control characteristic before phone playback, then byte `u` to resume, or byte `l` to unmute and open a one-shot 6-second wake-free follow-up capture window (used after `ask_user` prompts). Muting ends any active recording and suspends wake and push-to-talk for up to 15 seconds. BLE disconnection discards the current utterance.

## Protocol

TCP port from `HID_PORT` (default `7203`, enabled only with `ENABLE_WIFI_DEBUG=1`). One client at a time. The first line is:

```
hello <HID_TOKEN>
```

then numbered commands. The channel is plain TCP with a token handshake, not TLS; use it only on a trusted LAN.

```
<id> <command>
```

Replies are `<id> ok` / `<id> err <reason>`. A `status {...}` JSON line is sent roughly once per second.

A request line (`<id> <command>`, excluding the newline) is limited to 512 bytes, request ID included. An oversized line is discarded as a whole and answered with `<id> err line too long`; no HID action runs. If no request ID can be parsed from the oversized line, the reply is the bare `err line too long`. The Mac client enforces the same limit before sending.

Numeric arguments must be complete: missing, non-numeric, extra, or out-of-range values return `err usage: ...` and produce no HID report. Ranges: absolute coordinates 0–32767; `move`/`flick` ±656 with step 1–40; `scroll` ±127; `hold` 100–5000 ms; `swipe` 100–2000 ms; `press_for` 1–60000 ms. `swipe` holds the left button/touch for the requested duration (100–2000 ms) measured from press to release, including zero-distance swipes, and finishes exactly at the target coordinate. The report count is capped so each report keeps at least 2 ms (USB) / 12 ms (BLE) of headroom.

Commands:

|Command|Meaning|
|---|---|
|`ping`|health check|
|`reset`|release all touch/mouse/consumer inputs|
|`ble_mode abs\|rel`|switch active BLE pointer mode between `ble_abs` (direct touchscreen) and `ble_rel` (relative mouse fallback), releasing held inputs first|
|`in_mode PATH COMMAND`|require active path to equal `PATH` (`usb_abs` / `ble_abs` / `ble_rel`) before executing `COMMAND`; returns `err pointer path changed` on mismatch|
|`status`|unified status JSON (`mode`, `usb`, `ble`, `ble_abs`, `path_guard`, `keyboard`, `ble_paired`, `pairing_window_open`, `pairing_window_remaining_sec`)|
|`unpair`|release held inputs, clear NVS owner & BLE bonds, disconnect peer, and reopen a 180-second pairing window|
|`result ID`|repeat one of the last 8 replies|
|`home`|move pointer to top-left corner (`usb_abs` absolute jump or paced relative homing in `ble_rel`)|
|`abs X Y`|absolute position, 0–32767 (`usb_abs` / `ble_abs` only; rejected in `ble_rel`)|
|`tap X Y`|direct tap (`usb_abs` / `ble_abs` only; rejected in `ble_rel`)|
|`swipe X1 Y1 X2 Y2 [duration]`|press, glide, release (`usb_abs` / `ble_abs` only; rejected in `ble_rel`)|
|`hold X Y [ms]`|press and hold at a point, auto-release (`usb_abs` / `ble_abs` only; rejected in `ble_rel`)|
|`move DX DY [step]`|relative move|
|`flick DX DY [step]`|press, relative move, release|
|`press` / `release` / `click`|mouse buttons|
|`press_for MS`|hold left button, auto-release after 1–60000 ms|
|`scroll V H`|wheel; see the support matrix below|
|`type TEXT` / `key COMBO`|disabled in unified pointer-only firmware; always returns `err keyboard disabled`|
|`homescreen` / `back`|Android Home / Back via Consumer Control|

Scroll support by active path:

|Active path|Vertical (`V`)|Horizontal (`H`)|
|---|---|---|
|`usb_abs`|yes|no; returns `err scroll horizontal unsupported in absolute mode`|
|`ble_abs` / `ble_rel`|yes|yes|

A request that includes an unsupported component fails without sending a partial wheel report, so a mixed `scroll V H` never silently drops `H`.

Relative `home`, `move`, and `flick` share the same paced scheduler (`STEP_MS = 8 ms`, `1500 ms` budget). A request whose estimate exceeds the budget is rejected before any report with `err move exceeds budget` / `err flick exceeds budget`; if the budget is exceeded or the link/path changes mid-motion, remaining reports stop and `releaseAll()` releases any held button so the next session starts clean.

In `ble_rel`, absolute commands (`abs`/`tap`/`hold`/`swipe`) return `err absolute commands require absolute mode`. Both Android (`PointerExecutor`) and Mac (`scripts/hid_client.py`, `tests/e2e/e2e_agent.py`) read `status.mode` before each gesture, send guarded `in_mode` commands, use firmware `home` for relative homing, and reject unknown modes or missing `path_guard`/`keyboard` fields.

Safety behavior: `reset` releases everything; a lost BLE or TCP client releases everything; `press_for` cannot leave the button held; only idempotent commands should be retried after a lost reply.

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
python3 scripts/hid_client.py homescreen
```

Coordinates are normalized 0–1000. The client reads `status` before dispatching `tap`/`swipe`/`hold` and sends `in_mode <mode> ...` commands (`usb_abs`/`ble_abs` direct gestures or `ble_rel` firmware `home` + bounded `move`). Use `python3 scripts/hid_client.py raw "..."` for untouched board commands, for example `python3 scripts/hid_client.py raw "hold 500 500 650"`. The body is sent exactly once without being parsed as another subcommand.

## BLE OTA firmware upgrade

The unified firmware exposes a dedicated encrypted BLE GATT OTA service alongside the HID and voice services so users can upgrade the application slot (`app0` / `app1`) wirelessly from the phone without re-flashing `nvs` or `model`:

- **Service UUID**: `b2fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01`
    - **Data characteristic** (`b2fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01`, `Write | WriteNR`, `WriteEncrypted`): 4-byte little-endian offset prefix followed by up to 496 payload bytes per packet.
    - **Notify characteristic** (`b2fe0002-5a1e-4c1f-9a20-3d0b1c2e4f01`, `Read | Notify`, `ReadEncrypted`): window flow-control replies (`ack <received_bytes>`) every `window_bytes` (default `4096`, tuned with `WRITE_TYPE_NO_RESPONSE`) or error notifications (`err ...`).
- **Control commands** (over authenticated `a1fe0000-...` GATT control channel after `hello <HID_TOKEN>`):
    - `ota_info`: returns current running version, active/next slot, self-test state (`valid` / `pending_verify`), `max_bytes`, `rollback_detected`, `last_invalid`, and `running_sha256`.
    - `ota_begin <size> <sha256> [window_bytes]`: releases active HID inputs, pauses Core-0 WakeNet/voice inference, validates bounds/state, opens sequential `esp_ota_begin` on the inactive slot, and returns negotiated `chunk_max` and `window_bytes`.
    - `ota_end`: checks full byte count, constant-time SHA-256, and `esp_ota_end()` image integrity, activates the target slot via `esp_ota_set_boot_partition()`, persists `pending_slot`/`pending_sha` in NVS `"ota"`, and reboots cleanly after a 250 ms grace period.
    - `ota_abort`: aborts the active OTA session, discards staging state, and resumes normal HID/voice operation without changing the boot slot.
- **Deferred boot self-test & hardware rollback**: `verifyRollbackLater()` returns `true` so `initArduino()` does not auto-confirm newly flashed images before `setup()`. Only after BLE HID, GATT, OTA, and Core-0 voice initialization stay healthy for 1 s does `pollBootConfirm()` call `esp_ota_mark_app_valid_cancel_rollback()`. Startup failure or a 5 s init timeout calls `esp_ota_mark_app_invalid_rollback_and_reboot()`, letting the ESP-IDF bootloader fall back to the previous valid slot automatically.
