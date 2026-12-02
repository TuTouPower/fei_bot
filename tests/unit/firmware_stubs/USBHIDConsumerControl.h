#pragma once

#include <cstdint>

#include "Arduino.h"

class USBHIDConsumerControl {
 public:
  void begin() {}
  void press(uint16_t key) { firmware_test::consumer_keys.push_back(key); }
  void release() { firmware_test::consumer_releases++; }
};
