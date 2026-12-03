// Inspects AbsMouse USB HID descriptor, feature reports, and sketch-level USB
// Digitizer touch + separated wheel report emissions without hardware.
#include <array>
#include <cstdio>
#include <cstring>
#include <string>

#include "Arduino.h"
#include "BLE.h"
#include "USBHID.h"
#include "USBHIDMouse.h"
#include "WiFi.h"
#include "abs_mouse.h"
#include "secrets.h"

extern void setup();
extern void loop();
extern WiFiClient client;
extern WiFiClient candidate;

namespace {

std::string hexBytes(const uint8_t *data, std::size_t len) {
  static constexpr char kDigits[] = "0123456789abcdef";
  std::string out;
  out.reserve(len * 2);
  for (std::size_t i = 0; i < len; ++i) {
    out.push_back(kDigits[(data[i] >> 4) & 0x0f]);
    out.push_back(kDigits[data[i] & 0x0f]);
  }
  return out;
}

void resetAllState() {
  firmware_test::clock_ms = 0;
  firmware_test::usb_mounted = true;
  firmware_test::usb_suspended = false;
  firmware_test::usb_wakeups = 0;
  firmware_test::clients.clear();
  firmware_test::typed_bytes.clear();
  firmware_test::consumer_keys.clear();
  firmware_test::keyboard_presses.clear();
  firmware_test::keyboard_release_all = 0;
  firmware_test::consumer_releases = 0;
  test_hid_reports.clear();
  test_hid_report_cost_ms = 0;
  test_added_desc_len = 0;
  test_mouse_moves.clear();
  test_mouse_events.clear();
  test_mouse_wheels.clear();
}

void pumpLoop() {
  for (int i = 0; i < 200000; ++i) {
    loop();
    if (client.testPending() == 0 && candidate.testPending() == 0) break;
  }
}

void printResults() {
  for (std::size_t idx = 0; idx < firmware_test::clients.size(); ++idx) {
    const std::string &output = firmware_test::clients[idx]->output;
    std::size_t pos = 0;
    while (pos < output.size()) {
      const std::size_t end = output.find('\n', pos);
      const std::string line =
          output.substr(pos, end == std::string::npos ? std::string::npos : end - pos);
      std::printf("reply=%s\n", line.c_str());
      std::printf("creply=%zu:%s\n", idx, line.c_str());
      if (end == std::string::npos) break;
      pos = end + 1;
    }
  }
  std::printf("typed=%s\n", hexBytes(firmware_test::typed_bytes.data(), firmware_test::typed_bytes.size()).c_str());
  std::printf("keyboard_presses=%s\n",
              hexBytes(firmware_test::keyboard_presses.data(), firmware_test::keyboard_presses.size()).c_str());
  std::printf("consumer_releases=%d\n", firmware_test::consumer_releases);
  std::printf("usb_wakeups=%d\n", firmware_test::usb_wakeups);
  for (const TestHidReport &rep : test_hid_reports) {
    std::printf("report=%d:%u:%s\n", rep.id, rep.at_ms, hexBytes(rep.data.data(), rep.data.size()).c_str());
  }
}

std::string authPrefix() { return "hello " + std::string(HID_TOKEN) + "\n"; }

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string scenario = argv[1];

  if (scenario == "descriptor") {
    test_added_desc_len = 0;
    AbsMouse abs;
    std::array<uint8_t, 512> buf{};
    const uint16_t descLen = abs._onGetDescriptor(buf.data());
    uint8_t feat11[4] = {0xff, 0xff, 0xff, 0xff};
    const uint16_t feat11Len = abs._onGetFeature(11, feat11, sizeof(feat11));
    uint8_t featOther[4] = {0xaa};
    const uint16_t featOtherLen = abs._onGetFeature(99, featOther, sizeof(featOther));
    const uint16_t featNullLen = abs._onGetFeature(11, nullptr, 4);
    const uint16_t featZeroLen = abs._onGetFeature(11, featOther, 0);
    std::printf("desc=%s\n", hexBytes(buf.data(), descLen).c_str());
    std::printf("added_desc_len=%zu\n", test_added_desc_len);
    std::printf("feat11=%u:%u\n", static_cast<unsigned>(feat11Len), static_cast<unsigned>(feat11[0]));
    std::printf("feat_rejects=%u,%u,%u\n", static_cast<unsigned>(featOtherLen),
                static_cast<unsigned>(featNullLen), static_cast<unsigned>(featZeroLen));
    return 0;
  }

  if (scenario == "abs_mouse_direct_bounds") {
    resetAllState();
    AbsMouse abs;
    abs.moveTo(-50, 40000);
    // Unpressed moveTo must update internal state without emitting a TouchReport.
    if (abs.held() || !test_hid_reports.empty()) return 1;
    abs.press();
    abs.moveTo(10, 20);
    abs.move(-10, -20);
    abs.move(656, 656);
    abs.moveTo(-1, 50000);
    abs.release();
    if (abs.held()) return 1;
    printResults();
    return 0;
  }

  resetAllState();
  setup();
  loop();
  test_hid_reports.clear();
  firmware_test::consumer_releases = 0;
  firmware_test::usb_wakeups = 0;

