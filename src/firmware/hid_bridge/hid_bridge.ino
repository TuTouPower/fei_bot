// AI Fei bridge: ESP32-S3 HID and voice with optional Wi-Fi TCP debugging.
//
// The board is the hands; the Mac is the brain. It executes numbered commands, reports status once per
// second, and releases all inputs when the link drops. Build with ESP32 Arduino core 4.0.0.

#include <Arduino.h>
#ifndef ENABLE_WIFI_DEBUG
#define ENABLE_WIFI_DEBUG 1
#endif

#ifndef ENABLE_VOICE
#define ENABLE_VOICE 0
#endif

#if ENABLE_WIFI_DEBUG
#include <WiFi.h>
#include <ESPmDNS.h>
#endif
#ifndef DUAL_MODE
#define DUAL_MODE 0
#endif

#ifndef ENABLE_KEYBOARD
#define ENABLE_KEYBOARD (!DUAL_MODE)
#endif

#include <esp_task_wdt.h>
#include <USB.h>
#if ENABLE_KEYBOARD
#include <USBHIDKeyboard.h>
#endif
#include <USBHIDMouse.h>
#include <USBHIDConsumerControl.h>
#include <tusb.h>
#include "abs_mouse.h"
#include "protocol.h"

#ifndef USE_BLE_HID
#define USE_BLE_HID 0
#endif

#if USE_BLE_HID
#include "ble_hid.h"
#endif

#if DUAL_MODE
#include "dual_hid.h"
#include "gatt_control.h"
#endif

#include "routing.h"
#include "control_session.h"

#if ENABLE_VOICE
#include "voice_service.h"
static_assert(DUAL_MODE, "Voice requires the dual-mode BLE server");
static_assert(ARDUINO_RUNNING_CORE == 1, "HID loop must use core 1");
#endif

#if __has_include("secrets.h")
#include "secrets.h"
#elif ENABLE_WIFI_DEBUG
#error "Wi-Fi debugging requires secrets.h"
#endif

#ifndef HID_TOKEN
#define HID_TOKEN ""
#endif

#ifndef USE_ABS_MOUSE
#define USE_ABS_MOUSE (!USE_BLE_HID)
#endif

// DUAL_MODE builds both transports in one firmware; the legacy flags keep the
// compile-time single-mode builds available for the Mac debug path and tests.
#define USB_ABS_ENABLED (DUAL_MODE || (USE_ABS_MOUSE && !USE_BLE_HID))
#define BLE_REL_ENABLED (DUAL_MODE || USE_BLE_HID)

static_assert(!USE_BLE_HID || !USE_ABS_MOUSE, "BLE HID supports a relative mouse");

#if DUAL_MODE
static BleHid bleHid;
static BleGattControl gatt;
static uint32_t controlLink = 0;
static bool bleAbsEnabled = ENABLE_BLE_TOUCH != 0;
static aifei::ActivePath lastActivePath = aifei::ActivePath::kUsbAbs;
#if ENABLE_VOICE
static VoiceService voice(bleHid);
static bool voiceReady = false;
struct PendingWakeReply {
  String id;
  uint16_t handle = 0;
  uint32_t link = 0;
  uint32_t session = 0;
};
static PendingWakeReply wakeReply;
#endif
static DualMouse mouse(bleHid);
#if ENABLE_KEYBOARD
static DualKeyboard keyboard(bleHid);
#endif
static DualConsumer consumer(bleHid);
#elif BLE_REL_ENABLED
static BleHid bleHid;
static BleMouse mouse(bleHid);
#if ENABLE_KEYBOARD
static BleKeyboard keyboard(bleHid);
#endif
static BleConsumer consumer(bleHid);
#else
#if USB_ABS_ENABLED
AbsMouse mouse;
#else
USBHIDMouse mouse;
#endif
#if ENABLE_KEYBOARD
USBHIDKeyboard keyboard;
#endif
USBHIDConsumerControl consumer;
#endif

static const int STEP = 10;
static const int STEP_MS = 8;
static const uint32_t REL_MOVE_BUDGET_MS = 1500;
static const long SWIPE_REPORT_FLOOR_MS = 2;
static const long BLE_SWIPE_REPORT_FLOOR_MS = 12;
static const int HOME_REPORTS = 25;
static const uint32_t WATCHDOG_MS = 8000;
static const uint32_t TYPE_BUDGET_MS = 4000;
static const uint32_t AUTH_TIMEOUT_MS = 3000;
static const uint16_t AC_HOME = 0x0223;
static const uint16_t AC_BACK = 0x0224;

