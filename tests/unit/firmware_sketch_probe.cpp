// Drives the real unified hid_bridge.ino through the host Arduino/BLE shim.
//
// The sketch is compiled as a separate translation unit, so these scenarios run
// the production processLine/runCommand/loop code, not a copy of it.
#include <cstdio>
#include <string>
#include <vector>

#include "Arduino.h"
#include "BLE.h"
#include "Preferences.h"
#include "USBHID.h"
#include "USBHIDMouse.h"
#include "WiFi.h"
#include "esp_ota_ops.h"
#include "ota_session.h"
#include "secrets.h"

extern WiFiClient client;
extern WiFiClient candidate;
extern void setup();
extern void loop();

namespace {

constexpr const char *kControlUuid = "a1fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01";
constexpr const char *kOtaDataUuid = "b2fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01";
constexpr const char *kOtaNotifyUuid = "b2fe0002-5a1e-4c1f-9a20-3d0b1c2e4f01";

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
  } else if (scenario == "gatt_ota_happy_and_input_lock") {
    firmware_test::usb_mounted = false;
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    {
      Preferences prefs;
      prefs.begin("ble_hid", false);
      prefs.putString("phone", "aa:bb:cc:dd:ee:01");
    }
    setup();
    firmware_ble_stub::pairRelativeOnly(1, "aa:bb:cc:dd:ee:01");
    loop();
    resetLogs();
    firmware_ble_stub::gatt_notifications.clear();

    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    firmware_ble_stub::gattWriteText(kControlUuid, "1 press");
    loop();
    // Build a minimal 512B ESP32-S3 binary.
    std::vector<uint8_t> img(512, 0x5a);
    img[0] = 0xE9;
    img[1] = 4;
    img[12] = 0x09;
    img[13] = 0x00;
    uint8_t digest[32];
    aifei::Sha256 h;
    h.init();
    h.update(img.data(), img.size());
    h.finish(digest);
    const std::string sha = aifei::Sha256::hexLower(digest);

    firmware_ble_stub::gattWriteText(kControlUuid, "2 ota_begin 512 " + sha + " 256");
    loop();
    // While OTA is active, ordinary input commands must be blocked.
    firmware_ble_stub::gattWriteText(kControlUuid, "3 move 10 20");
    loop();

    for (std::size_t off = 0; off < img.size(); off += 256) {
      std::vector<uint8_t> pkt(4 + 256);
      pkt[0] = static_cast<uint8_t>(off & 0xff);
      pkt[1] = static_cast<uint8_t>((off >> 8) & 0xff);
      pkt[2] = static_cast<uint8_t>((off >> 16) & 0xff);
      pkt[3] = static_cast<uint8_t>((off >> 24) & 0xff);
      std::memcpy(pkt.data() + 4, img.data() + off, 256);
      firmware_ble_stub::gattWrite(kOtaDataUuid, pkt);
      loop();
    }
    firmware_ble_stub::gattWriteText(kControlUuid, "4 ota_end");
    loop();
    firmware_test::clock_ms += 300;
    loop();

    uint8_t writtenDigest[32];
    aifei::Sha256 wh;
    wh.init();
    if (!firmware_ota_stub::written_image.empty()) {
      wh.update(firmware_ota_stub::written_image.data(), firmware_ota_stub::written_image.size());
    }
    wh.finish(writtenDigest);
    const std::string writtenSha = aifei::Sha256::hexLower(writtenDigest);
    Preferences verifyPrefs;
    verifyPrefs.begin("ble_hid", true);
    const String savedPhone = verifyPrefs.getString("phone");

    std::string mouseEv;
    for (std::size_t i = 0; i < test_mouse_events.size(); ++i) {
      if (i) mouseEv.push_back(',');
      mouseEv += test_mouse_events[i];
    }
    for (const auto &entry : firmware_ble_stub::gatt_notifications) {
      const std::string msg(entry.second.begin(), entry.second.end());
      std::printf("gatt=%s|%s\n", entry.first == kOtaNotifyUuid ? "ota" : "ctrl", msg.c_str());
    }
    std::printf("boot_slot=%d ota_open=%d written=%zu restarts=%d mouse_events=%s last_buttons=%u sha_match=%d nvs_phone=%s\n",
                firmware_ota_stub::boot_slot, firmware_ota_stub::ota_open ? 1 : 0,
                firmware_ota_stub::written_image.size(), firmware_ota_stub::restart_calls,
                mouseEv.c_str(), static_cast<unsigned>(firmware_ble_stub::last_mouse_buttons),
                writtenSha == sha ? 1 : 0, savedPhone.c_str());
  } else if (scenario == "gatt_ota_disconnect_and_abort_unlock") {
    firmware_test::usb_mounted = false;
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    setup();
    firmware_ble_stub::pairRelativeOnly(1, "aa:bb:cc:dd:ee:01");
    loop();
    resetLogs();
    firmware_ble_stub::gatt_notifications.clear();

    std::vector<uint8_t> img(512, 0x5a);
    img[0] = 0xE9;
    img[1] = 4;
    img[12] = 0x09;
    img[13] = 0x00;
    uint8_t digest[32];
    aifei::Sha256 h;
    h.init();
    h.update(img.data(), img.size());
    h.finish(digest);
    const std::string goodSha = aifei::Sha256::hexLower(digest);
    const std::string sha(64, 'b');

    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    firmware_ble_stub::gattWriteText(kControlUuid, "1 ota_begin 512 " + sha + " 256");
    loop();
    std::vector<uint8_t> pkt(4 + 256);
    std::memcpy(pkt.data() + 4, img.data(), 256);
    firmware_ble_stub::gattWrite(kOtaDataUuid, pkt);
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "2 ota_abort");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "3 move 5 0");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "4 ota_begin 512 " + sha + " 256");
    loop();
    // Simulate peer disconnect during active OTA.
    BLEServer srv;
    srv.disconnect(1);
    loop();
    const int afterDiscBootSlot = firmware_ota_stub::boot_slot;
    const int afterDiscAborts = firmware_ota_stub::abort_calls;
    const int afterDiscOpen = firmware_ota_stub::ota_open ? 1 : 0;

    // Reconnect after OTA disconnect, verify HID works and a new OTA succeeds cleanly.
    firmware_ble_stub::pairRelativeOnly(2, "aa:bb:cc:dd:ee:01");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    firmware_ble_stub::gattWriteText(kControlUuid, "5 move 15 0");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "6 ota_begin 512 " + goodSha + " 512");
    loop();
    std::vector<uint8_t> fullPkt0(4 + 256, 0);
    std::memcpy(fullPkt0.data() + 4, img.data(), 256);
    std::vector<uint8_t> fullPkt1(4 + 256, 0);
    fullPkt1[1] = 1;
    std::memcpy(fullPkt1.data() + 4, img.data() + 256, 256);
    firmware_ble_stub::gattWrite(kOtaDataUuid, fullPkt0);
    loop();
    firmware_ble_stub::gattWrite(kOtaDataUuid, fullPkt1);
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "7 ota_end");
    loop();
    std::printf("disc_slot=%d aborts=%d disc_open=%d final_slot=%d\n",
                afterDiscBootSlot, afterDiscAborts, afterDiscOpen, firmware_ota_stub::boot_slot);
    for (const auto &entry : firmware_ble_stub::gatt_notifications) {
      const std::string msg(entry.second.begin(), entry.second.end());
      std::printf("gatt=%s|%s\n", entry.first == kOtaNotifyUuid ? "ota" : "ctrl", msg.c_str());
    }
  } else if (scenario == "gatt_ota_auth_and_security_guards") {
    firmware_test::usb_mounted = false;
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    setup();
    loop();
    resetLogs();
    firmware_ble_stub::gatt_notifications.clear();

    std::vector<uint8_t> img(512, 0x5a);
    img[0] = 0xE9;
    img[1] = 4;
    img[12] = 0x09;
    img[13] = 0x00;
    uint8_t digest[32];
    aifei::Sha256 h;
    h.init();
    h.update(img.data(), img.size());
    h.finish(digest);
    const std::string sha = aifei::Sha256::hexLower(digest);

    // 1. Unencrypted peer write attempts must be blocked by GATT permissions.
    {
      BLEServer srv;
      firmware_ble_stub::peer = {1, {"aa:bb:cc:dd:ee:01"}, false};
      if (firmware_ble_stub::on_connected) firmware_ble_stub::on_connected(srv, firmware_ble_stub::peer);
      firmware_ble_stub::gattWriteText(kControlUuid, "1 ota_info");
      firmware_ble_stub::gattWriteText(kControlUuid, "2 ota_begin 512 " + sha);
      firmware_ble_stub::gattWrite(kOtaDataUuid, {0, 0, 0, 0, 0x5a});
      loop();
      srv.disconnect(1);
      loop();
    }
    const int rejectedUnenc = firmware_ble_stub::rejected_unencrypted_writes;
    const int unencOpen = firmware_ota_stub::ota_open ? 1 : 0;

    // 2. Encrypted peer without `hello` (and after 10s idle timeout) rejects all OTA commands.
    firmware_ble_stub::pairRelativeOnly(1, "aa:bb:cc:dd:ee:01");
    loop();
    firmware_ble_stub::gatt_notifications.clear();
    firmware_ble_stub::gattWriteText(kControlUuid, "1 ota_info");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "2 ota_begin 512 " + sha);
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "3 ota_end");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "4 ota_abort");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "hello wrong_token");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    loop();
    firmware_test::clock_ms += 10005;
    firmware_ble_stub::gattWriteText(kControlUuid, "5 ota_begin 512 " + sha);
    loop();
    const int unauthOpen = firmware_ota_stub::ota_open ? 1 : 0;

    // 3. Wi-Fi TCP must refuse BLE-only OTA commands.
    testConnect(auth() + "1 ota_begin 512 " + sha + "\n2 ota_end\n3 ota_abort\n");
    pump();

    // 4. Complete OTA then test 250ms kRebooting grace window: ota_abort & disconnect must NOT cancel restart.
    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "6 ota_begin 512 " + sha + " 512");
    loop();
    std::vector<uint8_t> pkt0(4 + 256, 0);
    std::memcpy(pkt0.data() + 4, img.data(), 256);
    std::vector<uint8_t> pkt1(4 + 256, 0);
    pkt1[1] = 1;
    std::memcpy(pkt1.data() + 4, img.data() + 256, 256);
    firmware_ble_stub::gattWrite(kOtaDataUuid, pkt0);
    loop();
    firmware_ble_stub::gattWrite(kOtaDataUuid, pkt1);
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "7 ota_end");
    loop();
    firmware_ble_stub::gattWriteText(kControlUuid, "8 ota_abort");
    loop();
    BLEServer srv;
    srv.disconnect(1);
    loop();
    firmware_test::clock_ms += 300;
    loop();

    for (const auto &entry : firmware_ble_stub::gatt_notifications) {
      const std::string msg(entry.second.begin(), entry.second.end());
      std::printf("gatt=%s|%s\n", entry.first == kOtaNotifyUuid ? "ota" : "ctrl", msg.c_str());
    }
    printReplies();
    std::printf("rejected_unenc=%d unenc_open=%d unauth_open=%d boot_slot=%d restarts=%d\n",
                rejectedUnenc, unencOpen, unauthOpen, firmware_ota_stub::boot_slot,
                firmware_ota_stub::restart_calls);
  } else if (scenario == "ota_boot_confirm_and_rollback_report") {
    firmware_test::usb_mounted = false;
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    // Simulate first boot into app1 in PENDING_VERIFY state.
    firmware_ota_stub::running_slot = 1;
    firmware_ota_stub::boot_slot = 1;
    firmware_ota_stub::states[0] = ESP_OTA_IMG_VALID;
    firmware_ota_stub::states[1] = ESP_OTA_IMG_PENDING_VERIFY;
    Preferences p;
    p.begin("ota", false);
    p.putString("pending_slot", "app1");
    p.putString("pending_sha", std::string(64, 'c').c_str());

    setup();
    loop();
    const int beforeConfirmCalls = firmware_ota_stub::mark_valid_calls;
    firmware_test::clock_ms += 1100;
    loop();
    const int afterConfirmCalls = firmware_ota_stub::mark_valid_calls;

    // Now simulate a failed boot that rolled back to app0 with last_invalid=app1.
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    p.begin("ota", false);
    p.putString("pending_slot", "app1");
    p.putString("pending_sha", std::string(64, 'd').c_str());
    firmware_ota_stub::running_slot = 0;
    firmware_ota_stub::last_invalid_slot = 1;
    setup();
    firmware_ble_stub::pairRelativeOnly(1, "aa:bb:cc:dd:ee:01");
    loop();
    firmware_ble_stub::gatt_notifications.clear();
    firmware_ble_stub::gattWriteText(kControlUuid, "hello " + std::string(HID_TOKEN));
    firmware_ble_stub::gattWriteText(kControlUuid, "1 ota_info");
    loop();
    std::printf("confirm_before=%d confirm_after=%d\n", beforeConfirmCalls, afterConfirmCalls);
    for (const auto &entry : firmware_ble_stub::gatt_notifications) {
      const std::string msg(entry.second.begin(), entry.second.end());
      std::printf("gatt=%s|%s\n", entry.first == kOtaNotifyUuid ? "ota" : "ctrl", msg.c_str());
    }
  } else {
    std::fprintf(stderr, "unknown scenario\n");
    return 2;
  }
  return 0;
}
