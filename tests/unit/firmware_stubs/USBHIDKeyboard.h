#pragma once

#include <cstdint>

#include "Arduino.h"

class USBHIDKeyboard {
 public:
  void begin() {}
  void releaseAll() { firmware_test::keyboard_release_all++; }
  void press(uint8_t value) { firmware_test::keyboard_presses.push_back(value); }
  void write(uint8_t value) { firmware_test::typed_bytes.push_back(value); }
};
