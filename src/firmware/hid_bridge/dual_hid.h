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
#if ENABLE_BLE_TOUCH
  explicit DualMouse(BleHid &hid) : ble_(hid), bleTouch_(hid) {}
#else
  explicit DualMouse(BleHid &hid) : ble_(hid) {}
#endif

  void begin() { abs_.begin(); }
  void setPath(aifei::ActivePath path) { path_ = path; }

  void moveTo(long x, long y) {
    if (usb()) {
      abs_.moveTo(x, y);
#if ENABLE_BLE_TOUCH
    } else if (bleAbs()) {
      bleTouch_.moveTo(x, y);
#endif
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
#if ENABLE_BLE_TOUCH
    if (bleAbs()) {
      bleTouch_.press();
      return;
    }
#endif
    abs_.press(MOUSE_LEFT);
  }

  void releaseAtPosition() {
#if ENABLE_BLE_TOUCH
    if (bleAbs()) {
      bleTouch_.release();
      return;
    }
#endif
    abs_.release(MOUSE_LEFT);
  }

  // Clear all backends so a path switch can never leave a button or touch held.
  void clear() {
    abs_.release(0xff);
    ble_.clear();
#if ENABLE_BLE_TOUCH
    bleTouch_.clear();
#endif
  }

 private:
  bool usb() const { return path_ == aifei::ActivePath::kUsbAbs; }
#if ENABLE_BLE_TOUCH
  bool bleAbs() const { return path_ == aifei::ActivePath::kBleAbs; }
#endif
  AbsMouse abs_;
  BleMouse ble_;
#if ENABLE_BLE_TOUCH
  BleTouch bleTouch_;
#endif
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
