// Device proxies for the dual-mode firmware build.
//
// The sketch keeps a single set of mouse/keyboard/consumer calls; these proxies
// dispatch each call to the USB absolute device or the BLE relative device
// depending on the active execution path.
#pragma once

#ifndef DUAL_MODE
#define DUAL_MODE 1
#endif

#ifndef ENABLE_KEYBOARD
#define ENABLE_KEYBOARD (!DUAL_MODE)
#endif

#include <USBHIDConsumerControl.h>
#if ENABLE_KEYBOARD
#include <USBHIDKeyboard.h>
#endif

#include "abs_mouse.h"
#include "ble_hid.h"
#include "routing.h"

class DualMouse {
 public:
  explicit DualMouse(BleHid &hid) : ble_(hid) {}

  void begin() { abs_.begin(); }
  void setPath(aifei::ActivePath path) { path_ = path; }

  void moveTo(long x, long y) { abs_.moveTo(x, y); }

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

  // Clear both backends so a path switch can never leave a button held.
  void clear() {
    abs_.release(0xff);
    ble_.clear();
  }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
  AbsMouse abs_;
  BleMouse ble_;
  aifei::ActivePath path_ = aifei::ActivePath::kUsbAbs;
};

#if ENABLE_KEYBOARD
class DualKeyboard {
 public:
  explicit DualKeyboard(BleHid &hid) : ble_(hid) {}

  void begin() { usb_.begin(); }
  void setPath(aifei::ActivePath path) { path_ = path; }

  bool press(uint8_t key) {
    if (usb()) {
      usb_.press(key);
      return true;
    }
    return ble_.press(key);
  }

  bool write(uint8_t byte) {
    if (usb()) {
      usb_.write(byte);
      return true;
    }
    return ble_.write(byte);
  }

  void releaseAll() {
    usb_.releaseAll();
    ble_.clear();
  }

  void clear() { releaseAll(); }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
  USBHIDKeyboard usb_;
  BleKeyboard ble_;
  aifei::ActivePath path_ = aifei::ActivePath::kUsbAbs;
};
#endif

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
    usb_.release();
    ble_.release();
  }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
  USBHIDConsumerControl usb_;
  BleConsumer ble_;
  aifei::ActivePath path_ = aifei::ActivePath::kUsbAbs;
};
