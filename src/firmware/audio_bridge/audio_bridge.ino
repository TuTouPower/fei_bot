// AI Fei Voice bridge: INMP441 I2S capture, offline wake/VAD, ADPCM and BLE GATT audio.
//
// The pure audio logic lives in ../hid_bridge/audio.h and is covered by host
// unit tests. This sketch only wires it to I2S, the PTT button and BLE GATT.

#include <Arduino.h>
#include <BLE.h>
#include <ESP_I2S.h>
#include <esp_task_wdt.h>

#include "../hid_bridge/audio.h"

using namespace aifei::audio;

namespace {

constexpr uint16_t kRmsThreshold = 200;
constexpr uint32_t kSilenceMs = 350;
constexpr uint32_t kMaxUtteranceMs = 15000;
constexpr size_t kChunkSamples = 256;
constexpr size_t kPayloadBytes = 128;
constexpr uint32_t kWakeAutoMs = 15;

const BLEUUID kServiceUuid("e6e2f001-5c8a-4a0e-9a3d-2f1b0c7d8e11");
const BLEUUID kAudioUuid("e6e2f002-5c8a-4a0e-9a3d-2f1b0c7d8e11");
const BLEUUID kControlUuid("e6e2f003-5c8a-4a0e-9a3d-2f1b0c7d8e11");

I2SClass i2s;
BLECharacteristic audioChar;
BLECharacteristic controlChar;

AdpcmEncoder encoder;
PcmRing<kAdpcmBlockSamples * 2> ring;
Vad vad(kRmsThreshold, kSilenceMs, kMaxUtteranceMs);
WakeWord wake;
AudioFramer framer;

bool recording = false;
bool subscribed = false;
bool pttPressed = false;
volatile bool muteRequested = false;
volatile bool unmuteRequested = false;

uint16_t frameRms(const int16_t *samples, size_t count) {
  uint64_t sum = 0;
  for (size_t i = 0; i < count; i++) {
    const long value = samples[i];
    sum += static_cast<uint64_t>(value * value);
  }
  return static_cast<uint16_t>(std::min<unsigned long>(65535UL,
                                                       static_cast<unsigned long>(std::sqrt(
                                                           static_cast<double>(sum) / count))));
}

void sendFrame(uint8_t flags, const uint8_t *payload, size_t length) {
  if (!subscribed) return;
  uint8_t frame[AudioFramer::kHeaderBytes + kPayloadBytes];
  const size_t bytes = framer.build(frame, sizeof(frame), flags, payload, length);
  audioChar.setValue(frame, bytes);
  audioChar.notify();
}

void abortRecording() { abortAudioSession(ring, vad, framer, recording); }

void startRecording(uint32_t now) {
  if (muteRequested || unmuteRequested || vad.muted(now) || recording) return;
  ring.clear();
  framer.reset();
  recording = true;
  vad.trigger(now);  // Start the VAD timer so silence/max-duration can end the utterance.
  sendFrame(AudioFlags::kStart, nullptr, 0);
}

void finishRecording() {
  sendFrame(AudioFlags::kEnd, nullptr, 0);
  recording = false;
  ring.clear();
  framer.reset();
  vad.reset();
}

void applyControl() {
  if (muteRequested) {
    muteRequested = false;
    vad.setMuted(true, millis());
    if (recording) finishRecording();
  }
  if (unmuteRequested) {
    unmuteRequested = false;
    vad.setMuted(false, millis());
  }
}

void setupGatt() {
  BTStatus status = BLE.begin("AI Fei Voice");
  if (!status) {
    Serial.printf("BLE init failed: %s\n", status.toString());
    return;
  }
  BLE.setMTU(517);
  BLEServer server = BLE.createServer();
  server.onConnect([](BLEServer, const BLEConnInfo &conn) {
    subscribed = true;
    Serial.printf("audio client connected mtu=%d\n", conn.getMTU());
  });
  server.onDisconnect([](BLEServer, const BLEConnInfo &, uint8_t) {
    subscribed = false;
    abortRecording();  // BLE link loss aborts the utterance and clears the buffer.
    BLE.startAdvertising();
  });

  BLEService service = server.createService(kServiceUuid);
  audioChar = service.createCharacteristic(kAudioUuid, BLEProperty::Notify, BLEPermission::ReadOpen);
  controlChar = service.createCharacteristic(kControlUuid, BLEProperty::Write,
                                             BLEPermission::WriteOpen);
  controlChar.onWrite([](BLECharacteristic c, const BLEConnInfo &) {
    size_t length = 0;
    const uint8_t *value = c.getValue(&length);
    if (!value || length != 1) return;  // Only the documented single-byte 'm'/'u' frame.
    if (value[0] == 'm') muteRequested = true;
    if (value[0] == 'u') unmuteRequested = true;
  });

  server.start();
  BLEAdvertising advertising = BLE.getAdvertising();
  advertising.addServiceUUID(kServiceUuid);
  advertising.start();
}

void setupI2s() {
  i2s.setPins(kPinI2sSck, kPinI2sWs, -1, kPinI2sSd);
  if (!i2s.begin(I2S_MODE_STD, kSampleRateHz, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO)) {
    Serial.println("I2S init failed");
    return;
  }
  i2s.configureRX(kSampleRateHz, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO,
                  I2S_RX_TRANSFORM_32_TO_16);
}

}  // namespace

void setup() {
  Serial.begin(115200);
  pinMode(kPinPtt, INPUT_PULLUP);
  const uint8_t wakeEnvelope[] = {180, 200, 40, 10};
  wake.setTemplate(wakeEnvelope, sizeof(wakeEnvelope));
  setupI2s();
  setupGatt();
}

void loop() {
  esp_task_wdt_reset();
  applyControl();

  if (!subscribed && recording) abortRecording();

  const bool pttDown = digitalRead(kPinPtt) == LOW;
  if (pttDown && !pttPressed) startRecording(millis());
  if (!pttDown && pttPressed && recording) finishRecording();
  pttPressed = pttDown;

  int16_t samples[kSamplesPerFrame];
  if (i2s.available() < static_cast<int>(sizeof(samples))) {
    delay(1);
    return;
  }
  const size_t bytes = i2s.readBytes(reinterpret_cast<char *>(samples), sizeof(samples));
  if (bytes != sizeof(samples)) return;

  const uint16_t rms = frameRms(samples, kSamplesPerFrame);
  const uint32_t now = millis();

  if (recording) {
    const VadEvent event = vad.feed(rms, now);
    if (event == VadEvent::kSilenceEnd || event == VadEvent::kMaxDurationEnd) {
      finishRecording();
      return;
    }
    ring.push(samples, kSamplesPerFrame);
    while (ring.size() >= kChunkSamples) {
      int16_t chunk[kChunkSamples];
      ring.pop(chunk, kChunkSamples);
      uint8_t compressed[4 + kChunkSamples / 2];
      const size_t encoded = encoder.encode(chunk, kChunkSamples, compressed, sizeof(compressed));
      for (size_t offset = 0; offset < encoded; offset += kPayloadBytes) {
        const size_t length = std::min(kPayloadBytes, encoded - offset);
        sendFrame(AudioFlags::kData, compressed + offset, length);
      }
    }
  } else if (!muteRequested && wake.feed(static_cast<uint8_t>(std::min<unsigned long>(
                                    255UL, static_cast<unsigned long>(rms) / 128)))) {
    startRecording(now);
  }
}
