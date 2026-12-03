#pragma once

#include <array>
#include <cstdint>
#include <cstring>
#include <functional>
#include <map>
#include <string>
#include <utility>
#include <vector>

#include "Arduino.h"
#include "USBHIDMouse.h"
#include "tusb.h"

struct TestBleAddress {
  std::string value;
  std::string toString() const { return value; }
};

struct BLEConnInfo {
  uint16_t handle = 0xffff;
  TestBleAddress address;
  bool secured = false;
  uint16_t getHandle() const { return handle; }
  TestBleAddress getAddress() const { return address; }
  TestBleAddress getIdAddress() const { return address; }
  bool isEncrypted() const { return secured; }
  bool isBonded() const { return secured; }
};

class BLEServer;
class BLECharacteristic;
class BLEService;
struct BLEUUID {
  explicit BLEUUID(const char *v) : value(v ? v : "") {}
  std::string value;
};
enum BLEProperty { Read = 1, Write = 2, WriteNR = 4, Notify = 8 };
enum class BLEPermission { ReadEncrypted, WriteEncrypted };

namespace firmware_ble_stub {
inline BLEConnInfo peer;
inline uint8_t last_mouse_buttons = 0;
inline bool advertising = false;
inline bool advertise_on_disconnect = true;
inline std::vector<TestBleAddress> bonded_devices;
inline std::function<void(BLEServer, const BLEConnInfo &)> on_connected;
inline std::function<void(BLEServer, const BLEConnInfo &, uint8_t)> on_disconnected;
inline std::function<void(BLEServer &, const BLEConnInfo &)> on_identity;
inline std::function<bool(const BLEConnInfo &)> on_security_request;
inline std::array<std::function<void(BLECharacteristic &, const BLEConnInfo &, uint16_t)>, 6> on_sub;
inline std::array<bool, 6> subscribed{};
inline std::map<std::string, std::function<void(BLECharacteristic &, const BLEConnInfo &)>>
    gatt_write_callbacks;
inline std::vector<std::pair<std::string, std::vector<uint8_t>>> gatt_notifications;
inline std::map<std::string, BLEPermission> characteristic_permissions;
inline int rejected_unencrypted_writes = 0;

inline void reset() {
  peer = {};
  last_mouse_buttons = 0;
  advertising = false;
  advertise_on_disconnect = true;
  bonded_devices.clear();
  subscribed.fill(false);
  gatt_write_callbacks.clear();
  gatt_notifications.clear();
  characteristic_permissions.clear();
  rejected_unencrypted_writes = 0;
}
}  // namespace firmware_ble_stub

class BLECharacteristic {
 public:
  explicit BLECharacteristic(uint8_t report = 0, std::string uuid = "")
      : report_(report), uuid_(std::move(uuid)) {}
  explicit operator bool() const { return true; }
  void onSubscribe(std::function<void(BLECharacteristic &, const BLEConnInfo &, uint16_t)> cb) {
    if (report_ < firmware_ble_stub::on_sub.size()) firmware_ble_stub::on_sub[report_] = std::move(cb);
  }
  void onWrite(std::function<void(BLECharacteristic &, const BLEConnInfo &)> cb) {
    if (!uuid_.empty()) firmware_ble_stub::gatt_write_callbacks[uuid_] = std::move(cb);
  }
  void testSetRx(const uint8_t *data, size_t len) {
    if (data && len) rx_.assign(data, data + len);
    else rx_.clear();
  }
  const uint8_t *getValue(size_t *length) const {
    if (length) *length = rx_.size();
    return rx_.empty() ? nullptr : rx_.data();
  }
  void setValue(const uint8_t *, size_t) {}
  bool isSubscribed(uint16_t handle) const {
    return handle == firmware_ble_stub::peer.handle &&
           report_ < firmware_ble_stub::subscribed.size() &&
           firmware_ble_stub::subscribed[report_];
  }
  bool notify(const uint8_t *, size_t) { return true; }
  bool notify(uint16_t handle, const uint8_t *data, size_t size) {
    if (report_ == 0 && handle == firmware_ble_stub::peer.handle) {
      if (data && size) {
        firmware_ble_stub::gatt_notifications.emplace_back(
            uuid_, std::vector<uint8_t>(data, data + size));
      }
      return true;
    }
    if (!firmware_ble_stub::peer.secured || !isSubscribed(handle)) return false;
    if (report_ == 2 && size == sizeof(hid_mouse_report_t)) {
      hid_mouse_report_t rep{};
      std::memcpy(&rep, data, sizeof(rep));
      const uint8_t prev = firmware_ble_stub::last_mouse_buttons;
      firmware_ble_stub::last_mouse_buttons = rep.buttons;
      if ((rep.buttons & MOUSE_LEFT) && !(prev & MOUSE_LEFT)) {
        test_mouse_events.push_back("press:1");
      } else if (!(rep.buttons & MOUSE_LEFT) && (prev & MOUSE_LEFT)) {
        test_mouse_events.push_back("release:1");
      } else if (rep.buttons == 0 && rep.x == 0 && rep.y == 0 && rep.wheel == 0 && rep.pan == 0) {
        test_mouse_events.push_back("release:neutral");
      }
      if (rep.x || rep.y) {
        test_mouse_moves.push_back({static_cast<int>(rep.x), static_cast<int>(rep.y)});
        firmware_test::clock_ms += test_move_overhead_ms;
      }
      if (rep.wheel || rep.pan) {
        test_mouse_wheels.push_back({static_cast<int>(rep.wheel), static_cast<int>(rep.pan)});
      }
    } else if (report_ == 3 && size == 2) {
      const uint16_t usage = static_cast<uint16_t>(data[0] | (static_cast<uint16_t>(data[1]) << 8));
      if (usage == 0) {
        firmware_test::consumer_releases++;
      } else {
        firmware_test::consumer_keys.push_back(usage);
      }
    }
    return true;
  }

