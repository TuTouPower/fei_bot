// Pure BLE pairing-window policy and physical-button reset detector.
//
// Kept free of Arduino/ESP-IDF dependencies so host-side C++ unit tests
// exercise the exact timing and state transitions running on ESP32-S3.
#pragma once

#include <cstdint>
#include <string>

namespace aifei {

constexpr uint32_t kPairingWindowMs = 180000;
constexpr uint32_t kButtonDebounceMs = 20;
constexpr uint32_t kUnpairHoldMs = 8000;
constexpr int kPinResetButton = 7;

class PairingWindow {
 public:
  void begin(const std::string &storedOwner, uint32_t nowMs) {
    owner_ = storedOwner;
    openedAtMs_ = nowMs;
    windowOpen_ = owner_.empty();
  }

  void refresh(uint32_t nowMs) {
    if (!windowOpen_) return;
    if (!owner_.empty() || static_cast<uint32_t>(nowMs - openedAtMs_) >= kPairingWindowMs) {
      windowOpen_ = false;
    }
  }

  bool hasOwner() const { return !owner_.empty(); }
  const std::string &owner() const { return owner_; }

  bool pairingWindowOpen(uint32_t nowMs) const {
    return owner_.empty() && windowOpen_ &&
           static_cast<uint32_t>(nowMs - openedAtMs_) < kPairingWindowMs;
  }

  uint32_t pairingWindowRemainingMs(uint32_t nowMs) const {
    if (!pairingWindowOpen(nowMs)) return 0;
    const uint32_t elapsed = static_cast<uint32_t>(nowMs - openedAtMs_);
    return elapsed >= kPairingWindowMs ? 0 : (kPairingWindowMs - elapsed);
  }

  uint32_t pairingWindowRemainingSec(uint32_t nowMs) const {
    const uint32_t remaining = pairingWindowRemainingMs(nowMs);
    return remaining == 0 ? 0 : (remaining + 999U) / 1000U;
  }

  bool shouldAdvertise(uint32_t nowMs) const {
    return !owner_.empty() || pairingWindowOpen(nowMs);
  }

  bool allowsConnection(uint32_t nowMs) {
    refresh(nowMs);
    return !owner_.empty() || windowOpen_;
  }

  bool canClaimOwner(uint32_t nowMs) {
    refresh(nowMs);
    return owner_.empty() && windowOpen_;
  }

  bool claimOwner(const std::string &address, uint32_t nowMs) {
    if (address.empty() || !canClaimOwner(nowMs)) return false;
    owner_ = address;
    windowOpen_ = false;
    return true;
  }

  bool matchesOwner(const std::string &address, const std::string &idAddress) const {
    return !owner_.empty() && (owner_ == idAddress || owner_ == address);
  }

  bool allowsSecurityRequest(const std::string &address, const std::string &idAddress,
                             uint32_t nowMs) {
    refresh(nowMs);
    if (!owner_.empty()) return matchesOwner(address, idAddress);
    return windowOpen_;
  }

  void reopenWindow(uint32_t nowMs) {
    owner_.clear();
    openedAtMs_ = nowMs;
    windowOpen_ = true;
  }

 private:
  std::string owner_;
  uint32_t openedAtMs_ = 0;
  bool windowOpen_ = false;
};

class PairingResetButton {
 public:
  bool poll(bool rawPressed, bool isRecording, bool hasSpeech, uint32_t nowMs) {
    justPressed_ = false;
    if (rawPressed != lastRaw_) {
      lastRaw_ = rawPressed;
      changedAtMs_ = nowMs;
    }
    if (debouncedPressed_ != rawPressed &&
        static_cast<uint32_t>(nowMs - changedAtMs_) >= kButtonDebounceMs) {
      debouncedPressed_ = rawPressed;
      if (debouncedPressed_) {
        justPressed_ = true;
        pressedAtMs_ = nowMs;
        blockedBySpeech_ = isRecording && hasSpeech;
        triggered_ = false;
      } else {
        blockedBySpeech_ = false;
        triggered_ = false;
      }
    }
    if (!debouncedPressed_ || !rawPressed) return false;
    if (hasSpeech) blockedBySpeech_ = true;
    if (blockedBySpeech_ || triggered_ || isRecording) return false;
    if (static_cast<uint32_t>(nowMs - pressedAtMs_) < kUnpairHoldMs) return false;
    triggered_ = true;
    return true;
  }

  bool pressed() const { return debouncedPressed_; }
  bool justPressed() const { return justPressed_; }

 private:
  bool lastRaw_ = false;
  bool debouncedPressed_ = false;
  bool justPressed_ = false;
  bool blockedBySpeech_ = false;
  bool triggered_ = false;
  uint32_t changedAtMs_ = 0;
  uint32_t pressedAtMs_ = 0;
};

}  // namespace aifei
