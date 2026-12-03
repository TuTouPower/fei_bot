#include <iostream>
#include "hid_bridge.ino"

#define CHECK(condition) do { \
    if (!(condition)) { \
        std::cerr << #condition << '\n'; \
        std::exit(1); \
    } \
} while (false)

#if ENABLE_WIFI_DEBUG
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
    consumer.press(AC_HOME);
    return connection;
}
#endif

void checkReleased() {
    CHECK(mouse_buttons == 0);
    CHECK(!keyboard_pressed);
    CHECK(!consumer_pressed);
    CHECK(!touch_pressed);
    CHECK(!usb_touch_pressed);
    CHECK(usb_wheel_buttons == 0);
}

void stepBoard() {
#if ENABLE_VOICE
    static I2SClass testMic;
    static Preferences testVoicePrefs;
    static VoiceService::CaptureState testVoiceState;
    voice.captureStep(testVoiceState, testMic, false, testVoicePrefs, false);
#endif
    loop();
}

const char* phone = "12:34:56:78:9a:bc";

void pairPhone(uint16_t handle, bool subscribeTouch = true) {
    ble_sdk::connect(handle, phone);
    CHECK(ble_sdk::securityRequest(ble_sdk::peer));
    ble_sdk::approve();
    ble_sdk::subscribe(BleHid::Mouse, true);
    ble_sdk::subscribe(BleHid::Consumer, true);
    if (subscribeTouch) ble_sdk::subscribe(BleHid::Touch, true);
    clock_ms += 20;
}

