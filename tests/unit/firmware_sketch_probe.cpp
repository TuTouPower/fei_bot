// Drives the real unified hid_bridge.ino through the host Arduino/BLE shim.
//
// The sketch is compiled as a separate translation unit, so these scenarios run
// the production processLine/runCommand/loop code, not a copy of it.
#include <cstdio>
#include <string>
#include <vector>

#include "Arduino.h"
#include "BLE.h"
#include "USBHID.h"
#include "USBHIDMouse.h"
#include "WiFi.h"
#include "secrets.h"

extern WiFiClient client;
extern WiFiClient candidate;
extern void setup();
extern void loop();

namespace {

std::string hex(const std::string &value) {
  static const char digits[] = "0123456789abcdef";
  std::string out;
  for (unsigned char ch : value) {
    out.push_back(digits[ch >> 4]);
    out.push_back(digits[ch & 0x0f]);
  }
  return out;
}

std::string hex(const std::vector<uint8_t> &value) {
  return hex(std::string(value.begin(), value.end()));
}

std::string hex(const std::vector<uint32_t> &value) {
  static const char digits[] = "0123456789abcdef";
  std::string out;
  for (uint32_t item : value) {
    for (int shift = 24; shift >= 0; shift -= 8) {
      const unsigned char ch = static_cast<unsigned char>(item >> shift);
      out.push_back(digits[ch >> 4]);
      out.push_back(digits[ch & 0x0f]);
    }
  }
  return out;
}

std::string auth() { return "hello " + std::string(HID_TOKEN) + "\n"; }

void resetLogs() {
  firmware_test::clock_ms = 0;
  firmware_test::typed_bytes.clear();
  firmware_test::consumer_keys.clear();
  firmware_test::keyboard_presses.clear();
  firmware_test::keyboard_release_all = 0;
  firmware_test::consumer_releases = 0;
  test_hid_reports.clear();
  test_mouse_moves.clear();
  test_mouse_events.clear();
  test_mouse_wheels.clear();
}

void initUsbAbs() {
  firmware_test::usb_mounted = true;
  firmware_test::usb_suspended = false;
  setup();
  loop();
  resetLogs();
}

void initBleRel() {
  firmware_test::usb_mounted = false;
  firmware_test::usb_suspended = false;
  setup();
  firmware_ble_stub::pairRelativeOnly();
  loop();
  resetLogs();
}

void pump() {
  for (int i = 0; i < 200000; i++) {
    loop();
    if (client.testPending() == 0) break;
  }
}

void printReplies() {
  std::string output = client.testOutput() + candidate.testOutput();
  std::size_t begin = 0;
  while (begin < output.size()) {
    const std::size_t end = output.find('\n', begin);
    const std::string line = output.substr(begin, end == std::string::npos ? std::string::npos
                                                                          : end - begin);
    std::printf("reply=%s\n", hex(line).c_str());
    if (end == std::string::npos) break;
    begin = end + 1;
  }
}

void run(const std::string &input, uint32_t close_at_ms = 0) {
  testConnect(input, close_at_ms);
  pump();
  if (client.testPending() > 0) {
    std::printf("stalled=%zu\n", client.testPending());
  }

  printReplies();

  std::printf("typed=%s\n", hex(firmware_test::typed_bytes).c_str());
  std::printf("keypress=%s\n", hex(firmware_test::keyboard_presses).c_str());
  std::printf("release_all=%d\n", firmware_test::keyboard_release_all);
  std::printf("consumer=%s\n", hex(firmware_test::consumer_keys).c_str());
  std::printf("consumer_release=%d\n", firmware_test::consumer_releases);
  std::printf("clock=%u\n", firmware_test::clock_ms);
  for (const auto &move : test_mouse_moves) {
    std::printf("move=%d,%d\n", move.first, move.second);
  }
  for (const auto &event : test_mouse_events) {
    std::printf("event=%s\n", event.c_str());
  }
  for (const auto &wheel : test_mouse_wheels) {
    std::printf("wheel=%d,%d\n", wheel.first, wheel.second);
  }
  for (const TestHidReport &report : test_hid_reports) {
    std::printf("report=%s\n", hex(report.data).c_str());
    std::printf("report_time=%u\n", report.at_ms);
  }
}

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string scenario = argv[1];

  const bool isBleRel =
      scenario.rfind("rel_", 0) == 0 || scenario.rfind("ble_scroll_", 0) == 0;
  if (isBleRel) {
    initBleRel();
  } else {
    initUsbAbs();
  }

