#pragma once

#include <BLE.h>
#include <Preferences.h>
#include <atomic>
#include <functional>
#include <tusb.h>

#ifndef DUAL_MODE
#define DUAL_MODE 0
#endif

#ifndef ENABLE_KEYBOARD
#define ENABLE_KEYBOARD (!DUAL_MODE)
#endif

#if ENABLE_KEYBOARD
#include <USBHIDKeyboard.h>
#include <keyboardLayout/KeyboardLayout.h>
#endif

class BleHid {
public:
  enum Report : uint8_t { Keyboard = 1, Mouse, Consumer };

  bool begin(const std::function<void(BLEServer)> &configureServer = {}) {
    if (!preferences_.begin("ble_hid", false) || !BLE.begin("AI Fei Bluetooth HID")) return false;
    owner_ = preferences_.getString("phone");
    auto security = BLE.getSecurity();
    security.setIOCapability(BLEIOCapability::NoInputNoOutput);
    security.setAuthenticationMode(true, false, true);
    security.onSecurityRequest([this](const BLEConnInfo &peer) {
      return owner_.isEmpty() || matchesOwner(peer);
    });

    server_ = BLE.createServer();
    server_.onConnect([this](BLEServer server, const BLEConnInfo &peer) {
      if (peer_.load() != NO_PEER) {
        server.disconnect(peer.getHandle());
        return;
      }
      handshakeStarted_.store(millis());
      ++linkEpoch_;
      peer_.store(peer.getHandle());
      ++epoch_;
    });
    server_.onIdentity([this](BLEServer &server, const BLEConnInfo &peer) {
      if (peer.getHandle() != peer_.load() || !peer.isEncrypted()) return;
      if (owner_.isEmpty() && peer.isBonded()) {
        const String address(peer.getIdAddress().toString().c_str());
        if (preferences_.putString("phone", address)) owner_ = address;
      }
      if (!matchesOwner(peer)) {
        server.disconnect(peer.getHandle());
        return;
      }
      authorized_.store(peer.getHandle());
    });
    server_.onDisconnect([this](BLEServer, const BLEConnInfo &peer, uint8_t) {
      uint32_t leaving = peer.getHandle();
      if (peer_.compare_exchange_strong(leaving, NO_PEER)) {
        authorized_.store(NO_PEER);
        ++linkEpoch_;
        ++epoch_;
        BLE.startAdvertising();
      }
    });

    static constexpr uint8_t reportMap[] = {
#if ENABLE_KEYBOARD
      TUD_HID_REPORT_DESC_KEYBOARD(HID_REPORT_ID(Keyboard)),
#endif
      TUD_HID_REPORT_DESC_MOUSE(HID_REPORT_ID(Mouse)),
      TUD_HID_REPORT_DESC_CONSUMER(HID_REPORT_ID(Consumer)),
    };
    BLEHIDDevice hid(server_);
    hid.manufacturer("AI Fei");
    hid.hidInfo(0, 0x02);
    hid.reportMap(reportMap, sizeof(reportMap));
    hid.setBatteryLevel(100);
#if ENABLE_KEYBOARD
    reports_[Keyboard] = hid.inputReport(Keyboard);
    auto keyboardLeds = hid.outputReport(Keyboard);
    uint8_t leds = 0;
    keyboardLeds.setValue(&leds, sizeof(leds));
#endif
    reports_[Mouse] = hid.inputReport(Mouse);
    reports_[Consumer] = hid.inputReport(Consumer);
#if ENABLE_KEYBOARD
    initReport(Keyboard, sizeof(hid_keyboard_report_t));
#endif
    initReport(Mouse, sizeof(hid_mouse_report_t));
    initReport(Consumer, sizeof(uint16_t));
    // 额外服务必须在 server.start() 之前注册，才能出现在 GATT 表中。
    if (configureServer) configureServer(server_);
    server_.start();

    auto advertising = BLE.getAdvertising();
#if ENABLE_KEYBOARD
    advertising.setAppearance(BLE_APPEARANCE_HID_GENERIC);
#else
    advertising.setAppearance(BLE_APPEARANCE_HID_MOUSE);
#endif
    advertising.setScanResponse(true);
    return static_cast<bool>(advertising.start());
  }

  void service() {
    const uint32_t handle = peer_.load();
    if (handle != NO_PEER && handle != authorized_.load() &&
        millis() - handshakeStarted_.load() >= 10000) {
      handshakeStarted_.store(millis());
      server_.disconnect(handle);
    }
  }

  bool ready() const {
    const uint32_t handle = peer_.load();
    return armedEpoch_ == epoch_.load() && linkReady(handle);
  }

  uint32_t ownerLink(const BLEConnInfo &peer) const {
    const uint32_t link = linkEpoch_.load();
    return authorized_.load() == peer.getHandle() && peer.isEncrypted() &&
                   link == linkEpoch_.load()
               ? link
               : 0;
  }

  uint32_t ownerLink(uint16_t *connection = nullptr) const {
    const uint32_t handle = authorized_.load();
    if (handle == NO_PEER) return 0;
    const uint32_t link = ownerLink(server_.getConnInfo(handle));
    if (link && connection) *connection = handle;
    return link;
  }

  bool isCurrentPeer(const BLEConnInfo &peer) const {
    return peer_.load() == peer.getHandle();
  }

  bool canRelease() const { return linkReady(peer_.load()); }