#if ENABLE_WIFI_DEBUG
WiFiServer server(HID_PORT);
WiFiClient client;
WiFiClient candidate;
aifei::LineAccumulator inputBuffer;
aifei::LineAccumulator candidateBuffer;
uint32_t candidateStarted = 0;
uint32_t lastWifiTry = 0;
bool authenticated = false;
#endif
uint32_t holdUntil = 0;
uint32_t lastStatus = 0;
bool releasePending = false;
#if DUAL_MODE
// Set while a BLE GATT command runs, so shared input helpers do not require a
// Wi-Fi TCP client to be connected.
static uint32_t gattCommandLink = 0;
struct GattCommandScope {
  explicit GattCommandScope(uint32_t link) { gattCommandLink = link; }
  ~GattCommandScope() { gattCommandLink = 0; }
};
#endif
#if BLE_REL_ENABLED
uint32_t lastBleRelease = 0;
#endif

struct RecentReply {
  String id;
  String reply;
};
static RecentReply recent[8];
static int recentNext = 0;

void keepReply(const String &id, const String &reply) {
  recent[recentNext] = {id, reply};
  recentNext = (recentNext + 1) % 8;
}

String recentReply(const String &id) {
  if (!id.length() || id.indexOf(' ') >= 0) return "err usage: result ID";
  for (int i = 1; i <= 8; i++) {
    const RecentReply &r = recent[(recentNext - i + 8) % 8];
    if (r.id == id) return "ok " + r.reply;
  }
  return "err unknown id";
}

bool usbReady() {
  if (tud_suspended()) {
    tud_remote_wakeup();
    for (int i = 0; i < 50 && tud_suspended(); i++) delay(10);
  }
  return tud_mounted() && !tud_suspended();
}

aifei::ActivePath activePath() {
#if DUAL_MODE
#if ENABLE_BLE_TOUCH
  const bool touchAvailable = bleAbsEnabled && bleHid.touchSubscribed();
#else
  const bool touchAvailable = false;
#endif
  return aifei::choosePath(usbReady(), bleHid.ready(), touchAvailable);
#else
  return USB_ABS_ENABLED ? aifei::ActivePath::kUsbAbs : aifei::ActivePath::kBleRel;
#endif
}

bool hidReady() {
#if DUAL_MODE
  return lastActivePath == aifei::ActivePath::kUsbAbs
      ? usbReady() : !releasePending && bleHid.ready();
#elif BLE_REL_ENABLED
  return !releasePending && bleHid.ready();
#else
  if (tud_suspended()) {
    tud_remote_wakeup();
    for (int i = 0; i < 50 && tud_suspended(); i++) delay(10);
  }
  return tud_mounted() && !tud_suspended();
#endif
}

bool controlConnected() {
#if DUAL_MODE
  if (gattCommandLink) return bleHid.ownerLink() == gattCommandLink;
#endif
#if ENABLE_WIFI_DEBUG
  return client.connected() && WiFi.status() == WL_CONNECTED;
#else
  return false;
#endif
}

#if DUAL_MODE
bool handleControlDuringGesture();
#endif

enum MoveResult { MOVE_OK, MOVE_ABORTED, MOVE_OVER_BUDGET };

long moveReports(long dx, long dy, int step) {
  return (max(labs(dx), labs(dy)) + step - 1) / step;
}

bool moveWithinBudget(long dx, long dy, int step) {
  return moveReports(dx, dy, step) * STEP_MS <= (long)REL_MOVE_BUDGET_MS;
}

MoveResult movePaced(long dx, long dy, int step = STEP) {
  step = constrain(step, (int)aifei::kStepMin, (int)aifei::kStepMax);
  if (!moveWithinBudget(dx, dy, step)) return MOVE_OVER_BUDGET;
  const uint32_t started = millis();
  while (dx || dy) {
    if (!controlConnected()) return MOVE_ABORTED;
#if DUAL_MODE
    if (activePath() != lastActivePath || handleControlDuringGesture()) return MOVE_ABORTED;
#endif
#if BLE_REL_ENABLED
    if (!hidReady()) return MOVE_ABORTED;
#endif
    if (millis() - started > REL_MOVE_BUDGET_MS) return MOVE_OVER_BUDGET;
    int sx = constrain(dx, -step, step);
    int sy = constrain(dy, -step, step);
    mouse.move(sx, sy);
    dx -= sx;
    dy -= sy;
    delay(STEP_MS);
  }
  return MOVE_OK;
}

void releaseAll() {
#if DUAL_MODE
  // Clear both backends: a path switch must never leave a button or media key held.
  mouse.clear();
#if ENABLE_KEYBOARD
  keyboard.clear();
#endif
  consumer.release();
  lastBleRelease = millis();
  releasePending = !bleHid.release();
#elif BLE_REL_ENABLED
  mouse.clear();
#if ENABLE_KEYBOARD
  keyboard.clear();
#endif
  lastBleRelease = millis();
  releasePending = !bleHid.release();
#else
  mouse.release(0xff);
#if ENABLE_KEYBOARD
  keyboard.releaseAll();
#endif
  consumer.release();
#endif
  holdUntil = 0;
}

