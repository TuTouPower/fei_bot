#pragma once

#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <type_traits>
#include <utility>
#include <vector>

class String {
public:
    String() = default;
    String(const char* value) : value_(value) {}
    explicit String(std::string value) : value_(std::move(value)) {}
    template <typename T, std::enable_if_t<std::is_integral_v<T>, int> = 0>
    explicit String(T value) : value_(std::to_string(value)) {}
    size_t length() const { return value_.size(); }
    bool isEmpty() const { return value_.empty(); }
    const char* c_str() const { return value_.c_str(); }
    char operator[](size_t index) const { return value_[index]; }
    int indexOf(char ch) const {
        const auto index = value_.find(ch);
        return index == std::string::npos ? -1 : static_cast<int>(index);
    }
    String substring(size_t start, size_t end = std::string::npos) const {
        return String(value_.substr(start, end - start));
    }
    long toInt() const { return std::atol(c_str()); }
    bool startsWith(const char* prefix) const { return value_.rfind(prefix, 0) == 0; }
    bool operator==(const String& other) const { return value_ == other.value_; }
    bool operator!=(const String& other) const { return !(*this == other); }
    String& operator+=(const String& other) { value_ += other.value_; return *this; }
    String& operator+=(char ch) { value_ += ch; return *this; }
    friend String operator+(String left, const String& right) { return left += right; }
    void trim() {
        const auto first = value_.find_first_not_of(" \r\n\t");
        const auto last = value_.find_last_not_of(" \r\n\t");
        value_ = first == std::string::npos ? "" : value_.substr(first, last - first + 1);
    }

private:
    std::string value_;
};

inline uint32_t clock_ms;
inline bool button_pressed = false;
inline std::function<void()> on_delay;
inline uint32_t millis() { return clock_ms; }
inline void delay(int ms) {
    clock_ms += ms;
    if (on_delay) on_delay();
}
inline constexpr int INPUT_PULLUP = 0x05;
inline constexpr int LOW = 0;
inline constexpr int HIGH = 1;
inline void pinMode(int, int) {}
inline int digitalRead(int) { return button_pressed ? LOW : HIGH; }
template <typename T, typename U>
auto max(T a, U b) { return a < b ? b : a; }
template <typename T, typename U>
long min(T a, U b) { return std::min<long>(a, b); }
template <typename T, typename U, typename V>
long constrain(T value, U low, V high) { return std::clamp<long>(value, low, high); }

inline bool usb_ready = true;
inline uint8_t mouse_buttons;
inline bool usb_touch_pressed;
inline uint8_t usb_wheel_buttons;
inline int usb_wheel_reports;
inline int8_t usb_wheel_delta;
inline int usb_abs_x;
inline int usb_abs_y;
inline int usb_abs_presses;
inline bool keyboard_pressed;
inline bool consumer_pressed;
inline bool touch_pressed;
inline uint16_t touch_x;
inline uint16_t touch_y;

struct Connection {
    bool connected = true;
    std::string input;
    size_t offset = 0;
    std::vector<String> output;
    bool hello_ack_with_input = false;

    bool replied(const char* expected) const {
        return std::find(output.begin(), output.end(), String(expected)) != output.end();
    }
};

class WiFiClient {
public:
    WiFiClient() = default;
    explicit WiFiClient(std::shared_ptr<Connection> connection) : connection_(std::move(connection)) {}
    bool connected() const { return connection_ && connection_->connected; }
    explicit operator bool() const { return connected(); }
    void stop() { if (connection_) connection_->connected = false; }
    void setNoDelay(bool) {}
    int available() const {
        return connected() ? static_cast<int>(connection_->input.size() - connection_->offset) : 0;
    }
    int read() { return available() ? connection_->input[connection_->offset++] : -1; }
    void println(const String& reply) {
        if (!connected()) return;
        connection_->output.push_back(reply);
        if (reply == "ok hello") {
            connection_->hello_ack_with_input =
                usb_touch_pressed || usb_wheel_buttons || mouse_buttons || keyboard_pressed ||
                consumer_pressed || touch_pressed;
        }
    }

private:
    std::shared_ptr<Connection> connection_;
};

struct WiFiServer {
    explicit WiFiServer(int) {}
    std::shared_ptr<Connection> incoming;
    WiFiClient available() { return WiFiClient(std::exchange(incoming, {})); }
    WiFiClient accept() { return available(); }
    void begin() {}
    void setNoDelay(bool) {}
};

inline constexpr int WL_CONNECTED = 1;
inline constexpr int WIFI_STA = 1;
inline struct {
    int state = WL_CONNECTED;
    int status() const { return state; }
    void mode(int) {}
    void setAutoReconnect(bool) {}
    void reconnect() {}
    void begin(const char*, const char*) {}
    struct Address { String toString() const { return "offline"; } };
    Address localIP() const { return {}; }
    int RSSI() const { return 0; }
} WiFi;

inline struct {
    bool begin(const char*) { return true; }
    void addService(const char*, const char*, int) {}
} MDNS;
inline struct { int getFreeHeap() const { return 0; } } ESP;
inline struct {
    void begin(int) {}
    void print(char) {}
    void println(const String& = {}) {}
} Serial;
inline struct {
    void productName(const char*) {}
    void begin() {}
} USB;