 private:
  uint8_t report_;
  std::string uuid_;
  std::vector<uint8_t> rx_;
};

class BLEService {
 public:
  explicit operator bool() const { return true; }
  BLECharacteristic createCharacteristic(BLEUUID uuid, int, BLEPermission perm) {
    firmware_ble_stub::characteristic_permissions[uuid.value] = perm;
    return BLECharacteristic(0, uuid.value);
  }
};

class BLEServer {
 public:
  explicit operator bool() const { return true; }
  void onConnect(std::function<void(BLEServer, const BLEConnInfo &)> cb) {
    firmware_ble_stub::on_connected = std::move(cb);
  }
  void onDisconnect(std::function<void(BLEServer, const BLEConnInfo &, uint8_t)> cb) {
    firmware_ble_stub::on_disconnected = std::move(cb);
  }
  void onIdentity(std::function<void(BLEServer &, const BLEConnInfo &)> cb) {
    firmware_ble_stub::on_identity = std::move(cb);
  }
  BLEConnInfo getConnInfo(uint16_t handle) const {
    return handle == firmware_ble_stub::peer.handle ? firmware_ble_stub::peer : BLEConnInfo{};
  }
  bool disconnect(uint16_t handle) {
    if (firmware_ble_stub::peer.handle != handle) return false;
    const BLEConnInfo old = firmware_ble_stub::peer;
    firmware_ble_stub::peer = {};
    firmware_ble_stub::subscribed.fill(false);
    if (firmware_ble_stub::on_disconnected) firmware_ble_stub::on_disconnected(*this, old, 0);
    return true;
  }
  void start() {}
  void advertiseOnDisconnect(bool enable) { firmware_ble_stub::advertise_on_disconnect = enable; }
  BLEService createService(BLEUUID, uint16_t) { return {}; }
};

class BLEHIDDevice {
 public:
  explicit BLEHIDDevice(BLEServer) {}
  void manufacturer(const char *) {}
  void hidInfo(int, int) {}
  void reportMap(const uint8_t *, size_t) {}
  void setBatteryLevel(int) {}
  BLECharacteristic inputReport(uint8_t id) { return BLECharacteristic(id); }
  BLECharacteristic outputReport(uint8_t id) { return BLECharacteristic(id); }
  BLECharacteristic featureReport(uint8_t id) { return BLECharacteristic(id); }
};

class BLEAdvertising {
 public:
  void setAppearance(int) {}
  void setScanResponse(bool) {}
  bool start() {
    firmware_ble_stub::advertising = true;
    return true;
  }
  bool stop() {
    firmware_ble_stub::advertising = false;
    return true;
  }
  bool isAdvertising() const { return firmware_ble_stub::advertising; }
};

enum class BLEIOCapability { NoInputNoOutput };
class BLESecurity {
 public:
  void setIOCapability(BLEIOCapability) {}
  void setAuthenticationMode(bool, bool, bool) {}
  void onSecurityRequest(std::function<bool(const BLEConnInfo &)> cb) {
    firmware_ble_stub::on_security_request = std::move(cb);
  }
  std::vector<TestBleAddress> getBondedDevices() const {
    return firmware_ble_stub::bonded_devices;
  }
  bool deleteBond(const TestBleAddress &address) {
    auto &devices = firmware_ble_stub::bonded_devices;
    devices.erase(std::remove_if(devices.begin(), devices.end(),
                                 [&](const TestBleAddress &item) {
                                   return item.value == address.value;
                                 }),
                  devices.end());
    return true;
  }
  bool deleteAllBonds() {
    firmware_ble_stub::bonded_devices.clear();
    return true;
  }
};

inline constexpr int BLE_APPEARANCE_HID_MOUSE = 0x03C2;

class BLEStub {
 public:
  bool begin(const char *) { return true; }
  bool setMTU(uint16_t) { return true; }
  BLESecurity getSecurity() { return {}; }
  BLEServer createServer() { return {}; }
  BLEAdvertising getAdvertising() { return {}; }
  void startAdvertising() { firmware_ble_stub::advertising = true; }
};

inline BLEStub BLE;

namespace firmware_ble_stub {
inline void pairRelativeOnly(uint16_t handle = 1, const char *addr = "12:34:56:78:9a:bc") {
  peer = {handle, {addr}, false};
  BLEServer server;
  if (on_connected) on_connected(server, peer);
  if (on_security_request) on_security_request(peer);
  peer.secured = true;
  bonded_devices.push_back({addr});
  if (on_identity) on_identity(server, peer);
  for (uint8_t id : {uint8_t(2), uint8_t(3)}) {
    subscribed[id] = true;
    BLECharacteristic ch(id);
    if (on_sub[id]) on_sub[id](ch, peer, 1);
  }
  firmware_test::clock_ms += 20;
}

inline void gattWrite(const std::string &uuid, const std::vector<uint8_t> &data) {
  auto permIt = characteristic_permissions.find(uuid);
  if (permIt != characteristic_permissions.end() &&
      permIt->second == BLEPermission::WriteEncrypted && !peer.secured) {
    ++rejected_unencrypted_writes;
    return;
  }
  auto it = gatt_write_callbacks.find(uuid);
  if (it == gatt_write_callbacks.end()) return;
  BLECharacteristic chr(0, uuid);
  chr.testSetRx(data.data(), data.size());
  it->second(chr, peer);
}

inline void gattWriteText(const std::string &uuid, const std::string &text) {
  gattWrite(uuid, std::vector<uint8_t>(text.begin(), text.end()));
}
}  // namespace firmware_ble_stub