#if DUAL_MODE
void refreshActivePath() {
  const aifei::ActivePath path = activePath();
  if (path == lastActivePath) return;
  releaseAll();
  lastActivePath = path;
  mouse.setPath(path);
#if ENABLE_KEYBOARD
  keyboard.setPath(path);
#endif
  consumer.setPath(path);
}

bool handleControlDuringGesture() {
  if (!gattCommandLink || !gatt.interruptQueued(gattCommandLink)) return false;
  bool interrupted = false;
  std::string frame;
  uint16_t handle = 0;
  uint32_t link = 0;
  // At most one queue's worth per poll so a writer cannot starve HID timing.
  for (std::size_t i = 0; i < BleGattControl::kQueueCapacity && gatt.takeFrame(&frame, &handle, &link); ++i) {
    if (link != gattCommandLink || !controlConnected()) continue;
    const aifei::GattFrameResult out = gatt.session().feed(frame, millis());
    const bool isCommand = out.kind == aifei::GattFrameResult::Kind::kCommand;
    const bool reset = isCommand && out.command.kind == aifei::Kind::kReset;
    if ((out.releaseRequired || reset) && !interrupted) {
      releaseAll();
      interrupted = true;
    }
    if (isCommand) {
      const String id(out.request_id.c_str());
      const String reply = reset ? "ok" : "err gesture busy";
      keepReply(id, reply);
      gatt.notifyReply((id + " " + reply).c_str(), handle);
    } else {
      gatt.notifyReply(out.reply, handle);
    }
  }
  return interrupted;
}
#endif

#if ENABLE_KEYBOARD
uint8_t keyCode(const String &k) {
  if (k == "enter") return KEY_RETURN;
  if (k == "esc") return KEY_ESC;
  if (k == "tab") return KEY_TAB;
  if (k == "backspace") return KEY_BACKSPACE;
  if (k == "space") return ' ';
  if (k == "up") return KEY_UP_ARROW;
  if (k == "down") return KEY_DOWN_ARROW;
  if (k == "left") return KEY_LEFT_ARROW;
  if (k == "right") return KEY_RIGHT_ARROW;
  if (k == "ctrl") return KEY_LEFT_CTRL;
  if (k == "alt") return KEY_LEFT_ALT;
  if (k == "shift") return KEY_LEFT_SHIFT;
  if (k == "meta" || k == "win" || k == "cmd") return KEY_LEFT_GUI;
  return k.length() == 1 ? k[0] : 0;
}

bool pressCombo(String combo) {
  if (combo == "eject") {
    consumer.press(HID_USAGE_CONSUMER_EJECT);
    delay(40);
    consumer.release();
    return true;
  }
  combo += '+';
  for (int i; (i = combo.indexOf('+')) >= 0; combo = combo.substring(i + 1)) {
    uint8_t c = keyCode(combo.substring(0, i));
    if (!c) {
      keyboard.releaseAll();
      return false;
    }
#if BLE_REL_ENABLED
    if (!keyboard.press(c)) {
      keyboard.releaseAll();
      return false;
    }
#else
    keyboard.press(c);
#endif
  }
  delay(30);
  keyboard.releaseAll();
  return true;
}

String typeText(const String &text) {
  const int total = text.length();
  uint32_t started = millis();
  int typed = 0;
  esp_task_wdt_reset();
  for (int i = 0; i < total; i++) {
    if (millis() - started > TYPE_BUDGET_MS) {
      return "err typed " + String(typed) + " of " + String(total) + ": budget";
    }
#if BLE_REL_ENABLED
    if (!hidReady() || !controlConnected()) {
      releaseAll();
      return "err typed " + String(typed) + " of " + String(total) + ": disconnected";
    }
    if (!keyboard.write((uint8_t)text[i])) {
      return "err typed " + String(typed) + " of " + String(total) +
             (bleHid.ready() ? ": unsupported byte" : ": phone ble unavailable");
    }
#else
    if ((i % 16) == 0 && !hidReady()) {
      return "err typed " + String(typed) + " of " + String(total) + ": asleep";
    }
    keyboard.write((uint8_t)text[i]);
#endif
    typed++;
    esp_task_wdt_reset();
  }
  return "ok";
}
#endif

