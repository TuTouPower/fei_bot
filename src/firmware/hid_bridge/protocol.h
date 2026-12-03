// Pure request/argument handling for the HID bridge.
//
// Kept free of Arduino dependencies so the host-side tests can compile this header
// directly and exercise the same code the ESP32 sketch runs.
#pragma once

#include <cctype>
#include <cerrno>
#include <cstddef>
#include <cstdlib>
#include <string>

namespace aifei {

constexpr std::size_t kMaxLineBytes = 512;
constexpr long kAxisMax = 32767;
constexpr long kRelativeMax = 656;
constexpr long kScrollMax = 127;
constexpr long kStepMin = 1;
constexpr long kStepMax = 40;
constexpr long kHoldMsMin = 100;
constexpr long kHoldMsMax = 5000;
constexpr long kSwipeMsMin = 100;
constexpr long kSwipeMsMax = 2000;
constexpr long kPressForMsMin = 1;
constexpr long kPressForMsMax = 60000;

enum class Kind {
  kPing,
  kResult,
  kStatus,
  kWakeList,
  kWakeSet,
  kBleMode,
  kUnpair,
  kReset,
  kHome,
  kAbs,
  kTap,
  kHold,
  kSwipe,
  kMove,
  kFlick,
  kPress,
  kRelease,
  kClick,
  kPressFor,
  kScroll,
  kType,
  kKey,
  kHomescreen,
  kBack,
  kOtaInfo,
  kOtaBegin,
  kOtaEnd,
  kOtaAbort,
  kUnknown,
};

inline const char *kindName(Kind kind) {
  switch (kind) {
    case Kind::kPing:
      return "ping";
    case Kind::kResult:
      return "result";
    case Kind::kStatus:
      return "status";
    case Kind::kWakeList:
      return "wake_list";
    case Kind::kWakeSet:
      return "wake_set";
    case Kind::kBleMode:
      return "ble_mode";
    case Kind::kUnpair:
      return "unpair";
    case Kind::kReset:
      return "reset";
    case Kind::kHome:
      return "home";
    case Kind::kAbs:
      return "abs";
    case Kind::kTap:
      return "tap";
    case Kind::kHold:
      return "hold";
    case Kind::kSwipe:
      return "swipe";
    case Kind::kMove:
      return "move";
    case Kind::kFlick:
      return "flick";
    case Kind::kPress:
      return "press";
    case Kind::kRelease:
      return "release";
    case Kind::kClick:
      return "click";
    case Kind::kPressFor:
      return "press_for";
    case Kind::kScroll:
      return "scroll";
    case Kind::kType:
      return "type";
    case Kind::kKey:
      return "key";
    case Kind::kHomescreen:
      return "homescreen";
    case Kind::kBack:
      return "back";
    case Kind::kOtaInfo:
      return "ota_info";
    case Kind::kOtaBegin:
      return "ota_begin";
    case Kind::kOtaEnd:
      return "ota_end";
    case Kind::kOtaAbort:
      return "ota_abort";
    default:
      return "unknown";
  }
}

struct Command {
  Kind kind = Kind::kUnknown;
  long values[5] = {0, 0, 0, 0, 0};
  int count = 0;
  std::string text;
  std::string expectedPath;
};

struct Parsed {
  bool ok = false;
  Command command;
  std::string error;
};

class LineAccumulator {
 public:
  enum class Status { kPending, kComplete, kOverflow };

  Status feed(char ch) {
    if (ch == '\n') return overflowed_ ? Status::kOverflow : Status::kComplete;
    if (ch == '\r') return Status::kPending;
    if (line_.size() < kMaxLineBytes) {
      line_.push_back(ch);
    } else {
      // Keep reading until the newline so the oversized frame cannot be parsed,
      // but never grow beyond the firmware buffer.
      overflowed_ = true;
    }
    return Status::kPending;
  }

  const std::string &line() const { return line_; }
  bool overflowed() const { return overflowed_; }
  void reset() {
    line_.clear();
    overflowed_ = false;
  }