int main(int argc, char** argv) {
    CHECK(argc == 2);
    const std::string scenario = argv[1];
    if (scenario == "dual_touch_and_mouse_without_keyboard") {
        setup();
        CHECK(!usb_keyboard_begun);
        CHECK(ble_sdk::appearance == BLE_APPEARANCE_HID_MOUSE);
        CHECK(!ble_sdk::created_input_reports[1]);
        CHECK(!ble_sdk::created_output_reports[1]);
        CHECK(ble_sdk::created_input_reports[BleHid::Mouse]);
        CHECK(ble_sdk::created_input_reports[BleHid::Consumer]);
        CHECK(ble_sdk::created_input_reports[BleHid::Touch]);
        CHECK(ble_sdk::created_feature_reports[BleHid::TouchMax]);
        CHECK(ble_sdk::feature_values[BleHid::TouchMax] == 2);

        usb_mounted = false;
        ble_sdk::connect(1, phone);
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        ble_sdk::subscribe(BleHid::Mouse, true);
        ble_sdk::subscribe(BleHid::Consumer, true);
        clock_ms += 20;
        loop();
        CHECK(hidReady());
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] == 1);
        CHECK(ble_sdk::sent_by_id[BleHid::Consumer] == 1);
        CHECK(ble_sdk::sent_by_id[BleHid::Touch] == 0);
        ble_sdk::subscribe(BleHid::Touch, true);
        clock_ms += 20;
        loop();
        CHECK(hidReady());
        CHECK(ble_sdk::sent_by_id[BleHid::Touch] == 1);
        checkReleased();

        const uint32_t link = bleHid.ownerLink();
        const String status = runGattCommand(aifei::parseCommand("status").command, "1", link);
        CHECK(std::string(status.c_str()).find("\"mode\":\"ble_abs\"") != std::string::npos);
        CHECK(std::string(status.c_str()).find("\"ble_abs\":true") != std::string::npos);
        CHECK(std::string(status.c_str()).find("\"keyboard\":false") != std::string::npos);
        CHECK(std::string(status.c_str()).find("\"ble\":\"ok\"") != std::string::npos);

        const size_t beforeReject = ble_sdk::sent;
        CHECK(runGattCommand(aifei::parseCommand("type hello").command, "2", link) ==
              "err keyboard disabled");
        CHECK(runGattCommand(aifei::parseCommand("key ctrl+v").command, "3", link) ==
              "err keyboard disabled");
        CHECK(ble_sdk::sent == beforeReject);

        // Relative fallback mode allows pointer, long press + drag, scroll, back, homescreen, and reset.
        CHECK(runGattCommand(aifei::parseCommand("ble_mode rel").command, "4", link) == "ok");
        const size_t beforeMove = ble_sdk::sent;
        CHECK(runGattCommand(aifei::parseCommand("move 12 -8").command, "5", link) == "ok");
        CHECK(ble_sdk::sent > beforeMove);
        const size_t beforeDrag = ble_sdk::sent;
        CHECK(runGattCommand(aifei::parseCommand("press").command, "6", link) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        CHECK(runGattCommand(aifei::parseCommand("move 10 5").command, "7", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("release").command, "8", link) == "ok");
        CHECK(mouse_buttons == 0 && ble_sdk::sent >= beforeDrag + 3);
        const size_t beforeClick = ble_sdk::sent;
        CHECK(runGattCommand(aifei::parseCommand("click").command, "9", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("scroll -2 1").command, "10", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("back").command, "11", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("homescreen").command, "12", link) == "ok");
        CHECK(ble_sdk::sent > beforeClick + 4);

        // Emergency reset while holding mouse button releases held state cleanly.
        CHECK(runGattCommand(aifei::parseCommand("press").command, "13", link) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        const size_t beforeResetMouse = ble_sdk::sent_by_id[BleHid::Mouse];
        const size_t beforeResetConsumer = ble_sdk::sent_by_id[BleHid::Consumer];
        const size_t beforeResetTouch = ble_sdk::sent_by_id[BleHid::Touch];
        CHECK(runGattCommand(aifei::parseCommand("reset").command, "14", link) == "ok");
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] == beforeResetMouse + 1);
        CHECK(ble_sdk::sent_by_id[BleHid::Consumer] > beforeResetConsumer);
        CHECK(ble_sdk::sent_by_id[BleHid::Touch] == beforeResetTouch + 1);
        CHECK(ble_sdk::sent_by_id[1] == 0);
        checkReleased();

        // USB path also reports keyboard=false, rejects keyboard commands, and handles gestures + reset.
        usb_mounted = true;
        loop();
        const String usbStatus = runGattCommand(aifei::parseCommand("status").command, "15", link);
        CHECK(std::string(usbStatus.c_str()).find("\"mode\":\"usb_abs\"") != std::string::npos);
        CHECK(std::string(usbStatus.c_str()).find("\"keyboard\":false") != std::string::npos);
        CHECK(runGattCommand(aifei::parseCommand("type hello").command, "16", link) ==
              "err keyboard disabled");
        CHECK(runGattCommand(aifei::parseCommand("key ctrl+v").command, "17", link) ==
              "err keyboard disabled");
        CHECK(runGattCommand(aifei::parseCommand("tap 100 100").command, "18", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("hold 100 100 100").command, "19", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("swipe 100 100 200 200 100").command, "20", link) ==
              "ok");
        CHECK(runGattCommand(aifei::parseCommand("scroll -2 0").command, "21", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("back").command, "22", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("homescreen").command, "23", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("press").command, "24", link) == "ok");
        CHECK(usb_touch_pressed);
        CHECK(mouse_buttons == 0);
        CHECK(runGattCommand(aifei::parseCommand("reset").command, "25", link) == "ok");
        checkReleased();
        return 0;
    }
    if (scenario == "dual_relative_without_touch_subscription") {
        setup();
        usb_mounted = false;
        ble_sdk::connect(1, phone);
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        ble_sdk::subscribe(BleHid::Mouse, true);
        ble_sdk::subscribe(BleHid::Consumer, true);
        clock_ms += 20;
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        ble_sdk::writeControl("1 ble_mode rel");
        loop();
        CHECK(ble_sdk::control_replies.back() == "1 ok");
        ble_sdk::writeControl("2 move 10 5");
        ble_sdk::writeControl("3 press");
        loop();
        CHECK(ble_sdk::control_replies.back() == "3 ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        CHECK(ble_sdk::sent_by_id[BleHid::Touch] == 0);

        BLEServer{}.disconnect(1);
        loop();
        CHECK(!hidReady());
        pairPhone(2);
        ble_sdk::subscribe(BleHid::Touch, false);
        loop();
        CHECK(hidReady());
        checkReleased();
        return 0;
    }
    if (scenario == "dual_raw_mouse_sequences_keep_one_backend") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        const size_t touchBefore = ble_sdk::sent_by_id[BleHid::Touch];

        ble_sdk::mouse_reports.clear();
        CHECK(runGattCommand(aifei::parseCommand("flick 20 -5 40").command, "1", link) == "ok");
        CHECK(ble_sdk::mouse_reports.size() == 3);
        CHECK(ble_sdk::mouse_reports[0][0] == MOUSE_LEFT);
        CHECK(ble_sdk::mouse_reports[1][0] == MOUSE_LEFT && ble_sdk::mouse_reports[1][1] == 20);
        CHECK(ble_sdk::mouse_reports[2][0] == 0);
        CHECK(runGattCommand(aifei::parseCommand("move 10 5").command, "2", link) == "ok");
        CHECK(runGattCommand(aifei::parseCommand("click").command, "3", link) == "ok");
        CHECK(ble_sdk::mouse_reports[4][0] == MOUSE_LEFT && ble_sdk::mouse_reports[5][0] == 0);
        CHECK(ble_sdk::sent_by_id[BleHid::Touch] == touchBefore);
        return 0;
    }
    if (scenario == "dual_gatt_commands_refresh_path_before_dispatch") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(runGattCommand(aifei::parseCommand("ble_mode rel").command, "1", link) == "ok");

        usb_mounted = true;
        const size_t mouseBefore = ble_sdk::sent_by_id[BleHid::Mouse];
        CHECK(runGattCommand(aifei::parseCommand("tap 16384 10240").command, "2", link) == "ok");
        CHECK(usb_abs_x == 16384 && usb_abs_y == 10240);
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] == mouseBefore + 1); // Neutral only.
        checkReleased();
        return 0;
    }
    if (scenario == "dual_guard_rejects_relative_click_after_hotplug") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        ble_sdk::writeControl("1 ble_mode rel");
        loop();
        ble_sdk::writeControl("2 in_mode ble_rel move 20 10");
        loop();
        CHECK(ble_sdk::control_replies.back() == "2 ok");

        usb_mounted = true;
        const int pressesBefore = usb_abs_presses;
        ble_sdk::writeControl("3 in_mode ble_rel click");
        loop();
        CHECK(ble_sdk::control_replies.back() == "3 err pointer path changed");
        CHECK(usb_abs_presses == pressesBefore);

        ble_sdk::writeControl("4 in_mode usb_abs tap 16384 10240");
        loop();
        CHECK(ble_sdk::control_replies.back() == "4 ok");
        CHECK(usb_abs_presses == pressesBefore + 1);
        return 0;
    }
    if (scenario == "dual_authenticated_reset_interrupts_touch") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");
        bool resetQueued = false;
        on_delay = [&] {
            if (!resetQueued && touch_pressed) {
                resetQueued = true;
                ble_sdk::writeControl("3 move 10 5");
                ble_sdk::writeControl("4 press");
                ble_sdk::writeControl("5 click");
                ble_sdk::writeControl("2 reset");
            }
        };
        const uint32_t started = clock_ms;
        ble_sdk::writeControl("1 hold 8000 9000 5000");
        loop();
        on_delay = {};
        CHECK(resetQueued);
        CHECK(clock_ms - started < 100);
        CHECK(ble_sdk::control_replies[1] == "3 err gesture busy");
        CHECK(ble_sdk::control_replies[2] == "4 err gesture busy");
        CHECK(ble_sdk::control_replies[3] == "5 err gesture busy");
        CHECK(ble_sdk::control_replies[4] == "2 ok");
        CHECK(ble_sdk::control_replies[5] == "1 err gesture interrupted");
        checkReleased();
        return 0;
    }
    if (scenario == "dual_ble_abs_touch_gestures_and_bounds") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(hidReady());
        ble_sdk::touch_reports.clear();
        const size_t mouseBefore = ble_sdk::sent_by_id[BleHid::Mouse];

        // Direct tap emits touch down + touch up at exact coordinates, zero relative mouse moves.
        CHECK(runGattCommand(aifei::parseCommand("tap 16384 10240").command, "1", link) == "ok");
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] == mouseBefore);
        CHECK(ble_sdk::touch_reports.size() == 2);
        CHECK((ble_sdk::touch_reports[0][0] & 1) == 1);
        CHECK((ble_sdk::touch_reports[1][0] & 1) == 0);
        CHECK(touch_x == 16384 && touch_y == 10240);
        checkReleased();

        // Direct long press holds tip down then lifts cleanly.
        ble_sdk::touch_reports.clear();
        const uint32_t holdStart = clock_ms;
        CHECK(runGattCommand(aifei::parseCommand("hold 8192 20000 300").command, "2", link) == "ok");
        CHECK(clock_ms - holdStart >= 300);
        CHECK(ble_sdk::touch_reports.size() == 2);
        CHECK((ble_sdk::touch_reports[0][0] & 1) == 1);
        CHECK((ble_sdk::touch_reports[1][0] & 1) == 0);
        CHECK(touch_x == 8192 && touch_y == 20000);
        checkReleased();

        // Smooth swipe interpolates multiple touch points and lifts at destination.
        ble_sdk::touch_reports.clear();
        CHECK(runGattCommand(aifei::parseCommand("swipe 4000 10000 24000 10000 240").command, "3",
                             link) == "ok");
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] == mouseBefore);
        CHECK(ble_sdk::touch_reports.size() >= 10);
        CHECK((ble_sdk::touch_reports.front()[0] & 1) == 1);
        CHECK((ble_sdk::touch_reports.back()[0] & 1) == 0);
        CHECK(touch_x == 24000 && touch_y == 10000);
        checkReleased();

        // Out-of-range coordinates rejected before emitting any report.
        const size_t totalBefore = ble_sdk::sent;
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");
        for (const auto* invalid : {"4 tap 32768 100", "5 hold -1 100 200",
                                    "6 swipe 0 0 100 32768 200"}) {
            ble_sdk::writeControl(invalid);
            loop();
            CHECK(ble_sdk::control_replies.back().find("err usage: ") == 0);
            CHECK(ble_sdk::sent == totalBefore);
        }
        return 0;
    }
    if (scenario == "dual_ble_mode_switch_and_usb_hotplug_release") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();

        // Raw mouse hold in ble_abs releases before transition to ble_rel.
        CHECK(runGattCommand(aifei::parseCommand("press").command, "2", link) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        CHECK(runGattCommand(aifei::parseCommand("ble_mode rel").command, "3", link) == "ok");
        checkReleased();
        const String relStatus = runGattCommand(aifei::parseCommand("status").command, "4", link);
        CHECK(std::string(relStatus.c_str()).find("\"mode\":\"ble_rel\"") != std::string::npos);
        CHECK(std::string(relStatus.c_str()).find("\"ble_abs\":true") != std::string::npos);
        const size_t beforeRejectedTap = ble_sdk::sent;
        CHECK(runGattCommand(aifei::parseCommand("tap 100 100").command, "5", link) ==
              "err absolute commands require absolute mode");
        CHECK(ble_sdk::sent == beforeRejectedTap);

        // Large relative move (-656, -656, step 40) is paced cleanly in ble_rel without int8 truncation.
        const size_t beforeHomeMove = ble_sdk::sent_by_id[BleHid::Mouse];
        CHECK(runGattCommand(aifei::parseCommand("move -656 -656 40").command, "6", link) == "ok");
        CHECK(ble_sdk::sent_by_id[BleHid::Mouse] >= beforeHomeMove + 17);

        // Hold relative mouse button then hotplug USB -> loop() releases held state and switches to usb_abs.
        CHECK(runGattCommand(aifei::parseCommand("press").command, "7", link) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        usb_mounted = true;
        loop();
        checkReleased();
        const String usbStatus = runGattCommand(aifei::parseCommand("status").command, "8", link);
        CHECK(std::string(usbStatus.c_str()).find("\"mode\":\"usb_abs\"") != std::string::npos);

        // Unplug USB -> returns to ble_rel (since ble_mode rel was selected), then switch back to ble_abs.
        usb_mounted = false;
        loop();
        const String backRelStatus = runGattCommand(aifei::parseCommand("status").command, "9", link);
        CHECK(std::string(backRelStatus.c_str()).find("\"mode\":\"ble_rel\"") != std::string::npos);
        CHECK(runGattCommand(aifei::parseCommand("ble_mode abs").command, "10", link) == "ok");
        const String backAbsStatus = runGattCommand(aifei::parseCommand("status").command, "11", link);
        CHECK(std::string(backAbsStatus.c_str()).find("\"mode\":\"ble_abs\"") != std::string::npos);
        return 0;
    }
    if (scenario == "dual_ble_abs_hotplug_and_disconnect_release") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();

        // A USB hotplug during a BLE touch gesture lifts the old contact
        // and aborts that gesture, then status follows the new USB route.
        bool mounted = false;
        on_delay = [&] {
            if (!mounted && touch_pressed) {
                mounted = true;
                usb_mounted = true;
            }
        };
        CHECK(runGattCommand(aifei::parseCommand("hold 5000 6000 650").command, "1", link) ==
              "err gesture interrupted");
        on_delay = {};
        CHECK(mounted);
        checkReleased();
        const String usbStatus = runGattCommand(aifei::parseCommand("status").command, "2", link);
        CHECK(std::string(usbStatus.c_str()).find("\"mode\":\"usb_abs\"") != std::string::npos);
        usb_mounted = false;
        loop();

        // Mid-hold BLE disconnect aborts cleanly and releases touch state.
        bool disconnected = false;
        on_delay = [&] {
            if (!disconnected && touch_pressed) {
                disconnected = true;
                BLEServer{}.disconnect(1);
            }
        };
        const String reply = runGattCommand(aifei::parseCommand("hold 8000 9000 200").command, "4", link);
        on_delay = {};
        CHECK(disconnected);
        CHECK(reply == "err disconnected");
        loop();
        CHECK(!hidReady());
        CHECK(holdUntil == 0);
        // On reconnect, BleHid must neutralize Touch/Mouse/Consumer before re-arming.
        pairPhone(2);
        loop();
        CHECK(hidReady());
        checkReleased();
        return 0;
    }
    if (scenario == "dual_mouse_only_rejects_keyboard_when_hid_unavailable") {
        setup();
        usb_mounted = false;
        ble_sdk::connect(1, phone);
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        loop();
        CHECK(!hidReady());
        const uint32_t link = bleHid.ownerLink();
        CHECK(runGattCommand(aifei::parseCommand("type abc").command, "1", link) ==
              "err keyboard disabled");
        CHECK(runGattCommand(aifei::parseCommand("key enter").command, "2", link) ==
              "err keyboard disabled");
        return 0;
    }
    if (scenario == "dual_gatt_disconnect_releases_usb_hid") {
        setup();
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(link != 0);
        CHECK(runGattCommand(aifei::parseCommand("press").command, "1", link) == "ok");
        CHECK(usb_touch_pressed);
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
            if (!disconnected && usb_touch_pressed) {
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
    if (scenario == "unified_usb_suspended_wakes_on_command") {
        setup();
        usb_mounted = true;
        usb_ready = true;
        pairPhone(1);
        loop();
        // USB enters suspend while mounted; idle loop() must not deadlock USB priority.
        usb_ready = false;
        loop();
        CHECK(lastActivePath != aifei::ActivePath::kUsbAbs);
        on_usb_wakeup = [] { usb_ready = true; };
        const uint32_t link = bleHid.ownerLink();
        const String status = runGattCommand(aifei::parseGuardedCommand("status").command, "1", link);
        on_usb_wakeup = {};
        CHECK(usb_wakeups >= 1);
        CHECK(std::string(status.c_str()).find("\"mode\":\"usb_abs\"") != std::string::npos);
        CHECK(runGattCommand(aifei::parseGuardedCommand("in_mode usb_abs tap 100 200").command, "2", link) == "ok");
        CHECK(usb_abs_presses >= 1);
        return 0;
    }
    if (scenario == "unified_release_clears_ble_state_when_usb_suspended") {
        setup();
        usb_mounted = false;
        pairPhone(1);
        loop();
        const uint32_t link = bleHid.ownerLink();
        CHECK(runGattCommand(aifei::parseGuardedCommand("ble_mode rel").command, "1", link) == "ok");
        CHECK(runGattCommand(aifei::parseGuardedCommand("press").command, "2", link) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);
        // Simulate USB mounted but suspended/not-ready when reset triggers releaseAll().
        usb_mounted = true;
        usb_ready = false;
        CHECK(runGattCommand(aifei::parseGuardedCommand("reset").command, "3", link) == "ok");
        CHECK(usbReleasePending);
        CHECK(mouse_buttons == 0);
        // Subsequent BLE relative move must NOT re-assert MOUSE_LEFT (stale BleMouse::buttons_ bug).
        usb_mounted = false;
        loop();
        const size_t beforeMove = ble_sdk::mouse_reports.size();
        CHECK(runGattCommand(aifei::parseGuardedCommand("move 10 0 10").command, "4", link) == "ok");
        CHECK(ble_sdk::mouse_reports.size() > beforeMove);
        CHECK(ble_sdk::mouse_reports.back()[0] == 0);
        return 0;
    }
    if (scenario == "usb_abs_hold_and_swipe_interrupted_by_gatt_reset") {
        setup();
        usb_mounted = true;
        usb_ready = true;
        pairPhone(1);
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");

        // 1) In-flight usb_abs hold interrupted immediately by GATT reset.
        ble_sdk::control_replies.clear();
        bool holdResetQueued = false;
        on_delay = [&] {
            if (!holdResetQueued && usb_touch_pressed) {
                holdResetQueued = true;
                ble_sdk::writeControl("3 press");
                ble_sdk::writeControl("2 reset");
            }
        };
        const uint32_t holdStart = clock_ms;
        ble_sdk::writeControl("1 in_mode usb_abs hold 8000 9000 5000");
        loop();
        on_delay = {};
        CHECK(holdResetQueued);
        CHECK(clock_ms - holdStart < 200);
        CHECK(usb_abs_x == 8000 && usb_abs_y == 9000);
        CHECK(ble_sdk::control_replies.size() == 3);
        CHECK(ble_sdk::control_replies[0] == "3 err gesture busy");
        CHECK(ble_sdk::control_replies[1] == "2 ok");
        CHECK(ble_sdk::control_replies[2] == "1 err gesture interrupted");
        checkReleased();

        // 2) In-flight usb_abs swipe interrupted mid-trajectory by GATT reset.
        ble_sdk::control_replies.clear();
        bool swipeResetQueued = false;
        on_delay = [&] {
            if (!swipeResetQueued && usb_touch_pressed && usb_abs_x > 1000) {
                swipeResetQueued = true;
                ble_sdk::writeControl("5 ping");
                ble_sdk::writeControl("6 reset");
            }
        };
        const uint32_t swipeStart = clock_ms;
        ble_sdk::writeControl("4 in_mode usb_abs swipe 1000 2000 20000 25000 2000");
        loop();
        on_delay = {};
        CHECK(swipeResetQueued);
        CHECK(clock_ms - swipeStart < 400);
        CHECK(usb_abs_x > 1000 && usb_abs_x < 20000);
        CHECK(usb_abs_y > 2000 && usb_abs_y < 25000);
        CHECK(ble_sdk::control_replies.size() == 3);
        CHECK(ble_sdk::control_replies[0] == "5 err gesture busy");
        CHECK(ble_sdk::control_replies[1] == "6 ok");
        CHECK(ble_sdk::control_replies[2] == "4 err gesture interrupted");
        checkReleased();

        // 3) Separated wheel channel (id=12) must not clear held USB touch state (id=10).
        const int wheelsBefore = usb_wheel_reports;
        ble_sdk::writeControl("7 press");
        ble_sdk::writeControl("8 scroll -3 0");
        loop();
        CHECK(usb_touch_pressed);
        CHECK(usb_wheel_reports == wheelsBefore + 1);
        CHECK(usb_wheel_delta == -3);
        CHECK(usb_wheel_buttons == 0);
        ble_sdk::writeControl("9 reset");
        loop();
        checkReleased();
        return 0;
    }
    if (scenario == "usb_abs_gatt_idle_timeout_releases_touch") {
        setup();
        usb_mounted = true;
        usb_ready = true;
        pairPhone(1);
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");

        ble_sdk::writeControl("1 in_mode usb_abs press");
        loop();
        CHECK(ble_sdk::control_replies.back() == "1 ok");
        CHECK(usb_touch_pressed);

        // Keep BLE link active past kGattSessionTimeoutMs (10s) and verify loop() releases USB touch.
        clock_ms += aifei::kGattSessionTimeoutMs + 1;
        loop();
        checkReleased();
        CHECK(bleHid.ownerLink() != 0);

        ble_sdk::writeControl("2 ping");
        loop();
        CHECK(ble_sdk::control_replies.back() == "err auth");
        checkReleased();
        return 0;
    }
    if (scenario == "unified_ble_home_and_move_interrupted_by_gatt_reset") {
        setup();
        usb_mounted = false;
        pairPhone(1, false);
        loop();
        const uint32_t link = bleHid.ownerLink();
        const std::string hello = std::string("hello ") + HID_TOKEN;
        ble_sdk::control_value = hello;
        BLECharacteristic ch;
        ble_sdk::control_write(ch, ble_sdk::peer);
        loop();
        auto interruptOnDelay = [&](const char* cmd) {
            bool queued = false;
            on_delay = [&] {
                if (!queued) {
                    queued = true;
                    ble_sdk::control_value = "99 reset";
                    ble_sdk::control_write(ch, ble_sdk::peer);
                }
            };
            const String reply = runGattCommand(aifei::parseGuardedCommand(cmd).command, "1", link);
            on_delay = {};
            CHECK(queued);
            CHECK(reply == "err gesture interrupted");
            checkReleased();
        };
        interruptOnDelay("home");
        interruptOnDelay("move 200 0 10");
        interruptOnDelay("flick 200 0 10");
        return 0;
    }
    if (scenario == "pairing_window_closes_at_180s_when_unbound") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        loop();
        CHECK(!bleHid.paired());
        CHECK(bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 180);
        CHECK(ble_sdk::advertising);
        const std::string statusOpen(statusJson().c_str());
        CHECK(statusOpen.find("\"ble_paired\":false") != std::string::npos);
        CHECK(statusOpen.find("\"pairing_window_open\":true") != std::string::npos);
        CHECK(statusOpen.find("\"pairing_window_remaining_sec\":180") != std::string::npos);

        clock_ms = 179000;
        loop();
        CHECK(bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 1);
        CHECK(ble_sdk::advertising);

        clock_ms = 180000;
        loop();
        CHECK(!bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 0);
        CHECK(!ble_sdk::advertising);
        CHECK(!ble_sdk::advertise_on_disconnect);
        const std::string statusClosed(statusJson().c_str());
        CHECK(statusClosed.find("\"ble_paired\":false") != std::string::npos);
        CHECK(statusClosed.find("\"pairing_window_open\":false") != std::string::npos);
        CHECK(statusClosed.find("\"pairing_window_remaining_sec\":0") != std::string::npos);

        clock_ms = 180500;
        ble_sdk::connect(1, "aa:bb:cc:dd:ee:01");
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(!ble_sdk::securityRequest({1, {"aa:bb:cc:dd:ee:01"}, false}));
        CHECK(Preferences::phone.isEmpty());
        CHECK(!hidReady());
        CHECK(ble_sdk::sent == 0);
        return 0;
    }
    if (scenario == "pairing_within_180s_binds_owner_and_persists_after_timeout") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        clock_ms = 10000;
        pairPhone(1);
        loop();
        CHECK(bleHid.paired());
        CHECK(!bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 0);
        CHECK(Preferences::phone == phone);
        const std::string pairedStatus(
            runGattCommand(aifei::parseCommand("status").command, "1", bleHid.ownerLink()).c_str());
        CHECK(pairedStatus.find("\"ble_paired\":true") != std::string::npos);
        CHECK(pairedStatus.find("\"pairing_window_open\":false") != std::string::npos);
        CHECK(pairedStatus.find("\"pairing_window_remaining_sec\":0") != std::string::npos);

        BLEServer{}.disconnect(1);
        clock_ms = 250000;
        loop();
        CHECK(ble_sdk::advertising);

        ble_sdk::connect(2, "aa:bb:cc:dd:ee:02");
        CHECK(!ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(Preferences::phone == phone);
        CHECK(std::none_of(ble_sdk::bonded_devices.begin(), ble_sdk::bonded_devices.end(),
                           [](const TestAddress& addr) { return addr.value == "aa:bb:cc:dd:ee:02"; }));

        clock_ms = 260000;
        pairPhone(3);
        loop();
        CHECK(hidReady());
        CHECK(runGattCommand(aifei::parseCommand("tap 500 500").command, "2", bleHid.ownerLink()) == "ok");
        return 0;
    }
    if (scenario == "pairing_unauthenticated_unpair_rejected_and_authenticated_unpair_reopens_window") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        CHECK(runGattCommand(aifei::parseCommand("press").command, "1", bleHid.ownerLink()) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);

        ble_sdk::writeControl("1 unpair");
        loop();
        CHECK(ble_sdk::control_replies.back() == "err auth");
        CHECK(bleHid.paired());
        CHECK(Preferences::phone == phone);
        CHECK(mouse_buttons == MOUSE_LEFT);

        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");
        ble_sdk::writeControl("2 unpair");
        loop();
        CHECK(ble_sdk::control_replies.back() == "2 ok");
        checkReleased();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(ble_sdk::bonded_devices.empty());
        CHECK(bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 180);
        CHECK(ble_sdk::advertising);

        ble_sdk::connect(5, "22:33:44:55:66:77");
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        ble_sdk::subscribe(BleHid::Mouse, true);
        ble_sdk::subscribe(BleHid::Consumer, true);
        ble_sdk::subscribe(BleHid::Touch, true);
        clock_ms += 20;
        loop();
        CHECK(Preferences::phone == "22:33:44:55:66:77");
        CHECK(hidReady());

        BLEServer{}.disconnect(5);
        ble_sdk::connect(6, phone);
        CHECK(!ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        return 0;
    }
    if (scenario == "pairing_button_long_press_unpairs_and_reopens_window") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        CHECK(runGattCommand(aifei::parseCommand("press").command, "1", bleHid.ownerLink()) == "ok");
        CHECK(mouse_buttons == MOUSE_LEFT);

        button_pressed = true;
        stepBoard();
        clock_ms += 20;
        stepBoard();
        clock_ms += 5000;
        stepBoard();
        button_pressed = false;
        stepBoard();
        clock_ms += 20;
        stepBoard();
        CHECK(bleHid.paired());
        CHECK(Preferences::phone == phone);
        CHECK(mouse_buttons == MOUSE_LEFT);

        button_pressed = true;
        stepBoard();
        clock_ms += 30;
        stepBoard();
        clock_ms += 7900;
        stepBoard();
        CHECK(bleHid.paired());
        clock_ms += 200;
        stepBoard();
        button_pressed = false;
        stepBoard();
        clock_ms += 30;
        stepBoard();
        checkReleased();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(ble_sdk::bonded_devices.empty());
        CHECK(bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 180);
        CHECK(ble_sdk::advertising);

        ble_sdk::connect(7, "33:44:55:66:77:88");
        CHECK(ble_sdk::securityRequest(ble_sdk::peer));
        ble_sdk::approve();
        ble_sdk::subscribe(BleHid::Mouse, true);
        ble_sdk::subscribe(BleHid::Consumer, true);
        ble_sdk::subscribe(BleHid::Touch, true);
        clock_ms += 20;
        loop();
        CHECK(Preferences::phone == "33:44:55:66:77:88");
        CHECK(hidReady());
        return 0;
    }
    if (scenario == "pairing_recovers_dropped_advertising_and_unpair_stays_discoverable") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");
        ble_sdk::writeControl("2 unpair");
        loop();
        CHECK(ble_sdk::control_replies.back() == "2 ok");
        CHECK(ble_sdk::advertising);

        // Simulate stale bonded phone auto-reconnecting immediately after unpair
        // and timing out the 10s unencrypted handshake before re-pairing.
        ble_sdk::connect(2, phone);
        ble_sdk::advertising = false;
        clock_ms += 10500;
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(ble_sdk::advertising);

        // Simulate controller preempting advertising while idle inside window.
        ble_sdk::advertising = false;
        clock_ms += 250;
        loop();
        CHECK(ble_sdk::advertising);

        // Window closure must stop and never restart advertising.
        clock_ms += 170000;
        loop();
        CHECK(!ble_sdk::advertising);
        clock_ms += 500;
        loop();
        CHECK(!ble_sdk::advertising);
        return 0;
    }
    if (scenario == "pairing_restores_persisted_owner_across_reboot_and_uses_authenticated_control") {
        Preferences::phone = phone;
        usb_mounted = false;
        setup();
        loop();
        CHECK(bleHid.paired());
        CHECK(!bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 0);
        CHECK(ble_sdk::advertising);

        // Even past 180s and even when NimBLE skips onSecurityRequest, onIdentity
        // rejects strangers, preserves NVS owner, and deletes the rogue bond.
        clock_ms = 250000;
        loop();
        ble_sdk::connect(2, "aa:bb:cc:dd:ee:02");
        ble_sdk::approve();
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        CHECK(Preferences::phone == phone);
        CHECK(std::none_of(ble_sdk::bonded_devices.begin(), ble_sdk::bonded_devices.end(),
                           [](const TestAddress& addr) { return addr.value == "aa:bb:cc:dd:ee:02"; }));

        // Persisted owner reconnects via real GATT hello + control command flow.
        clock_ms = 260000;
        pairPhone(3);
        loop();
        CHECK(hidReady());
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");
        ble_sdk::writeControl("1 in_mode ble_abs tap 16384 16384");
        loop();
        CHECK(ble_sdk::control_replies.back() == "1 ok");
        ble_sdk::writeControl("2 unpair");
        loop();
        CHECK(ble_sdk::control_replies.back() == "2 ok");
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(bleHid.pairingWindowOpen());
        return 0;
    }
    if (scenario == "pairing_unpair_persistence_failure_reports_error_and_keeps_owner") {
        Preferences::phone = "";
        Preferences::fail_clear = false;
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");

        Preferences::fail_clear = true;
        ble_sdk::writeControl("2 unpair");
        loop();
        Preferences::fail_clear = false;
        CHECK(ble_sdk::control_replies.back() == "2 err unpair failed");
        CHECK(bleHid.paired());
        CHECK(Preferences::phone == phone);
        CHECK(ble_sdk::peer.handle == 1);
        // Even when BLE disconnects right as NVS owner is cleared, finishUnpair()
        // and resetControlAfterUnpair() must still run so memory/bonds match NVS.
        return 0;
    }
    if (scenario == "pairing_unpair_disconnect_during_nvs_clear_still_finishes_cleanup") {
        Preferences::phone = "";
        Preferences::fail_clear = false;
        Preferences::on_clear = nullptr;
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        ble_sdk::writeControl(std::string("hello ") + HID_TOKEN);
        loop();
        CHECK(ble_sdk::control_replies.back() == "ok hello");

        const size_t repliesBefore = ble_sdk::control_replies.size();
        ble_sdk::disconnect_on_conn_info = false;
        Preferences::on_clear = []() { ble_sdk::disconnect_on_conn_info = true; };
        ble_sdk::writeControl("2 unpair");
        loop();
        Preferences::on_clear = nullptr;
        ble_sdk::disconnect_on_conn_info = false;

        CHECK(ble_sdk::control_replies.size() == repliesBefore);
        CHECK(Preferences::phone.isEmpty());
        CHECK(!bleHid.paired());
        CHECK(bleHid.pairingWindowOpen());
        CHECK(bleHid.pairingWindowRemainingSec() == 180);
        CHECK(ble_sdk::bonded_devices.empty());
        CHECK(ble_sdk::advertising);
        CHECK(bleHid.ownerLink() == 0);
        return 0;
    }
    if (scenario == "pairing_handshake_timestamp_underflow_does_not_drop_connection") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        clock_ms = 5000;
        ble_sdk::peer = {9, {phone}, false};
        ble_sdk::connected(BLEServer{}, ble_sdk::peer);
        // Simulate handshake timestamp captured slightly ahead of loop() clock across cores.
        clock_ms = 4999;
        loop();
        CHECK(ble_sdk::peer.handle == 9);
        clock_ms = 14999;
        loop();
        CHECK(ble_sdk::peer.handle == 9);
        clock_ms = 15000;
        loop();
        CHECK(ble_sdk::peer.handle == 0xffff);
        return 0;
    }