  if (scenario == "tap_bounds") {
    testConnect(authPrefix() +
                "1 tap 0 0\n"
                "2 tap 32767 32767\n"
                "3 in_mode usb_abs abs 500 600\n"
                "4 in_mode ble_rel click\n"
                "5 type abc\n"
                "6 key enter\n");
    pumpLoop();
    printResults();
    return 0;
  }

  if (scenario == "usb_abs_move_and_clamp") {
    testConnect(authPrefix() +
                "1 abs 100 200\n"
                "2 press\n"
                "3 move 10 20\n"
                "4 move -50 656\n"
                "5 reset\n");
    pumpLoop();
    printResults();
    return 0;
  }

  if (scenario == "hold_release_and_reset") {
    testConnect(authPrefix() + "1 hold 1234 5678 120\n2 abs 999 888\n3 press\n4 reset\n");
    pumpLoop();
    printResults();
    return 0;
  }

  if (scenario == "unauth_overflow_release") {
    testConnect(std::string(600, 'x') + "\n");
    pumpLoop();
    printResults();
    return 0;
  }

  if (scenario == "hold_interrupted_by_disconnect") {
    testConnect(authPrefix() + "1 hold 4000 5000 5000\n", 120);
    pumpLoop();
    loop();
    printResults();
    return 0;
  }

  if (scenario == "swipe_interrupted_by_disconnect") {
    testConnect(authPrefix() + "1 swipe 100 200 10000 12000 2000\n", 250);
    pumpLoop();
    loop();
    printResults();
    return 0;
  }

  if (scenario == "suspend_release_and_wakeup") {
    // 1) Authenticate & hold active touch before USB enters suspend.
    testConnect(authPrefix() + "1 press\n");
    pumpLoop();
    const std::size_t pressedReports = test_hid_reports.size();
    // 2) Suspend USB while touch is held; loop() arms usbReleasePending & invokes tud_remote_wakeup().
    firmware_test::clock_ms += 20;
    firmware_test::usb_suspended = true;
    loop();
    const std::size_t reportsWhileSuspended = test_hid_reports.size();
    // 3) Reject reconnect while pending USB release cannot flush over suspended bus.
    testConnect(authPrefix() + "2 ping\n");
    pumpLoop();
    const std::size_t reportsAfterReject = test_hid_reports.size();
    // 4) Wake USB bus -> flushSessionRelease() emits neutral tip=0 clear report.
    firmware_test::clock_ms += 50;
    const uint32_t wakeAtMs = firmware_test::clock_ms;
    firmware_test::usb_suspended = false;
    loop();
    // 5) Reconnect after wakeup succeeds normally.
    testConnect(authPrefix() + "3 ping\n");
    pumpLoop();
    std::printf("pressed_reports=%zu\n", pressedReports);
    std::printf("reports_while_suspended=%zu\n", reportsWhileSuspended);
    std::printf("reports_after_reject=%zu\n", reportsAfterReject);
    std::printf("wake_at_ms=%u\n", wakeAtMs);
    printResults();
    return 0;
  }

  if (scenario == "mode_switch_releases_touch") {
    testConnect(authPrefix() + "1 press\n");
    pumpLoop();
    firmware_test::clock_ms += 20;
    firmware_test::usb_suspended = true;
    firmware_ble_stub::pairRelativeOnly();
    loop();
    const std::size_t reportsWhileSuspended = test_hid_reports.size();
    firmware_test::clock_ms += 40;
    const uint32_t wakeAtMs = firmware_test::clock_ms;
    firmware_test::usb_suspended = false;
    loop();
    std::printf("reports_while_suspended=%zu\n", reportsWhileSuspended);
    std::printf("wake_at_ms=%u\n", wakeAtMs);
    printResults();
    return 0;
  }

  if (scenario == "scroll_and_wheel") {
    testConnect(authPrefix() +
                "1 scroll -5 0\n"
                "2 scroll 0 3\n"
                "3 scroll -5 3\n"
                "4 scroll 0 0\n");
    pumpLoop();
    printResults();
    return 0;
  }

  if (scenario.rfind("swipe_", 0) == 0) {
    if (scenario == "swipe_far_min_duration") test_hid_report_cost_ms = 1;
    if (scenario == "swipe_with_report_cost") test_hid_report_cost_ms = 5;
    std::string cmd = "1 swipe 0 0 1000 0 2000\n";
    if (scenario == "swipe_zero_distance") cmd = "1 swipe 500 500 500 500 300\n";
    else if (scenario == "swipe_min_duration") cmd = "1 swipe 0 0 100 0 100\n";
    else if (scenario == "swipe_far_max_duration") cmd = "1 swipe 0 0 32767 0 2000\n";
    else if (scenario == "swipe_far_min_duration") cmd = "1 swipe 0 0 32767 0 100\n";
    else if (scenario == "swipe_short_distance_long_duration") cmd = "1 swipe 0 0 10 0 1500\n";
    else if (scenario == "swipe_diagonal") cmd = "1 swipe 100 200 10100 12200 1000\n";
    else if (scenario == "swipe_vertical_only") cmd = "1 swipe 500 100 500 1100 1000\n";
    testConnect(authPrefix() + cmd);
    pumpLoop();
    printResults();
    return 0;
  }

  return 2;
}