String statusJson() {
  String json = "{";
  json += "\"up\":" + String(millis());
#if ENABLE_WIFI_DEBUG
  json += ",\"ip\":\"" + WiFi.localIP().toString() + "\"";
  json += ",\"rssi\":" + String(WiFi.RSSI());
#endif
  json += ",\"heap\":" + String(ESP.getFreeHeap());
#if DUAL_MODE
  json += ",\"mode\":\"" + String(aifei::pathName(lastActivePath)) + "\"";
  json += ",\"usb\":\"" + String(lastActivePath == aifei::ActivePath::kUsbAbs ? "ok" : "asleep") + "\"";
  json += ",\"ble\":\"" + String(bleHid.ready() ? "ok" : "unavailable") + "\"";
  json += ",\"ble_abs\":";
  json += ENABLE_BLE_TOUCH ? "true" : "false";
  json += ",\"path_guard\":true";
#else
  json += ",\"mode\":\"" + String(USE_ABS_MOUSE ? "abs" : "rel") + "\"";
#if BLE_REL_ENABLED
  json += ",\"ble\":\"" + String(hidReady() ? "ok" : "unavailable") + "\"";
#else
  json += ",\"usb\":\"" + String(hidReady() ? "ok" : "asleep") + "\"";
#endif
#endif
  json += ",\"keyboard\":";
  json += ENABLE_KEYBOARD ? "true" : "false";
  json += "}";
  return json;
}

#if USB_ABS_ENABLED
bool waitWhileControlling(uint32_t duration) {
#if DUAL_MODE
  const uint32_t start = millis();
  for (;;) {
    if (!controlConnected() || activePath() != lastActivePath || !hidReady() ||
        handleControlDuringGesture()) return false;
    const uint32_t elapsed = millis() - start;
    if (elapsed >= duration) return true;
    delay(std::min<uint32_t>(10, duration - elapsed));
  }
#else
  delay(duration);
  return true;
#endif
}

String gestureError() {
  return controlConnected() ? "err gesture interrupted" : "err disconnected";
}

void pressAtPosition() {
#if DUAL_MODE
  mouse.pressAtPosition();
#else
  mouse.press(MOUSE_LEFT);
#endif
}

void releaseAtPosition() {
#if DUAL_MODE
  mouse.releaseAtPosition();
#else
  mouse.release(MOUSE_LEFT);
#endif
}
#endif

