// Pure offline audio logic shared by the INMP441 firmware and the host tests.
//
// Kept free of Arduino/ESP-IDF dependencies so the same header the sketch runs
// is compiled by the g++ probe in tests/unit.

#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

namespace aifei {
namespace audio {

constexpr uint32_t kSampleRateHz = 16000;
constexpr uint16_t kChannels = 1;
constexpr uint16_t kBitsPerSample = 16;
constexpr size_t kSamplesPerFrame = 160;  // 10 ms at 16 kHz
constexpr size_t kAdpcmBlockSamples = 256;

// INMP441 wiring on ESP32-S3 N16R8. GPIO 26..32 are occupied by octal
// Flash/PSRAM and must never be assigned to the microphone or PTT button.
constexpr int kPinI2sSck = 4;
constexpr int kPinI2sWs = 5;
constexpr int kPinI2sSd = 6;
constexpr int kPinPtt = 7;
constexpr bool isReservedPin(int pin) { return pin >= 26 && pin <= 32; }
static_assert(!isReservedPin(kPinI2sSck) && !isReservedPin(kPinI2sWs) &&
                  !isReservedPin(kPinI2sSd) && !isReservedPin(kPinPtt),
              "INMP441 pins must avoid GPIO 26..32");

// ---- IMA ADPCM: 16-bit PCM -> 4-bit, about 4:1 including a 4-byte block header ----

constexpr int16_t kStepTable[89] = {
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55,
    60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337,
    371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707,
    1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132,
    7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623,
    27086, 29794, 32767};
constexpr int8_t kIndexTable[16] = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};

struct AdpcmState {
  int16_t predictor = 0;
  uint8_t stepIndex = 0;
};

inline int16_t clampSample(long value) {
  return static_cast<int16_t>(std::max(-32768L, std::min(32767L, value)));
}

inline uint8_t encodeNibble(int16_t sample, AdpcmState &state) {
  const int step = kStepTable[state.stepIndex];
  long diff = static_cast<long>(sample) - state.predictor;
  uint8_t nibble = 0;
  if (diff < 0) {
    nibble = 8;
    diff = -diff;
  }
  if (diff >= step) {
    nibble |= 4;
    diff -= step;
  }
  if (diff >= step / 2) {
    nibble |= 2;
    diff -= step / 2;
  }
  if (diff >= step / 4) nibble |= 1;
  long delta = (nibble & 4) ? step : 0;
  if (nibble & 2) delta += step / 2;
  if (nibble & 1) delta += step / 4;
  state.predictor = clampSample(state.predictor + ((nibble & 8) ? -delta : delta));
  state.stepIndex = static_cast<uint8_t>(
      std::max(0, std::min(88, static_cast<int>(state.stepIndex) + kIndexTable[nibble])));
  return nibble;
}

inline int16_t decodeNibble(uint8_t nibble, AdpcmState &state) {
  const int step = kStepTable[state.stepIndex];
  long delta = (nibble & 4) ? step : 0;
  if (nibble & 2) delta += step / 2;
  if (nibble & 1) delta += step / 4;
  state.predictor = clampSample(state.predictor + ((nibble & 8) ? -delta : delta));
  state.stepIndex = static_cast<uint8_t>(
      std::max(0, std::min(88, static_cast<int>(state.stepIndex) + kIndexTable[nibble & 0x0f])));
  return state.predictor;
}

class AdpcmEncoder {
 public:
  // Block layout: [predictor lo, predictor hi, stepIndex, flags] then packed
  // nibbles (low nibble first). Returns bytes written, 0 when cap < 4.
  size_t encode(const int16_t *pcm, size_t samples, uint8_t *out, size_t cap) {
    if (!pcm || !out || cap < 4) return 0;
    samples = std::min(samples, kAdpcmBlockSamples);
    const size_t nibbles = (samples + 1) / 2;
    if (cap < 4 + nibbles) samples = (cap - 4) * 2;
    if (samples > kAdpcmBlockSamples) samples = kAdpcmBlockSamples;
    AdpcmState state;
    out[0] = static_cast<uint8_t>(state.predictor & 0xff);
    out[1] = static_cast<uint8_t>(state.predictor >> 8);
    out[2] = state.stepIndex;
    out[3] = 0;
    std::memset(out + 4, 0, (samples + 1) / 2);
    for (size_t i = 0; i < samples; i++) {
      const uint8_t nibble = encodeNibble(pcm[i], state);
      out[4 + i / 2] = static_cast<uint8_t>(out[4 + i / 2] | (nibble << (4 * (i % 2))));
    }
    return 4 + (samples + 1) / 2;
  }
};

class AdpcmDecoder {
 public:
  size_t decode(const uint8_t *data, size_t bytes, int16_t *out, size_t cap) {
    if (!data || !out || bytes < 4 || cap == 0) return 0;
    AdpcmState state;
    state.predictor = static_cast<int16_t>(data[0] | (data[1] << 8));
    state.stepIndex = static_cast<uint8_t>(std::min(88, static_cast<int>(data[2])));
    const size_t available = (bytes - 4) * 2;
    const size_t count = std::min(cap, available);
    for (size_t i = 0; i < count; i++) {
      const uint8_t nibble = static_cast<uint8_t>((data[4 + i / 2] >> (4 * (i % 2))) & 0x0f);
      out[i] = decodeNibble(nibble, state);
    }
    return count;
  }
};

// ---- PCM ring buffer: drops the oldest samples on overflow and reports count ----

template <size_t Capacity>
class PcmRing {
 public:
  size_t push(const int16_t *data, size_t count) {
    if (!data) return 0;
    size_t dropped = 0;
    for (size_t i = 0; i < count; i++) {
      if (count_ == Capacity) {
        head_ = (head_ + 1) % Capacity;
        count_--;
        dropped++;
      }
      buffer_[(head_ + count_) % Capacity] = data[i];
      count_++;
    }
    return dropped;
  }

