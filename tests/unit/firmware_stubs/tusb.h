#pragma once

#include <cstdint>

#include "Arduino.h"

#define HID_REPORT_ID(id) id
#define TUD_HID_REPORT_DESC_MOUSE(id) id
#define TUD_HID_REPORT_DESC_CONSUMER(id) id

struct hid_mouse_report_t {
  uint8_t buttons;
  int8_t x;
  int8_t y;
  int8_t wheel;
  int8_t pan;
};

inline bool tud_suspended() { return firmware_test::usb_suspended; }
inline bool tud_mounted() { return firmware_test::usb_mounted; }
inline bool tud_hid_n_ready(uint8_t) {
  return firmware_test::usb_mounted && !firmware_test::usb_suspended;
}
inline void tud_remote_wakeup() { ++firmware_test::usb_wakeups; }
