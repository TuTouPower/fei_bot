// BLE GATT control-session state machine.
//
// Pure C++ so the host-side tests exercise the exact auth/validation/release logic
// the sketch wires to the GATT write characteristic. One GATT write is one command
// frame, using the same `<id> <command>` grammar as the Wi-Fi TCP channel.
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <utility>

#include "protocol.h"

namespace aifei {

constexpr std::size_t kGattMaxFrameBytes = kMaxLineBytes;
constexpr uint32_t kGattSessionTimeoutMs = 10000;

struct GattFrameResult {
  enum class Kind { kNone, kHello, kAuthFail, kCommand, kRejected, kTimedOut };
  Kind kind = Kind::kNone;
  bool releaseRequired = false;
  std::string reply;
  std::string request_id;
  Command command;
};

inline Parsed parseGattCommand(const std::string &request) {
  const std::string body = trimSpaces(request);
  constexpr char prefix[] = "in_mode ";
  if (body.rfind(prefix, 0) != 0) return parseCommand(request);

  constexpr std::size_t modeStart = sizeof(prefix) - 1;
  const std::size_t modeEnd = body.find(' ', modeStart);
  constexpr char usage[] = "usage: in_mode usb_abs|ble_abs|ble_rel POINTER_COMMAND";
  if (modeEnd == std::string::npos) return {false, {}, usage};
  const std::string mode = body.substr(modeStart, modeEnd - modeStart);
  if (mode != "usb_abs" && mode != "ble_abs" && mode != "ble_rel") {
    return {false, {}, usage};
  }
  Parsed parsed = parseCommand(body.substr(modeEnd + 1));
  if (!parsed.ok) return parsed;
  switch (parsed.command.kind) {
    case Kind::kTap:
    case Kind::kHold:
    case Kind::kSwipe:
    case Kind::kMove:
    case Kind::kPress:
    case Kind::kRelease:
    case Kind::kClick:
      parsed.command.expectedPath = mode;
      return parsed;
    default:
      return {false, {}, usage};
  }
}

class GattControlSession {
 public:
  explicit GattControlSession(std::string token, uint32_t timeout_ms = kGattSessionTimeoutMs)
      : token_(std::move(token)), timeout_ms_(timeout_ms) {}

  GattFrameResult feed(const std::string &frame, uint32_t now_ms) {
    GattFrameResult out;
    if (frame.size() > kGattMaxFrameBytes) {
      out.kind = GattFrameResult::Kind::kRejected;
      out.reply = "err line too long";
      return out;
    }

    // Any re-auth ends the current controller's session and forces a release.
    if (frame.rfind("hello", 0) == 0) {
      if (authenticated_) out.releaseRequired = true;
      const bool ok = !token_.empty() && frame == "hello " + token_;
      authenticated_ = ok;
      last_activity_ = now_ms;
      ++epoch_;
      out.kind = ok ? GattFrameResult::Kind::kHello : GattFrameResult::Kind::kAuthFail;
      out.reply = ok ? "ok hello" : "err auth";
      return out;
    }

    // Unauthenticated input is rejected without producing a Command, so no HID
    // report can be emitted for it.
    if (!authenticated_) {
      out.kind = GattFrameResult::Kind::kRejected;
      out.reply = "err auth";
      return out;
    }

    if (timedOut(now_ms)) {
      authenticated_ = false;
      out.releaseRequired = true;
      out.kind = GattFrameResult::Kind::kTimedOut;
      out.reply = "err auth";
      return out;
    }

    std::string id;
    std::string rest;
    if (!splitRequest(frame, &id, &rest)) {
      out.kind = GattFrameResult::Kind::kRejected;
      out.reply = "err missing request id";
      return out;
    }
    const Parsed parsed = parseGattCommand(rest);
    if (!parsed.ok) {
      out.kind = GattFrameResult::Kind::kRejected;
      out.reply = "err " + parsed.error;
      return out;
    }
    last_activity_ = now_ms;
    out.kind = GattFrameResult::Kind::kCommand;
    out.request_id = id;
    out.command = parsed.command;
    return out;
  }

  bool timedOut(uint32_t now_ms) const {
    return authenticated_ && timeout_ms_ != 0 && now_ms - last_activity_ > timeout_ms_;
  }

  void onDisconnect() {
    if (!authenticated_) return;
    authenticated_ = false;
    releasePending_ = true;
    ++epoch_;
  }

  bool consumeRelease() {
    const bool pending = releasePending_;
    releasePending_ = false;
    return pending;
  }

  bool authenticated() const { return authenticated_; }
  uint32_t epoch() const { return epoch_; }
  uint32_t lastActivityMs() const { return last_activity_; }

 private:
  std::string token_;
  uint32_t timeout_ms_;
  uint32_t last_activity_ = 0;
  uint32_t epoch_ = 0;
  bool authenticated_ = false;
  bool releasePending_ = false;
};

}  // namespace aifei