String runInputCommand(const aifei::Command &command) {
  using aifei::Kind;
#if DUAL_MODE
  if (!aifei::commandAllowed(lastActivePath, command.kind)) return aifei::absolutePathError();
#endif
  const long a = command.values[0];
  const long b = command.values[1];
  const long c = command.values[2];
#if USB_ABS_ENABLED
#if DUAL_MODE
  const bool bleAbs = lastActivePath == aifei::ActivePath::kBleAbs;
#else
  constexpr bool bleAbs = false;
#endif
#endif

  switch (command.kind) {
    case Kind::kHome:
#if DUAL_MODE
      if (lastActivePath == aifei::ActivePath::kUsbAbs) {
        mouse.moveTo(0, 0);
      } else {
        for (int i = 0; i < HOME_REPORTS; i++) {
          mouse.move(-127, 0);
          delay(STEP_MS);
        }
        for (int i = 0; i < HOME_REPORTS; i++) {
          mouse.move(0, -127);
          delay(STEP_MS);
        }
        if (!bleHid.ready()) return "err phone ble unavailable";
      }
#elif USB_ABS_ENABLED
      mouse.moveTo(0, 0);
#else
      for (int i = 0; i < HOME_REPORTS; i++) {
        mouse.move(-127, 0);
        delay(STEP_MS);
      }
      for (int i = 0; i < HOME_REPORTS; i++) {
        mouse.move(0, -127);
        delay(STEP_MS);
      }
#endif
      return "ok";
#if USB_ABS_ENABLED
    case Kind::kAbs:
      mouse.moveTo(a, b);
      delay(60);
      return "ok";
    case Kind::kTap: {
      mouse.moveTo(a, b);
      if (!waitWhileControlling(bleAbs ? 0 : 60)) return gestureError();
      pressAtPosition();
      const bool connected = waitWhileControlling(40);
      releaseAtPosition();
      if (!connected || !hidReady()) return gestureError();
      return "ok";
    }
    case Kind::kHold: {
      const long ms = command.count == 3 ? c : 650;
      mouse.moveTo(a, b);
      if (!waitWhileControlling(bleAbs ? 0 : 60)) return gestureError();
      pressAtPosition();
      const bool connected = waitWhileControlling(ms);
      releaseAtPosition();
      if (!connected || !hidReady()) return gestureError();
      return "ok";
    }
    case Kind::kSwipe: {
      const long x2 = c;
      const long y2 = command.values[3];
      const long duration = command.count == 5 ? command.values[4] : 350;
      mouse.moveTo(a, b);
      if (!waitWhileControlling(bleAbs ? 0 : 60)) return gestureError();
      const uint32_t started = millis();
      pressAtPosition();
      const long distance = max(labs(x2 - a), labs(y2 - b));
      const long floorMs = bleAbs ? BLE_SWIPE_REPORT_FLOOR_MS : SWIPE_REPORT_FLOOR_MS;
      long reports = 1;
      if (distance > 0) {
        reports = min(moveReports(x2 - a, y2 - b, AbsMouse::MIN_STEP), AbsMouse::MAX_REPORTS);
        reports = min(reports, max(1L, duration / floorMs));
      }
      for (long i = 1; i <= reports; i++) {
        mouse.moveTo(a + (x2 - a) * i / reports, b + (y2 - b) * i / reports);
        const uint32_t target = started + (uint32_t)(duration * i / reports);
        const int32_t remaining = (int32_t)(target - millis());
        if (!waitWhileControlling(std::max<int32_t>(0, remaining))) {
          releaseAtPosition();
          return gestureError();
        }
      }
      releaseAtPosition();
      return hidReady() ? "ok" : gestureError();
    }
#endif
    case Kind::kMove:
#if DUAL_MODE
      if (lastActivePath == aifei::ActivePath::kUsbAbs) {
        mouse.move((int)a, (int)b);
      } else {
        const int step =
            constrain(command.count == 3 ? (int)c : STEP, (int)aifei::kStepMin, (int)aifei::kStepMax);
        if (!moveWithinBudget(a, b, step)) return "err move exceeds budget";
        const MoveResult result = movePaced(a, b, step);
        if (result == MOVE_ABORTED) {
          releaseAll();
          return "err disconnected";
        }
        if (result == MOVE_OVER_BUDGET) return "err move exceeds budget";
      }
#elif USB_ABS_ENABLED
      mouse.move((int)a, (int)b);
#else
      {
        const int step =
            constrain(command.count == 3 ? (int)c : STEP, (int)aifei::kStepMin, (int)aifei::kStepMax);
        if (!moveWithinBudget(a, b, step)) return "err move exceeds budget";
        const MoveResult result = movePaced(a, b, step);
        if (result == MOVE_ABORTED) {
          releaseAll();
          return "err disconnected";
        }
        if (result == MOVE_OVER_BUDGET) return "err move exceeds budget";
      }
#endif
      return "ok";
    case Kind::kFlick:
#if DUAL_MODE
      if (lastActivePath == aifei::ActivePath::kUsbAbs) {
        mouse.press(MOUSE_LEFT);
        mouse.move((int)a, (int)b);
        mouse.release(MOUSE_LEFT);
      } else {
        const int step =
            constrain(command.count == 3 ? (int)c : 40, (int)aifei::kStepMin, (int)aifei::kStepMax);
        if (!moveWithinBudget(a, b, step)) return "err flick exceeds budget";
        if (!controlConnected()) return "err disconnected";
        mouse.press(MOUSE_LEFT);
        const MoveResult result = movePaced(a, b, step);
        if (result != MOVE_OK) {
          releaseAll();
          return result == MOVE_ABORTED ? "err disconnected" : "err flick exceeds budget";
        }
        mouse.release(MOUSE_LEFT);
      }
#elif USB_ABS_ENABLED
      mouse.press(MOUSE_LEFT);
      mouse.move((int)a, (int)b);
      mouse.release(MOUSE_LEFT);
#else
      {
        const int step =
            constrain(command.count == 3 ? (int)c : 40, (int)aifei::kStepMin, (int)aifei::kStepMax);
        if (!moveWithinBudget(a, b, step)) return "err flick exceeds budget";
        if (!controlConnected()) return "err disconnected";
        mouse.press(MOUSE_LEFT);
        const MoveResult result = movePaced(a, b, step);
        if (result != MOVE_OK) {
          releaseAll();
          return result == MOVE_ABORTED ? "err disconnected" : "err flick exceeds budget";
        }
        mouse.release(MOUSE_LEFT);
      }
#endif
      return "ok";
    case Kind::kPress:
      mouse.press(MOUSE_LEFT);
      holdUntil = 0;
      return "ok";
    case Kind::kPressFor:
      mouse.press(MOUSE_LEFT);
      holdUntil = millis() + a;
      if (!holdUntil) holdUntil = 1;
      return "ok";
    case Kind::kRelease:
      mouse.release(MOUSE_LEFT);
      holdUntil = 0;
      return "ok";
    case Kind::kClick:
      mouse.press(MOUSE_LEFT);
      delay(40);
      mouse.release(MOUSE_LEFT);
      return "ok";
    case Kind::kScroll:
#if DUAL_MODE
      if (lastActivePath == aifei::ActivePath::kUsbAbs && b != 0) {
        return "err scroll horizontal unsupported in absolute mode";
      }
      mouse.move(0, 0, (int8_t)a, (int8_t)b);
#elif USB_ABS_ENABLED
      if (b != 0) return "err scroll horizontal unsupported in absolute mode";
      mouse.move(0, 0, (int8_t)a);
#else
      mouse.move(0, 0, (int8_t)a, (int8_t)b);
#endif
      return "ok";
    case Kind::kType:
#if ENABLE_KEYBOARD
      return typeText(String(command.text.c_str()));
#else
      return "err keyboard disabled";
#endif
    case Kind::kKey:
#if ENABLE_KEYBOARD
      return pressCombo(String(command.text.c_str())) ? "ok" : "err unknown key";
#else
      return "err keyboard disabled";
#endif
    case Kind::kHomescreen:
      consumer.press(AC_HOME);
      delay(40);
      consumer.release();
      return "ok";
    case Kind::kBack:
      consumer.press(AC_BACK);
      delay(40);
      consumer.release();
      return "ok";
    default:
      return "err unknown command";
  }
}

