// BLE GATT OTA service, ESP-IDF dual-slot partition writer, and boot self-test confirmation.
#pragma once

#include <BLE.h>
#include <Preferences.h>
#include <esp_ota_ops.h>
#include <esp_system.h>
#include <esp_task_wdt.h>
#include <freertos/FreeRTOS.h>
#include <freertos/portmacro.h>

#include <cstddef>
#include <cstdint>
#include <cstring>
#include <functional>
#include <new>
#include <string>

#include "ota_session.h"

class BleOtaService {
 public:
  static constexpr const char *kServiceUuid = "b2fe0000-5a1e-4c1f-9a20-3d0b1c2e4f01";
  static constexpr const char *kDataUuid = "b2fe0001-5a1e-4c1f-9a20-3d0b1c2e4f01";
  static constexpr const char *kNotifyUuid = "b2fe0002-5a1e-4c1f-9a20-3d0b1c2e4f01";

  static constexpr std::size_t kRingDepth = 20;
  static constexpr std::size_t kPacketHeaderBytes = 4;
  static constexpr std::size_t kMaxPacketBytes =
      kPacketHeaderBytes + aifei::OtaSession::kMaxChunkPayload;
  static constexpr uint32_t kBootConfirmMinMs = 1000;
  static constexpr uint32_t kBootSelfTestTimeoutMs = 5000;
  static constexpr uint32_t kRebootGraceMs = 250;

  void initBootState() {
    bootStartedMs_ = millis();
    prefsReady_ = prefs_.begin("ota", false);
    const esp_partition_t *running = esp_ota_get_running_partition();
    const esp_partition_t *next = esp_ota_get_next_update_partition(running);
    const esp_partition_t *invalid = esp_ota_get_last_invalid_partition();
    slotName_ = running ? running->label : "app0";
    nextSlotName_ = next ? next->label : "";
    maxPartitionBytes_ = next ? next->size : 0;
    rollbackPossible_ = esp_ota_check_rollback_is_possible();

    esp_ota_img_states_t state = ESP_OTA_IMG_UNDEFINED;
    pendingVerify_ =
        running && esp_ota_get_state_partition(running, &state) == ESP_OK &&
        state == ESP_OTA_IMG_PENDING_VERIFY;
    if (invalid) {
      rollbackDetected_ = true;
      lastInvalidSlot_ = invalid->label;
    }

    if (prefsReady_) reconcilePendingNvs();
  }

  bool begin(BLEServer server, const std::function<uint32_t(const BLEConnInfo &)> &ownerLink) {
    BLEService service = server.createService(BLEUUID(kServiceUuid), 10);
    if (!service) return false;
    data_ = service.createCharacteristic(
        BLEUUID(kDataUuid), BLEProperty::Write | BLEProperty::WriteNR,
        BLEPermission::WriteEncrypted);
    notify_ = service.createCharacteristic(
        BLEUUID(kNotifyUuid), BLEProperty::Read | BLEProperty::Notify,
        BLEPermission::ReadEncrypted);
    if (!data_ || !notify_) return false;

    data_.onWrite([this, ownerLink](BLECharacteristic &chr, const BLEConnInfo &conn) {
      const uint32_t link = ownerLink(conn);
      if (!link) return;
      std::size_t length = 0;
      const uint8_t *raw = chr.getValue(&length);
      enqueuePacket(raw, length, link);
    });
    return true;
  }

  void pollBootConfirm(bool subsystemsReady, bool voiceReady) {
    if (!pendingVerify_) return;
    if (!subsystemsReady) {
      esp_ota_mark_app_invalid_rollback_and_reboot();
      return;
    }
    const uint32_t elapsed = millis() - bootStartedMs_;
    if (elapsed < kBootConfirmMinMs) return;
    if (voiceReady) {
      if (esp_ota_mark_app_valid_cancel_rollback() == ESP_OK) {
        pendingVerify_ = false;
        rollbackPossible_ = esp_ota_check_rollback_is_possible();
        if (prefsReady_) {
          if (prefs_.isKey("pending_sha")) {
            runningSha_ = prefs_.getString("pending_sha");
            prefs_.putString("running_sha", runningSha_);
          }
          prefs_.remove("pending_slot");
          prefs_.remove("pending_sha");
        }
      }
    } else if (elapsed >= kBootSelfTestTimeoutMs) {
      esp_ota_mark_app_invalid_rollback_and_reboot();
    }
  }

