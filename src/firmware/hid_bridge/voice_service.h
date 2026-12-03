#pragma once

#include <Arduino.h>
#include <ESP_I2S.h>
#include <Preferences.h>
#include <esp_heap_caps.h>
#include <esp_wn_models.h>
#include <model_path.h>

#include <utility>

#include "ble_hid.h"
#include "pairing_window.h"
#include "voice_session.h"
#include "wake_selection.h"

static_assert(aifei::audio::kPinPtt == aifei::kPinResetButton,
              "PTT and pairing reset share the same physical button pin");

class VoiceService {
 public:
  explicit VoiceService(const BleHid &hid) : hid_(hid) {}

  bool begin(BLEServer server) {
    server_ = server;
    BLEService service = server.createService(BLEUUID("e6e2f001-5c8a-4a0e-9a3d-2f1b0c7d8e11"), 8);
    if (!service) return false;
    audio_ = service.createCharacteristic(BLEUUID("e6e2f002-5c8a-4a0e-9a3d-2f1b0c7d8e11"),
                                          BLEProperty::Read | BLEProperty::Notify, BLEPermission::ReadEncrypted);
    auto control = service.createCharacteristic(BLEUUID("e6e2f003-5c8a-4a0e-9a3d-2f1b0c7d8e11"),
                                                BLEProperty::Write, BLEPermission::WriteEncrypted);
    if (!audio_ || !control) return false;

    control.onWrite([this](BLECharacteristic &chr, const BLEConnInfo &peer) {
      const uint32_t link = hid_.ownerLink(peer);
      if (!link) return;
      size_t length = 0;
      const uint8_t *data = chr.getValue(&length);
      if (!data || length != 1 || (data[0] != 'm' && data[0] != 'u' && data[0] != 'l')) return;
      const uint32_t code = data[0] == 'm' ? 1 : (data[0] == 'u' ? 2 : 3);
      mute_.store((link << 2) | code);
    });
    audio_.onSubscribe([this](BLECharacteristic &, const BLEConnInfo &peer, uint16_t) {
      if (hid_.isCurrentPeer(peer)) subscriptionEpoch_.fetch_add(1);
    });
    return true;
  }

  bool start() {
    return xTaskCreatePinnedToCore(
               [](void *arg) { static_cast<VoiceService *>(arg)->capture(); },
               "voice_capture", 8192, this, 1, nullptr, 0) == pdPASS;
  }

  const aifei::audio::WakeSelection &selection() const { return selection_; }
  void request(int index) { request_.store(index); }
  int takeResult() { return result_.exchange(-1); }
  bool consumeUnpairRequest() { return unpairRequested_.exchange(false); }
  bool initialized() const { return initialized_.load(); }
  void setOtaBusy(bool busy) { otaBusy_.store(busy); }

 private:
  using WakeChange = aifei::audio::WakeChange;
  static constexpr size_t kMaxWakeSamples = 2048;

  struct Model {
    static constexpr uint32_t kReloadRetryMs = 1000;
    const esp_wn_iface_t *api = nullptr;
    model_iface_data_t *data = nullptr;
    const char *name = nullptr;
    int chunk = 0;
    bool dirty = false;
    bool needsReset = false;
    uint32_t lastReloadMs = 0;

    ~Model() { clear(); }

    void clear() {
      if (data) api->destroy(data);
      data = nullptr;
      name = nullptr;
      dirty = false;
      needsReset = false;
      lastReloadMs = 0;
    }

    bool load(const char *modelName) {
      clear();
      name = modelName;
      api = modelName ? esp_wn_handle_from_name(modelName) : nullptr;
      data = api ? api->create(modelName, DET_MODE_95) : nullptr;
      if (!data) return false;
      chunk = api->get_samp_chunksize(data);
      if (api->get_samp_rate(data) == aifei::audio::kSampleRateHz &&
          api->get_channel_num(data) == 1 && chunk > 0 &&
          static_cast<size_t>(chunk) <= kMaxWakeSamples) return true;
      clear();
      return false;
    }

    void swap(Model &other) {
      std::swap(api, other.api);
      std::swap(data, other.data);
      std::swap(name, other.name);
      std::swap(chunk, other.chunk);
      std::swap(dirty, other.dirty);
      std::swap(needsReset, other.needsReset);
      std::swap(lastReloadMs, other.lastReloadMs);
    }

    // ESP-SR 2.6.2 wakenet9_quantized::model_clean() loops i=0..8 over a 6-slot
    // queue array and dereferences heap canary 0xbaad5678. Defer reset and
    // recreate the instance cleanly right before the next detect() call instead.
    void reset() {
      if (dirty || (name && !data)) needsReset = true;
    }

