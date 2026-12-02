// Active execution path selection for the dual-mode HID bridge.
//
// Pure C++ so the host-side tests compile the same decision code the sketch uses.
// USB mounted and ready means absolute coordinates can be sent directly; otherwise
// the phone is driven through the relative BLE HID path.
#pragma once

#include "protocol.h"

namespace aifei {

enum class ActivePath { kUsbAbs, kBleRel };

inline const char *pathName(ActivePath path) {
  return path == ActivePath::kUsbAbs ? "usb_abs" : "ble_rel";
}

inline ActivePath choosePath(bool usbReady, bool bleReady) {
  (void)bleReady;  // USB wins whenever it is mounted; BLE is the fallback path.
  return usbReady ? ActivePath::kUsbAbs : ActivePath::kBleRel;
}

// Absolute jumps are only meaningful when the phone enumerated our USB absolute HID.
// On the relative BLE path they are rejected before any report is emitted, because
// the bridge has no calibration mapping screen coordinates to relative movement.
inline bool commandAllowed(ActivePath path, Kind kind) {
  if (path == ActivePath::kUsbAbs) return true;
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

inline const char *absolutePathError() { return "err absolute commands require usb"; }

}  // namespace aifei
