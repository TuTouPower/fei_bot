// Pure C++ BLE OTA state machine, ESP32-S3 header check, and streaming SHA-256.
//
// Dependency-free so host unit tests exercise the exact validation, ordering,
// digest verification, and HID exclusion rules that the ESP32 sketch runs.
#pragma once

#include <array>
#include <cstdint>
#include <cstring>
#include <string>

#include "protocol.h"

#ifndef AIFEI_FW_VERSION
#define AIFEI_FW_VERSION "0.4.0"
#endif

namespace aifei {

inline constexpr char kFirmwareMeta[] = "AIFEI_FW_META:ver=" AIFEI_FW_VERSION ";";

class Sha256 {
 public:
  void init() {
    state_ = {0x6a09e667U, 0xbb67ae85U, 0x3c6ef372U, 0xa54ff53aU,
              0x510e527fU, 0x9b05688cU, 0x1f83d9abU, 0x5be0cd19U};
    bitlen_ = 0;
    bufferLen_ = 0;
  }

  void update(const uint8_t *data, std::size_t len) {
    if (!data || len == 0) return;
    for (std::size_t i = 0; i < len; ++i) {
      buffer_[bufferLen_++] = data[i];
      if (bufferLen_ == 64) {
        transform(buffer_.data());
        bitlen_ += 512;
        bufferLen_ = 0;
      }
    }
  }

  void finish(uint8_t out[32]) {
    std::size_t i = bufferLen_;
    if (bufferLen_ < 56) {
      buffer_[i++] = 0x80;
      while (i < 56) buffer_[i++] = 0x00;
    } else {
      buffer_[i++] = 0x80;
      while (i < 64) buffer_[i++] = 0x00;
      transform(buffer_.data());
      std::memset(buffer_.data(), 0, 56);
    }
    bitlen_ += static_cast<uint64_t>(bufferLen_) * 8ULL;
    for (int j = 0; j < 8; ++j) {
      buffer_[63 - j] = static_cast<uint8_t>(bitlen_ >> (j * 8));
    }
    transform(buffer_.data());
    for (int j = 0; j < 8; ++j) {
      out[j * 4 + 0] = static_cast<uint8_t>((state_[j] >> 24) & 0xff);
      out[j * 4 + 1] = static_cast<uint8_t>((state_[j] >> 16) & 0xff);
      out[j * 4 + 2] = static_cast<uint8_t>((state_[j] >> 8) & 0xff);
      out[j * 4 + 3] = static_cast<uint8_t>(state_[j] & 0xff);
    }
  }

  static std::string hexLower(const uint8_t digest[32]) {
    static constexpr char kDigits[] = "0123456789abcdef";
    std::string out;
    out.reserve(64);
    for (int i = 0; i < 32; ++i) {
      out.push_back(kDigits[(digest[i] >> 4) & 0x0f]);
      out.push_back(kDigits[digest[i] & 0x0f]);
    }
    return out;
  }

 private:
  static inline uint32_t rotr(uint32_t x, uint32_t n) { return (x >> n) | (x << (32 - n)); }