inline bool usb_mounted = true;
inline bool tud_mounted() { return usb_mounted; }
inline bool tud_suspended() { return !usb_ready; }
inline bool tud_hid_n_ready(uint8_t) { return usb_mounted && usb_ready; }
inline int usb_wakeups = 0;
inline std::function<void()> on_usb_wakeup;
inline void tud_remote_wakeup() {
    ++usb_wakeups;
    if (on_usb_wakeup) on_usb_wakeup();
}
struct esp_task_wdt_config_t { uint32_t timeout_ms; int idle_core_mask; bool trigger_panic; };
inline void esp_task_wdt_reconfigure(const esp_task_wdt_config_t*) {}
inline void esp_task_wdt_add(void*) {}
inline void esp_task_wdt_reset() {}

inline constexpr uint8_t MOUSE_LEFT = 1;
inline constexpr uint8_t HID_USAGE_CONSUMER_EJECT = 1;
inline constexpr uint8_t KEY_RETURN = 0xb0, KEY_ESC = 2, KEY_TAB = 3, KEY_BACKSPACE = 4;
inline constexpr uint8_t KEY_UP_ARROW = 5, KEY_DOWN_ARROW = 6, KEY_LEFT_ARROW = 7, KEY_RIGHT_ARROW = 8;
inline constexpr uint8_t KEY_LEFT_CTRL = 9, KEY_LEFT_ALT = 10, KEY_LEFT_SHIFT = 11, KEY_LEFT_GUI = 12;

#define HID_REPORT_ID(id) id
#define TUD_HID_REPORT_DESC_KEYBOARD(id) id
#define TUD_HID_REPORT_DESC_MOUSE(id) id
#define TUD_HID_REPORT_DESC_CONSUMER(id) id
struct hid_mouse_report_t { uint8_t buttons; int8_t x, y, wheel, pan; };
struct hid_keyboard_report_t { uint8_t modifier, reserved, keycode[6]; };
inline constexpr uint8_t SHIFT = 0x80, KEYBOARD_MODIFIER_LEFTSHIFT = 2;
inline constexpr auto KeyboardLayout_en_US = [] {
    std::array<uint8_t, 128> layout{};
    layout['a'] = 0x04;
    return layout;
}();
inline void log_e(const char*) {}
inline void log_i(const char*, ...) {}
struct Preferences {
    bool begin(const char* ns, bool) {
        ns_ = ns ? ns : "";
        return true;
    }
    bool isKey(const char* key) const {
        return key && store().count(ns_ + ":" + key) > 0;
    }
    bool clear() {
        if (fail_clear) return false;
        store().clear();
        phone = "";
        if (on_clear) on_clear();
        return true;
    }
    bool remove(const char* key) {
        if (!key) return false;
        const bool erased = store().erase(ns_ + ":" + key) > 0;
        if (std::strcmp(key, "phone") == 0) {
            phone = "";
            return true;
        }
        return erased;
    }
    String getString(const char* key) const {
        if (!key) return String("");
        if (std::strcmp(key, "wake") == 0) return wake;
        const auto it = store().find(ns_ + ":" + key);
        if (it != store().end()) return String(it->second);
        if (std::strcmp(key, "phone") == 0) return phone;
        return String("");
    }
    size_t putString(const char* key, const String& value) {
        if (!key) return 0;
        if (std::strcmp(key, "wake") == 0) {
            wake = value;
            return wake.length();
        }
        store()[ns_ + ":" + key] = value.c_str();
        if (std::strcmp(key, "phone") == 0) phone = value;
        return value.length();
    }
    static inline String phone;
    static inline String wake = "nihaoxiaozhi";
    static inline bool fail_clear = false;
    static inline std::function<void()> on_clear;
    static std::map<std::string, std::string>& store() {
        static std::map<std::string, std::string> s;
        return s;
    }
    static void clearAll() {
        store().clear();
        phone = "";
        fail_clear = false;
    }

private:
    std::string ns_;
};

using BaseType_t = int;
inline constexpr BaseType_t pdPASS = 1;
template <typename Fn>
inline BaseType_t xTaskCreatePinnedToCore(Fn, const char*, uint32_t, void*, int, void*, int) {
    return pdPASS;
}
inline constexpr int MALLOC_CAP_INTERNAL = 1;
inline constexpr int MALLOC_CAP_SPIRAM = 2;
inline uint32_t heap_caps_get_free_size(int) { return 65536; }

