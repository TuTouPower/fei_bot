#pragma once

#include "Arduino.h"

class USBStub {
 public:
  void productName(const char *) {}
  void begin() {}
};

extern USBStub USB;