#if ENABLE_VOICE
    if (scenario == "pairing_voice_service_button_unpair_respects_speech_and_resets_after_abort") {
        Preferences::phone = "";
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        ble_sdk::subscribe(5, true);

        I2SClass mic;
        Preferences voicePrefs;
        VoiceService::CaptureState vs;
        auto pushPcm = [&](int16_t sample, size_t blocks) {
            for (size_t b = 0; b < blocks; ++b) {
                for (size_t i = 0; i < aifei::audio::kSamplesPerFrame; ++i) {
                    I2SClass::pending_pcm.push_back(static_cast<uint8_t>(sample & 0xFF));
                    I2SClass::pending_pcm.push_back(static_cast<uint8_t>((sample >> 8) & 0xFF));
                }
            }
        };

        // Hold button 8s while speaking: VoiceService must trigger recording, detect speech,
        // suppress unpair at >= 8s, and abort/clear heardSpeech_ on release.
        button_pressed = true;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(vs.stream.recording());
        pushPcm(1200, 1);
        clock_ms += 40;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(vs.stream.heardSpeech());

        clock_ms += 8100;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        loop();
        CHECK(bleHid.paired());
        CHECK(Preferences::phone == phone);
        CHECK(!bleHid.pairingWindowOpen());

        button_pressed = false;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        // Simulate BLE disconnect ending recording without re-triggering voice.
        CHECK(BLEServer{}.disconnect(1));
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(!vs.stream.recording());
        CHECK(!vs.stream.heardSpeech());

        // Now disconnected (ready=false): holding button 8s on Production ENABLE_VOICE=1 path
        // must succeed without heardSpeech_ latch and trigger performControlledUnpair().
        button_pressed = true;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 7995;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        loop();
        CHECK(bleHid.paired());

        clock_ms += 10;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        loop();
        button_pressed = false;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(bleHid.pairingWindowOpen());
        CHECK(ble_sdk::advertising);

        // Connected & ready with pure silence past 1500ms speechWait + 8s hold also unpairs cleanly.
        pairPhone(2);
        ble_sdk::subscribe(5, true);
        loop();
        button_pressed = true;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(vs.stream.recording());
        pushPcm(0, 1);
        clock_ms += 1600;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(!vs.stream.recording());
        clock_ms += 6400;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        loop();
        button_pressed = false;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        clock_ms += 20;
        voice.captureStep(vs, mic, true, voicePrefs, true);
        voice.captureStep(vs, mic, true, voicePrefs, true);
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(bleHid.pairingWindowOpen());
        return 0;
    }