  bool release() {
    armedEpoch_ = 0;
    const uint32_t epoch = epoch_.load();
    const uint32_t handle = peer_.load();
    if (!encryptedOwner(handle)) return false;
    const uint8_t neutral[kMaxReportBytes] = {};
    const bool mouseReleased = neutralize(Mouse, handle, neutral, sizeof(hid_mouse_report_t));
#if ENABLE_KEYBOARD
    const bool keyboardReleased = neutralize(Keyboard, handle, neutral, sizeof(hid_keyboard_report_t));
#else
    const bool keyboardReleased = true;
#endif
    const bool consumerReleased = neutralize(Consumer, handle, neutral, sizeof(uint16_t));
    if (!mouseReleased || !keyboardReleased || !consumerReleased || epoch != epoch_.load()) {
      return false;
    }
    armedEpoch_ = epoch;
    return true;
  }

  bool send(Report report, const void *value, size_t size) {
    const uint32_t handle = peer_.load();
    if (armedEpoch_ != epoch_.load() || !encryptedOwner(handle) ||
        !reports_[report].notify(handle, static_cast<const uint8_t *>(value), size)) {
      armedEpoch_ = 0;
      return false;
    }
    return true;
  }

private:
  static constexpr uint32_t NO_PEER = 0x10000;
#if ENABLE_KEYBOARD
  static constexpr size_t kMaxReportBytes = sizeof(hid_keyboard_report_t);
#else
  static constexpr size_t kMaxReportBytes =
      sizeof(hid_mouse_report_t) > sizeof(uint16_t) ? sizeof(hid_mouse_report_t) : sizeof(uint16_t);
#endif
  Preferences preferences_;
  String owner_;
  BLEServer server_;
  BLECharacteristic reports_[Consumer + 1];
  std::atomic<uint32_t> peer_{NO_PEER};
  std::atomic<uint32_t> authorized_{NO_PEER};
  std::atomic<uint32_t> handshakeStarted_{0};
  std::atomic<uint32_t> epoch_{1};
  std::atomic<uint32_t> linkEpoch_{1};
  uint32_t armedEpoch_ = 0;

  void initReport(Report report, size_t size) {
    uint8_t zeros[kMaxReportBytes] = {};
    reports_[report].setValue(zeros, size);
    reports_[report].onSubscribe([this](BLECharacteristic &, const BLEConnInfo &peer, uint16_t flags) {
      if (!(flags & 1) && peer.getHandle() == peer_.load()) ++epoch_;
    });
  }

  bool matchesOwner(const BLEConnInfo &peer) const {
    return !owner_.isEmpty() && (owner_ == peer.getIdAddress().toString().c_str() ||
                                owner_ == peer.getAddress().toString().c_str());
  }

  bool encryptedOwner(uint32_t handle) const {
    return handle != NO_PEER && authorized_.load() == handle && server_.getConnInfo(handle).isEncrypted();
  }

  bool linkReady(uint32_t handle) const {
    return encryptedOwner(handle) &&
           reports_[Mouse].isSubscribed(handle) &&
#if ENABLE_KEYBOARD
           reports_[Keyboard].isSubscribed(handle) &&
#endif
           reports_[Consumer].isSubscribed(handle);
  }

  bool neutralize(Report report, uint32_t handle, const uint8_t *value, size_t size) {
    return reports_[report].isSubscribed(handle) && reports_[report].notify(handle, value, size);
  }
};

class BleMouse {
public:
  explicit BleMouse(BleHid &hid) : hid_(hid) {}

  void move(int8_t x, int8_t y, int8_t wheel = 0, int8_t pan = 0) {
    const hid_mouse_report_t report{buttons_, x, y, wheel, pan};
    hid_.send(BleHid::Mouse, &report, sizeof(report));
  }
  void press(uint8_t buttons) { buttons_ |= buttons; move(0, 0); }
  void release(uint8_t buttons) { buttons_ &= ~buttons; move(0, 0); }
  void clear() { buttons_ = 0; }

private:
  BleHid &hid_;
  uint8_t buttons_ = 0;
};

#if ENABLE_KEYBOARD
class BleKeyboard {
public:
  explicit BleKeyboard(BleHid &hid) : hid_(hid) {}

  bool press(uint8_t key) {
    if (key >= 0x88) {
      key -= 0x88;
    } else if (key >= 0x80) {
      report_.modifier |= 1U << (key - 0x80);
      key = 0;
    } else {
      key = KeyboardLayout_en_US[key];
      if (!key) return false;
      if (key & SHIFT) report_.modifier |= KEYBOARD_MODIFIER_LEFTSHIFT;
      key &= ~SHIFT;
    }
    if (key) {
      uint8_t *keys = report_.keycode;
      size_t slot = 0;
      while (slot < sizeof(report_.keycode) && keys[slot] && keys[slot] != key) ++slot;
      if (slot == sizeof(report_.keycode)) return false;
      keys[slot] = key;
    }
    return send();
  }

  bool write(uint8_t byte) {
    if (byte >= 128 || !press(byte)) return false;
    delay(10);
    const bool sent = releaseAll();
    // Leave time for the phone's input method to consume each character.
    delay(100);
    return sent;
  }

  bool releaseAll() { clear(); return send(); }
  void clear() { report_ = {}; }

private:
  BleHid &hid_;
  hid_keyboard_report_t report_{};
  bool send() { return hid_.send(BleHid::Keyboard, &report_, sizeof(report_)); }
};
#endif

class BleConsumer {
public:
  explicit BleConsumer(BleHid &hid) : hid_(hid) {}
  void press(uint16_t usage) {
    const uint8_t report[] = {static_cast<uint8_t>(usage), static_cast<uint8_t>(usage >> 8)};
    hid_.send(BleHid::Consumer, report, sizeof(report));
  }
  void release() { press(0); }

private:
  BleHid &hid_;
};
