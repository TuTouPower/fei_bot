#pragma once

#include "Arduino.h"

class MDNSStub {
 public:
  bool begin(const char *) { return true; }
  void addService(const char *, const char *, int) {}
};

extern MDNSStub MDNS;
