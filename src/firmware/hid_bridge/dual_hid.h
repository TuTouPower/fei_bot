// Device proxies for the unified pointer-only firmware build.
//
// Dispatches each pointer/consumer call to USB absolute pointer, BLE direct
// touchscreen, or BLE relative mouse according to the active execution path.
#pragma once

#include <USBHIDConsumerControl.h>
#include <USBHIDMouse.h>

#include "abs_mouse.h"
#include "ble_hid.h"
#include "routing.h"

class DualMouse {
 public:
  explicit DualMouse(BleHid &hid) : ble_(hid), bleTouch_(hid) {}

  void begin() { abs_.begin(); }
  void setPath(aifei::ActivePath path) { path_ = path; }

  void moveTo(long x, long y) {
    if (usb()) {
      abs_.moveTo(x, y);
    } else if (bleAbs()) {
      bleTouch_.moveTo(x, y);
    }
  }

  void move(int dx, int dy, int8_t wheel = 0, int8_t pan = 0) {
    if (usb()) {
      abs_.move(dx, dy, wheel, pan);
    } else {
      ble_.move(static_cast<int8_t>(dx), static_cast<int8_t>(dy), wheel, pan);
    }
  }

  void press(uint8_t buttons) {
    if (usb()) abs_.press(buttons);
    else ble_.press(buttons);
  }

  void release(uint8_t buttons) {
    if (usb()) abs_.release(buttons);
    else ble_.release(buttons);
  }

  void pressAtPosition() {
    if (usb()) {
      abs_.press();
      return;
    }
    if (bleAbs()) {
      bleTouch_.press();
      return;
    }
    ble_.press(MOUSE_LEFT);
  }

  void releaseAtPosition() {
    if (usb()) {
      abs_.release();
      return;
    }
    if (bleAbs()) {
      bleTouch_.release();
      return;
    }
    ble_.release(MOUSE_LEFT);
  }

  // Clear USB and BLE states independently so suspended USB never skips BLE software reset.
  void clearUsb() {
    if (tud_mounted()) abs_.clear();
    else abs_.resetState();
  }

  void clearBleState() {
    ble_.clear();
    bleTouch_.clear();
  }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
  bool bleAbs() const { return path_ == aifei::ActivePath::kBleAbs; }
  AbsMouse abs_;
  BleMouse ble_;
  BleTouch bleTouch_;
  aifei::ActivePath path_ = aifei::ActivePath::kUsbAbs;
};

class DualConsumer {
 public:
  explicit DualConsumer(BleHid &hid) : ble_(hid) {}

  void begin() { usb_.begin(); }
  void setPath(aifei::ActivePath path) { path_ = path; }

  void press(uint16_t usage) {
    if (usb()) usb_.press(usage);
    else ble_.press(usage);
  }

  void release() {
    if (usb()) usb_.release();
    else ble_.release();
  }

  void releaseUsb() {
    if (tud_mounted()) usb_.release();
  }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
  USBHIDConsumerControl usb_;
  BleConsumer ble_;
  aifei::ActivePath path_ = aifei::ActivePath::kUsbAbs;
};
