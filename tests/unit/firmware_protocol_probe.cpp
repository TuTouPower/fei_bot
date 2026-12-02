// Host-side probe for the firmware protocol header.
//
// The ESP32 sketch and this probe both include ../../src/firmware/hid_bridge/protocol.h,
// so the assertions in test_firmware_protocol.py exercise the same parsing code that
// the board runs.
#include <cstdio>
#include <iostream>
#include <string>

#include "protocol.h"

namespace {

std::string hex(const std::string &value) {
  static const char digits[] = "0123456789abcdef";
  std::string out;
  out.reserve(value.size() * 2);
  for (unsigned char ch : value) {
    out.push_back(digits[ch >> 4]);
    out.push_back(digits[ch & 0x0f]);
  }
  return out;
}

std::string read_all() {
  std::string value((std::istreambuf_iterator<char>(std::cin)), std::istreambuf_iterator<char>());
  return value;
}

}  // namespace

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string mode = argv[1];

  if (mode == "limits") {
    std::cout << aifei::kMaxLineBytes;
    return 0;
  }

  if (mode == "accumulate") {
    aifei::LineAccumulator accumulator;
    auto status = aifei::LineAccumulator::Status::kPending;
    for (char ch : read_all()) {
      status = accumulator.feed(ch);
      if (status != aifei::LineAccumulator::Status::kPending) break;
    }
    const char *name = "pending";
    if (status == aifei::LineAccumulator::Status::kComplete) name = "complete";
    if (status == aifei::LineAccumulator::Status::kOverflow) name = "overflow";
    if (status == aifei::LineAccumulator::Status::kPending && accumulator.overflowed()) {
      name = "overflow";
    }
    std::cout << name << " stored=" << accumulator.line().size()
              << " hex=" << hex(accumulator.line());
    return 0;
  }

  if (mode == "split") {
    std::string id;
    std::string rest;
    if (!aifei::splitRequest(read_all(), &id, &rest)) {
      std::cout << "err";
      return 0;
    }
    std::cout << "ok id=" << hex(id) << " rest=" << hex(rest);
    return 0;
  }

  if (mode == "parse") {
    const aifei::Parsed parsed = aifei::parseCommand(read_all());
    if (!parsed.ok) {
      std::cout << "err text=" << hex(parsed.error);
      return 0;
    }
    std::cout << "ok kind=" << aifei::kindName(parsed.command.kind)
              << " count=" << parsed.command.count << " values=";
    for (int i = 0; i < parsed.command.count; i++) {
      if (i) std::cout << ',';
      std::cout << parsed.command.values[i];
    }
    std::cout << " text=" << hex(parsed.command.text);
    return 0;
  }

  std::cerr << "unknown mode\n";
  return 2;
}