  String infoJson() const {
    String json = "{";
    json += "\"version\":\"" + String(AIFEI_FW_VERSION) + "\"";
    json += ",\"slot\":\"" + slotName_ + "\"";
    json += ",\"next_slot\":\"" + nextSlotName_ + "\"";
    json += ",\"state\":\"" + String(pendingVerify_ ? "pending_verify" : "valid") + "\"";
    json += ",\"max_bytes\":" + String(static_cast<unsigned long>(maxPartitionBytes_));
    json += ",\"rollback_possible\":" + String(rollbackPossible_ ? "true" : "false");
    json += ",\"rollback_detected\":" + String(rollbackDetected_ ? "true" : "false");
    json += ",\"last_invalid\":";
    if (lastInvalidSlot_.isEmpty()) {
      json += "null";
    } else {
      json += "\"" + lastInvalidSlot_ + "\"";
    }
    json += ",\"running_sha256\":\"" + runningSha_ + "\"";
    json += "}";
    return json;
  }

  String beginOta(uint32_t size, const std::string &shaHex, uint32_t windowBytes, uint32_t link,
                  uint16_t handle) {
    if (!link) return "err auth";
    const esp_partition_t *running = esp_ota_get_running_partition();
    const esp_partition_t *target = esp_ota_get_next_update_partition(running);
    if (!target || target == running || target->type != ESP_PARTITION_TYPE_APP ||
        (target->subtype != ESP_PARTITION_SUBTYPE_APP_OTA_0 &&
         target->subtype != ESP_PARTITION_SUBTYPE_APP_OTA_1)) {
      return "err ota no target partition";
    }
    RingSlot *newRing = new (std::nothrow) RingSlot[kRingDepth];
    if (!newRing) return "err ota no memory";

    std::string err;
    if (!session_.begin(size, shaHex, target->size, windowBytes, pendingVerify_, link, &err)) {
      delete[] newRing;
      return String(err.c_str());
    }

    esp_ota_handle_t handleOut = 0;
    const esp_err_t espErr = esp_ota_begin(target, OTA_WITH_SEQUENTIAL_WRITES, &handleOut);
    if (espErr != ESP_OK) {
      session_.abort();
      delete[] newRing;
      return espErr == ESP_ERR_OTA_ROLLBACK_INVALID_STATE ? "err ota pending verify"
                                                          : "err ota flash begin";
    }

    otaHandle_ = handleOut;
    targetPart_ = target;
    otaHandleOpen_ = true;
    notifyHandle_ = handle;

    taskENTER_CRITICAL(&ringMux_);
    ring_ = newRing;
    head_ = 0;
    tail_ = 0;
    ringOverflow_ = false;
    malformedPacket_ = false;
    activeLink_ = link;
    taskEXIT_CRITICAL(&ringMux_);

    String reply = "ok {\"slot\":\"" + String(target->label) + "\"";
    reply += ",\"chunk_max\":" + String(static_cast<unsigned long>(aifei::OtaSession::kMaxChunkPayload));
    reply += ",\"window_bytes\":" + String(static_cast<unsigned long>(session_.windowBytes()));
    reply += "}";
    return reply;
  }

  String endOta(uint32_t link) {
    if (!session_.active()) return "err ota not active";
    if (session_.rebooting()) return "err ota rebooting";

    uint32_t activeLinkSnap = 0;
    bool overflow = false;
    bool malformed = false;
    bool hasPendingPackets = false;
    taskENTER_CRITICAL(&ringMux_);
    activeLinkSnap = activeLink_;
    overflow = ringOverflow_;
    malformed = malformedPacket_;
    hasPendingPackets = (head_ != tail_);
    taskEXIT_CRITICAL(&ringMux_);

    if (link != activeLinkSnap) return "err ota session changed";
    if (overflow || malformed || hasPendingPackets) {
      abortOta();
      return "err ota incomplete";
    }

    std::string err;
    if (!session_.verifyEnd(&err)) {
      closeHardwareHandle(true);
      freeRing();
      return String(err.c_str());
    }

    esp_task_wdt_reset();
    const esp_err_t endErr = esp_ota_end(otaHandle_);
    otaHandleOpen_ = false;
    if (endErr != ESP_OK) {
      abortOta();
      return "err ota invalid image";
    }
    const esp_err_t bootErr = esp_ota_set_boot_partition(targetPart_);
    esp_task_wdt_reset();
    if (bootErr != ESP_OK) {
      abortOta();
      return "err ota activate failed";
    }

    if (prefsReady_) {
      prefs_.putString("pending_slot", targetPart_->label);
      prefs_.putString("pending_sha", session_.expectedShaHex().c_str());
    }
    const String slot = targetPart_->label;
    session_.markRebooting();
    freeRing();
    rebootAtMs_ = millis() + kRebootGraceMs;
    if (!rebootAtMs_) rebootAtMs_ = 1;
    return "ok {\"slot\":\"" + slot + "\",\"reboot\":true}";
  }

