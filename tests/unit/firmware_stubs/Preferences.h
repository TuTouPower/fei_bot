#pragma once

#include "Arduino.h"

struct Preferences {
  bool begin(const char *, bool) { return true; }
  String getString(const char *) const { return phone; }
  size_t putString(const char *, const String &value) {
    phone = value;
    return static_cast<size_t>(phone.length());
  }
  static inline String phone;
};