  void transform(const uint8_t block[64]) {
    static constexpr uint32_t kK[64] = {
        0x428a2f98U, 0x71374491U, 0xb5c0fbcfU, 0xe9b5dba5U, 0x3956c25bU, 0x59f111f1U, 0x923f82a4U,
        0xab1c5ed5U, 0xd807aa98U, 0x12835b01U, 0x243185beU, 0x550c7dc3U, 0x72be5d74U, 0x80deb1feU,
        0x9bdc06a7U, 0xc19bf174U, 0xe49b69c1U, 0xefbe4786U, 0x0fc19dc6U, 0x240ca1ccU, 0x2de92c6fU,
        0x4a7484aaU, 0x5cb0a9dcU, 0x76f988daU, 0x983e5152U, 0xa831c66dU, 0xb00327c8U, 0xbf597fc7U,
        0xc6e00bf3U, 0xd5a79147U, 0x06ca6351U, 0x14292967U, 0x27b70a85U, 0x2e1b2138U, 0x4d2c6dfcU,
        0x53380d13U, 0x650a7354U, 0x766a0abbU, 0x81c2c92eU, 0x92722c85U, 0xa2bfe8a1U, 0xa81a664bU,
        0xc24b8b70U, 0xc76c51a3U, 0xd192e819U, 0xd6990624U, 0xf40e3585U, 0x106aa070U, 0x19a4c116U,
        0x1e376c08U, 0x2748774cU, 0x34b0bcb5U, 0x391c0cb3U, 0x4ed8aa4aU, 0x5b9cca4fU, 0x682e6ff3U,
        0x748f82eeU, 0x78a5636fU, 0x84c87814U, 0x8cc70208U, 0x90befffaU, 0xa4506cebU, 0xbef9a3f7U,
        0xc67178f2U};
    uint32_t m[64];
    for (int i = 0; i < 16; ++i) {
      m[i] = (static_cast<uint32_t>(block[i * 4 + 0]) << 24) |
             (static_cast<uint32_t>(block[i * 4 + 1]) << 16) |
             (static_cast<uint32_t>(block[i * 4 + 2]) << 8) |
             static_cast<uint32_t>(block[i * 4 + 3]);
    }
    for (int i = 16; i < 64; ++i) {
      const uint32_t s0 = rotr(m[i - 15], 7) ^ rotr(m[i - 15], 18) ^ (m[i - 15] >> 3);
      const uint32_t s1 = rotr(m[i - 2], 17) ^ rotr(m[i - 2], 19) ^ (m[i - 2] >> 10);
      m[i] = m[i - 16] + s0 + m[i - 7] + s1;
    }
    uint32_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
    uint32_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];
    for (int i = 0; i < 64; ++i) {
      const uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      const uint32_t ch = (e & f) ^ ((~e) & g);
      const uint32_t t1 = h + S1 + ch + kK[i] + m[i];
      const uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      const uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
      const uint32_t t2 = S0 + maj;
      h = g;
      g = f;
      f = e;
      e = d + t1;
      d = c;
      c = b;
      b = a;
      a = t1 + t2;
    }
    state_[0] += a;
    state_[1] += b;
    state_[2] += c;
    state_[3] += d;
    state_[4] += e;
    state_[5] += f;
    state_[6] += g;
    state_[7] += h;
  }

  std::array<uint32_t, 8> state_{};
  std::array<uint8_t, 64> buffer_{};
  uint64_t bitlen_ = 0;
  std::size_t bufferLen_ = 0;
};

inline int hexNibble(char ch) {
  if (ch >= '0' && ch <= '9') return ch - '0';
  if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
  if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
  return -1;
}

inline bool parseHexSha256(const std::string &hex, uint8_t out[32]) {
  if (hex.size() != 64) return false;
  for (int i = 0; i < 32; ++i) {
    const int hi = hexNibble(hex[static_cast<std::size_t>(i * 2)]);
    const int lo = hexNibble(hex[static_cast<std::size_t>(i * 2 + 1)]);
    if (hi < 0 || lo < 0) return false;
    out[i] = static_cast<uint8_t>((hi << 4) | lo);
  }
  return true;
}

inline std::string normalizeHexLower(const std::string &hex) {
  std::string out;
  out.reserve(hex.size());
  for (char ch : hex) {
    out.push_back(ch >= 'A' && ch <= 'F' ? static_cast<char>(ch - 'A' + 'a') : ch);
  }
  return out;
}

inline bool validateEsp32S3Header(const uint8_t *data, std::size_t len) {
  if (!data || len < 24) return false;
  if (data[0] != 0xE9) return false;
  if (data[1] < 1 || data[1] > 16) return false;
  const uint16_t chipId = static_cast<uint16_t>(data[12]) | (static_cast<uint16_t>(data[13]) << 8);
  return chipId == 0x0009;
}

class OtaSession {
 public:
  enum class State { kIdle, kReceiving, kRebooting };

  static constexpr uint32_t kMinImageBytes = 288;
  static constexpr uint32_t kMaxChunkPayload = 496;
  static constexpr uint32_t kDefaultWindowBytes = 4096;
  static constexpr uint32_t kMaxWindowBytes = 65536;

  bool active() const { return state_ != State::kIdle; }
  bool receiving() const { return state_ == State::kReceiving; }
  bool rebooting() const { return state_ == State::kRebooting; }
  State state() const { return state_; }
  uint32_t expectedSize() const { return expectedSize_; }
  uint32_t receivedBytes() const { return received_; }
  uint32_t windowBytes() const { return windowBytes_; }
  uint32_t linkEpoch() const { return linkEpoch_; }
  const std::string &expectedShaHex() const { return expectedShaHex_; }

