#pragma once

#include "arduino_stubs.h"
#include <array>
#include <functional>

struct TestAddress {
    std::string value;
    std::string toString() const { return value; }
};

struct BLEConnInfo {
    uint16_t handle = 0xffff;
    TestAddress address;
    bool secured = false;
    uint16_t getHandle() const { return handle; }
    TestAddress getAddress() const { return address; }
    TestAddress getIdAddress() const { return address; }
    bool isEncrypted() const { return secured; }
    bool isBonded() const { return secured; }
};

class BLEServer;
class BLECharacteristic;
class BLEService;
struct BLEUUID { explicit BLEUUID(const char*) {} };
enum BLEProperty { Read = 1, Write = 2, WriteNR = 4, Notify = 8 };
enum class BLEPermission { ReadEncrypted, WriteEncrypted };
using portMUX_TYPE = int;
inline constexpr portMUX_TYPE portMUX_INITIALIZER_UNLOCKED = 0;
inline void taskENTER_CRITICAL(portMUX_TYPE*) {}
inline void taskEXIT_CRITICAL(portMUX_TYPE*) {}
namespace ble_sdk {
inline BLEConnInfo peer;
inline std::function<void(BLEServer, const BLEConnInfo&)> connected;
inline std::function<void(BLEServer, const BLEConnInfo&, uint8_t)> disconnected;
inline std::function<void(BLEServer&, const BLEConnInfo&)> identity;
inline std::function<bool(const BLEConnInfo&)> securityRequest;
inline std::array<std::function<void(BLECharacteristic&, const BLEConnInfo&, uint16_t)>, 4> subscription;
inline std::array<bool, 4> subscribed;
inline std::array<bool, 4> created_input_reports;
inline std::array<bool, 4> created_output_reports;
inline int appearance = -1;
inline std::vector<uint8_t> report_map_bytes;
inline uint8_t failReport = 0;
inline size_t sent = 0;
inline std::array<size_t, 4> sent_by_id;
inline uint32_t min_notify_interval_ms = 0;
inline uint32_t last_notify_ms = 0;
inline size_t notify_failures = 0;
}

class BLEServer {
public:
    void onConnect(const decltype(ble_sdk::connected)& callback) { ble_sdk::connected = callback; }
    void onDisconnect(const decltype(ble_sdk::disconnected)& callback) { ble_sdk::disconnected = callback; }
    void onIdentity(const decltype(ble_sdk::identity)& callback) { ble_sdk::identity = callback; }
    BLEConnInfo getConnInfo(uint16_t handle) const {
        return handle == ble_sdk::peer.handle ? ble_sdk::peer : BLEConnInfo{};
    }
    bool disconnect(uint16_t handle) {
        if (handle != ble_sdk::peer.handle) return false;
        const auto old = std::exchange(ble_sdk::peer, {});
        ble_sdk::subscribed = {};
        ble_sdk::disconnected(*this, old, 0);
        return true;
    }
    void start() {}
    BLEService createService(BLEUUID, uint16_t);
};

class BLECharacteristic {
public:
    explicit BLECharacteristic(uint8_t id = 0) : id_(id) {}
    explicit operator bool() const { return true; }
    void onWrite(const std::function<void(BLECharacteristic&, const BLEConnInfo&)>&) {}
    const uint8_t* getValue(size_t* length) const { *length = 0; return nullptr; }
    bool notify(const uint8_t*, size_t) { return true; }
    void setValue(const uint8_t*, size_t) {}
    void onSubscribe(const decltype(ble_sdk::subscription)::value_type& callback) {
        ble_sdk::subscription[id_] = callback;
    }
    bool isSubscribed(uint16_t handle) const {
        return handle == ble_sdk::peer.handle && ble_sdk::subscribed[id_];
    }
    bool notify(uint16_t handle, const uint8_t* data, size_t length) {
        if (!isSubscribed(handle) || id_ == ble_sdk::failReport) return false;
        if (ble_sdk::min_notify_interval_ms &&
            millis() - ble_sdk::last_notify_ms < ble_sdk::min_notify_interval_ms) {
            ++ble_sdk::notify_failures;
            return false;
        }
        ble_sdk::last_notify_ms = millis();
        ++ble_sdk::sent;
        if (id_ < ble_sdk::sent_by_id.size()) ++ble_sdk::sent_by_id[id_];
        if (id_ == 1 && length == 8) keyboard_pressed = std::any_of(data, data + length, [](uint8_t b) { return b; });
        if (id_ == 2 && length == 5) mouse_buttons = data[0];
        if (id_ == 3 && length == 2) consumer_pressed = data[0] || data[1];
        return true;
    }

private:
    uint8_t id_;
};

class BLEService {
public:
    explicit operator bool() const { return true; }
    BLECharacteristic createCharacteristic(BLEUUID, int, BLEPermission) { return BLECharacteristic(); }
};

inline BLEService BLEServer::createService(BLEUUID, uint16_t) { return {}; }

enum class BLEIOCapability { NoInputNoOutput };
inline constexpr int BLE_APPEARANCE_HID_GENERIC = 0x03C0;
inline constexpr int BLE_APPEARANCE_HID_MOUSE = 0x03C2;

struct BLESecurity {
    void setIOCapability(BLEIOCapability) {}
    void setAuthenticationMode(bool, bool, bool) {}
    void onSecurityRequest(const decltype(ble_sdk::securityRequest)& callback) {
        ble_sdk::securityRequest = callback;
    }
};

struct BLEAdvertising {
    void setAppearance(int value) { ble_sdk::appearance = value; }
    void setScanResponse(bool) {}
    bool start() { return true; }
};

struct BLEHIDDevice {
    explicit BLEHIDDevice(BLEServer) {}
    void manufacturer(const char*) {}
    void hidInfo(int, int) {}
    void reportMap(const uint8_t* data, size_t size) {
        ble_sdk::report_map_bytes.assign(data, data + size);
    }
    void setBatteryLevel(int) {}
    BLECharacteristic inputReport(uint8_t id) {
        if (id < ble_sdk::created_input_reports.size()) ble_sdk::created_input_reports[id] = true;
        return BLECharacteristic(id);
    }
    BLECharacteristic outputReport(uint8_t id) {
        if (id < ble_sdk::created_output_reports.size()) ble_sdk::created_output_reports[id] = true;
        return BLECharacteristic(id);
    }
};

inline struct {
    bool begin(const char*) { return true; }
    bool setMTU(uint16_t) { return true; }
    BLESecurity getSecurity() { return {}; }
    BLEServer createServer() { return {}; }
    BLEAdvertising getAdvertising() { return {}; }
    void startAdvertising() {}
} BLE;

namespace ble_sdk {
inline void connect(uint16_t handle, const char* address) {
    peer = {handle, {address}, false};
    connected(BLEServer{}, peer);
}

inline void approve() {
    peer.secured = true;
    BLEServer server;
    identity(server, peer);
}

inline void subscribe(uint8_t id, bool enabled) {
    subscribed[id] = enabled;
    BLECharacteristic report(id);
    subscription[id](report, peer, enabled);
}
}