#endif
#if ENABLE_WIFI_DEBUG
    if (scenario == "tcp_in_mode_guard_and_unified_home") {
        setup();
        usb_mounted = true;
        auto conn = connect(std::string("hello ") + HID_TOKEN + "\n");
        CHECK(conn->replied("ok hello"));
        conn->input += "1 status\n2 in_mode ble_rel click\n3 in_mode usb_abs tap 100 200\n"
                       "4 type hello\n5 key enter\n";
        loop();
        bool sawUnifiedStatus = false;
        for (const auto& line : conn->output) {
            const std::string s(line.c_str());
            if (s.rfind("1 ok ", 0) == 0 &&
                s.find("\"mode\":\"usb_abs\"") != std::string::npos &&
                s.find("\"ble_abs\":true") != std::string::npos &&
                s.find("\"path_guard\":true") != std::string::npos &&
                s.find("\"keyboard\":false") != std::string::npos) {
                sawUnifiedStatus = true;
            }
        }
        CHECK(sawUnifiedStatus);
        CHECK(conn->replied("2 err pointer path changed"));
        CHECK(conn->replied("3 ok"));
        CHECK(conn->replied("4 err keyboard disabled"));
        CHECK(conn->replied("5 err keyboard disabled"));

        usb_mounted = false;
        pairPhone(1, false);
        loop();
        const size_t beforeHome = ble_sdk::mouse_reports.size();
        conn->input += "6 in_mode usb_abs tap 100 200\n7 in_mode ble_rel home\n";
        loop();
        CHECK(conn->replied("6 err pointer path changed"));
        CHECK(conn->replied("7 ok"));
        CHECK(ble_sdk::mouse_reports.size() > beforeHome);
        checkReleased();
        return 0;
    }
    if (scenario == "tcp_unpair_clears_owner_and_reports_clear_failure") {
        Preferences::phone = "";
        Preferences::fail_clear = false;
        usb_mounted = false;
        setup();
        pairPhone(1);
        loop();
        CHECK(bleHid.paired());

        auto conn = openAuthenticatedSession();
        CHECK(mouse_buttons == MOUSE_LEFT && consumer_pressed);
        Preferences::fail_clear = true;
        conn->input += "1 unpair\n";
        loop();
        Preferences::fail_clear = false;
        CHECK(conn->replied("1 err unpair failed"));
        checkReleased();
        CHECK(bleHid.paired());
        CHECK(Preferences::phone == phone);

        mouse.press(MOUSE_LEFT);
        consumer.press(AC_HOME);
        CHECK(mouse_buttons == MOUSE_LEFT && consumer_pressed);
        conn->input += "2 unpair\n";
        loop();
        CHECK(conn->replied("2 ok"));
        checkReleased();
        CHECK(!bleHid.paired());
        CHECK(Preferences::phone.isEmpty());
        CHECK(bleHid.pairingWindowOpen());
        return 0;
    }
    const bool bleScenario = scenario.rfind("unified_ble_", 0) == 0;
    setup();
    if (bleScenario) {
        usb_mounted = false;
        pairPhone(1, false);
        loop();
    }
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
        CHECK(usb_touch_pressed && consumer_pressed);
        previous->input += "1 ping\n";
        loop();
        CHECK(previous->replied("1 ok"));
    } else if (scenario == "rejected_auth") {
        auto rejected = connect("invalid hello\n");
        CHECK(rejected->replied("err auth"));
        CHECK(!rejected->connected);
        CHECK(previous->connected);
        CHECK(usb_touch_pressed && consumer_pressed);
    } else if (scenario == "auth_timeout") {
        auto waiting = connect();
        clock_ms += 3000;
        loop();
        CHECK(!waiting->connected);
        CHECK(previous->connected);
        CHECK(usb_touch_pressed && consumer_pressed);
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
    } else if (scenario == "unified_ble_reconnect") {
        previous->input += "1 press_for 60000\n";
        loop();
        CHECK(holdUntil != 0);
        CHECK(BLEServer{}.disconnect(1));
        loop();
        previous->input += "2 press\n";
        loop();
        CHECK(previous->replied("2 err hid unavailable"));
        CHECK(holdUntil == 0);
        pairPhone(2, false);
        loop();
        previous->input += "3 move 10 0\n";
        loop();
        CHECK(previous->replied("3 ok"));
        checkReleased();
    } else if (scenario == "unified_ble_unavailable_at_auth") {
        CHECK(BLEServer{}.disconnect(1));
        loop();
        auto next = connect(std::string("hello ") + HID_TOKEN + "\n1 ping\n2 click\n");
        CHECK(next->replied("ok hello"));
        CHECK(next->replied("1 ok"));
        CHECK(next->replied("2 err hid unavailable"));
        CHECK(!previous->connected);
        pairPhone(2, false);
        loop();
        checkReleased();
    } else if (scenario == "unified_ble_partial_subscription") {
        ble_sdk::subscribe(BleHid::Consumer, false);
        previous->connected = false;
        loop();
        CHECK(!bleHid.ready());
        CHECK(!hidReady());
        CHECK(mouse_buttons == 0);
        CHECK(consumer_pressed);
        ble_sdk::subscribe(BleHid::Consumer, true);
        clock_ms += 20;
        loop();
        CHECK(bleHid.ready());
        CHECK(hidReady());
        checkReleased();
    } else if (scenario == "unified_ble_home_burst") {
        ble_sdk::min_notify_interval_ms = 8;
        clock_ms += 20;
        for (int i = 1; i <= 10; ++i) previous->input += std::to_string(i) + " home\n";
        loop();
        for (int i = 1; i <= 10; ++i) {
            const std::string expected = std::to_string(i) + " ok";
            CHECK(previous->replied(expected.c_str()));
        }
        CHECK(ble_sdk::notify_failures == 0);
    } else if (scenario == "unified_ble_notify_failure") {
        ble_sdk::failReport = BleHid::Mouse;
        previous->input += "1 reset\n";
        loop();
        CHECK(previous->replied("1 ok"));
        CHECK(releasePending);
        CHECK(!hidReady());
        CHECK(mouse_buttons != 0);
        CHECK(!consumer_pressed);
        ble_sdk::failReport = 0;
        clock_ms += 20;
        loop();
        CHECK(hidReady());
        checkReleased();
    } else if (scenario == "unified_ble_owner_and_timeout") {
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
        pairPhone(4, false);
        loop();
        CHECK(hidReady());
        checkReleased();
    } else {
        CHECK(false);
    }
#else
    CHECK(false);
#endif
}
