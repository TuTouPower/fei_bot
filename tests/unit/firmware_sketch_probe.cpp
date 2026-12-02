// Drives the real hid_bridge.ino through the host Arduino shim.
//
// The sketch is compiled as a separate translation unit, so these scenarios run
// the production processLine/runCommand/loop code, not a copy of it.
#include <cstdio>
#include <string>
#include <vector>

#include "Arduino.h"
#include "USBHID.h"
#include "WiFi.h"
#include "secrets.h"

extern WiFiClient client;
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

void run(const std::string &input) {
  testConnect(input);
  for (int i = 0; i < 200000; i++) {
    loop();
    if (client.testPending() == 0) break;
  }
  if (client.testPending() > 0) {
    std::printf("stalled=%zu\n", client.testPending());
  }

  std::string output = client.testOutput();
  std::size_t begin = 0;
  while (begin < output.size()) {
    const std::size_t end = output.find('\n', begin);
    const std::string line = output.substr(begin, end == std::string::npos ? std::string::npos
                                                                          : end - begin);
    std::printf("reply=%s\n", hex(line).c_str());
    if (end == std::string::npos) break;
    begin = end + 1;
  }

  std::printf("typed=%s\n", hex(firmware_test::typed_bytes).c_str());
  std::printf("keypress=%s\n", hex(firmware_test::keyboard_presses).c_str());
  std::printf("release_all=%d\n", firmware_test::keyboard_release_all);
  std::printf("consumer=%s\n", hex(firmware_test::consumer_keys).c_str());
  std::printf("consumer_release=%d\n", firmware_test::consumer_releases);
  for (const TestHidReport &report : test_hid_reports) {
    std::printf("report=%s\n", hex(report.data).c_str());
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
  } else {
    std::fprintf(stderr, "unknown scenario\n");
    return 2;
  }
  return 0;
}