enum i2s_mode_t { I2S_MODE_STD = 0 };
enum i2s_data_bit_width_t { I2S_DATA_BIT_WIDTH_32BIT = 32 };
enum i2s_slot_mode_t { I2S_SLOT_MODE_MONO = 1 };
enum i2s_std_slot_mask_t { I2S_STD_SLOT_LEFT = 1 };
enum i2s_rx_transform_t { I2S_RX_TRANSFORM_32_TO_16 = 1 };
class I2SClass {
public:
    void setPins(int, int, int, int) {}
    void setTimeout(int) {}
    bool begin(int, int, int, int, int) { return true; }
    bool configureRX(int, int, int, int, int) { return true; }
    size_t readBytes(char* out, size_t size) {
        if (pending_pcm.size() < size) return 0;
        std::memcpy(out, pending_pcm.data(), size);
        pending_pcm.erase(pending_pcm.begin(), pending_pcm.begin() + static_cast<long>(size));
        return size;
    }
    static inline std::vector<uint8_t> pending_pcm;
};

using wakenet_state_t = int;
inline constexpr wakenet_state_t WAKENET_NO_DETECT = 0;
inline constexpr wakenet_state_t WAKENET_DETECTED = 1;
inline constexpr int DET_MODE_95 = 1;
using model_iface_data_t = struct { int chunk; };
struct esp_wn_iface_t {
    void (*destroy)(model_iface_data_t*);
    model_iface_data_t* (*create)(const char*, int);
    int (*get_samp_chunksize)(model_iface_data_t*);
    int (*get_samp_rate)(model_iface_data_t*);
    int (*get_channel_num)(model_iface_data_t*);
    wakenet_state_t (*detect)(model_iface_data_t*, int16_t*);
};
namespace wake_stub {
inline model_iface_data_t model_instance{320};
inline void destroy_fn(model_iface_data_t*) {}
inline model_iface_data_t* create_fn(const char*, int) { return &model_instance; }
inline int chunk_fn(model_iface_data_t*) { return 320; }
inline int rate_fn(model_iface_data_t*) { return 16000; }
inline int channel_fn(model_iface_data_t*) { return 1; }
inline wakenet_state_t detect_fn(model_iface_data_t*, int16_t*) { return WAKENET_NO_DETECT; }
inline const esp_wn_iface_t iface{destroy_fn, create_fn, chunk_fn, rate_fn, channel_fn, detect_fn};
}
inline const esp_wn_iface_t* esp_wn_handle_from_name(const char*) { return &wake_stub::iface; }

struct srmodel_list_t {
    int num;
    const char** model_name;
};
inline srmodel_list_t* esp_srmodel_init(const char*) {
    static const char* names[] = {"wn9_nihaoxiaozhi_tts"};
    static srmodel_list_t list{1, names};
    return &list;
}
#include "esp_ota_ops.h"
inline constexpr int ESP_PARTITION_SUBTYPE_ANY = 0xff;
inline const esp_partition_t* esp_partition_find_first(int, int, const char*) {
    static const esp_partition_t part{
        ESP_PARTITION_TYPE_DATA, ESP_PARTITION_SUBTYPE_APP_OTA_0, 0, 0, "model"};
    return &part;
}
inline int esp_partition_read(const esp_partition_t*, size_t, void* dst, size_t size) {
    uint32_t count = 13;
    if (size == sizeof(count)) std::memcpy(dst, &count, sizeof(count));
    return ESP_OK;
}

struct USBHIDDevice {
    virtual ~USBHIDDevice() = default;
    virtual uint16_t _onGetDescriptor(uint8_t*) = 0;
    virtual uint16_t _onGetFeature(uint8_t, uint8_t*, uint16_t) { return 0; }
};
struct USBHID {
    void addDevice(USBHIDDevice*, size_t) {}
    void begin() {}
    bool SendReport(uint8_t id, const void* raw, size_t size) {
        if (!tud_hid_n_ready(0) || !raw) return false;
        const auto* bytes = static_cast<const uint8_t*>(raw);
        if (id == 10 && size == 7) {
            usb_touch_pressed = (bytes[0] & 0x01) != 0;
            if (usb_touch_pressed) ++usb_abs_presses;
            usb_abs_x = bytes[2] | (static_cast<int>(bytes[3]) << 8);
            usb_abs_y = bytes[4] | (static_cast<int>(bytes[5]) << 8);
        } else if (id == 12 && size == 4) {
            usb_wheel_buttons = bytes[0];
            usb_wheel_delta = static_cast<int8_t>(bytes[3]);
            ++usb_wheel_reports;
        }
        return true;
    }
};
struct USBHIDMouse {
    void begin() {}
    void move(int, int, int = 0, int = 0) { if (usb_ready) mouse_buttons = buttons_; }
    void press(uint8_t button) { buttons(buttons_ | button); }
    void release(uint8_t button) { buttons(buttons_ & ~button); }

private:
    uint8_t buttons_ = 0;
    void buttons(uint8_t value) {
        if (value == buttons_) return;
        buttons_ = value;
        move(0, 0);
    }
};
inline bool usb_keyboard_begun = false;
struct USBHIDKeyboard {
    void begin() { usb_keyboard_begun = true; }
    void press(uint8_t) { keyboard_pressed = true; }
    void releaseAll() { if (usb_ready) keyboard_pressed = false; }
    void write(uint8_t) {}
};
struct USBHIDConsumerControl {
    void begin() {}
    void press(uint16_t) { consumer_pressed = true; }
    void release() { if (usb_ready) consumer_pressed = false; }
};
