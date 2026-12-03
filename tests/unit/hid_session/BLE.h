#pragma once

#include "arduino_stubs.h"
#include <array>
#include <functional>
#include <map>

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
    uint16_t getMTU() const { return 517; }
};

class BLEServer;
class BLECharacteristic;
class BLEService;
struct BLEUUID {
    explicit BLEUUID(const char* raw = "") : value(raw ? raw : "") {}
    std::string value;
};
enum BLEProperty { Read = 1, Write = 2, WriteNR = 4, Notify = 8 };
enum class BLEPermission { ReadEncrypted, WriteEncrypted };
using portMUX_TYPE = int;
inline constexpr portMUX_TYPE portMUX_INITIALIZER_UNLOCKED = 0;
inline void taskENTER_CRITICAL(portMUX_TYPE*) {}
inline void taskEXIT_CRITICAL(portMUX_TYPE*) {}
namespace ble_sdk {
inline bool advertising = false;
inline bool advertise_on_disconnect = true;
inline std::vector<TestAddress> bonded_devices;
inline BLEConnInfo peer;
inline std::function<void(BLECharacteristic&, const BLEConnInfo&)> control_write;
inline std::function<void(BLECharacteristic&, const BLEConnInfo&)> voice_control_write;
inline std::function<void(BLECharacteristic&, const BLEConnInfo&)> ota_data_write;
inline std::string control_value;
inline std::vector<std::string> control_replies;
inline std::vector<std::vector<uint8_t>> voice_packets;
inline std::vector<std::array<uint8_t, 5>> mouse_reports;
inline std::function<void(BLEServer, const BLEConnInfo&)> connected;
inline std::function<void(BLEServer, const BLEConnInfo&, uint8_t)> disconnected;
inline std::function<void(BLEServer&, const BLEConnInfo&)> identity;
inline std::function<bool(const BLEConnInfo&)> securityRequest;
inline std::array<std::function<void(BLECharacteristic&, const BLEConnInfo&, uint16_t)>, 6> subscription;
inline std::array<bool, 6> subscribed;
inline std::array<bool, 6> created_input_reports;
inline std::array<bool, 6> created_output_reports;
inline std::array<bool, 6> created_feature_reports;
inline std::array<uint8_t, 6> feature_values;
inline int appearance = -1;
inline std::vector<uint8_t> report_map_bytes;
inline uint8_t failReport = 0;
inline size_t sent = 0;
inline std::array<size_t, 6> sent_by_id;
inline std::vector<std::array<uint8_t, 7>> touch_reports;
inline uint32_t min_notify_interval_ms = 0;
inline uint32_t last_notify_ms = 0;
inline size_t notify_failures = 0;
inline bool disconnect_on_conn_info = false;
inline std::map<std::string, BLEPermission> characteristic_permissions;
}