    bool ensureClean(uint32_t now) {
      if (!needsReset) return data != nullptr;
      const char *const target = name;
      if (!target) {
        clear();
        return false;
      }
      if (!data && lastReloadMs && now - lastReloadMs < kReloadRetryMs) return false;
      const uint32_t start = millis();
      const bool reloaded = load(target);
      log_i("WakeNet %s reset_reload=%d time_ms=%lu internal_free=%u psram_free=%u", target,
            reloaded, static_cast<unsigned long>(millis() - start),
            heap_caps_get_free_size(MALLOC_CAP_INTERNAL),
            heap_caps_get_free_size(MALLOC_CAP_SPIRAM));
      if (!reloaded) {
        name = target;
        needsReset = true;
        lastReloadMs = millis();
      }
      return reloaded;
    }

    wakenet_state_t detect(int16_t *samples) {
      dirty = true;
      return api->detect(data, samples);
    }
  };

 public:
  struct CaptureState {
    Model current;
    Model candidate;
    aifei::audio::VoiceSession stream;
    aifei::PairingResetButton resetButton;
    uint32_t oldLink = 0;
    uint32_t oldSubscription = 0;
    size_t used = 0;
  };

 private:

  bool initMic(I2SClass &mic) {
    using namespace aifei::audio;
    pinMode(kPinPtt, INPUT_PULLUP);
    mic.setPins(kPinI2sSck, kPinI2sWs, -1, kPinI2sSd);
    mic.setTimeout(25);
    const bool ok =
        mic.begin(I2S_MODE_STD, kSampleRateHz, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO,
                  I2S_STD_SLOT_LEFT) &&
        mic.configureRX(kSampleRateHz, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO,
                        I2S_RX_TRANSFORM_32_TO_16, I2S_STD_SLOT_LEFT);
    if (!ok) log_e("I2S microphone init failed");
    return ok;
  }

  bool loadCandidate(Model &candidate, int index) {
    const uint32_t start = millis();
    const bool loaded = candidate.load(aifei::audio::kWakeModels[index].name);
    log_i("WakeNet %s loaded=%d time_ms=%lu internal_free=%u psram_free=%u",
          aifei::audio::kWakeModels[index].name, loaded,
          static_cast<unsigned long>(millis() - start),
          heap_caps_get_free_size(MALLOC_CAP_INTERNAL),
          heap_caps_get_free_size(MALLOC_CAP_SPIRAM));
    return loaded;
  }

  void initModels(CaptureState &state, Preferences &prefs, bool storageReady) {
    using namespace aifei::audio;
    // Skip the model parser on erased flash. The official image starts with its model count.
    const auto *part =
        esp_partition_find_first(ESP_PARTITION_TYPE_DATA, ESP_PARTITION_SUBTYPE_ANY, "model");
    uint32_t count = 0;
    if (part && esp_partition_read(part, 0, &count, sizeof(count)) == ESP_OK &&
        count == kWakeModelCount) {
      if (const auto *models = esp_srmodel_init("model")) {
        for (int model = 0; model < models->num; ++model) {
          for (int index = 0; index < kWakeModelCount; ++index) {
            if (!std::strcmp(models->model_name[model], kWakeModels[index].name)) {
              selection_.add(index);
            }
          }
        }
      }
    }
    const auto load = [&](int index) { return loadCandidate(state.candidate, index); };
    const auto activate = [&](int) {
      state.current.swap(state.candidate);
      state.candidate.clear();
    };
    const int stored = storageReady ? wakeIndex(prefs.getString("wake").c_str()) : -1;
    selection_.start(stored, load, activate);
    initialized_.store(true);
  }

  template <typename Send>
  void syncLink(CaptureState &state, uint32_t link, uint32_t subscription, bool ready,
                Send &&send) {
    const bool linkChanged = link != state.oldLink;
    const bool subChanged = subscription != state.oldSubscription;
    if (linkChanged || subChanged || !ready) {
      state.stream.abort();
      state.used = 0;
    }
    if (linkChanged || subChanged) {
      state.current.reset();
      if (linkChanged) state.stream.mute(false, millis(), send);
      state.oldLink = link;
      state.oldSubscription = subscription;
    }
  }