  size_t pop(int16_t *out, size_t count) {
    if (!out) return 0;
    count = std::min(count, count_);
    for (size_t i = 0; i < count; i++) {
      out[i] = buffer_[head_];
      head_ = (head_ + 1) % Capacity;
      count_--;
    }
    return count;
  }

  size_t size() const { return count_; }
  void clear() {
    head_ = 0;
    count_ = 0;
  }

 private:
  int16_t buffer_[Capacity] = {};
  size_t head_ = 0;
  size_t count_ = 0;
};

// ---- VAD state machine with mute guard and PTT trigger ----

enum class VadEvent { kNone, kSpeechStart, kSilenceEnd, kMaxDurationEnd };

class Vad {
 public:
  static constexpr uint32_t kMuteAutoMs = 15000;

  Vad(uint16_t energyThreshold, uint32_t silenceMs, uint32_t maxUtteranceMs)
      : threshold_(energyThreshold), silenceMs_(silenceMs), maxMs_(maxUtteranceMs) {}

  // A mute command aborts any active recording. It releases automatically
  // after kMuteAutoMs even if the App never sends the resume command.
  void setMuted(bool muted, uint32_t now) {
    if (muted) {
      muted_ = true;
      muteAt_ = now;
      stop();
    } else {
      muted_ = false;
      muteAt_ = 0;
    }
  }

  bool muted(uint32_t now) {
    if (muted_ && now - muteAt_ >= kMuteAutoMs) setMuted(false, now);
    return muted_;
  }

  VadEvent trigger(uint32_t now) {
    if (muted(now) || recording_) return VadEvent::kNone;
    start(now);
    return VadEvent::kSpeechStart;
  }

  VadEvent feed(uint16_t rms, uint32_t now) {
    if (muted(now)) {
      stop();
      return VadEvent::kNone;
    }
    if (!recording_) {
      if (rms >= threshold_) {
        start(now);
        return VadEvent::kSpeechStart;
      }
      return VadEvent::kNone;
    }
    if (now - startedAt_ >= maxMs_) {
      stop();
      return VadEvent::kMaxDurationEnd;
    }
    if (rms < threshold_) {
      if (silenceAt_ == 0) {
        silenceAt_ = now;
      } else if (now - silenceAt_ >= silenceMs_) {
        stop();
        return VadEvent::kSilenceEnd;
      }
    } else {
      silenceAt_ = 0;
    }
    return VadEvent::kNone;
  }

  bool recording() const { return recording_; }
  void reset() { stop(); }