// Replies that do not depend on the transport are shared by the Wi-Fi and GATT
// channels, so `result` can replay any command across both.
String runCommonCommand(const aifei::Command &command) {
  using aifei::Kind;
  if (command.kind == Kind::kPing) return "ok";
  if (command.kind == Kind::kResult) return recentReply(String(command.text.c_str()));
  if (command.kind == Kind::kStatus) return "ok " + statusJson();
  if (command.kind == Kind::kBleMode) {
#if DUAL_MODE
    const bool enable = command.text == "abs";
    if (enable && !ENABLE_BLE_TOUCH) return "err ble abs unsupported";
    bleAbsEnabled = enable;
    refreshActivePath();
    return "ok";
#else
    return "err ble mode requires dual mode";
#endif
  }
#if !ENABLE_KEYBOARD
  if (command.kind == Kind::kType || command.kind == Kind::kKey) return "err keyboard disabled";
#endif
  return String();
}

String runCommand(const aifei::Command &command) {
  using aifei::Kind;
#if DUAL_MODE
  refreshActivePath();
#endif
  const String common = runCommonCommand(command);
  if (common.length()) return common;
  if (command.kind == Kind::kReset) {
    releaseAll();
#if DUAL_MODE
    // The reset is acknowledged on whichever path is active.
#elif BLE_REL_ENABLED
    if (releasePending) return "err phone ble release pending";
#endif
    return "ok";
  }
#if DUAL_MODE
  if (!hidReady()) return "err hid unavailable";
  return runInputCommand(command);
#elif BLE_REL_ENABLED
  if (!hidReady()) return "err phone ble unavailable";
  String reply = runInputCommand(command);
  if (!bleHid.ready()) {
    releaseAll();
    if (command.kind != Kind::kType || reply == "ok") return "err phone ble unavailable";
  }
  return reply;
#else
  if (!hidReady()) return "err phone usb asleep";
  return runInputCommand(command);
#endif
}

void flushSessionRelease() {
#if DUAL_MODE
  // The first neutral reports must be sent before ready() can become true.
  if (!bleHid.canRelease()) {
    releasePending = false;
    return;
  }
  if ((!bleHid.ready() || releasePending) && millis() - lastBleRelease >= 20) {
    lastBleRelease = millis();
    releasePending = !bleHid.release();
  }
#elif BLE_REL_ENABLED
  if (releasePending && millis() - lastBleRelease >= 20) releaseAll();
#else
  if (!releasePending) return;
  if (!tud_hid_n_ready(0)) {
    // USB 挂起时无法发出释报；请求主机唤醒，待总线恢复后由下一轮完成释放。
    if (tud_suspended()) tud_remote_wakeup();
    return;
  }
  releaseAll();
#if !USB_ABS_ENABLED
  // The relative library sends a release only when its local button state changes.
  mouse.move(0, 0);
#endif
  releasePending = !tud_hid_n_ready(0);
#endif
}

#if ENABLE_WIFI_DEBUG
void disconnectClient() {
  client.stop();
  authenticated = false;
  inputBuffer.reset();
  releasePending = true;
#if BLE_REL_ENABLED
  releaseAll();
#else
  flushSessionRelease();
#endif
}

void discardCandidate() {
  candidate.stop();
  candidateBuffer.reset();
}

void serviceCandidate() {
  if (!candidate.connected() || millis() - candidateStarted >= AUTH_TIMEOUT_MS) {
    discardCandidate();
  }

  WiFiClient incoming = server.accept();
  if (incoming) {
    if (candidate.connected()) {
      incoming.stop();
    } else {
      candidate = incoming;
      candidate.setNoDelay(true);
      candidateStarted = millis();
    }
  }

  while (candidate.available()) {
    int ch = candidate.read();
    if (ch < 0) return;
    const aifei::LineAccumulator::Status status = candidateBuffer.feed(static_cast<char>(ch));
    if (status == aifei::LineAccumulator::Status::kPending) continue;
    const std::string hello = candidateBuffer.line();
    candidateBuffer.reset();
    const std::string expected = std::string("hello ") + HID_TOKEN;
    if (status == aifei::LineAccumulator::Status::kOverflow || hello != expected) {
      candidate.println("err auth");
      discardCandidate();
      // 无活动会话时的防御性释放保持既有行为；有会话时不得改动旧输入状态。
      if (!authenticated) releaseAll();
      return;
    }

    // Only an authenticated peer may replace the current owner.
    if (authenticated) disconnectClient();
#if !BLE_REL_ENABLED
    if (releasePending) {
      candidate.println("err usb release pending");
      discardCandidate();
      return;
    }
#endif
    client = candidate;
    candidate = WiFiClient();
    inputBuffer.reset();
    authenticated = true;
    client.println("ok hello");
    Serial.println("client authenticated");
    return;
  }
}