  void abortOta() {
    if (session_.rebooting()) return;
    closeHardwareHandle(true);
    session_.abort();
    freeRing();
    rebootAtMs_ = 0;
  }

  // Returns true if incoming OTA traffic refreshed session activity.
  bool pollTransfer(uint32_t currentLink, const std::function<void()> &onTouch,
                    const std::function<void()> &onAborted) {
    if (session_.state() != aifei::OtaSession::State::kReceiving) return false;
    if (!currentLink || currentLink != activeLink_) {
      abortOta();
      if (onAborted) onAborted();
      return false;
    }

    bool overflow = false;
    bool malformed = false;
    taskENTER_CRITICAL(&ringMux_);
    overflow = ringOverflow_;
    malformed = malformedPacket_;
    taskEXIT_CRITICAL(&ringMux_);
    if (overflow) {
      abortAndNotify("err ota buffer overflow", onAborted);
      return false;
    }
    if (malformed) {
      abortAndNotify("err ota invalid chunk size", onAborted);
      return false;
    }

    bool progressed = false;
    RingSlot item{};
    while (takePacket(&item)) {
      progressed = true;
      if (onTouch) onTouch();
      esp_task_wdt_reset();
      const uint32_t offset = static_cast<uint32_t>(item.data[0]) |
                              (static_cast<uint32_t>(item.data[1]) << 8) |
                              (static_cast<uint32_t>(item.data[2]) << 16) |
                              (static_cast<uint32_t>(item.data[3]) << 24);
      const uint8_t *payload = item.data + kPacketHeaderBytes;
      const std::size_t payloadLen = item.length - kPacketHeaderBytes;

      bool shouldAck = false;
      std::string err;
      if (!session_.feedChunk(offset, payload, payloadLen, item.link, &shouldAck, &err)) {
        abortAndNotify(err.c_str(), onAborted);
        return progressed;
      }
      if (esp_ota_write(otaHandle_, payload, payloadLen) != ESP_OK) {
        abortAndNotify("err ota flash write", onAborted);
        return progressed;
      }
      if (shouldAck) {
        sendNotify("ack " + String(static_cast<unsigned long>(session_.receivedBytes())));
      }
    }
    return progressed;
  }

  bool pollReboot(const std::function<void()> &beforeRestart) {
    if (session_.state() != aifei::OtaSession::State::kRebooting || !rebootAtMs_) return false;
    if (static_cast<int32_t>(millis() - rebootAtMs_) < 0) return false;
    rebootAtMs_ = 0;
    if (beforeRestart) beforeRestart();
    esp_restart();
    return true;
  }

  bool active() const { return session_.active(); }
  bool receiving() const { return session_.receiving(); }
  bool rebooting() const { return session_.rebooting(); }
  bool blocksCommand(aifei::Kind kind) const { return session_.blocksCommand(kind); }
  bool pendingVerify() const { return pendingVerify_; }
  bool rollbackDetected() const { return rollbackDetected_; }
  const String &slotName() const { return slotName_; }
  const String &lastInvalidSlot() const { return lastInvalidSlot_; }

