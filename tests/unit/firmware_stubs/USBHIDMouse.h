#pragma once

#include <cstdint>

class USBHIDMouse {
 public:
  void begin() {}
  void move(int, int, int = 0) {}
  void press(uint8_t) {}
  void release(uint8_t) {}
};
