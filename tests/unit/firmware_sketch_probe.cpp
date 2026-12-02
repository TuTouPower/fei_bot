// Drives the real hid_bridge.ino through the host Arduino shim.
//
// The sketch is compiled as a separate translation unit, so these scenarios run
// the production processLine/runCommand/loop code, not a copy of it.
#include <cstdio>
#include <string>
#include <vector>

#include "Arduino.h"
#include "USBHID.h"
#include "USBHIDMouse.h"
#include "WiFi.h"
#include "secrets.h"

extern WiFiClient client;
extern WiFiClient candidate;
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

  if (scenario == "overflow_with_id") {
    run(auth() + "7 type " + std::string(600, 'x') + "\n" + "2 ping\n");
  } else if (scenario == "overflow_without_id") {
    run(auth() + std::string(600, 'x') + "\n" + "2 ping\n");
  } else if (scenario == "unauthenticated_overflow") {
    run(std::string(600, 'x') + "\n");
  } else if (scenario == "type_whitespace") {
    run(auth() + "1 type a  b   \n");
  } else if (scenario == "type_empty") {
    run(auth() + "1 type \n" + "2 ping\n");
  } else if (scenario == "malformed") {
    run(auth() + "1 tap 1 2 3\n" + "2 tap 1\n" + "3 abs 0 32768\n" +
        "4 hold 1 2 99\n" + "5 scroll 128 0\n" + "6 move 1 2 0\n" + "7 ping\n");
  } else if (scenario == "valid_tap") {
    run(auth() + "1 tap 100 200\n");
  } else if (scenario == "boundary_512") {
    run(auth() + "1 type " + std::string(505, 'y') + "\n" + "2 ping\n");
  } else if (scenario == "boundary_513") {
    run(auth() + "1 type " + std::string(506, 'y') + "\n" + "2 ping\n");
  } else if (scenario == "scroll_vertical") {
    run(auth() + "1 scroll -5 0\n");
  } else if (scenario == "scroll_horizontal") {
    run(auth() + "1 scroll 0 3\n");
  } else if (scenario == "scroll_mixed") {
    run(auth() + "1 scroll -5 3\n");
  } else if (scenario == "scroll_zero") {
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
