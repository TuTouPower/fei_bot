#include <array>
#include <cassert>
#include <vector>

#include "control_session.h"
#include "pairing_window.h"
#include "voice_session.h"
#include "wake_selection.h"

using namespace aifei::audio;

int main() {
  aifei::GattControlSession unprovisioned("");
  assert(unprovisioned.feed("hello ", 0).reply == "err auth");
  aifei::GattControlSession control("probe");
  assert(control.feed("1 wake_list", 0).reply == "err auth");
  assert(control.feed("hello probe", 1).reply == "ok hello");
  assert(control.feed("2 wake_list", 2).command.kind == aifei::Kind::kWakeList);
  assert(control.feed("3 wake_set hiandy", 3).command.text == "hiandy");
  assert(control.feed("4 wake_set id extra", 4).kind ==
         aifei::GattFrameResult::Kind::kRejected);

  WakeSelection selection;
  selection.add(0);
  selection.add(2);
  int stored = 2;
  int activated = -1;
  bool loadOk = true;
  bool saveOk = true;
  auto load = [&](int) { return loadOk; };
  auto save = [&](int index) {
    if (!saveOk) return false;
    stored = index;
    return true;
  };
  auto activate = [&](int index) { activated = index; };
  selection.start(stored, load, activate);
  assert(selection.active() == 2 && activated == 2);
  assert(selection.list() == R"({"active":"hiandy","words":["nihaoxiaozhi","hiandy"]})");
  assert(selection.change(1, load, save, activate) == WakeChange::kUnavailable);
  loadOk = false;
  assert(selection.change(0, load, save, activate) == WakeChange::kLoadFailed);
  loadOk = true;
  saveOk = false;
  assert(selection.change(0, load, save, activate) == WakeChange::kSaveFailed);
  assert(selection.active() == 2 && activated == 2 && stored == 2);
  saveOk = true;
  assert(selection.change(0, load, save, activate) == WakeChange::kOk);
  assert(selection.active() == 0 && activated == 0 && stored == 0);
  WakeSelection rebooted;
  rebooted.add(0);
  rebooted.add(2);
  rebooted.start(stored, load, activate);
  assert(rebooted.active() == 0);

  WakeSelection full;
  for (int i = 0; i < kWakeModelCount; ++i) full.add(i);
  full.start(0, load, activate);
  assert(wakeIndex("hilexin") == -1 && wakeIndex("xiaoaitongxue") == -1);
  assert(wakeIndex("sophia") >= 0 && wakeIndex("himiaomiao") == kWakeModelCount - 1);
  assert(full.change(wakeIndex("himiaomiao"), load, save, activate) == WakeChange::kOk);
  assert(full.list().size() + 16 <= aifei::kGattMaxFrameBytes);

  VoiceSession voice;
  std::vector<std::vector<uint8_t>> packets;
  auto send = [&](const uint8_t *data, size_t length) {
    packets.emplace_back(data, data + length);
    return true;
  };
  voice.mute(true, 100, send);
  voice.trigger(102, send);
  assert(packets.empty());
  voice.trigger(100 + Vad::kMuteAutoMs, send);
  assert(packets.size() == 1 && packets[0][3] == AudioFlags::kStart);

  std::array<int16_t, kSamplesPerFrame> speech;
  speech.fill(1000);
  voice.feed(speech.data(), 200 + Vad::kMuteAutoMs, send);
  voice.feed(speech.data(), 210 + Vad::kMuteAutoMs, send);
  assert(packets.size() == 2 && packets[1][3] == AudioFlags::kData && packets[1][4] == 1);
  const auto &packet = packets[1];
  AdpcmEncoder encoder;
  const int16_t pair[] = {11, -19};
  uint8_t encoded[5];
  assert(encoder.encode(pair, 2, encoded, sizeof(encoded)) == sizeof(encoded));
  assert(encoded[4] == 0x7f);
  AdpcmDecoder decoder;
  std::array<int16_t, kAdpcmBlockSamples> decoded{};
  assert(decoder.decode(packet.data() + 8, packet.size() - 8, decoded.data(), decoded.size())
         == kAdpcmBlockSamples);
  assert(decoded.back() >= 990 && decoded.back() <= 1010);

  std::array<int16_t, kSamplesPerFrame> silence{};
  voice.feed(silence.data(), 220 + Vad::kMuteAutoMs, send);
  voice.feed(silence.data(), 570 + Vad::kMuteAutoMs, send);
  assert(packets.back()[3] == AudioFlags::kEnd);
  assert(!voice.recording());

  voice.mute(true, 16000, send);
  voice.mute(false, 16001, send);
  voice.trigger(16002, send);
  assert(voice.recording() && packets.back()[3] == AudioFlags::kStart);
  voice.abort();
  const auto count = packets.size();
  voice.feed(speech.data(), 16010, send);
  assert(!voice.recording() && packets.size() == count);
  voice.trigger(16020, send);
  assert(packets.back()[4] == 0);
  voice.feed(silence.data(), 16100, send);
  voice.feed(silence.data(), 16500, send);
  assert(voice.recording());
  voice.feed(silence.data(), 17520, send);
  assert(!voice.recording() && packets.back()[3] == AudioFlags::kEnd);

  voice.trigger(18000, send);
  assert(voice.recording() && packets.back()[3] == AudioFlags::kStart);
  const auto beforeMute = packets.size();
  voice.mute(true, 18050, send);
  assert(!voice.recording() && packets.size() == beforeMute + 1 &&
         packets.back()[3] == AudioFlags::kEnd);
  voice.mute(false, 18060, send);

  // t042: 免唤醒续听触发（更长等待窗 kFollowUpWaitMs=6000ms，无声超时安全结束，开口即正常收音）
  const auto beforeFollowUp = packets.size();
  voice.triggerFollowUp(20000, send);
  assert(voice.recording() && packets.size() == beforeFollowUp + 1 &&
         packets.back()[3] == AudioFlags::kStart);
  voice.feed(silence.data(), 22000, send);  // 超过常规 1500ms 仍应保持等待续听
  assert(voice.recording());
  voice.feed(silence.data(), 26000, send);  // 达到 6000ms 无人开口安全结束发 kEnd
  assert(!voice.recording() && packets.back()[3] == AudioFlags::kEnd);

  voice.triggerFollowUp(30000, send);
  assert(voice.recording());
  voice.feed(speech.data(), 32500, send);   // 2.5s 后用户回答，正常采音编码
  voice.feed(speech.data(), 32520, send);
  assert(voice.recording() && packets.back()[3] == AudioFlags::kData);
  voice.feed(silence.data(), 32540, send);
  voice.feed(silence.data(), 32900, send);
  assert(!voice.recording() && packets.back()[3] == AudioFlags::kEnd);

  // 续听结束后，常规 trigger() 须恢复默认 1500ms 开口等待窗
  voice.trigger(40000, send);
  assert(voice.recording());
  voice.feed(silence.data(), 41600, send);
  assert(!voice.recording() && packets.back()[3] == AudioFlags::kEnd);

  // 实体按键正常按住说话（触发语音采集并有语音输入）即使超过 8 秒也不触发解除绑定
  aifei::PairingResetButton pttReset;
  assert(!pttReset.poll(true, false, false, 50000));
  assert(!pttReset.poll(true, false, false, 50020));
  assert(pttReset.justPressed());
  voice.trigger(50020, send);
  assert(voice.recording() && !voice.heardSpeech());
  voice.feed(speech.data(), 50100, send);
  assert(voice.heardSpeech());
  assert(!pttReset.poll(true, voice.recording(), voice.heardSpeech(), 58020));
  voice.stop(send);
  assert(!voice.recording() && !voice.heardSpeech());
  assert(!pttReset.poll(true, voice.recording(), voice.heardSpeech(), 58500));
  assert(!pttReset.poll(false, voice.recording(), voice.heardSpeech(), 58600));
  assert(!pttReset.poll(false, voice.recording(), voice.heardSpeech(), 58620));

  // 说话结束后无须再次 trigger（模拟断连/静音态）直接按住满 8 秒，必须能成功解绑
  assert(!pttReset.poll(true, voice.recording(), voice.heardSpeech(), 60000));
  assert(!pttReset.poll(true, voice.recording(), voice.heardSpeech(), 60020));
  assert(pttReset.justPressed());
  assert(!pttReset.poll(true, voice.recording(), voice.heardSpeech(), 68019));
  assert(pttReset.poll(true, voice.recording(), voice.heardSpeech(), 68020));
}
