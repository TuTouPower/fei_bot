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

#if USE_BLE_HID || DUAL_MODE
const char* phone = "12:34:56:78:9a:bc";

void pairPhone(uint16_t handle) {
    ble_sdk::connect(handle, phone);
    CHECK(ble_sdk::securityRequest(ble_sdk::peer));
    ble_sdk::approve();
    for (uint8_t id = BleHid::Keyboard; id <= BleHid::Consumer; ++id) ble_sdk::subscribe(id, true);
    clock_ms += 20;
}
#endif

int main(int argc, char** argv) {
    CHECK(argc == 2);
    const std::string scenario = argv[1];
#if DUAL_MODE
    if (scenario == "dual_gatt_disconnect_releases_usb_hid") {
        setup();
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(link != 0);
        CHECK(runGattCommand(aifei::parseCommand("press").command, "1", link) == "ok");
        CHECK(mouse_buttons != 0);
        CHECK(BLEServer{}.disconnect(1));
        loop();
        checkReleased();
        pairPhone(1);
        loop();
        CHECK(bleHid.ownerLink() != link);
        return 0;
    }
    if (scenario == "dual_gatt_hold_disconnect_releases_usb_hid") {
        setup();
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(link != 0);
        bool disconnected = false;
        on_delay = [&] {
            if (!disconnected && mouse_buttons != 0) {
                disconnected = true;
                BLEServer{}.disconnect(1);
            }
        };
        const String reply = runGattCommand(aifei::parseCommand("hold 100 100 100").command, "1", link);
        on_delay = {};
        CHECK(disconnected);
        CHECK(reply == "err disconnected");
        checkReleased();
        return 0;
    }
    if (scenario == "dual_ble_arms_after_subscription") {
        setup();
        usb_mounted = false;
        ble_sdk::connect(1, phone);
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        ble_sdk::subscribe(BleHid::Keyboard, true);
        ble_sdk::subscribe(BleHid::Mouse, true);
        clock_ms += 20;
        loop();
        CHECK(!hidReady());
        CHECK(ble_sdk::sent == 0);
        ble_sdk::subscribe(BleHid::Consumer, true);
        clock_ms += 20;
        loop();
        CHECK(hidReady());
        CHECK(ble_sdk::sent == 3);
        checkReleased();
        WiFi.state = 0;
        CHECK(runGattCommand(aifei::parseCommand("type a").command, "1", bleHid.ownerLink()) == "ok");
        CHECK(ble_sdk::sent == 5);
        checkReleased();
        return 0;
    }
#endif
#if USE_BLE_HID
    setup();
    pairPhone(1);
#endif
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
#if USE_BLE_HID
    } else if (scenario == "ble_reconnect") {
        previous->input += "1 press_for 60000\n";
        loop();
        CHECK(holdUntil != 0);
        CHECK(BLEServer{}.disconnect(1));
        previous->input += "2 press\n";
        loop();
        CHECK(previous->replied("2 err phone ble unavailable"));
        CHECK(holdUntil == 0);
        pairPhone(2);
        previous->input += "3 move 10 0\n";
        loop();
        CHECK(previous->replied("3 ok"));
        checkReleased();
    } else if (scenario == "ble_unavailable_at_auth") {
        CHECK(BLEServer{}.disconnect(1));
        auto next = connect(std::string("hello ") + HID_TOKEN + "\n1 ping\n2 click\n");
        CHECK(next->replied("ok hello"));
        CHECK(next->replied("1 ok"));
        CHECK(next->replied("2 err phone ble unavailable"));
        CHECK(!previous->connected);
        pairPhone(2);
        loop();
        checkReleased();
    } else if (scenario == "ble_partial_subscription") {
        ble_sdk::subscribe(BleHid::Consumer, false);
        previous->connected = false;
        loop();
        CHECK(mouse_buttons == 0);
        CHECK(!keyboard_pressed);
        CHECK(consumer_pressed);
        CHECK(releasePending);
        ble_sdk::subscribe(BleHid::Consumer, true);
        clock_ms += 20;
        loop();
        checkReleased();
    } else if (scenario == "ble_home_burst") {
        ble_sdk::min_notify_interval_ms = 8;
        clock_ms += 20;
        for (int i = 1; i <= 10; ++i) previous->input += std::to_string(i) + " home\n";
        loop();
        for (int i = 1; i <= 10; ++i) {
            const std::string expected = std::to_string(i) + " ok";
            CHECK(previous->replied(expected.c_str()));
        }
        CHECK(ble_sdk::notify_failures == 0);
    } else if (scenario == "ble_notify_failure") {        ble_sdk::failReport = BleHid::Mouse;
        previous->input += "1 reset\n";
        loop();
        CHECK(previous->replied("1 err phone ble release pending"));
        CHECK(mouse_buttons != 0);
        CHECK(!keyboard_pressed);
        CHECK(!consumer_pressed);
        ble_sdk::failReport = 0;
        clock_ms += 20;
        loop();
        checkReleased();
    } else if (scenario == "ble_owner_and_timeout") {
        CHECK(Preferences::phone == phone);
        CHECK(BLEServer{}.disconnect(1));
        ble_sdk::connect(2, "12:34:56:00:00:02");
        CHECK(!ble_sdk::securityRequest(ble_sdk::peer));
        const auto sent = ble_sdk::sent;
        ble_sdk::approve();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(ble_sdk::sent == sent);
        CHECK(Preferences::phone == phone);
        ble_sdk::connect(3, "12:34:56:00:00:03");
        clock_ms += 10000;
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        pairPhone(4);
        loop();
        CHECK(hidReady());
        checkReleased();
#endif
    } else {
        CHECK(false);
    }
}