 private:
  std::string line_;
  bool overflowed_ = false;
};

inline bool splitRequest(const std::string &line, std::string *id, std::string *rest) {
  if (line.empty()) return false;
  const std::size_t space = line.find(' ');
  const std::string request_id = space == std::string::npos ? line : line.substr(0, space);
  if (request_id.empty()) return false;
  for (char ch : request_id) {
    if (ch < '0' || ch > '9') return false;
  }
  *id = request_id;
  *rest = space == std::string::npos ? std::string() : line.substr(space + 1);
  return true;
}

inline std::string trimSpaces(const std::string &value) {
  std::size_t begin = 0;
  std::size_t end = value.size();
  while (begin < end && value[begin] == ' ') begin++;
  while (end > begin && value[end - 1] == ' ') end--;
  return value.substr(begin, end - begin);
}

inline bool parseNumbers(const std::string &text, int min_count, int max_count, long *values,
                         int *count, std::string *error) {
  std::size_t index = 0;
  int parsed = 0;
  while (true) {
    while (index < text.size() && text[index] == ' ') index++;
    if (index >= text.size()) break;
    if (parsed >= max_count) {
      *error = "too many arguments";
      return false;
    }
    const char *start = text.c_str() + index;
    char *end = nullptr;
    errno = 0;
    const long value = std::strtol(start, &end, 10);
    if (end == start || errno == ERANGE) {
      *error = "invalid number";
      return false;
    }
    values[parsed++] = value;
    index = static_cast<std::size_t>(end - text.c_str());
    if (index < text.size() && text[index] != ' ') {
      *error = "unexpected trailing text";
      return false;
    }
  }
  if (parsed < min_count) {
    *error = "missing arguments";
    return false;
  }
  *count = parsed;
  return true;
}

inline bool parseOtaBeginArgs(const std::string &arg, Command *out) {
  const std::string trimmed = trimSpaces(arg);
  const std::size_t sp1 = trimmed.find(' ');
  if (sp1 == std::string::npos) return false;
  const std::string sizeStr = trimmed.substr(0, sp1);
  const std::string rest1 = trimSpaces(trimmed.substr(sp1 + 1));
  const std::size_t sp2 = rest1.find(' ');
  const std::string shaStr = sp2 == std::string::npos ? rest1 : rest1.substr(0, sp2);
  const std::string winStr =
      sp2 == std::string::npos ? std::string() : trimSpaces(rest1.substr(sp2 + 1));

  long sizeVal = 0;
  int cnt = 0;
  std::string err;
  if (!parseNumbers(sizeStr, 1, 1, &sizeVal, &cnt, &err) || sizeVal <= 0 ||
      sizeVal > 16L * 1024L * 1024L) {
    return false;
  }
  if (shaStr.size() != 64) return false;
  std::string normalizedSha;
  normalizedSha.reserve(64);
  for (char ch : shaStr) {
    const unsigned char uch = static_cast<unsigned char>(ch);
    if (!std::isxdigit(uch)) return false;
    normalizedSha.push_back(static_cast<char>(std::tolower(uch)));
  }
  long windowVal = 4096;
  if (!winStr.empty() &&
      (!parseNumbers(winStr, 1, 1, &windowVal, &cnt, &err) || windowVal < 0 || windowVal > 65536)) {
    return false;
  }
  out->kind = Kind::kOtaBegin;
  out->values[0] = sizeVal;
  out->values[1] = windowVal;
  out->count = 2;
  out->text = normalizedSha;
  return true;
}

inline Parsed parseCommand(const std::string &line) {
  Parsed parsed;
  std::size_t begin = 0;
  while (begin < line.size() && line[begin] == ' ') begin++;
  const std::string body = line.substr(begin);
  const std::size_t space = body.find(' ');
  const std::string name = space == std::string::npos ? body : body.substr(0, space);
  const std::string arg = space == std::string::npos ? std::string() : body.substr(space + 1);

  const auto fail = [&parsed](const std::string &message) {
    parsed.ok = false;
    parsed.error = message;
    return parsed;
  };
  const auto finish = [&parsed](Kind kind) {
    parsed.ok = true;
    parsed.command.kind = kind;
    return parsed;
  };
  const auto numbers = [&parsed, &arg](int min_count, int max_count, const std::string &usage) {
    if (!parseNumbers(arg, min_count, max_count, parsed.command.values, &parsed.command.count,
                      &parsed.error)) {
      parsed.ok = false;
      parsed.error = usage;
      return false;
    }
    return true;
  };
  const auto noArgs = [&arg]() { return trimSpaces(arg).empty(); };

  if (name == "ping") return noArgs() ? finish(Kind::kPing) : fail("usage: ping");
  if (name == "status") return noArgs() ? finish(Kind::kStatus) : fail("usage: status");
  if (name == "wake_list") return noArgs() ? finish(Kind::kWakeList) : fail("usage: wake_list");
  if (name == "wake_set") {
    const std::string token = trimSpaces(arg);
    if (token.empty() || token.find(' ') != std::string::npos) return fail("usage: wake_set ID");
    parsed.command.text = token;
    return finish(Kind::kWakeSet);
  }
  if (name == "ble_mode") {
    const std::string token = trimSpaces(arg);
    if (token != "abs" && token != "rel") return fail("usage: ble_mode abs|rel");
    parsed.command.text = token;
    return finish(Kind::kBleMode);
  }
  if (name == "unpair") return noArgs() ? finish(Kind::kUnpair) : fail("usage: unpair");
  if (name == "reset") return noArgs() ? finish(Kind::kReset) : fail("usage: reset");
  if (name == "home") return noArgs() ? finish(Kind::kHome) : fail("usage: home");
  if (name == "press") return noArgs() ? finish(Kind::kPress) : fail("usage: press");
  if (name == "release") return noArgs() ? finish(Kind::kRelease) : fail("usage: release");
  if (name == "click") return noArgs() ? finish(Kind::kClick) : fail("usage: click");
  if (name == "homescreen") return noArgs() ? finish(Kind::kHomescreen) : fail("usage: homescreen");
  if (name == "back") return noArgs() ? finish(Kind::kBack) : fail("usage: back");
  if (name == "ota_info") return noArgs() ? finish(Kind::kOtaInfo) : fail("usage: ota_info");
  if (name == "ota_end") return noArgs() ? finish(Kind::kOtaEnd) : fail("usage: ota_end");
  if (name == "ota_abort") return noArgs() ? finish(Kind::kOtaAbort) : fail("usage: ota_abort");
  if (name == "ota_begin") {
    if (!parseOtaBeginArgs(arg, &parsed.command)) {
      return fail("usage: ota_begin SIZE SHA256 [WINDOW]");
    }
    parsed.ok = true;
    return parsed;
  }

  if (name == "result" || name == "key") {
    const std::string token = trimSpaces(arg);
    if (token.empty() || token.find(' ') != std::string::npos) {
      return fail("usage: " + name + (name == "result" ? " ID" : " COMBO"));
    }
    parsed.ok = true;
    parsed.command.kind = name == "result" ? Kind::kResult : Kind::kKey;
    parsed.command.text = token;
    return parsed;
  }

  if (name == "abs" || name == "tap") {
    const Kind kind = name == "abs" ? Kind::kAbs : Kind::kTap;
    if (!numbers(2, 2, "usage: " + name + " X Y")) return parsed;
    if (parsed.command.values[0] < 0 || parsed.command.values[0] > kAxisMax ||
        parsed.command.values[1] < 0 || parsed.command.values[1] > kAxisMax) {
      return fail("usage: " + name + " X Y");
    }
    return finish(kind);
  }

  if (name == "hold") {
    if (!numbers(2, 3, "usage: hold X Y [ms]")) return parsed;
    if (parsed.command.values[0] < 0 || parsed.command.values[0] > kAxisMax ||
        parsed.command.values[1] < 0 || parsed.command.values[1] > kAxisMax ||
        (parsed.command.count == 3 &&
         (parsed.command.values[2] < kHoldMsMin || parsed.command.values[2] > kHoldMsMax))) {
      return fail("usage: hold X Y [ms]");
    }
    return finish(Kind::kHold);
  }

  if (name == "swipe") {
    if (!numbers(4, 5, "usage: swipe X1 Y1 X2 Y2 [duration]")) return parsed;
    for (int i = 0; i < 4; i++) {
      if (parsed.command.values[i] < 0 || parsed.command.values[i] > kAxisMax) {
        return fail("usage: swipe X1 Y1 X2 Y2 [duration]");
      }
    }
    if (parsed.command.count == 5 &&
        (parsed.command.values[4] < kSwipeMsMin || parsed.command.values[4] > kSwipeMsMax)) {
      return fail("usage: swipe X1 Y1 X2 Y2 [duration]");
    }
    return finish(Kind::kSwipe);
  }

  if (name == "move" || name == "flick") {
    if (!numbers(2, 3, "usage: " + name + " DX DY [step]")) return parsed;
    if (parsed.command.values[0] < -kRelativeMax || parsed.command.values[0] > kRelativeMax ||
        parsed.command.values[1] < -kRelativeMax || parsed.command.values[1] > kRelativeMax) {
      return fail("usage: " + name + " DX DY [step]");
    }
    if (parsed.command.count == 3 &&
        (parsed.command.values[2] < kStepMin || parsed.command.values[2] > kStepMax)) {
      return fail("usage: " + name + " DX DY [step]");
    }
    return finish(name == "move" ? Kind::kMove : Kind::kFlick);
  }

  if (name == "press_for") {
    if (!numbers(1, 1, "usage: press_for MS (1-60000)")) return parsed;
    const long ms = parsed.command.values[0];
    if (ms < kPressForMsMin || ms > kPressForMsMax) return fail("usage: press_for MS (1-60000)");
    return finish(Kind::kPressFor);
  }

  if (name == "scroll") {
    if (!numbers(2, 2, "usage: scroll V H")) return parsed;
    for (int i = 0; i < 2; i++) {
      if (parsed.command.values[i] < -kScrollMax || parsed.command.values[i] > kScrollMax) {
        return fail("usage: scroll V H");
      }
    }
    return finish(Kind::kScroll);
  }

  if (name == "type") {
    parsed.ok = true;
    parsed.command.kind = Kind::kType;
    parsed.command.text = arg;
    return parsed;
  }

  return fail("unknown command");
}

// Parses both plain commands and path-guarded `in_mode PATH POINTER_COMMAND`
// requests so BLE GATT and Wi-Fi debug TCP enforce identical guard semantics.
inline Parsed parseGuardedCommand(const std::string &request) {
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
    case Kind::kHome:
    case Kind::kAbs:
    case Kind::kTap:
    case Kind::kHold:
    case Kind::kSwipe:
    case Kind::kMove:
    case Kind::kFlick:
    case Kind::kPress:
    case Kind::kPressFor:
    case Kind::kRelease:
    case Kind::kClick:
    case Kind::kScroll:
      parsed.command.expectedPath = mode;
      return parsed;
    default:
      return {false, {}, usage};
  }
}

}  // namespace aifei
