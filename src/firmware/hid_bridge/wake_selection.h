#pragma once

#include <atomic>
#include <cstddef>
#include <string>

namespace aifei::audio {

struct WakeModel {
  const char *id;
  const char *name;
};

inline constexpr WakeModel kWakeModels[] = {
    {"nihaoxiaozhi", "wn9_nihaoxiaozhi_tts"},
    {"sophia", "wn9_sophia_tts"},
    {"hiandy", "wn9_hiandy_tts2"},
    {"hijason", "wn9_hijason_tts2"},
    {"hijoy", "wn9_hijoy_tts"},
    {"hitelly", "wn9_hitelly_tts"},
    {"hijolly", "wn9_hijolly_tts2"},
    {"xiaoyutongxue", "wn9_xiaoyutongxue_tts2"},
    {"haixiaoou", "wn9_hai1xiao3ou1_tts3"},
    {"haixiaoxiang", "wn9_hai1xiao3xiang4_tts3"},
    {"haixiaowu", "wn9_haixiaowu_tts"},
    {"hixiaoxing", "wn9_hixiaoxing_tts"},
    {"himiaomiao", "wn9_himiaomiao_tts"},
};
inline constexpr int kWakeModelCount = sizeof(kWakeModels) / sizeof(kWakeModels[0]);
static_assert(kWakeModelCount <= 32, "WakeSelection bitmask holds at most 32 models");

inline int wakeIndex(const std::string &id) {
  for (int i = 0; i < kWakeModelCount; ++i) {
    if (id == kWakeModels[i].id) return i;
  }
  return -1;
}

enum class WakeChange { kOk, kUnavailable, kLoadFailed, kSaveFailed };

class WakeSelection {
 public:
  void add(int index) { available_.fetch_or(1U << index); }

  bool available(int index) const {
    return index >= 0 && index < kWakeModelCount && (available_.load() & (1U << index));
  }

  int active() const { return active_.load(); }

  template <typename Load, typename Activate>
  void start(int stored, Load load, Activate activate) {
    if (available(stored) && load(stored)) {
      activate(stored);
      active_.store(stored);
      return;
    }
    for (int i = 0; i < kWakeModelCount; ++i) {
      if (i == stored || !available(i) || !load(i)) continue;
      activate(i);
      active_.store(i);
      return;
    }
  }

  template <typename Load, typename Save, typename Activate>
  WakeChange change(int index, Load load, Save save, Activate activate) {
    if (!available(index)) return WakeChange::kUnavailable;
    if (index == active()) return WakeChange::kOk;
    if (!load(index)) return WakeChange::kLoadFailed;
    if (!save(index)) return WakeChange::kSaveFailed;
    activate(index);
    active_.store(index);
    return WakeChange::kOk;
  }

  std::string list() const {
    const int selected = active();
    std::string json = "{\"active\":";
    json += selected < 0 ? "null" : quoted(kWakeModels[selected].id);
    json += ",\"words\":[";
    bool first = true;
    for (int i = 0; i < kWakeModelCount; ++i) {
      if (!available(i)) continue;
      if (!first) json += ',';
      json += quoted(kWakeModels[i].id);
      first = false;
    }
    return json + "]}";
  }

 private:
  static std::string quoted(const char *id) { return std::string("\"") + id + "\""; }
  std::atomic<unsigned> available_{0};
  std::atomic<int> active_{-1};
};

}  // namespace aifei::audio
