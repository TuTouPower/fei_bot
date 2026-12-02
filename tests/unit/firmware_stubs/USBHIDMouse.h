#pragma once

#include <cstdint>
#include <string>
#include <utility>
#include <vector>

extern std::vector<std::pair<int, int>> test_mouse_moves;
extern std::vector<std::string> test_mouse_events;
extern uint32_t test_move_overhead_ms;

class USBHIDMouse {
 public:
  void begin() {}
  void move(int dx, int dy, int = 0, int = 0) {
    if (dx || dy) test_mouse_moves.push_back({dx, dy});
    firmware_test::clock_ms += test_move_overhead_ms;
  }
  void press(uint8_t button) {
    test_mouse_events.push_back("press:" + std::to_string(button));
  }
  void release(uint8_t button) {
    test_mouse_events.push_back("release:" + std::to_string(button));
  }
};