 private:
  void reconcilePendingNvs() {
    if (prefs_.isKey("running_sha")) runningSha_ = prefs_.getString("running_sha");
    const String pendingSlot = prefs_.isKey("pending_slot") ? prefs_.getString("pending_slot") : "";
    const String pendingSha = prefs_.isKey("pending_sha") ? prefs_.getString("pending_sha") : "";
    if (pendingSlot.isEmpty()) return;
    if (pendingVerify_ && pendingSlot == slotName_) return;
    if (pendingSlot != slotName_) {
      rollbackDetected_ = true;
      if (lastInvalidSlot_.isEmpty()) lastInvalidSlot_ = pendingSlot;
    } else if (!pendingSha.isEmpty()) {
      runningSha_ = pendingSha;
      prefs_.putString("running_sha", runningSha_);
    }
    prefs_.remove("pending_slot");
    prefs_.remove("pending_sha");
  }

  struct RingSlot {
    uint16_t length = 0;
    uint32_t link = 0;
    uint8_t data[kMaxPacketBytes] = {};
  };

  void enqueuePacket(const uint8_t *raw, std::size_t length, uint32_t link) {
    taskENTER_CRITICAL(&ringMux_);
    if (!ring_ || activeLink_ == 0 || link != activeLink_) {
      taskEXIT_CRITICAL(&ringMux_);
      return;
    }
    if (!raw || length <= kPacketHeaderBytes || length > kMaxPacketBytes) {
      malformedPacket_ = true;
      taskEXIT_CRITICAL(&ringMux_);
      return;
    }
    const std::size_t next = (head_ + 1) % kRingDepth;
    if (next == tail_) {
      ringOverflow_ = true;
      taskEXIT_CRITICAL(&ringMux_);
      return;
    }
    ring_[head_].length = static_cast<uint16_t>(length);
    ring_[head_].link = link;
    std::memcpy(ring_[head_].data, raw, length);
    head_ = next;
    taskEXIT_CRITICAL(&ringMux_);
  }

  bool takePacket(RingSlot *out) {
    bool took = false;
    taskENTER_CRITICAL(&ringMux_);
    if (ring_ && tail_ != head_) {
      *out = ring_[tail_];
      tail_ = (tail_ + 1) % kRingDepth;
      took = true;
    }
    taskEXIT_CRITICAL(&ringMux_);
    return took;
  }

  void freeRing() {
    taskENTER_CRITICAL(&ringMux_);
    RingSlot *old = ring_;
    ring_ = nullptr;
    head_ = 0;
    tail_ = 0;
    ringOverflow_ = false;
    malformedPacket_ = false;
    activeLink_ = 0;
    taskEXIT_CRITICAL(&ringMux_);
    delete[] old;
  }

  void closeHardwareHandle(bool abortHw) {
    if (!otaHandleOpen_) return;
    if (abortHw) esp_ota_abort(otaHandle_);
    otaHandleOpen_ = false;
    targetPart_ = nullptr;
  }

  void sendNotify(const String &msg) {
    if (!notify_ || msg.isEmpty()) return;
    notify_.notify(notifyHandle_, reinterpret_cast<const uint8_t *>(msg.c_str()),
                   static_cast<std::size_t>(msg.length()));
  }

  void abortAndNotify(const char *err, const std::function<void()> &onAborted) {
    sendNotify(String(err));
    abortOta();
    if (onAborted) onAborted();
  }

  portMUX_TYPE ringMux_ = portMUX_INITIALIZER_UNLOCKED;
  BLECharacteristic data_;
  BLECharacteristic notify_;
  aifei::OtaSession session_;
  RingSlot *ring_ = nullptr;
  std::size_t head_ = 0;
  std::size_t tail_ = 0;
  bool ringOverflow_ = false;
  bool malformedPacket_ = false;
  uint32_t activeLink_ = 0;
  uint16_t notifyHandle_ = 0;

  esp_ota_handle_t otaHandle_ = 0;
  const esp_partition_t *targetPart_ = nullptr;
  bool otaHandleOpen_ = false;
  uint32_t rebootAtMs_ = 0;

  Preferences prefs_;
  bool prefsReady_ = false;
  uint32_t bootStartedMs_ = 0;
  bool pendingVerify_ = false;
  bool rollbackPossible_ = false;
  bool rollbackDetected_ = false;
  String slotName_ = "app0";
  String nextSlotName_;
  String lastInvalidSlot_;
  String runningSha_;
  uint32_t maxPartitionBytes_ = 0;
};