class BLEServer {
public:
    void onConnect(const decltype(ble_sdk::connected)& callback) { ble_sdk::connected = callback; }
    void onDisconnect(const decltype(ble_sdk::disconnected)& callback) { ble_sdk::disconnected = callback; }
    void onIdentity(const decltype(ble_sdk::identity)& callback) { ble_sdk::identity = callback; }
    BLEConnInfo getConnInfo(uint16_t handle) const {
        if (ble_sdk::disconnect_on_conn_info && handle == ble_sdk::peer.handle) {
            ble_sdk::disconnect_on_conn_info = false;
            const_cast<BLEServer*>(this)->disconnect(handle);
        }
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
    void advertiseOnDisconnect(bool enable) { ble_sdk::advertise_on_disconnect = enable; }
    BLEService createService(BLEUUID, uint16_t);
};

class BLECharacteristic {
public:
    explicit BLECharacteristic(uint8_t id = 0, std::string uuid = "")
        : id_(id), uuid_(std::move(uuid)) {}
    explicit operator bool() const { return true; }
    void onWrite(const decltype(ble_sdk::control_write)& callback) {
        if (id_ == 6) {
            ble_sdk::voice_control_write = callback;
        } else if (uuid_.rfind("b2fe", 0) == 0) {
            ble_sdk::ota_data_write = callback;
        } else {
            ble_sdk::control_write = callback;
        }
    }
    const uint8_t* getValue(size_t* length) const {
        *length = ble_sdk::control_value.size();
        return reinterpret_cast<const uint8_t*>(ble_sdk::control_value.data());
    }
    bool notify(const uint8_t*, size_t) { return true; }
    void setValue(const uint8_t* data, size_t length) {
        if (id_ < ble_sdk::feature_values.size() && data && length >= 1) {
            ble_sdk::feature_values[id_] = data[0];
        }
    }
    void onSubscribe(const decltype(ble_sdk::subscription)::value_type& callback) {
        ble_sdk::subscription[id_] = callback;
    }
    bool isSubscribed(uint16_t handle) const {
        return handle == ble_sdk::peer.handle && ble_sdk::subscribed[id_];
    }
    bool notify(uint16_t handle, const uint8_t* data, size_t length) {
        if (id_ == 0 && handle == ble_sdk::peer.handle) {
            ble_sdk::control_replies.emplace_back(reinterpret_cast<const char*>(data), length);
            return true;
        }
        if (!isSubscribed(handle) || id_ == ble_sdk::failReport) return false;
        if (id_ == 5) {
            ble_sdk::voice_packets.emplace_back(data, data + length);
            return true;
        }
        if (ble_sdk::min_notify_interval_ms &&
            millis() - ble_sdk::last_notify_ms < ble_sdk::min_notify_interval_ms) {
            ++ble_sdk::notify_failures;
            return false;
        }
        ble_sdk::last_notify_ms = millis();
        ++ble_sdk::sent;
        if (id_ < ble_sdk::sent_by_id.size()) ++ble_sdk::sent_by_id[id_];
        if (id_ == 1 && length == 8) keyboard_pressed = std::any_of(data, data + length, [](uint8_t b) { return b; });
        if (id_ == 2 && length == 5) {
            mouse_buttons = data[0];
            std::array<uint8_t, 5> copy{};
            std::memcpy(copy.data(), data, copy.size());
            ble_sdk::mouse_reports.push_back(copy);
        }
        if (id_ == 3 && length == 2) consumer_pressed = data[0] || data[1];
        if (id_ == 4 && length == 7) {
            touch_pressed = (data[0] & 0x01) != 0;
            touch_x = static_cast<uint16_t>(data[2] | (static_cast<uint16_t>(data[3]) << 8));
            touch_y = static_cast<uint16_t>(data[4] | (static_cast<uint16_t>(data[5]) << 8));
            std::array<uint8_t, 7> copy{};
            std::memcpy(copy.data(), data, 7);
            ble_sdk::touch_reports.push_back(copy);
        }
        return true;
    }

private:
    uint8_t id_;
    std::string uuid_;
};

class BLEService {
public:
    explicit operator bool() const { return true; }
    BLECharacteristic createCharacteristic(BLEUUID uuid, int, BLEPermission perm) {
        ble_sdk::characteristic_permissions[uuid.value] = perm;
        if (uuid.value == "e6e2f002-5c8a-4a0e-9a3d-2f1b0c7d8e11") return BLECharacteristic(5, uuid.value);
        if (uuid.value == "e6e2f003-5c8a-4a0e-9a3d-2f1b0c7d8e11") return BLECharacteristic(6, uuid.value);
        return BLECharacteristic(0, uuid.value);
    }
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
    std::vector<TestAddress> getBondedDevices() const { return ble_sdk::bonded_devices; }
    bool deleteBond(const TestAddress& address) {
        auto& devices = ble_sdk::bonded_devices;
        devices.erase(std::remove_if(devices.begin(), devices.end(),
                                     [&](const TestAddress& item) { return item.value == address.value; }),
                      devices.end());
        return true;
    }
    bool deleteAllBonds() {
        ble_sdk::bonded_devices.clear();
        return true;
    }
};

struct BLEAdvertising {
    void setAppearance(int value) { ble_sdk::appearance = value; }
    void setScanResponse(bool) {}
    bool start() { ble_sdk::advertising = true; return true; }
    bool stop() { ble_sdk::advertising = false; return true; }
    bool isAdvertising() const { return ble_sdk::advertising; }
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
    BLECharacteristic featureReport(uint8_t id) {
        if (id < ble_sdk::created_feature_reports.size()) ble_sdk::created_feature_reports[id] = true;
        return BLECharacteristic(id);
    }
};

inline struct {
    bool begin(const char*) { return true; }
    bool setMTU(uint16_t) { return true; }
    BLESecurity getSecurity() { return {}; }
    BLEServer createServer() { return {}; }
    BLEAdvertising getAdvertising() { return {}; }
    void startAdvertising() { ble_sdk::advertising = true; }
} BLE;

namespace ble_sdk {
inline void writeControl(const std::string& value) {
    ble_sdk::control_value = value;
    BLECharacteristic characteristic;
    ble_sdk::control_write(characteristic, peer);
}
inline void connect(uint16_t handle, const char* address) {
    peer = {handle, {address}, false};
    connected(BLEServer{}, peer);
}

inline void approve() {
    peer.secured = true;
    if (!peer.address.value.empty() &&
        std::none_of(bonded_devices.begin(), bonded_devices.end(),
                     [&](const TestAddress& item) { return item.value == peer.address.value; })) {
        bonded_devices.push_back(peer.address);
    }
    BLEServer server;
    identity(server, peer);
}

inline void subscribe(uint8_t id, bool enabled) {
    subscribed[id] = enabled;
    BLECharacteristic report(id);
    subscription[id](report, peer, enabled);
}
}
