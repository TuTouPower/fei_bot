#include <iostream>
#include "hid_bridge.ino"

#define CHECK(condition) do { \
    if (!(condition)) { \
        std::cerr << #condition << '\n'; \
        std::exit(1); \
    } \
} while (false)

std::shared_ptr<Connection> connect(const std::string& input = "") {
    auto connection = std::make_shared<Connection>();
    connection->input = input;
    server.incoming = connection;
    loop();
    return connection;
}

std::shared_ptr<Connection> openAuthenticatedSession() {
    auto connection = connect(std::string("hello ") + HID_TOKEN + "\n");
    CHECK(connection->replied("ok hello"));
    mouse.press(MOUSE_LEFT);
    keyboard.press(KEY_RETURN);
    consumer.press(AC_HOME);
    return connection;
}

void checkReleased() {
    CHECK(mouse_buttons == 0);
    CHECK(!keyboard_pressed);
    CHECK(!consumer_pressed);
}

int main(int argc, char** argv) {
    CHECK(argc == 2);
    const std::string scenario = argv[1];
    auto previous = openAuthenticatedSession();

    if (scenario == "tcp_close") {
        previous->connected = false;
        loop();
        checkReleased();
        loop();
        checkReleased();
    } else if (scenario == "wifi_drop" || scenario == "wifi_and_tcp_drop") {
        previous->connected = scenario == "wifi_drop";
        WiFi.state = 0;
        loop();
        CHECK(!previous->connected);
        checkReleased();
    } else if (scenario == "usb_suspended") {
        usb_ready = false;
        previous->connected = false;
        loop();
        CHECK(usb_wakeups == 1);
        loop();
        CHECK(usb_wakeups == 2);
        auto waiting = connect(std::string("hello ") + HID_TOKEN + "\n");
        CHECK(!waiting->replied("ok hello"));
        CHECK(waiting->replied("err usb release pending"));
        usb_ready = true;
        loop();
        checkReleased();
        loop();
        checkReleased();
        auto next = connect(std::string("hello ") + HID_TOKEN + "\n");
        CHECK(next->replied("ok hello"));
        CHECK(!next->hello_ack_with_input);
    } else if (scenario == "reset_while_suspended") {
        usb_ready = false;
        previous->input += "1 reset\n";
        loop();
        CHECK(previous->replied("1 ok"));
        previous->connected = false;
        usb_ready = true;
        loop();
        checkReleased();
    } else if (scenario == "pending_auth") {
        auto waiting = connect();
        CHECK(waiting->connected);
        CHECK(previous->connected);
        CHECK(mouse_buttons && keyboard_pressed && consumer_pressed);
        previous->input += "1 ping\n";
        loop();
        CHECK(previous->replied("1 ok"));
    } else if (scenario == "rejected_auth") {
        auto rejected = connect("invalid hello\n");
        CHECK(rejected->replied("err auth"));
        CHECK(!rejected->connected);
        CHECK(previous->connected);
        CHECK(mouse_buttons && keyboard_pressed && consumer_pressed);
    } else if (scenario == "auth_timeout") {
        auto waiting = connect();
        clock_ms += 3000;
        loop();
        CHECK(!waiting->connected);
        CHECK(previous->connected);
        CHECK(mouse_buttons && keyboard_pressed && consumer_pressed);
    } else if (scenario == "verified_handover") {
        previous->input += "1 press_for 60000\n2 pi";
        loop();
        CHECK(previous->replied("1 ok"));
        CHECK(holdUntil != 0);
        auto next = connect(std::string("hello ") + HID_TOKEN + "\n2 ping\n");
        CHECK(next->replied("ok hello"));
        CHECK(!next->hello_ack_with_input);
        CHECK(!previous->connected);
        checkReleased();
        CHECK(holdUntil == 0);
        loop();
        CHECK(next->replied("2 ok"));
    } else {
        CHECK(false);
    }
}
