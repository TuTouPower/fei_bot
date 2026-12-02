// BLE GATT private control/status service for the dual-mode HID bridge.
//
// Frames arrive on the write characteristic and are queued for the main loop, so
// HID reports and command execution never run inside the BLE stack callback.
#pragma once

#include <BLE.h>
#include <freertos/FreeRTOS.h>
#include <freertos/portmacro.h>

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <functional>
#include <string>
#include <string_view>

#include "control_session.h"

class BleGattControl {
 public:
  // Private 128-bit UUIDs; the control characteristic carries <id> <command>
  // frames and replies, the status characteristic carries status JSON.
  static constexpr const char *kServiceUuid = "a1fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01";
  static constexpr const char *kControlUuid = "a1fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01";
  static constexpr std::size_t kQueueCapacity = 4;
  static constexpr const char *kStatusUuid = "a1fe0002-5a1e-4c1f-9a20-3d0b1c2e4f01";

  bool begin(BLEServer server, const std::string &token,
             const std::function<uint32_t(const BLEConnInfo &)> &ownerLink) {
    // A full protocol frame must fit in a single ATT value.
    if (!BLE.setMTU(517)) return false;
    session_ = aifei::GattControlSession(token);
    BLEService service = server.createService(BLEUUID(kServiceUuid), 12);
    if (!service) return false;
    control_ = service.createCharacteristic(
        BLEUUID(kControlUuid),
        BLEProperty::Write | BLEProperty::WriteNR | BLEProperty::Notify,
        BLEPermission::WriteEncrypted);
    status_ = service.createCharacteristic(
        BLEUUID(kStatusUuid), BLEProperty::Read | BLEProperty::Notify,
        BLEPermission::ReadEncrypted);
    if (!control_ || !status_) return false;

    control_.onWrite([this, ownerLink](BLECharacteristic &chr, const BLEConnInfo &conn) {
      const uint32_t link = ownerLink(conn);
      if (!link) return;
      std::size_t length = 0;
      const uint8_t *data = chr.getValue(&length);
      if (!data || length == 0) return;
      // Keep one byte past the limit so the session's length check can reject
      // oversized frames instead of silently accepting a truncated command.
      enqueue(data, length, conn.getHandle(), link);
    });
    return true;
  }

  // BLE callbacks and the main loop run on different cores; guard the ring with
  // a portMUX critical section instead of relying on volatile indices alone.
  bool takeFrame(std::string *frame, uint16_t *handle, uint32_t *link) {
    char data[kQueueFrameBytes];
    std::size_t length = 0;
    taskENTER_CRITICAL(&queueMux_);
    if (tail_ != head_) {
      length = lengths_[tail_];
      std::memcpy(data, queue_[tail_], length);
      *handle = handles_[tail_];
      *link = links_[tail_];
      tail_ = static_cast<uint8_t>((tail_ + 1) % kQueueDepth);
    }
    taskEXIT_CRITICAL(&queueMux_);
    if (length) frame->assign(data, length);
    return length != 0;
  }

  bool interruptQueued(uint32_t link) {
    bool found = false;
    taskENTER_CRITICAL(&queueMux_);
    for (uint8_t i = tail_; i != head_; i = (i + 1) % kQueueDepth) {
      if (links_[i] == link && interrupts_[i]) {
        found = true;
        break;
      }
    }
    taskEXIT_CRITICAL(&queueMux_);
    return found;
  }

  void notifyReply(const std::string &reply, uint16_t handle) {
    if (!control_ || reply.empty()) return;
    const auto *data = reinterpret_cast<const uint8_t *>(reply.data());
    control_.notify(handle, data, reply.size());
  }

  void notifyStatus(const std::string &json) {
    if (!status_ || json.empty()) return;
    status_.notify(reinterpret_cast<const uint8_t *>(json.data()), json.size());
  }

  aifei::GattControlSession &session() { return session_; }
  void onDisconnect() { session_.onDisconnect(); }

 private:
  static constexpr std::size_t kQueueDepth = kQueueCapacity + 1;
  // +1 so a frame one byte over the 512-byte limit reaches GattControlSession
  // and is rejected with "err line too long" rather than executed truncated.
  static constexpr std::size_t kQueueFrameBytes = aifei::kGattMaxFrameBytes + 1;
  portMUX_TYPE queueMux_ = portMUX_INITIALIZER_UNLOCKED;
  BLECharacteristic control_;
  BLECharacteristic status_;
  aifei::GattControlSession session_{""};
  char queue_[kQueueDepth][kQueueFrameBytes];
  uint16_t lengths_[kQueueDepth] = {};
  uint16_t handles_[kQueueDepth] = {};
  uint32_t links_[kQueueDepth] = {};
  bool interrupts_[kQueueDepth] = {};
  uint8_t head_ = 0;
  uint8_t tail_ = 0;

  static bool canInterrupt(const uint8_t *data, std::size_t length) {
    if (length > aifei::kGattMaxFrameBytes) return false;
    const std::string_view line(reinterpret_cast<const char *>(data), length);
    if (line.rfind("hello", 0) == 0) return true;
    if (line.find("reset") == std::string_view::npos) return false;
    std::string id;
    std::string rest;
    if (!aifei::splitRequest(std::string(line), &id, &rest)) return false;
    const auto parsed = aifei::parseCommand(rest);
    return parsed.ok && parsed.command.kind == aifei::Kind::kReset;
  }

  void enqueue(const uint8_t *data, std::size_t length, uint16_t handle, uint32_t link) {
    const std::size_t copied = length > kQueueFrameBytes ? kQueueFrameBytes : length;
    const bool interrupt = canInterrupt(data, length);
    taskENTER_CRITICAL(&queueMux_);
    const uint8_t next = static_cast<uint8_t>((head_ + 1) % kQueueDepth);
    const std::size_t queued = (head_ + kQueueDepth - tail_) % kQueueDepth;
    // Preserve one slot for reset or re-authentication during an in-flight gesture.
    if (next != tail_ && (interrupt || queued < kQueueCapacity - 1)) {
      std::memcpy(queue_[head_], data, copied);
      lengths_[head_] = static_cast<uint16_t>(copied);
      handles_[head_] = handle;
      links_[head_] = link;
      interrupts_[head_] = interrupt;
      head_ = next;
    }
    taskEXIT_CRITICAL(&queueMux_);
  }
};