void processLine(const std::string &line, bool overflow) {
  if (line.empty() && !overflow) return;
  if (overflow) {
    std::string id;
    std::string rest;
    if (aifei::splitRequest(line, &id, &rest)) {
      client.println(String(id.c_str()) + " err line too long");
    } else {
      client.println("err line too long");
    }
    return;
  }
  std::string id;
  std::string rest;
  if (!aifei::splitRequest(line, &id, &rest)) {
    client.println("err missing request id");
    return;
  }
  const aifei::Parsed parsed = aifei::parseCommand(rest);
  const String request_id(id.c_str());
  uint32_t started = millis();
  String reply = parsed.ok ? runCommand(parsed.command)
                           : "err " + String(parsed.error.c_str());
  if (rest.rfind("result", 0) != 0) keepReply(request_id, reply);
  client.println(request_id + " " + reply);
  if (millis() - started > 1000) client.println("warn slow " + String(millis() - started));
}

#endif

#if DUAL_MODE
// BLE GATT commands share the Wi-Fi command semantics but are validated by the
// GATT session state machine before they reach here.
String runGattCommand(const aifei::Command &command, const String &request_id, uint32_t link) {
  GattCommandScope scope(link);
  refreshActivePath();
  String reply;
  if (!command.expectedPath.empty() && command.expectedPath != aifei::pathName(lastActivePath)) {
    reply = "err pointer path changed";
  } else {
    reply = runCommonCommand(command);
  }
#if ENABLE_VOICE
  if (command.kind == aifei::Kind::kWakeList) {
    reply = voiceReady && voice.initialized() ? "ok " + String(voice.selection().list().c_str())
                                               : "err voice unavailable";
  }
#endif
  if (!reply.length()) {
    if (command.kind == aifei::Kind::kReset) {
      releaseAll();
      reply = "ok";
    } else if (!hidReady()) {
      reply = "err hid unavailable";
    } else {
      // runInputCommand rejects absolute jumps on the relative path.
      reply = runInputCommand(command);
    }
  }
  if (command.kind != aifei::Kind::kResult) keepReply(request_id, reply);
  return reply;
}

#if ENABLE_VOICE
String requestWakeChange(const aifei::Command &command, const String &id, uint16_t handle,
                         uint32_t link) {
  if (!voiceReady || !voice.initialized()) return "err voice unavailable";
  const int index = aifei::audio::wakeIndex(command.text);
  if (!voice.selection().available(index)) return "err unknown wake word";
  if (wakeReply.id.length()) return "err wake switch busy";
  wakeReply = {id, handle, link, gatt.session().epoch()};
  voice.request(index);
  return String();
}

void replyToWakeChange(uint32_t link) {
  const int result = voice.takeResult();
  if (result < 0) return;

  if (wakeReply.link == link && wakeReply.session == gatt.session().epoch() &&
      gatt.session().authenticated()) {
    using aifei::audio::WakeChange;
    String reply;
    switch (static_cast<WakeChange>(result)) {
      case WakeChange::kOk: reply = "ok"; break;
      case WakeChange::kUnavailable: reply = "err unknown wake word"; break;
      case WakeChange::kLoadFailed: reply = "err wake model load failed"; break;
      case WakeChange::kSaveFailed: reply = "err wake choice save failed"; break;
    }
    keepReply(wakeReply.id, reply);
    const String frame = wakeReply.id + " " + reply;
    gatt.notifyReply(frame.c_str(), wakeReply.handle);
  }
  wakeReply = {};
}
#endif
#endif

#if USB_ABS_ENABLED
static_assert(aifei::kAxisMax == AbsMouse::FULL, "protocol axis range must match AbsMouse::FULL");
static_assert(aifei::kRelativeMax == AbsMouse::MAX_MOVE,
              "protocol relative range must match AbsMouse::MAX_MOVE");
#endif