  template <typename Send>
  void applyControls(CaptureState &state, Preferences &prefs, bool storageReady, uint32_t link,
                     bool ready, bool micReady, Send &&send) {
    const uint32_t mute = mute_.exchange(0);
    if ((mute >> 2) == link && (mute & 3)) {
      const uint32_t cmd = mute & 3;
      const uint32_t now = millis();
      state.stream.mute(cmd == 1, now, send);
      state.current.reset();
      state.used = 0;
      if (cmd == 3 && ready && micReady) {
        state.stream.triggerFollowUp(now, send);
      }
    }
    const int requested = request_.exchange(-1);
    if (requested < 0) return;
    const auto load = [&](int index) { return loadCandidate(state.candidate, index); };
    const auto save = [&](int index) {
      return storageReady && prefs.putString("wake", aifei::audio::kWakeModels[index].id) > 0;
    };
    const auto activate = [&](int) {
      state.current.swap(state.candidate);
      state.candidate.clear();
    };
    const auto result = selection_.change(requested, load, save, activate);
    state.candidate.clear();
    if (result == WakeChange::kOk) state.used = 0;
    result_.store(static_cast<int>(result));
  }

 public:
  template <typename Send>
  void pollButton(CaptureState &state, bool ready, bool micReady, Send &&send) {
    const bool button = digitalRead(aifei::audio::kPinPtt) == LOW;
    const uint32_t now = millis();
    if (state.resetButton.poll(button, state.stream.recording(), state.stream.heardSpeech(), now)) {
      state.stream.abort();
      state.used = 0;
      unpairRequested_.store(true);
      return;
    }
    if (state.resetButton.justPressed() && ready && micReady && !mute_.load()) {
      state.used = 0;
      state.current.reset();
      state.stream.trigger(now, send);
    }
  }

  template <typename Send>
  void processFrame(CaptureState &state, const int16_t *samples, uint32_t now, Send &&send) {
    if (state.stream.recording()) {
      state.stream.feed(samples, now, send);
      return;
    }
    if (state.stream.muted(now) || !state.current.ensureClean(now)) return;
    for (size_t i = 0; i < aifei::audio::kSamplesPerFrame; ++i) {
      wakeSamples_[state.used++] = samples[i];
      if (state.used != static_cast<size_t>(state.current.chunk)) continue;
      state.used = 0;
      if (state.current.detect(wakeSamples_) == WAKENET_DETECTED) {
        if (!mute_.load()) state.stream.trigger(now, send);
        state.current.reset();
        return;
      }
    }
  }

  void captureStep(CaptureState &state, I2SClass &mic, bool micReady, Preferences &prefs,
                   bool storageReady) {
    uint16_t handle = 0;
    const uint32_t link = hid_.ownerLink(&handle);
    const uint32_t subscription = subscriptionEpoch_.load();
    const bool ready = link && audio_.isSubscribed(handle) &&
                       server_.getConnInfo(handle).getMTU() >=
                           aifei::audio::VoiceSession::kPacketBytes + 3;
    const auto send = [&](const uint8_t *data, size_t length) {
      return ready && hid_.ownerLink() == link && subscriptionEpoch_.load() == subscription &&
             static_cast<bool>(audio_.notify(handle, data, length));
    };
    syncLink(state, link, subscription, ready, send);
    applyControls(state, prefs, storageReady, link, ready, micReady, send);
    pollButton(state, ready, micReady, send);

    int16_t samples[aifei::audio::kSamplesPerFrame];
    if (!micReady || mic.readBytes(reinterpret_cast<char *>(samples), sizeof(samples)) !=
                         sizeof(samples)) {
      delay(1);
      return;
    }
    if (!ready || hid_.ownerLink() != link || mute_.load()) return;
    processFrame(state, samples, millis(), send);
  }

 private:
  void capture() {
    I2SClass mic;
    const bool micReady = initMic(mic);
    Preferences prefs;
    const bool storageReady = prefs.begin("voice", false);
    CaptureState state;
    initModels(state, prefs, storageReady);

    for (;;) {
      if (otaBusy_.load()) {
        state.stream.abort();
        state.used = 0;
        delay(5);
        continue;
      }
      captureStep(state, mic, micReady, prefs, storageReady);
    }
  }

  const BleHid &hid_;
  BLEServer server_;
  BLECharacteristic audio_;
  aifei::audio::WakeSelection selection_;
  std::atomic<uint32_t> subscriptionEpoch_{0};
  std::atomic<uint32_t> mute_{0};
  std::atomic<int> request_{-1};
  std::atomic<int> result_{-1};
  std::atomic<bool> unpairRequested_{false};
  std::atomic<bool> initialized_{false};
  std::atomic<bool> otaBusy_{false};
  int16_t wakeSamples_[kMaxWakeSamples];
};
