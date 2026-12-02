#pragma once

#include "Arduino.h"

inline bool tud_suspended() { return firmware_test::usb_suspended; }
inline bool tud_mounted() { return firmware_test::usb_mounted; }
inline bool tud_hid_n_ready(uint8_t) {
  return firmware_test::usb_mounted && !firmware_test::usb_suspended;
}
inline void tud_remote_wakeup() {}