 private:
  void start(uint32_t now) {
    recording_ = true;
    startedAt_ = now;
    silenceAt_ = 0;
  }
  void stop() {
    recording_ = false;
    silenceAt_ = 0;
  }

  uint16_t threshold_;
  uint32_t silenceMs_;
  uint32_t maxMs_;
  bool recording_ = false;
  bool muted_ = false;
  uint32_t muteAt_ = 0;
  uint32_t startedAt_ = 0;
  uint32_t silenceAt_ = 0;
};

// ---- Fixed offline wake trigger: envelope template matching ----

class WakeWord {
 public:
  static constexpr size_t kMaxTemplateFrames = 32;

  void setTemplate(const uint8_t *envelope, size_t count) {
    count_ = std::min(count, kMaxTemplateFrames);
    for (size_t i = 0; i < count_; i++) template_[i] = envelope[i];
    windowCount_ = 0;
  }

  // Feed one 10 ms frame as an RMS envelope byte (0..255).
  bool feed(uint8_t envelope) {
    for (size_t i = 0; i + 1 < kMaxTemplateFrames; i++) window_[i] = window_[i + 1];
    window_[kMaxTemplateFrames - 1] = envelope;
    if (windowCount_ < kMaxTemplateFrames) windowCount_++;
    return count_ > 0 && windowCount_ >= count_ && match(window_ + kMaxTemplateFrames - count_);
  }

  bool match(const uint8_t *envelope) const {
    if (!envelope || count_ == 0) return false;
    long sum = 0;
    long squareTemplate = 0;
    long squareWindow = 0;
    for (size_t i = 0; i < count_; i++) {
      sum += static_cast<long>(envelope[i]) * template_[i];
      squareTemplate += static_cast<long>(template_[i]) * template_[i];
      squareWindow += static_cast<long>(envelope[i]) * envelope[i];
    }
    if (squareTemplate == 0 || squareWindow == 0) return false;
    const long scaled = sum * 100 / static_cast<long>(std::sqrt(static_cast<double>(squareTemplate) *
                                                                static_cast<double>(squareWindow)));
    return scaled >= 85;
  }

 private:
  uint8_t template_[kMaxTemplateFrames] = {};
  uint8_t window_[kMaxTemplateFrames] = {};
  size_t count_ = 0;
  size_t windowCount_ = 0;
};

// ---- BLE GATT audio frames: magic/version/flags/seq/length + payload ----

struct AudioFlags {
  static constexpr uint8_t kData = 0x00;
  static constexpr uint8_t kStart = 0x01;
  static constexpr uint8_t kEnd = 0x02;
};

class AudioFramer {
 public:
  static constexpr size_t kHeaderBytes = 8;

  // Builds one packet. Payload is truncated when it does not fit cap; the
  // declared length always equals the number of payload bytes actually copied.
  size_t build(uint8_t *out, size_t cap, uint8_t flags, const uint8_t *payload, size_t length) {
    if (!out || cap < kHeaderBytes) return 0;
    out[0] = 'A';
    out[1] = 'F';
    out[2] = 0x01;
    out[3] = flags;
    const uint16_t sequence = sequence_++;
    out[4] = static_cast<uint8_t>(sequence & 0xff);
    out[5] = static_cast<uint8_t>(sequence >> 8);
    const size_t copied = payload ? std::min(length, cap - kHeaderBytes) : 0;
    out[6] = static_cast<uint8_t>(copied & 0xff);
    out[7] = static_cast<uint8_t>(copied >> 8);
    if (copied && payload) std::memcpy(out + kHeaderBytes, payload, copied);
    return kHeaderBytes + copied;
  }

  uint16_t sequence() const { return sequence_; }
  void reset() { sequence_ = 0; }

 private:
  uint16_t sequence_ = 0;
};

// BLE link loss / mute / reset must drop all utterance state in one place so
// the host probe can verify the same cleanup the sketch performs.
template <size_t Capacity>
inline void abortAudioSession(PcmRing<Capacity> &ring, Vad &vad, AudioFramer &framer,
                              bool &recording) {
  recording = false;
  ring.clear();
  vad.reset();
  framer.reset();
}

}  // namespace audio
}  // namespace aifei