void setup() {
  Serial.begin(115200);
#if DUAL_MODE
  if (!bleHid.begin([](BLEServer server) {
        if (!gatt.begin(server, HID_TOKEN, [](const BLEConnInfo &peer) {
              return bleHid.ownerLink(peer);
            })) log_e("BLE GATT control init failed");
#if ENABLE_VOICE
        voiceReady = voice.begin(server);
#endif
      })) log_e("BLE HID initialization failed");
  mouse.begin();
#if ENABLE_KEYBOARD
  keyboard.begin();
#endif
  consumer.begin();
  USB.productName("AI Fei HID");
  USB.begin();
#elif BLE_REL_ENABLED
  if (!bleHid.begin()) log_e("BLE HID initialization failed");
#else
  mouse.begin();
#if ENABLE_KEYBOARD
  keyboard.begin();
#endif
  consumer.begin();
  USB.productName("AI Fei HID");
  USB.begin();
#endif

  esp_task_wdt_config_t wdt = {.timeout_ms = WATCHDOG_MS, .idle_core_mask = 0, .trigger_panic = true};
  esp_task_wdt_reconfigure(&wdt);
  esp_task_wdt_add(NULL);

#if ENABLE_VOICE
  if (!voiceReady || !voice.start()) {
    voiceReady = false;
    log_e("Voice service initialization failed");
  }
#endif
#if ENABLE_WIFI_DEBUG
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  uint32_t started = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - started < 20000) {
    delay(250);
    esp_task_wdt_reset();
    Serial.print('.');
  }
  Serial.println();
  if (WiFi.status() == WL_CONNECTED) {
    Serial.println("Wi-Fi " + WiFi.localIP().toString());
    if (MDNS.begin("aifei-hid")) MDNS.addService("aifei-hid", "tcp", HID_PORT);
  } else {
    Serial.println("Wi-Fi not connected; will retry");
  }
  server.begin();
  server.setNoDelay(true);
#endif
}

void loop() {
  esp_task_wdt_reset();
#if DUAL_MODE
  bleHid.service();
  const uint32_t link = bleHid.ownerLink();
  if (controlLink != link) {
    if (controlLink) releaseAll();
    gatt.onDisconnect();
    controlLink = link;
  }
  if (gatt.session().timedOut(millis())) gatt.onDisconnect();
  if (gatt.session().consumeRelease()) releaseAll();

  refreshActivePath();
  flushSessionRelease();

#if ENABLE_VOICE
  replyToWakeChange(link);
#endif
  std::string frame;
  uint16_t handle = 0;
  uint32_t frameLink = 0;
  while (gatt.takeFrame(&frame, &handle, &frameLink)) {
    if (!link || frameLink != link || link != bleHid.ownerLink()) continue;
    const aifei::GattFrameResult out = gatt.session().feed(frame, millis());
    if (out.releaseRequired) releaseAll();
    if (out.kind != aifei::GattFrameResult::Kind::kCommand) {
      if (link == bleHid.ownerLink()) gatt.notifyReply(out.reply, handle);
      continue;
    }
    const String id(out.request_id.c_str());
    String reply;
#if ENABLE_VOICE
    if (out.command.kind == aifei::Kind::kWakeSet) {
      reply = requestWakeChange(out.command, id, handle, link);
      if (!reply.length()) continue;
      keepReply(id, reply);
    } else
#endif
    {
      reply = runGattCommand(out.command, id, link);
    }
    if (link == bleHid.ownerLink()) {
      const String numbered = id + " " + reply;
      gatt.notifyReply(numbered.c_str(), handle);
    } else {
      releaseAll();
      break;
    }
  }
#elif BLE_REL_ENABLED
  bleHid.service();
  if (!bleHid.ready() && !releasePending) releaseAll();
#endif
#if !DUAL_MODE
  flushSessionRelease();
#endif

  if (holdUntil && (int32_t)(millis() - holdUntil) >= 0) {
    mouse.release(MOUSE_LEFT);
    holdUntil = 0;
  }

#if DUAL_MODE
  if (link && millis() - lastStatus >= 1000) {
    lastStatus = millis();
    const String json = statusJson();
    gatt.notifyStatus(json.c_str());
  }
#endif

#if ENABLE_WIFI_DEBUG
  if (WiFi.status() != WL_CONNECTED) {
    if (authenticated) disconnectClient();
    discardCandidate();
    if (millis() - lastWifiTry > 5000) {
      lastWifiTry = millis();
      WiFi.reconnect();
    }
    delay(50);
    return;
  }

  if (authenticated && !client.connected()) disconnectClient();
  serviceCandidate();
  if (!authenticated) {
    delay(20);
    return;
  }

  while (client.available()) {
    const aifei::LineAccumulator::Status status = inputBuffer.feed(client.read());
    if (status == aifei::LineAccumulator::Status::kPending) continue;
    processLine(inputBuffer.line(), status == aifei::LineAccumulator::Status::kOverflow);
    inputBuffer.reset();
  }

  static uint32_t lastTcpStatus = 0;
  if (millis() - lastTcpStatus >= 1000) {
    lastTcpStatus = millis();
    client.println("status " + statusJson());
  }
#else
  delay(1);
#endif
}
