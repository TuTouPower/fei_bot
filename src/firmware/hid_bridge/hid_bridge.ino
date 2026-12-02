// AI Fei HID bridge: ESP32-S3 USB HID mouse/keyboard for Android, with a Wi-Fi TCP command channel for the Mac.
//
// The board is the hands; the Mac is the brain. It executes numbered commands, reports status once per
// second, and releases all inputs when the link drops. Build with ESP32 Arduino core 3.3.x.

#include <Arduino.h>
#include <WiFi.h>
#include <ESPmDNS.h>
#include <esp_task_wdt.h>
#include <USB.h>
#include <USBHIDKeyboard.h>
#include <USBHIDMouse.h>
#include <USBHIDConsumerControl.h>
#include <tusb.h>
#include "abs_mouse.h"

#if __has_include("secrets.h")
#include "secrets.h"
#else
#error "Copy secrets.example.h to secrets.h and fill in the Wi-Fi credentials and token."
#endif

#ifndef USE_ABS_MOUSE
#define USE_ABS_MOUSE 1
#endif

#if USE_ABS_MOUSE
AbsMouse mouse;
#else
USBHIDMouse mouse;
#endif

USBHIDKeyboard keyboard;
USBHIDConsumerControl consumer;

static const int STEP = 10;
static const int STEP_MS = 8;
static const int HOME_REPORTS = 25;
static const uint32_t WATCHDOG_MS = 8000;
static const uint32_t TYPE_BUDGET_MS = 4000;
static const uint32_t AUTH_TIMEOUT_MS = 3000;
static const size_t MAX_LINE_BYTES = 512;
static const uint16_t AC_HOME = 0x0223;
static const uint16_t AC_BACK = 0x0224;

WiFiServer server(HID_PORT);
WiFiClient client;
WiFiClient candidate;
String inputLine;
String helloLine;
uint32_t candidateStarted = 0;
uint32_t holdUntil = 0;
uint32_t lastStatus = 0;
uint32_t lastWifiTry = 0;
bool authenticated = false;
bool releasePending = false;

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

void movePaced(long dx, long dy, int step = STEP) {
  step = constrain(step, 1, 40);
  while (dx || dy) {
    int sx = constrain(dx, -step, step);
    int sy = constrain(dy, -step, step);
    mouse.move(sx, sy);
    dx -= sx;
    dy -= sy;
    delay(STEP_MS);
  }
}

void releaseAll() {
  mouse.release(0xff);
  keyboard.releaseAll();
  consumer.release();
  holdUntil = 0;
}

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
    keyboard.press(c);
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
    if ((i % 16) == 0 && !usbReady()) {
      return "err typed " + String(typed) + " of " + String(total) + ": asleep";
    }
    keyboard.write((uint8_t)text[i]);
    typed++;
    esp_task_wdt_reset();
  }
  return "ok";
}

String statusJson() {
  String json = "{";
  json += "\"up\":" + String(millis());
  json += ",\"ip\":\"" + WiFi.localIP().toString() + "\"";
  json += ",\"rssi\":" + String(WiFi.RSSI());
  json += ",\"heap\":" + String(ESP.getFreeHeap());
  json += ",\"mode\":\"" + String(USE_ABS_MOUSE ? "abs" : "rel") + "\"";
  json += ",\"usb\":\"" + String(usbReady() ? "ok" : "asleep") + "\"";
  json += "}";
  return json;
}