  if (scenario == "overflow_with_id") {
    run(auth() + "7 type " + std::string(600, 'x') + "\n" + "2 ping\n");
  } else if (scenario == "overflow_without_id") {
    run(auth() + std::string(600, 'x') + "\n" + "2 ping\n");
  } else if (scenario == "unauthenticated_overflow") {
    run(std::string(600, 'x') + "\n");
  } else if (scenario == "keyboard_disabled") {
    run(auth() + "1 type hello\n" + "2 key enter\n" + "3 ping\n");
  } else if (scenario == "tcp_in_mode_guard") {
    run(auth() + "1 in_mode ble_rel click\n" + "2 in_mode usb_abs tap 100 200\n");
  } else if (scenario == "malformed_in_mode") {
    run(auth() + "1 in_mode usb_abs\n" + "2 in_mode abs tap 1 2\n" +
        "3 in_mode usb_abs status\n" + "4 ping\n");
  } else if (scenario == "malformed") {
    run(auth() + "1 tap 1 2 3\n" + "2 tap 1\n" + "3 abs 0 32768\n" +
        "4 hold 1 2 99\n" + "5 scroll 128 0\n" + "6 move 1 2 0\n" + "7 ping\n");
  } else if (scenario == "valid_tap") {
    run(auth() + "1 tap 100 200\n");
  } else if (scenario == "boundary_512_ping") {
    run(auth() + "1 ping" + std::string(506, ' ') + "\n" + "2 ping\n");
  } else if (scenario == "boundary_513_ping") {
    run(auth() + "1 ping" + std::string(507, ' ') + "\n" + "2 ping\n");
  } else if (scenario == "scroll_vertical" || scenario == "ble_scroll_vertical") {
    run(auth() + "1 scroll -5 0\n");
  } else if (scenario == "scroll_horizontal" || scenario == "ble_scroll_horizontal") {
    run(auth() + "1 scroll 0 3\n");
  } else if (scenario == "scroll_mixed" || scenario == "ble_scroll_mixed") {
    run(auth() + "1 scroll -5 3\n");
  } else if (scenario == "scroll_zero" || scenario == "ble_scroll_zero") {
    run(auth() + "1 scroll 0 0\n");
  } else if (scenario == "swipe_long_slow") {
    run(auth() + "1 swipe 0 0 1000 0 2000\n");
  } else if (scenario == "swipe_zero_distance") {
    run(auth() + "1 swipe 500 500 500 500 300\n");
  } else if (scenario == "swipe_min_duration") {
    run(auth() + "1 swipe 0 0 100 0 100\n");
  } else if (scenario == "swipe_far_max_duration") {
    run(auth() + "1 swipe 0 0 32767 0 2000\n");
  } else if (scenario == "swipe_far_min_duration") {
    test_hid_report_cost_ms = 1;
    run(auth() + "1 swipe 0 0 32767 0 100\n");
  } else if (scenario == "swipe_with_report_cost") {
    test_hid_report_cost_ms = 5;
    run(auth() + "1 swipe 0 0 1000 0 2000\n");
  } else if (scenario == "swipe_short_distance_long_duration") {
    run(auth() + "1 swipe 0 0 10 0 1500\n");
  } else if (scenario == "rel_move_ok") {
    run(auth() + "1 move 100 100 10\n" + "2 ping\n");
  } else if (scenario == "rel_move_over_budget") {
    run(auth() + "1 move 656 0 1\n" + "2 ping\n");
  } else if (scenario == "rel_move_edge_ok") {
    run(auth() + "1 move 300 0 2\n");
  } else if (scenario == "rel_move_edge_over") {
    run(auth() + "1 move 400 0 2\n");
  } else if (scenario == "rel_flick_ok") {
    run(auth() + "1 flick 100 100 10\n");
  } else if (scenario == "rel_flick_after_peer_close") {
    run(auth() + "1 move 100 0 10\n" + "2 flick 200 0 10\n", 50);
    testConnect(auth() + "9 ping\n");
    pump();
    printReplies();
  } else if (scenario == "rel_move_runtime_overrun") {
    test_move_overhead_ms = 100;
    run(auth() + "1 move 300 0 10\n");
  } else if (scenario == "rel_flick_over_budget") {
    run(auth() + "1 flick 656 0 1\n");
  } else if (scenario == "rel_move_interrupted") {
    run(auth() + "1 move 200 0 10\n", 25);
    testConnect(auth() + "9 ping\n");
    pump();
    printReplies();
  } else if (scenario == "rel_flick_interrupted") {
    run(auth() + "1 flick 200 0 10\n", 25);
    testConnect(auth() + "9 ping\n");
    pump();
    printReplies();
  } else {
    std::fprintf(stderr, "unknown scenario\n");
    return 2;
  }
  return 0;
}
