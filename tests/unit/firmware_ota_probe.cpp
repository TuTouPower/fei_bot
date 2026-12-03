// Host-side probe for the firmware BLE OTA state machine and protocol validation.
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

#include "ota_service.h"
#include "ota_session.h"
#include "protocol.h"

namespace {

std::vector<uint8_t> fromHex(const std::string &hex) {
  std::vector<uint8_t> out;
  for (std::size_t i = 0; i + 1 < hex.size(); i += 2) {
    out.push_back(static_cast<uint8_t>(std::stoul(hex.substr(i, 2), nullptr, 16)));
  }
  return out;
}

std::string sha256Hex(const std::vector<uint8_t> &bytes) {
  aifei::Sha256 h;
  h.init();
  h.update(bytes.data(), bytes.size());
  uint8_t digest[32];
  h.finish(digest);
  return aifei::Sha256::hexLower(digest);
}

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string mode = argv[1];

  if (mode == "parse") {
    if (argc < 3) return 2;
    const aifei::Parsed parsed = aifei::parseGuardedCommand(argv[2]);
    if (parsed.ok) {
      std::cout << "ok:" << aifei::kindName(parsed.command.kind) << ":" << parsed.command.values[0]
                << ":" << parsed.command.values[1] << ":" << parsed.command.text;
    } else {
      std::cout << "err:" << parsed.error;
    }
    return 0;
  }

  if (mode == "sha256") {
    std::string hexInput;
    std::getline(std::cin, hexInput);
    std::cout << sha256Hex(fromHex(hexInput));
    return 0;
  }

  if (mode == "blocks_input") {
    aifei::OtaSession session;
    std::string err;
    const std::string dummySha(64, 'a');
    if (!session.begin(1024, dummySha, 3 * 1024 * 1024, 512, false, 1, &err)) {
      std::cout << "begin_err:" << err;
      return 0;
    }
    const char *cmds[] = {
        "tap 100 200", "move 10 20", "click",    "scroll -1 0", "home",
        "back",        "wake_set s", "ble_mode rel", "ping",   "status",
        "ota_info",    "ota_abort",  "ota_end",  "reset",
    };
    for (const char *cmd : cmds) {
      const aifei::Parsed p = aifei::parseCommand(cmd);
      std::cout << cmd << "=" << (session.blocksCommand(p.command.kind) ? 1 : 0) << "\n";
    }
    return 0;
  }

  if (mode == "session") {
    // stdin lines:
    //   begin <size> <sha> <max_bytes> <window> <pending_verify> <link_epoch>
    //   chunk <offset> <link_epoch> <hex_payload>
    //   end
    //   abort
    aifei::OtaSession session;
    std::string line;
    while (std::getline(std::cin, line)) {
      if (line.empty()) continue;
      std::istringstream iss(line);
      std::string op;
      iss >> op;
      if (op == "begin") {
        uint32_t size = 0, maxBytes = 0, window = 0, epoch = 0;
        int pending = 0;
        std::string sha;
        iss >> size >> sha >> maxBytes >> window >> pending >> epoch;
        std::string err;
        const bool ok = session.begin(size, sha, maxBytes, window, pending != 0, epoch, &err);
        std::cout << "begin=" << (ok ? "ok" : err) << " active=" << (session.active() ? 1 : 0) << "\n";
      } else if (op == "chunk") {
        uint32_t offset = 0, epoch = 0;
        std::string hexPayload;
        iss >> offset >> epoch >> hexPayload;
        const std::vector<uint8_t> bytes = fromHex(hexPayload);
        bool ack = false;
        std::string err;
        const bool ok = session.feedChunk(offset, bytes.data(), bytes.size(), epoch, &ack, &err);
        std::cout << "chunk=" << (ok ? "ok" : err) << " ack=" << (ack ? 1 : 0)
                  << " rx=" << session.receivedBytes() << " active=" << (session.active() ? 1 : 0)
                  << "\n";
      } else if (op == "end") {
        std::string err;
        const bool ok = session.verifyEnd(&err);
        std::cout << "end=" << (ok ? "ok" : err) << " active=" << (session.active() ? 1 : 0) << "\n";
      } else if (op == "abort") {
        session.abort();
        std::cout << "abort=ok active=" << (session.active() ? 1 : 0) << "\n";
      }
    }
    return 0;
  }

