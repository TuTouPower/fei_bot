// Host-side probe for pairing_window.h (180s BLE pairing window and 8s button reset).
#include <cassert>
#include <cstdint>
#include <iostream>
#include <limits>
#include <string>

#include "pairing_window.h"

int main(int argc, char **argv) {
  if (argc < 2) return 2;
  const std::string scenario = argv[1];

  if (scenario == "unbound_window_lifecycle") {
    aifei::PairingWindow pw;
    pw.begin("", 1000);
    assert(!pw.hasOwner());
    assert(pw.pairingWindowOpen(1000));
    assert(pw.pairingWindowRemainingMs(1000) == 180000);
    assert(pw.pairingWindowRemainingSec(1000) == 180);
    assert(pw.shouldAdvertise(1000));
    assert(pw.allowsConnection(1000));
    assert(pw.canClaimOwner(1000));
    assert(pw.allowsSecurityRequest("aa:bb:cc:dd:ee:01", "aa:bb:cc:dd:ee:01", 1000));

    assert(pw.pairingWindowOpen(180999));
    assert(pw.pairingWindowRemainingMs(180999) == 1);
    assert(pw.pairingWindowRemainingSec(180999) == 1);
    assert(pw.canClaimOwner(180999));

    assert(!pw.pairingWindowOpen(181000));
    assert(pw.pairingWindowRemainingMs(181000) == 0);
    assert(pw.pairingWindowRemainingSec(181000) == 0);
    assert(!pw.shouldAdvertise(181000));
    assert(!pw.allowsConnection(181000));
    assert(!pw.canClaimOwner(181000));
    assert(!pw.allowsSecurityRequest("aa:bb:cc:dd:ee:01", "aa:bb:cc:dd:ee:01", 181000));

    // Must remain latched closed even if millis() wraps around 32-bit boundary.
    assert(!pw.pairingWindowOpen(1000));
    assert(!pw.shouldAdvertise(1000));
    assert(!pw.allowsConnection(1000));
    assert(!pw.canClaimOwner(1000));
    return 0;
  }

  if (scenario == "claim_owner_and_reject_stranger") {
    aifei::PairingWindow pw;
    pw.begin("", 500);
    assert(pw.canClaimOwner(5000));
    assert(pw.claimOwner("12:34:56:78:9a:bc", 5000));
    assert(pw.hasOwner());
    assert(pw.owner() == "12:34:56:78:9a:bc");
    assert(!pw.pairingWindowOpen(5000));
    assert(pw.pairingWindowRemainingSec(5000) == 0);
    assert(pw.shouldAdvertise(5000));
    assert(pw.shouldAdvertise(500000));
    assert(pw.allowsConnection(500000));
    assert(!pw.canClaimOwner(500000));
    assert(pw.matchesOwner("aa:bb:cc:00:00:01", "12:34:56:78:9a:bc"));
    assert(pw.allowsSecurityRequest("aa:bb:cc:00:00:01", "12:34:56:78:9a:bc", 500000));
    assert(!pw.matchesOwner("aa:bb:cc:00:00:02", "aa:bb:cc:00:00:02"));
    assert(!pw.allowsSecurityRequest("aa:bb:cc:00:00:02", "aa:bb:cc:00:00:02", 500000));
    return 0;
  }

  if (scenario == "boot_with_stored_owner_and_reopen_wrap") {
    aifei::PairingWindow pw;
    pw.begin("11:22:33:44:55:66", 0);
    assert(pw.hasOwner());
    assert(!pw.pairingWindowOpen(0));
    assert(pw.pairingWindowRemainingSec(0) == 0);
    assert(pw.shouldAdvertise(0));
    assert(pw.allowsConnection(300000));
    assert(!pw.allowsSecurityRequest("99:88:77:66:55:44", "99:88:77:66:55:44", 300000));

    const uint32_t nearWrap = std::numeric_limits<uint32_t>::max() - 10000U;
    pw.reopenWindow(nearWrap);
    assert(!pw.hasOwner());
    assert(pw.owner().empty());
    assert(pw.pairingWindowOpen(nearWrap));
    assert(pw.pairingWindowRemainingSec(nearWrap) == 180);
    // 20,000 ms later (wrapped past UINT32_MAX): 160s remaining.
    const uint32_t wrappedOpen = nearWrap + 20000U;
    assert(pw.pairingWindowOpen(wrappedOpen));
    assert(pw.pairingWindowRemainingMs(wrappedOpen) == 160000U);
    assert(pw.pairingWindowRemainingSec(wrappedOpen) == 160U);
    // 180,000 ms after nearWrap -> closed.
    const uint32_t wrappedClosed = nearWrap + 180000U;
    assert(!pw.pairingWindowOpen(wrappedClosed));
    assert(pw.pairingWindowRemainingSec(wrappedClosed) == 0U);
    return 0;
  }

  if (scenario == "button_reset_threshold_and_voice_guard") {
    aifei::PairingResetButton btn;
    // Short press (7999ms after 20ms debounce) does not trigger.
    assert(!btn.poll(true, false, false, 100));
    assert(!btn.poll(true, false, false, 120));   // debounced press start at 120
    assert(!btn.poll(true, false, false, 8119));  // 7999ms held
    assert(!btn.poll(false, false, false, 8120));
    assert(!btn.poll(false, false, false, 8150));

    // Continuous 8000ms hold when idle triggers exactly once per press.
    assert(!btn.poll(true, false, false, 9000));
    assert(!btn.poll(true, false, false, 9020));   // debounced press start at 9020
    assert(!btn.poll(true, false, false, 17019));  // 7999ms
    assert(btn.poll(true, false, false, 17020));   // 8000ms -> fires!
    assert(!btn.poll(true, false, false, 18000));  // latched until release
    assert(!btn.poll(false, false, false, 18050));
    assert(!btn.poll(false, false, false, 18080));

    // Press during active speech recording does NOT trigger even past 8000ms,
    // and remains blocked for the rest of that press after speech ends.
    assert(!btn.poll(true, false, false, 20000));
    assert(!btn.poll(true, true, true, 20020));
    assert(!btn.poll(true, true, true, 28500));
    assert(!btn.poll(true, false, false, 29000));
    assert(!btn.poll(false, false, false, 29100));
    assert(!btn.poll(false, false, false, 29130));

    // New idle press after release works again.
    assert(!btn.poll(true, false, false, 30000));
    assert(!btn.poll(true, false, false, 30020));
    assert(btn.poll(true, false, false, 38020));
    return 0;
  }

  std::cerr << "unknown scenario\n";
  return 2;
}
