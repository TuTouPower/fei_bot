#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

class USBHIDDevice {
 public:
  virtual ~USBHIDDevice() = default;
  virtual uint16_t _onGetDescriptor(uint8_t *buffer) = 0;
};

struct TestHidReport {
  int id;
  std::vector<uint8_t> data;
  uint32_t at_ms;
};

extern std::vector<TestHidReport> test_hid_reports;
extern uint32_t test_hid_report_cost_ms;

class USBHID {
 public:
  void addDevice(USBHIDDevice *, std::size_t) {}
  void begin() {}
  bool SendReport(int id, const uint8_t *data, std::size_t length) {
    test_hid_reports.push_back(
        {id, std::vector<uint8_t>(data, data + length), firmware_test::clock_ms});
    firmware_test::clock_ms += test_hid_report_cost_ms;
    return true;
  }
};