  bool begin(uint32_t expectedSize, const std::string &expectedShaHex, uint32_t maxPartitionBytes,
             uint32_t windowBytes, bool pendingVerify, uint32_t linkEpoch, std::string *errorOut) {
    if (state_ != State::kIdle) {
      if (errorOut) *errorOut = "err ota already active";
      return false;
    }
    if (pendingVerify) {
      if (errorOut) *errorOut = "err ota pending verify";
      return false;
    }
    if (maxPartitionBytes < kMinImageBytes || expectedSize < kMinImageBytes ||
        expectedSize > maxPartitionBytes) {
      if (errorOut) *errorOut = "err ota invalid size";
      return false;
    }
    if (!parseHexSha256(expectedShaHex, expectedSha_)) {
      if (errorOut) *errorOut = "err ota invalid sha256";
      return false;
    }
    if (windowBytes > kMaxWindowBytes) {
      if (errorOut) *errorOut = "err ota invalid window";
      return false;
    }
    sha_.init();
    expectedSize_ = expectedSize;
    received_ = 0;
    lastAcked_ = 0;
    windowBytes_ = windowBytes;
    linkEpoch_ = linkEpoch;
    expectedShaHex_ = normalizeHexLower(expectedShaHex);
    state_ = State::kReceiving;
    return true;
  }

  bool feedChunk(uint32_t offset, const uint8_t *payload, std::size_t len, uint32_t linkEpoch,
                 bool *shouldAckOut, std::string *errorOut) {
    if (shouldAckOut) *shouldAckOut = false;
    if (!validateChunkPreconditions(offset, payload, len, linkEpoch, errorOut)) {
      return false;
    }
    sha_.update(payload, len);
    received_ += static_cast<uint32_t>(len);
    const bool ack =
        (received_ == expectedSize_) || (windowBytes_ > 0 && (received_ - lastAcked_) >= windowBytes_);
    if (ack) lastAcked_ = received_;
    if (shouldAckOut) *shouldAckOut = ack;
    return true;
  }

  bool verifyEnd(std::string *errorOut) {
    if (state_ != State::kReceiving) {
      if (errorOut) *errorOut = "err ota not active";
      return false;
    }
    if (received_ != expectedSize_) {
      abort();
      if (errorOut) *errorOut = "err ota incomplete";
      return false;
    }
    uint8_t digest[32];
    sha_.finish(digest);
    uint8_t diff = 0;
    for (int i = 0; i < 32; ++i) {
      diff |= static_cast<uint8_t>(digest[i] ^ expectedSha_[i]);
    }
    if (diff != 0) {
      abort();
      if (errorOut) *errorOut = "err ota sha256 mismatch";
      return false;
    }
    return true;
  }

  void markRebooting() { state_ = State::kRebooting; }

  void abort() {
    state_ = State::kIdle;
    expectedSize_ = 0;
    received_ = 0;
    lastAcked_ = 0;
    windowBytes_ = kDefaultWindowBytes;
    linkEpoch_ = 0;
    expectedShaHex_.clear();
    std::memset(expectedSha_, 0, sizeof(expectedSha_));
  }

  bool blocksCommand(Kind kind) const {
    if (state_ == State::kIdle) return false;
    switch (kind) {
      case Kind::kPing:
      case Kind::kStatus:
      case Kind::kResult:
      case Kind::kReset:
      case Kind::kOtaInfo:
        return false;
      case Kind::kOtaAbort:
      case Kind::kOtaEnd:
        return false;
      default:
        return true;
    }
  }

 private:
  bool validateChunkPreconditions(uint32_t offset, const uint8_t *payload, std::size_t len,
                                  uint32_t linkEpoch, std::string *errorOut) {
    if (state_ != State::kReceiving) {
      if (errorOut) *errorOut = "err ota not active";
      return false;
    }
    const char *abortMsg = nullptr;
    if (linkEpoch != linkEpoch_) {
      abortMsg = "err ota session changed";
    } else if (!payload || len == 0 || len > kMaxChunkPayload) {
      abortMsg = "err ota invalid chunk size";
    } else if (offset != received_) {
      abortMsg = "err ota offset mismatch";
    } else if (len > static_cast<std::size_t>(expectedSize_ - received_)) {
      abortMsg = "err ota size overflow";
    } else if (offset == 0 && !validateEsp32S3Header(payload, len)) {
      abortMsg = "err ota invalid image header";
    }
    if (!abortMsg) return true;
    abort();
    if (errorOut) *errorOut = abortMsg;
    return false;
  }

  State state_ = State::kIdle;
  Sha256 sha_;
  uint8_t expectedSha_[32] = {};
  std::string expectedShaHex_;
  uint32_t expectedSize_ = 0;
  uint32_t received_ = 0;
  uint32_t lastAcked_ = 0;
  uint32_t windowBytes_ = kDefaultWindowBytes;
  uint32_t linkEpoch_ = 0;
};

}  // namespace aifei
