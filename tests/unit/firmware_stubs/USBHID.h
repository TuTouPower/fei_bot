#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

class USBHIDDevice {
 public:
  virtual ~USBHIDDevice() = default;
  virtual uint16_t _onGetDescriptor(uint8_t *buffer) = 0;
  virtual uint16_t _onGetFeature(uint8_t, uint8_t *, uint16_t) { return 0; }
};

struct TestHidReport {
  int id;
  std::vector<uint8_t> data;
  uint32_t at_ms;
};

extern std::vector<TestHidReport> test_hid_reports;
extern uint32_t test_hid_report_cost_ms;
extern std::size_t test_added_desc_len;

class USBHID {
 public:
  void addDevice(USBHIDDevice *, std::size_t len) { test_added_desc_len = len; }
  void begin() {}
  bool SendReport(int id, const void *raw, std::size_t length) {
    if (!firmware_test::usb_mounted || firmware_test::usb_suspended || !raw) return false;
    const auto *data = static_cast<const uint8_t *>(raw);
    test_hid_reports.push_back(
        {id, std::vector<uint8_t>(data, data + length), firmware_test::clock_ms});
    firmware_test::clock_ms += test_hid_report_cost_ms;
    return true;
  }
};
