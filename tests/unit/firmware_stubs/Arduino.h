// Minimal host-side Arduino shim for compiling hid_bridge.ino as native C++.
//
// Tests only; never flashed. It models String, timing and the serial port.
#pragma once

#include <algorithm>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace firmware_test {
extern uint32_t clock_ms;
extern std::vector<uint8_t> typed_bytes;
extern std::vector<uint32_t> consumer_keys;
extern std::vector<uint8_t> keyboard_presses;
extern int keyboard_release_all;
extern int consumer_releases;
extern std::string serial_output;
extern bool usb_mounted;
extern bool usb_suspended;
extern bool button_pressed;
extern int usb_wakeups;
}  // namespace firmware_test

inline uint32_t millis() { return firmware_test::clock_ms; }
inline void delay(uint32_t ms) { firmware_test::clock_ms += ms; }
inline constexpr int INPUT_PULLUP = 0x05;
inline constexpr int LOW = 0;
inline constexpr int HIGH = 1;
inline void pinMode(int, int) {}
inline int digitalRead(int) { return firmware_test::button_pressed ? LOW : HIGH; }

template <class T, class L, class H>
typename std::common_type<T, L, H>::type constrain(T value, L low, H high) {
  using V = typename std::common_type<T, L, H>::type;
  const V v = value;
  const V lo = low;
  const V hi = high;
  return v < lo ? lo : (v > hi ? hi : v);
}

template <class T, class U>
typename std::common_type<T, U>::type max(T a, U b) {
  return a < b ? b : a;
}

template <class T, class U>
typename std::common_type<T, U>::type min(T a, U b) {
  return b < a ? b : a;
}

inline long labs(long value) { return value < 0 ? -value : value; }

#define KEY_LEFT_CTRL 0x80
#define KEY_LEFT_SHIFT 0x81
#define KEY_LEFT_ALT 0x82
#define KEY_LEFT_GUI 0x83
#define KEY_RETURN 0xB0
#define KEY_ESC 0xB1
#define KEY_BACKSPACE 0xB2
#define KEY_TAB 0xB3
#define KEY_UP_ARROW 0xDA
#define KEY_DOWN_ARROW 0xD9
#define KEY_LEFT_ARROW 0xD8
#define KEY_RIGHT_ARROW 0xD7
#define HID_USAGE_CONSUMER_EJECT 0x00B8
#define MOUSE_LEFT 0x01

class String {
 public:
  String() = default;
  String(const char *value) : value_(value ? value : "") {}
  String(const std::string &value) : value_(value) {}
  String(char value) : value_(1, value) {}
  String(int value) : value_(std::to_string(value)) {}
  String(unsigned int value) : value_(std::to_string(value)) {}
  String(long value) : value_(std::to_string(value)) {}
  String(unsigned long value) : value_(std::to_string(value)) {}

  int length() const { return static_cast<int>(value_.size()); }
  bool isEmpty() const { return value_.empty(); }
  const char *c_str() const { return value_.c_str(); }
  char operator[](int index) const { return value_[static_cast<std::size_t>(index)]; }
  int indexOf(char ch, int from = 0) const {
    const std::size_t found = value_.find(ch, static_cast<std::size_t>(from));
    return found == std::string::npos ? -1 : static_cast<int>(found);
  }
  String substring(int begin) const {
    if (begin < 0) return String();
    return String(value_.substr(static_cast<std::size_t>(begin)));
  }
  String substring(int begin, int end) const {
    if (begin < 0 || end < begin) return String();
    return String(value_.substr(static_cast<std::size_t>(begin),
                                static_cast<std::size_t>(end - begin)));
  }
  bool operator==(const String &other) const { return value_ == other.value_; }
  bool operator==(const char *other) const { return value_ == (other ? other : ""); }
  bool operator!=(const String &other) const { return value_ != other.value_; }
  bool startsWith(const char *prefix) const {
    return prefix && value_.rfind(prefix, 0) == 0;
  }
  String &operator+=(const String &other) {
    value_ += other.value_;
    return *this;
  }
  String &operator+=(const char *other) {
    if (other) value_ += other;
    return *this;
  }
  String &operator+=(char other) {
    value_ += other;
    return *this;
  }
  const std::string &str() const { return value_; }

 private:
  std::string value_;
};

inline String operator+(const String &a, const String &b) { return String(a.str() + b.str()); }
inline String operator+(const String &a, const char *b) {
  return String(a.str() + (b ? b : ""));
}
inline String operator+(const char *a, const String &b) {
  return String((a ? a : "") + b.str());
}
inline String operator+(const String &a, char b) { return String(a.str() + b); }

class SerialStub {
 public:
  void begin(unsigned long) {}
  void print(const String &value) { firmware_test::serial_output += value.str(); }
  void print(const char *value) { firmware_test::serial_output += value ? value : ""; }
  void println(const String &value) { firmware_test::serial_output += value.str() + "\n"; }
  void println(const char *value) { firmware_test::serial_output += std::string(value ? value : "") + "\n"; }
  void println() { firmware_test::serial_output += "\n"; }
};

class EspStub {
 public:
  uint32_t getFreeHeap() { return 200000; }
};

inline void log_e(const char *) {}

extern SerialStub Serial;
extern EspStub ESP;