String runCommand(const String &line) {
  int space = line.indexOf(' ');
  String command = space < 0 ? line : line.substring(0, space);
  String arg = space < 0 ? "" : line.substring(space + 1);
  long a = 0, b = 0, c = 0;
  sscanf(arg.c_str(), "%ld %ld %ld", &a, &b, &c);

  if (command == "ping") return "ok";
  if (command == "result") return recentReply(arg);
  if (command == "status") return "ok " + statusJson();
  if (command == "reset") {
    releaseAll();
    return "ok";
  }
  if (!usbReady()) return "err phone usb asleep";

  if (command == "home") {
#if USE_ABS_MOUSE
    mouse.moveTo(0, 0);
#else
    for (int i = 0; i < HOME_REPORTS; i++) {
      mouse.move(-127, 0);
      delay(2);
    }
    for (int i = 0; i < HOME_REPORTS; i++) {
      mouse.move(0, -127);
      delay(2);
    }
#endif
    return "ok";
  }
#if USE_ABS_MOUSE
  if (command == "abs") {
    if (a < 0 || a > AbsMouse::FULL || b < 0 || b > AbsMouse::FULL) return "err usage: abs X Y";
    mouse.moveTo(a, b);
    delay(60);
    return "ok";
  }
  if (command == "tap") {
    if (a < 0 || a > AbsMouse::FULL || b < 0 || b > AbsMouse::FULL) return "err usage: tap X Y";
    mouse.moveTo(a, b);
    delay(60);
    mouse.press(MOUSE_LEFT);
    delay(40);
    mouse.release(MOUSE_LEFT);
    return "ok";
  }
  if (command == "hold") {
    long ms = 650;
    if (sscanf(arg.c_str(), "%ld %ld %ld", &a, &b, &ms) < 2) return "err usage: hold X Y [ms]";
    if (a < 0 || a > AbsMouse::FULL || b < 0 || b > AbsMouse::FULL) return "err usage: hold X Y [ms]";
    ms = constrain(ms, 100, 5000);
    mouse.moveTo(a, b);
    delay(60);
    mouse.press(MOUSE_LEFT);
    delay(ms);
    mouse.release(MOUSE_LEFT);
    return "ok";
  }
  if (command == "swipe") {
    if (a < 0 || a > AbsMouse::FULL || b < 0 || b > AbsMouse::FULL) return "err usage: swipe X1 Y1 X2 Y2 [duration]";
    long x2 = 0, y2 = 0, duration = 350;
    if (sscanf(arg.c_str(), "%*ld %*ld %ld %ld %ld", &x2, &y2, &duration) < 2) return "err usage: swipe X1 Y1 X2 Y2 [duration]";
    duration = constrain(duration, 100, 2000);
    mouse.moveTo(a, b);
    delay(60);
    mouse.press(MOUSE_LEFT);
    long distance = max(labs(x2 - a), labs(y2 - b));
    int step = max(AbsMouse::MIN_STEP, (int)(distance * STEP_MS / duration));
    mouse.glideTo(x2, y2, step, STEP_MS);
    mouse.release(MOUSE_LEFT);
    return "ok";
  }
#endif
  if (command == "move") {
    if (sscanf(arg.c_str(), "%ld %ld %ld", &a, &b, &c) < 2) return "err usage: move DX DY [step]";
#if USE_ABS_MOUSE
    mouse.move(constrain(a, -AbsMouse::MAX_MOVE, AbsMouse::MAX_MOVE),
               constrain(b, -AbsMouse::MAX_MOVE, AbsMouse::MAX_MOVE));
#else
    movePaced(a, b, c > 0 ? c : STEP);
#endif
    return "ok";
  }
  if (command == "flick") {
    if (sscanf(arg.c_str(), "%ld %ld %ld", &a, &b, &c) < 2) return "err usage: flick DX DY [step]";
#if USE_ABS_MOUSE
    mouse.press(MOUSE_LEFT);
    mouse.move(constrain(a, -AbsMouse::MAX_MOVE, AbsMouse::MAX_MOVE),
               constrain(b, -AbsMouse::MAX_MOVE, AbsMouse::MAX_MOVE));
    mouse.release(MOUSE_LEFT);
#else
    mouse.press(MOUSE_LEFT);
    movePaced(a, b, c > 0 ? c : 40);
    mouse.release(MOUSE_LEFT);
#endif
    return "ok";
  }
  if (command == "press") {
    mouse.press(MOUSE_LEFT);
    holdUntil = 0;
    return "ok";
  }
  if (command == "press_for") {
    if (a < 1 || a > 60000) return "err usage: press_for MS (1-60000)";
    mouse.press(MOUSE_LEFT);
    holdUntil = millis() + a;
    if (!holdUntil) holdUntil = 1;
    return "ok";
  }
  if (command == "release") {
    mouse.release(MOUSE_LEFT);
    holdUntil = 0;
    return "ok";
  }
  if (command == "click") {
    mouse.press(MOUSE_LEFT);
    delay(40);
    mouse.release(MOUSE_LEFT);
    return "ok";
  }
  if (command == "scroll") {
    if (sscanf(arg.c_str(), "%ld %ld", &a, &b) < 2) return "err usage: scroll V H";
    mouse.move(0, 0, constrain(a, -127, 127), constrain(b, -127, 127));
    return "ok";
  }
  if (command == "type") return typeText(arg);
  if (command == "key") return pressCombo(arg) ? "ok" : "err unknown key";
  if (command == "homescreen") {
    consumer.press(AC_HOME);
    delay(40);
    consumer.release();
    return "ok";
  }
  if (command == "back") {
    consumer.press(AC_BACK);
    delay(40);
    consumer.release();
    return "ok";
  }
  return "err unknown command";
}

