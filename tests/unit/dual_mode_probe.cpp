// Host-side probe for the dual-mode routing and BLE GATT control-session headers.
//
// These headers compile without Arduino, so the assertions in
// test_firmware_dual_mode.py run against the same decision code the sketch uses.
#include <cstdint>
#include <cstdio>
#include <iostream>
#include <string>

#include "control_session.h"
#include "routing.h"

namespace {

std::string hex(const std::string &value) {
  static const char digits[] = "0123456789abcdef";
  std::string out;
  for (unsigned char ch : value) {
    out.push_back(digits[ch >> 4]);
    out.push_back(digits[ch & 0x0f]);
  }
  return out;
}

const char *resultName(aifei::GattFrameResult::Kind kind) {
  using Kind = aifei::GattFrameResult::Kind;
  switch (kind) {
    case Kind::kHello:
      return "hello";
    case Kind::kAuthFail:
      return "auth_fail";
    case Kind::kCommand:
      return "command";
    case Kind::kRejected:
      return "rejected";
    case Kind::kTimedOut:
      return "timed_out";
    default:
      return "none";
  }
}

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string mode = argv[1];

  if (mode == "path") {
    if (argc < 4) return 2;
    const bool usb = std::string(argv[2]) == "1";
    const bool ble = std::string(argv[3]) == "1";
    std::cout << aifei::pathName(aifei::choosePath(usb, ble));
    return 0;
  }

  if (mode == "path3") {
    if (argc < 5) return 2;
    const bool usb = std::string(argv[2]) == "1";
    const bool ble = std::string(argv[3]) == "1";
    const bool bleAbs = std::string(argv[4]) == "1";
    std::cout << aifei::pathName(aifei::choosePath(usb, ble, bleAbs));
    return 0;
  }

  if (mode == "allowed") {
    if (argc < 5) return 2;
    const bool usb = std::string(argv[2]) == "1";
    const bool ble = std::string(argv[3]) == "1";
    const aifei::ActivePath path = aifei::choosePath(usb, ble);
    const aifei::Parsed parsed = aifei::parseCommand(argv[4]);
    const bool allowed = parsed.ok && aifei::commandAllowed(path, parsed.command.kind);
    std::cout << (allowed ? 1 : 0);
    return 0;
  }

  if (mode == "allowed3") {
    if (argc < 6) return 2;
    const bool usb = std::string(argv[2]) == "1";
    const bool ble = std::string(argv[3]) == "1";
    const bool bleAbs = std::string(argv[4]) == "1";
    const aifei::ActivePath path = aifei::choosePath(usb, ble, bleAbs);
    const aifei::Parsed parsed = aifei::parseCommand(argv[5]);
    const bool allowed = parsed.ok && aifei::commandAllowed(path, parsed.command.kind);
    std::cout << (allowed ? 1 : 0);
    return 0;
  }

  if (mode == "parse") {
    if (argc < 3) return 2;
    const aifei::Parsed parsed = aifei::parseCommand(argv[2]);
    if (parsed.ok) {
      std::cout << "ok:" << aifei::kindName(parsed.command.kind) << ":" << parsed.command.text;
    } else {
      std::cout << "err:" << parsed.error;
    }
    return 0;
  }

  if (mode == "disconnect") {
    if (argc < 3) return 2;
    aifei::GattControlSession session(argv[2]);
    session.feed("hello " + std::string(argv[2]), 100);
    session.onDisconnect();
    std::cout << "release=" << (session.consumeRelease() ? 1 : 0)
              << " second=" << (session.consumeRelease() ? 1 : 0)
              << " auth=" << (session.authenticated() ? 1 : 0);
    return 0;
  }

  if (mode == "timeout_check") {
    if (argc < 5) return 2;
    const std::string token = argv[2];
    const uint32_t timeout = static_cast<uint32_t>(std::stoul(argv[3]));
    const uint32_t now = static_cast<uint32_t>(std::stoul(argv[4]));
    aifei::GattControlSession session(token, timeout);
    session.feed("hello " + token, 100);
    std::cout << (session.timedOut(now) ? 1 : 0);
    return 0;
  }

  if (mode == "session") {
    if (argc < 4) return 2;
    const std::string token = argv[2];
    const uint32_t timeout = static_cast<uint32_t>(std::stoul(argv[3]));
    aifei::GattControlSession session(token, timeout);
    std::string line;
    while (std::getline(std::cin, line)) {
      const std::size_t bar = line.find('|');
      if (bar == std::string::npos) continue;
      const uint32_t now = static_cast<uint32_t>(std::stoul(line.substr(0, bar)));
      const std::string frame = line.substr(bar + 1);
      const aifei::GattFrameResult out = session.feed(frame, now);
      std::printf("kind=%s release=%d reply=%s id=%s cmd=%s auth=%d epoch=%u\n",
                  resultName(out.kind), out.releaseRequired ? 1 : 0, hex(out.reply).c_str(),
                  hex(out.request_id).c_str(), aifei::kindName(out.command.kind),
                  session.authenticated() ? 1 : 0, session.epoch());
    }
    return 0;
  }

  std::cerr << "unknown mode\n";
  return 2;
}
