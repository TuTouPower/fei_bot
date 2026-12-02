// Host probe for the pure audio logic in audio.h.
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

#include "audio.h"

namespace {

std::string toHex(const uint8_t *data, size_t count) {
  static const char digits[] = "0123456789abcdef";
  std::string out;
  for (size_t i = 0; i < count; i++) {
    out.push_back(digits[data[i] >> 4]);
    out.push_back(digits[data[i] & 0x0f]);
  }
  return out;
}

std::vector<uint16_t> parseWords(const std::string &text) {
  std::vector<uint16_t> values;
  std::istringstream stream(text);
  std::string token;
  while (stream >> token) values.push_back(static_cast<uint16_t>(std::stoul(token)));
  return values;
}

std::vector<int16_t> makeSpeech() {
  std::vector<int16_t> pcm(aifei::audio::kAdpcmBlockSamples);
  for (size_t i = 0; i < pcm.size(); i++) {
    const double t = static_cast<double>(i) / aifei::audio::kSampleRateHz;
    const double envelope = 0.3 + 0.5 * std::abs(std::sin(3.14159 * t * 3));
    pcm[i] = static_cast<int16_t>(12000 * envelope * std::sin(2 * 3.14159 * 220 * t));
  }
  return pcm;
}

int adpcmRoundTrip() {
  const std::vector<int16_t> pcm = makeSpeech();
  std::vector<uint8_t> compressed(4096);
  aifei::audio::AdpcmEncoder encoder;
  const size_t encoded = encoder.encode(pcm.data(), pcm.size(), compressed.data(), compressed.size());
  std::vector<int16_t> decoded(4096);
  aifei::audio::AdpcmDecoder decoder;
  const size_t decodedCount = decoder.decode(compressed.data(), encoded, decoded.data(), decoded.size());
  long maxError = 0;
  for (size_t i = 0; i < decodedCount && i < pcm.size(); i++) {
    maxError = std::max(maxError, std::labs(static_cast<long>(pcm[i]) - decoded[i]));
  }
  std::printf("samples=%zu encoded=%zu decoded=%zu ratio=%.2f max_error=%ld\n", pcm.size(), encoded,
              decodedCount, static_cast<double>(pcm.size() * 2) / encoded, maxError);
  return 0;
}

int adpcmTruncate() {
  const std::vector<int16_t> pcm = makeSpeech();
  std::vector<uint8_t> compressed(20);
  aifei::audio::AdpcmEncoder encoder;
  const size_t encoded = encoder.encode(pcm.data(), pcm.size(), compressed.data(), compressed.size());
  std::vector<int16_t> decoded(4096);
  aifei::audio::AdpcmDecoder decoder;
  const size_t decodedCount = decoder.decode(compressed.data(), encoded, decoded.data(), decoded.size());
  std::printf("encoded=%zu decoded=%zu hex=%s\n", encoded, decodedCount,
              toHex(compressed.data(), encoded).c_str());
  return 0;
}

int ringScenario() {
  aifei::audio::PcmRing<8> ring;
  int16_t batch[12];
  for (int i = 0; i < 12; i++) batch[i] = static_cast<int16_t>(100 + i);
  const size_t dropped = ring.push(batch, 12);
  int16_t out[16] = {};
  const size_t popped = ring.pop(out, 16);
  std::string values;
  for (size_t i = 0; i < popped; i++) values += std::to_string(out[i]) + ",";
  std::printf("dropped=%zu size=%zu popped=%zu values=%s\n", dropped, ring.size(), popped,
              values.c_str());
  return 0;
}

const char *eventName(aifei::audio::VadEvent event) {
  switch (event) {
    case aifei::audio::VadEvent::kSpeechStart:
      return "start";
    case aifei::audio::VadEvent::kSilenceEnd:
      return "silence_end";
    case aifei::audio::VadEvent::kMaxDurationEnd:
      return "max_end";
    default:
      return "none";
  }
}

int vadScenario() {
  aifei::audio::Vad vad(200, 300, 2000);
  std::string line;
  uint32_t now = 0;
  while (std::getline(std::cin, line)) {
    std::istringstream stream(line);
    std::string command;
    stream >> command;
    aifei::audio::VadEvent event = aifei::audio::VadEvent::kNone;
    if (command == "feed") {
      unsigned rms = 0;
      stream >> rms >> now;
      event = vad.feed(static_cast<uint16_t>(rms), now);
    } else if (command == "trigger") {
      stream >> now;
      event = vad.trigger(now);
    } else if (command == "mute") {
      stream >> now;
      vad.setMuted(true, now);
    } else if (command == "unmute") {
      stream >> now;
      vad.setMuted(false, now);
    }
    std::printf("event=%s recording=%d muted=%d\n", eventName(event), vad.recording() ? 1 : 0,
                vad.muted(now) ? 1 : 0);
  }
  return 0;
}

int wakeScenario() {
  std::string templateLine;
  std::getline(std::cin, templateLine);
  const std::vector<uint16_t> words = parseWords(templateLine);
  std::vector<uint8_t> envelope;
  for (uint16_t word : words) envelope.push_back(static_cast<uint8_t>(word));
  aifei::audio::WakeWord wake;
  wake.setTemplate(envelope.data(), envelope.size());
  std::string frameLine;
  while (std::getline(std::cin, frameLine)) {
    const std::vector<uint16_t> frames = parseWords(frameLine);
    bool detected = false;
    for (uint16_t frame : frames) detected = wake.feed(static_cast<uint8_t>(frame)) || detected;
    std::printf("%s\n", detected ? "DETECT" : "NONE");
  }
  return 0;
}

int framerScenario() {
  aifei::audio::AudioFramer framer;
  std::vector<uint8_t> out(32);
  const uint8_t payload[4] = {0xde, 0xad, 0xbe, 0xef};
  const size_t start = framer.build(out.data(), out.size(), aifei::audio::AudioFlags::kStart, nullptr, 0);
  const std::string startHex = toHex(out.data(), start);
  const size_t data = framer.build(out.data(), 10, aifei::audio::AudioFlags::kData, payload, 4);
  const std::string dataHex = toHex(out.data(), data);
  const size_t end = framer.build(out.data(), out.size(), aifei::audio::AudioFlags::kEnd, nullptr, 0);
  const std::string endHex = toHex(out.data(), end);
  std::printf("start=%zu:%s data=%zu:%s end=%zu:%s seq=%u\n", start, startHex.c_str(), data,
              dataHex.c_str(), end, endHex.c_str(), framer.sequence());
  return 0;
}

int abortScenario() {
  aifei::audio::PcmRing<8> ring;
  int16_t batch[4] = {1, 2, 3, 4};
  ring.push(batch, 4);
  aifei::audio::Vad vad(200, 300, 2000);
  vad.trigger(10);
  aifei::audio::AudioFramer framer;
  uint8_t frame[aifei::audio::AudioFramer::kHeaderBytes];
  framer.build(frame, sizeof(frame), aifei::audio::AudioFlags::kData, nullptr, 0);
  bool recording = true;
  aifei::audio::abortAudioSession(ring, vad, framer, recording);
  std::printf("recording=%d ring=%zu vad=%d seq=%u\n", recording ? 1 : 0, ring.size(),
              vad.recording() ? 1 : 0, framer.sequence());
  return 0;
}

int framerNullScenario() {
  aifei::audio::AudioFramer framer;
  uint8_t out[16];
  const size_t bytes = framer.build(out, sizeof(out), aifei::audio::AudioFlags::kData, nullptr, 4);
  std::printf("bytes=%zu hex=%s\n", bytes, toHex(out, bytes).c_str());
  return 0;
}

int limitsScenario() {
  std::printf("rate=%u channels=%u bits=%u frame=%zu block=%zu pins=%d,%d,%d,%d reserved=%d\n",
              aifei::audio::kSampleRateHz, aifei::audio::kChannels, aifei::audio::kBitsPerSample,
              aifei::audio::kSamplesPerFrame, aifei::audio::kAdpcmBlockSamples,
              aifei::audio::kPinI2sSck, aifei::audio::kPinI2sWs, aifei::audio::kPinI2sSd,
              aifei::audio::kPinPtt, aifei::audio::isReservedPin(aifei::audio::kPinI2sSck) ? 1 : 0);
  return 0;
}

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string mode = argv[1];
  if (mode == "limits") return limitsScenario();
  if (mode == "adpcm_roundtrip") return adpcmRoundTrip();
  if (mode == "adpcm_truncate") return adpcmTruncate();
  if (mode == "ring") return ringScenario();
  if (mode == "vad") return vadScenario();
  if (mode == "wake") return wakeScenario();
  if (mode == "framer") return framerScenario();
  if (mode == "abort") return abortScenario();
  if (mode == "framer_null") return framerNullScenario();
  std::fprintf(stderr, "unknown mode\n");
  return 2;
}
