#pragma once

#include <map>
#include <string>

#include "Arduino.h"

struct Preferences {
  bool begin(const char *ns, bool) {
    ns_ = ns ? ns : "";
    return true;
  }
  bool isKey(const char *key) const {
    return key && store().count(ns_ + ":" + key) > 0;
  }
  bool clear() {
    if (fail_clear) return false;
    store().clear();
    phone = "";
    return true;
  }
  String getString(const char *key) const {
    if (!key) return String();
    auto it = store().find(ns_ + ":" + key);
    if (it != store().end()) return String(it->second);
    if (std::string(key) == "phone") return phone;
    return String();
  }
  size_t putString(const char *key, const String &value) {
    if (!key) return 0;
    store()[ns_ + ":" + key] = value.str();
    if (std::string(key) == "phone") phone = value;
    return static_cast<size_t>(value.length());
  }
  bool remove(const char *key) {
    if (!key) return false;
    const bool erased = store().erase(ns_ + ":" + key) > 0;
    if (std::string(key) == "phone") {
      phone = "";
      return true;
    }
    return erased;
  }
  static inline String phone;
  static inline bool fail_clear = false;
  static std::map<std::string, std::string> &store() {
    static std::map<std::string, std::string> s;
    return s;
  }
  static void clearAll() {
    store().clear();
    phone = String();
    fail_clear = false;
  }

 private:
  std::string ns_;
};