  if (mode == "boot_confirm_and_rollback") {
    // Case 1: subsystemsReady=false triggers immediate invalidation & rollback.
    firmware_ota_stub::reset();
    Preferences::clearAll();
    firmware_test::clock_ms = 100;
    firmware_ota_stub::running_slot = 1;
    firmware_ota_stub::boot_slot = 1;
    firmware_ota_stub::states[0] = ESP_OTA_IMG_VALID;
    firmware_ota_stub::states[1] = ESP_OTA_IMG_PENDING_VERIFY;
    BleOtaService svc1;
    svc1.initBootState();
    svc1.pollBootConfirm(false, true);
    std::printf("c1_inv=%d c1_val=%d c1_slot=%d\n",
                firmware_ota_stub::mark_invalid_rollback_calls,
                firmware_ota_stub::mark_valid_calls, firmware_ota_stub::boot_slot);

    // Case 2: voiceReady=false rolls back after kBootSelfTestTimeoutMs (5000 ms).
    firmware_ota_stub::reset();
    Preferences::clearAll();
    firmware_test::clock_ms = 1000;
    firmware_ota_stub::running_slot = 1;
    firmware_ota_stub::boot_slot = 1;
    firmware_ota_stub::states[0] = ESP_OTA_IMG_VALID;
    firmware_ota_stub::states[1] = ESP_OTA_IMG_PENDING_VERIFY;
    BleOtaService svc2;
    svc2.initBootState();
    firmware_test::clock_ms = 2200;
    svc2.pollBootConfirm(true, false);
    const int midInv = firmware_ota_stub::mark_invalid_rollback_calls;
    const int midVal = firmware_ota_stub::mark_valid_calls;
    firmware_test::clock_ms = 6100;
    svc2.pollBootConfirm(true, false);
    std::printf("c2_mid=%d/%d c2_inv=%d c2_val=%d c2_slot=%d\n", midInv, midVal,
                firmware_ota_stub::mark_invalid_rollback_calls,
                firmware_ota_stub::mark_valid_calls, firmware_ota_stub::boot_slot);

    // Case 3: subsystemsReady && voiceReady confirms valid only after 1000 ms.
    firmware_ota_stub::reset();
    Preferences::clearAll();
    firmware_test::clock_ms = 500;
    firmware_ota_stub::running_slot = 1;
    firmware_ota_stub::boot_slot = 1;
    firmware_ota_stub::states[0] = ESP_OTA_IMG_VALID;
    firmware_ota_stub::states[1] = ESP_OTA_IMG_PENDING_VERIFY;
    {
      Preferences p;
      p.begin("ota", false);
      p.putString("pending_slot", "app1");
      p.putString("pending_sha", std::string(64, 'e').c_str());
    }
    BleOtaService svc3;
    svc3.initBootState();
    firmware_test::clock_ms = 1100;
    svc3.pollBootConfirm(true, true);
    const int earlyVal = firmware_ota_stub::mark_valid_calls;
    firmware_test::clock_ms = 1600;
    svc3.pollBootConfirm(true, true);
    std::printf("c3_early=%d c3_val=%d pending=%d\n", earlyVal,
                firmware_ota_stub::mark_valid_calls, svc3.pendingVerify() ? 1 : 0);
    return 0;
  }

  if (mode == "service_edges") {
    firmware_ota_stub::reset();
    firmware_ble_stub::reset();
    Preferences::clearAll();
    firmware_test::clock_ms = 100;
    BleOtaService svc;
    svc.initBootState();
    BLEServer srv;
    svc.begin(srv, [](const BLEConnInfo &c) -> uint32_t {
      return c.isEncrypted() ? 1U : 0U;
    });

    // Unauthenticated/unencrypted link rejected by beginOta & callback.
    std::vector<uint8_t> img(512, 0x5a);
    img[0] = 0xE9;
    img[1] = 4;
    img[12] = 0x09;
    img[13] = 0x00;
    const std::string sha = sha256Hex(img);
    const String unauth = svc.beginOta(512, sha, 256, 0, 1);

    // Pair link and test malformed packet.
    firmware_ble_stub::peer = {1, {"aa:bb:cc:dd:ee:01"}, true};
    svc.beginOta(512, sha, 256, 1, 1);
    firmware_ble_stub::gatt_notifications.clear();
    firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, {1, 2, 3});
    svc.pollTransfer(1, nullptr, nullptr);
    const std::string malformedMsg(firmware_ble_stub::gatt_notifications.back().second.begin(),
                                   firmware_ble_stub::gatt_notifications.back().second.end());

    // Ring buffer overflow (>19 queued packets before poll).
    svc.beginOta(512, sha, 256, 1, 1);
    firmware_ble_stub::gatt_notifications.clear();
    for (int i = 0; i < 21; ++i) {
      firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, {0, 0, 0, 0, 0x5a});
    }
    svc.pollTransfer(1, nullptr, nullptr);
    const std::string overflowMsg(firmware_ble_stub::gatt_notifications.back().second.begin(),
                                  firmware_ble_stub::gatt_notifications.back().second.end());

    // esp_ota_end failure preserves boot_slot=0.
    firmware_ota_stub::force_end_fail = true;
    svc.beginOta(512, sha, 512, 1, 1);
    std::vector<uint8_t> pkt0(4 + 256, 0);
    std::memcpy(pkt0.data() + 4, img.data(), 256);
    std::vector<uint8_t> pkt1(4 + 256, 0);
    pkt1[1] = 1;
    std::memcpy(pkt1.data() + 4, img.data() + 256, 256);
    firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, pkt0);
    firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, pkt1);
    svc.pollTransfer(1, nullptr, nullptr);
    const String endFail = svc.endOta(1);
    const int failSlot = firmware_ota_stub::boot_slot;

    // kRebooting guard: abortOta must NOT cancel committed restart.
    firmware_ota_stub::force_end_fail = false;
    svc.beginOta(512, sha, 512, 1, 1);
    firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, pkt0);
    firmware_ble_stub::gattWrite(BleOtaService::kDataUuid, pkt1);
    svc.pollTransfer(1, nullptr, nullptr);
    const String endOk = svc.endOta(1);
    const bool duringReboot = svc.rebooting();
    const String endReboot = svc.endOta(1);
    svc.abortOta();
    const bool stillRebooting = svc.rebooting();
    const bool tapBlocked = svc.blocksCommand(aifei::Kind::kTap);
    firmware_test::clock_ms += 300;
    const bool restarted = svc.pollReboot(nullptr);
    std::printf("unauth=%s malformed=%s overflow=%s end_fail=%s fail_slot=%d end_ok=%s rebooting=%d end_reboot=%s still_rebooting=%d tap_blocked=%d restarted=%d\n",
                unauth.c_str(), malformedMsg.c_str(), overflowMsg.c_str(), endFail.c_str(),
                failSlot, endOk.c_str(), duringReboot ? 1 : 0, endReboot.c_str(),
                stillRebooting ? 1 : 0, tapBlocked ? 1 : 0, restarted ? 1 : 0);
    return 0;
  }

  return 2;
}
