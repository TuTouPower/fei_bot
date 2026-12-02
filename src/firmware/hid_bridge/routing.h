// Active execution path selection for the dual-mode HID bridge.
//
// Pure C++ so the host-side tests compile the same decision code the sketch uses.
// USB mounted and ready always wins (usb_abs); over BLE the bridge prefers the
// direct absolute touchscreen path (ble_abs) when enabled, and falls back to the
// relative mouse path (ble_rel) when disabled or unsupported by the target phone.
#pragma once

#include "protocol.h"

namespace aifei {

enum class ActivePath { kUsbAbs, kBleAbs, kBleRel };

inline const char *pathName(ActivePath path) {
  switch (path) {
    case ActivePath::kUsbAbs:
      return "usb_abs";
    case ActivePath::kBleAbs:
      return "ble_abs";
    case ActivePath::kBleRel:
      return "ble_rel";
  }
  return "ble_rel";
}

inline ActivePath choosePath(bool usbReady, bool bleReady, bool bleAbsEnabled = false) {
  (void)bleReady;  // USB wins whenever mounted; BLE picks abs or rel per capability/policy.
  if (usbReady) return ActivePath::kUsbAbs;
  return bleAbsEnabled ? ActivePath::kBleAbs : ActivePath::kBleRel;
}

// Absolute jumps are allowed whenever the active path carries full-screen
// absolute coordinates (wired USB or wireless BLE touchscreen). On ble_rel they
// are rejected before any report is emitted so uncalibrated relative moves are
// never treated as blind absolute clicks.
inline bool commandAllowed(ActivePath path, Kind kind) {
  if (path == ActivePath::kUsbAbs || path == ActivePath::kBleAbs) return true;
  switch (kind) {
    case Kind::kAbs:
    case Kind::kTap:
    case Kind::kHold:
    case Kind::kSwipe:
      return false;
    default:
      return true;
  }
}

inline const char *absolutePathError() { return "err absolute commands require absolute mode"; }

}  // namespace aifei