void flushSessionRelease() {
  if (!releasePending) return;
  if (!tud_hid_n_ready(0)) {
    // USB 挂起时无法发出释报；请求主机唤醒，待总线恢复后由下一轮完成释放。
    if (tud_suspended()) tud_remote_wakeup();
    return;
  }
  releaseAll();
#if !USE_ABS_MOUSE
  // The relative library sends a release only when its local button state changes.
  mouse.move(0, 0);
#endif
  releasePending = !tud_hid_n_ready(0);
}

void disconnectClient() {
  client.stop();
  authenticated = false;
  inputLine = "";
  holdUntil = 0;
  releasePending = true;
  flushSessionRelease();
}

void discardCandidate() {
  candidate.stop();
  helloLine = "";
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
    if (ch == '\n') {
      helloLine.trim();
      const String expected = String("hello ") + HID_TOKEN;
      if (helloLine != expected) {
        candidate.println("err auth");
        discardCandidate();
        return;
      }

      // Only an authenticated peer may replace the current owner.
      if (authenticated) disconnectClient();
      if (releasePending) {
        candidate.println("err usb release pending");
        discardCandidate();
        return;
      }
      client = candidate;
      candidate = WiFiClient();
      helloLine = "";
      authenticated = true;
      client.println("ok hello");
      Serial.println("client authenticated");
      return;
    }

    if (helloLine.length() >= MAX_LINE_BYTES) {
      candidate.println("err auth");
      discardCandidate();
      return;
    }
    helloLine += static_cast<char>(ch);
  }
}

void processLine(String line) {
  line.trim();
  if (!line.length()) return;
  int space = line.indexOf(' ');
  String id = space < 0 ? line : line.substring(0, space);
  String rest = space < 0 ? "" : line.substring(space + 1);
  rest.trim();
  if (!id.length() || (id.toInt() == 0 && id != "0")) {
    client.println("err missing request id");
    return;
  }
  uint32_t started = millis();
  String reply = runCommand(rest);
  if (!rest.startsWith("result")) keepReply(id, reply);
  client.println(id + " " + reply);
  if (millis() - started > 1000) client.println("warn slow " + String(millis() - started));
}

void setup() {
  Serial.begin(115200);
  mouse.begin();
  keyboard.begin();
  consumer.begin();
  USB.productName("AI Fei HID");
  USB.begin();

  esp_task_wdt_config_t wdt = {.timeout_ms = WATCHDOG_MS, .idle_core_mask = 0, .trigger_panic = true};
  esp_task_wdt_reconfigure(&wdt);
  esp_task_wdt_add(NULL);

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
}

void loop() {
  esp_task_wdt_reset();
  flushSessionRelease();

  if (holdUntil && (int32_t)(millis() - holdUntil) >= 0) {
    mouse.release(MOUSE_LEFT);
    holdUntil = 0;
  }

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
    char ch = client.read();
    if (ch == '\n') {
      processLine(inputLine);
      inputLine = "";
    } else if (ch != '\r' && inputLine.length() < MAX_LINE_BYTES) {
      inputLine += ch;
    }
  }

  if (millis() - lastStatus >= 1000) {
    lastStatus = millis();
    client.println("status " + statusJson());
  }
}
