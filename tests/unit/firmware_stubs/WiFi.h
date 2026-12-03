#pragma once

#include <memory>
#include <string>
#include <vector>

#include "Arduino.h"

#define WL_CONNECTED 3
#define WIFI_STA 1

struct TestClientState {
  std::string input;
  std::size_t pos = 0;
  std::string output;
  bool open = true;
  uint32_t close_at_ms = 0;
};

class IPAddress {
 public:
  String toString() const { return String("192.168.1.50"); }
};

class WiFiClient {
 public:
  WiFiClient() = default;
  explicit WiFiClient(std::shared_ptr<TestClientState> state) : state_(std::move(state)) {}

  int available() {
    // Buffered bytes stay readable after the peer closes, like the real client.
    if (!state_ || !state_->open) return 0;
    return static_cast<int>(state_->input.size() - state_->pos);
  }
  int read() {
    if (available() <= 0) return -1;
    return static_cast<unsigned char>(state_->input[state_->pos++]);
  }
  bool connected() const {
    if (!state_ || !state_->open) return false;
    if (state_->close_at_ms && firmware_test::clock_ms >= state_->close_at_ms) return false;
    return true;
  }
  void stop() {
    if (state_) state_->open = false;
  }
  void setNoDelay(bool) {}
  explicit operator bool() const { return static_cast<bool>(state_); }

  std::size_t println(const String &value) { return writeLine(value.str()); }
  std::size_t println(const char *value) { return writeLine(value ? value : ""); }
  std::size_t print(const String &value) {
    if (state_) state_->output += value.str();
    return value.str().size();
  }

  std::string testOutput() const { return state_ ? state_->output : std::string(); }
  std::size_t testPending() const {
    if (!state_ || !state_->open) return 0;
    return state_->input.size() - state_->pos;
  }

 private:
  std::size_t writeLine(const std::string &value) {
    if (state_) state_->output += value + "\n";
    return value.size() + 1;
  }

  std::shared_ptr<TestClientState> state_;
};

// Queues one connection whose bytes are consumed by the sketch loop.
void testConnect(const std::string &input, uint32_t close_at_ms = 0);

namespace firmware_test {
extern std::vector<std::shared_ptr<TestClientState>> clients;
}  // namespace firmware_test

class WiFiServer {
 public:
  explicit WiFiServer(int) {}
  void begin() {}
  void setNoDelay(bool) {}
  WiFiClient available();
  WiFiClient accept() { return available(); }
};

class WiFiStub {
 public:
  void mode(int) {}
  void setAutoReconnect(bool) {}
  void begin(const char *, const char *) {}
  int status() { return WL_CONNECTED; }
  IPAddress localIP() { return IPAddress(); }
  void reconnect() {}
  int RSSI() { return -42; }
};

extern WiFiStub WiFi;
