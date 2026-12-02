#pragma once

#include "Arduino.h"

inline bool tud_suspended() { return firmware_test::usb_suspended; }
inline bool tud_mounted() { return firmware_test::usb_mounted; }
inline void tud_remote_wakeup() {}
