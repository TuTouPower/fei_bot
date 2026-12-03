#include <deque>
#include <string>
#include <utility>
#include <vector>
#include <memory>

#include "Arduino.h"
#include "ESPmDNS.h"
#include "USB.h"
#include "USBHID.h"
#include "WiFi.h"

namespace firmware_test {
uint32_t clock_ms = 0;
std::vector<uint8_t> typed_bytes;
std::vector<uint32_t> consumer_keys;
std::vector<uint8_t> keyboard_presses;
int keyboard_release_all = 0;
int consumer_releases = 0;
std::string serial_output;
bool usb_mounted = true;
bool usb_suspended = false;
bool button_pressed = false;
int usb_wakeups = 0;
std::vector<std::shared_ptr<TestClientState>> clients;
}  // namespace firmware_test

SerialStub Serial;
EspStub ESP;
WiFiStub WiFi;
MDNSStub MDNS;
USBStub USB;
std::vector<TestHidReport> test_hid_reports;
std::vector<std::pair<int, int>> test_mouse_moves;
std::vector<std::string> test_mouse_events;
uint32_t test_move_overhead_ms = 0;
uint32_t test_hid_report_cost_ms = 0;
std::size_t test_added_desc_len = 0;
std::vector<std::pair<int, int>> test_mouse_wheels;

namespace {
std::deque<std::shared_ptr<TestClientState>> pending;
}  // namespace

void testConnect(const std::string &input, uint32_t close_at_ms) {
  auto state = std::make_shared<TestClientState>();
  state->input = input;
  state->close_at_ms = close_at_ms;
  firmware_test::clients.push_back(state);
  pending.push_back(state);
}

WiFiClient WiFiServer::available() {
  if (pending.empty()) return WiFiClient();
  auto state = pending.front();
  pending.pop_front();
  return WiFiClient(state);
}
