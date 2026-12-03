#pragma once

#include "audio.h"

namespace aifei::audio {

class VoiceSession {
 public:
  static constexpr size_t kPayloadBytes = 4 + kAdpcmBlockSamples / 2;
  static constexpr size_t kPacketBytes = AudioFramer::kHeaderBytes + kPayloadBytes;

  bool recording() const { return recording_; }
  bool heardSpeech() const { return recording_ && heardSpeech_; }
  bool muted(uint32_t now) { return vad_.muted(now); }

  static constexpr uint32_t kFollowUpWaitMs = 6000;

  template <typename Send>
  void trigger(uint32_t now, const Send &send, uint32_t speechWaitMs = kSpeechWaitMs) {
    if (vad_.trigger(now) != VadEvent::kSpeechStart) return;
    recording_ = sendFrame(AudioFlags::kStart, nullptr, 0, send);
    if (!recording_) {
      abort();
      return;
    }
    started_ = now;
    speechWaitMs_ = speechWaitMs;
    heardSpeech_ = false;
  }

  template <typename Send>
  void triggerFollowUp(uint32_t now, const Send &send) {
    trigger(now, send, kFollowUpWaitMs);
  }

  template <typename Send>
  void mute(bool muted, uint32_t now, const Send &send) {
    vad_.setMuted(muted, now);
    if (muted) stop(send);
  }

  template <typename Send>
  void feed(const int16_t *samples, uint32_t now, const Send &send) {
    if (!recording_) return;
    uint64_t sum = 0;
    for (size_t i = 0; i < kSamplesPerFrame; ++i) {
      const int32_t sample = samples[i];
      sum += sample * sample;
    }
    const auto rms = static_cast<uint16_t>(std::sqrt(sum / kSamplesPerFrame));
    if (rms >= kSpeechThreshold) heardSpeech_ = true;
    if (heardSpeech_) {
      const auto event = vad_.feed(rms, now);
      if (event == VadEvent::kSilenceEnd || event == VadEvent::kMaxDurationEnd) {
        stop(send);
        return;
      }
    } else if (now - started_ >= speechWaitMs_) {
      stop(send);
      return;
    }

    ring_.push(samples, kSamplesPerFrame);
    if (ring_.size() >= kAdpcmBlockSamples) {
      int16_t chunk[kAdpcmBlockSamples];
      ring_.pop(chunk, kAdpcmBlockSamples);
      uint8_t compressed[kPayloadBytes];
      const auto size = encoder_.encode(chunk, kAdpcmBlockSamples, compressed, sizeof(compressed));
      if (!sendFrame(AudioFlags::kData, compressed, size, send)) abort();
    }
  }

  template <typename Send>
  void stop(const Send &send) {
    if (recording_) sendFrame(AudioFlags::kEnd, nullptr, 0, send);
    abort();
  }

  void abort() {
    abortAudioSession(ring_, vad_, framer_, recording_);
    heardSpeech_ = false;
    speechWaitMs_ = kSpeechWaitMs;
  }

 private:
  template <typename Send>
  bool sendFrame(uint8_t flags, const uint8_t *payload, size_t size, const Send &send) {
    uint8_t frame[kPacketBytes];
    const auto length = framer_.build(frame, sizeof(frame), flags, payload, size);
    return send(frame, length);
  }

  static constexpr uint16_t kSpeechThreshold = 200;
  static constexpr uint32_t kSpeechWaitMs = 1500;
  AdpcmEncoder encoder_;
  PcmRing<kAdpcmBlockSamples + kSamplesPerFrame> ring_;
  Vad vad_{kSpeechThreshold, 350, 15000};
  AudioFramer framer_;
  bool recording_ = false;
  bool heardSpeech_ = false;
  uint32_t started_ = 0;
  uint32_t speechWaitMs_ = kSpeechWaitMs;
};

}  // namespace aifei::audio
