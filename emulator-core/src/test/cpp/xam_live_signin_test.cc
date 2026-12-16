// Offline Xbox Live sign-in semantics (xenia/kernel/xam/user_signin_util.h):
// local profiles stay non-Live by default in Offline/System Link modes, while
// per-title live_signin quirks or Xbox Live (Netplay) enable Live sign-in in
// memory with collision-free deterministic 0x0009... online XUIDs (mixing all
// 64 bits of offline_xuid so profiles sharing the device MAC never collide),
// Gold tier fallback, and combined cached + reserved user flags without mutating
// the Account struct on disk.

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <set>

#define FMT_HEADER_ONLY 1
#include "xenia/kernel/xam/user_signin_util.h"

namespace {

int failures = 0;

void expect(bool ok, const char* what) {
  if (!ok) {
    std::fprintf(stderr, "FAILED: %s\n", what);
    ++failures;
  }
}

void CheckDerivedXuidFormat(uint64_t online_xuid, const char* label) {
  expect((online_xuid >> 48) == 0x0009ULL, label);
  expect((online_xuid & 0x7FFFFFFFULL) != 0, label);
  expect((online_xuid & 0x0000FFFF80000000ULL) == 0, label);
}

}  // namespace

int main() {
  using namespace xe;
  using namespace xe::kernel::xam;

  constexpr uint64_t kOfflineXuid = 0xE0300000125014AFULL;
  X_XAMACCOUNTINFO account = {};
  const X_XAMACCOUNTINFO untouched = account;

  // 1. Default offline profile (effective live_signin = false): must remain
  // non-Live so titles that try connecting to Xbox Live servers stay offline.
  expect(!ResolveAccountLiveEnabled(account, false),
         "offline profile without override is not Live-enabled");
  expect(ResolveAccountOnlineXuid(kOfflineXuid, account, false) == 0,
         "offline profile has no online XUID");
  expect(ResolveAccountSubscriptionTier(account, false) ==
             X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierNone,
         "offline profile has no subscription tier");
  expect((ResolveAccountUserFlags(account, false) &
          X_XAMACCOUNTINFO::AccountReservedFlags::kLiveEnabled) == 0,
         "offline profile user flags omit kLiveEnabled");

  // 2. Per-title live_signin = true quirk (e.g. Fight Night Champion 45410915):
  // enables Live sign-in in memory regardless of network_mode, yields a valid
  // deterministic 0x0009... online XUID and Gold tier without mutating disk bytes.
  expect(ResolveEffectiveLiveSignin(true, false, 0),
         "per-title live_signin quirk overrides network_mode and network_enabled");
  const uint64_t derived_online = DeriveOfflineLiveXuid(kOfflineXuid);
  CheckDerivedXuidFormat(derived_online,
                         "derived online XUID uses 0x00090000 + 31-bit non-zero id");
  expect(DeriveOfflineLiveXuid(kOfflineXuid) == derived_online,
         "derived online XUID is deterministic across launches");
  expect(ResolveAccountLiveEnabled(account, true),
         "live_signin override enables Live in memory");
  expect(ResolveAccountOnlineXuid(kOfflineXuid, account, true) ==
             derived_online,
         "live_signin override exposes derived online XUID");
  expect(ResolveAccountSubscriptionTier(account, true) ==
             X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierGold,
         "live_signin override defaults unset tier to Gold (6)");

  const uint32_t live_flags = ResolveAccountUserFlags(account, true);
  expect((live_flags & X_XAMACCOUNTINFO::AccountReservedFlags::kLiveEnabled) !=
             0,
         "XamUserGetUserFlags includes kLiveEnabled reserved bit");
  expect(((live_flags &
           X_XAMACCOUNTINFO::AccountUserFlags::kSubscriptionTierMask) >>
          20) ==
             X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierGold,
         "XamUserGetUserFlags includes Gold subscription tier");
  expect(std::memcmp(&account, &untouched, sizeof(account)) == 0,
         "live_signin override never mutates on-disk Account bytes");

  // 3. Out-of-box Netplay: enabling Xbox Live (network_mode = 2,
  // network_enabled = true) activates Live sign-in in memory automatically even
  // when live_signin cvar is false, without changing Offline/System Link modes
  // or touching on-disk Account bytes.
  expect(!ResolveEffectiveLiveSignin(false, true, 0),
         "Offline mode (0) leaves local profiles offline");
  expect(!ResolveEffectiveLiveSignin(false, true, 1),
         "System Link mode (1) leaves local profiles offline");
  expect(!ResolveEffectiveLiveSignin(false, true, -1),
         "Out-of-range negative network_mode (-1) leaves local profiles offline");
  expect(!ResolveEffectiveLiveSignin(false, true, 3),
         "Out-of-range network_mode (3) leaves local profiles offline");
  expect(ResolveEffectiveLiveSignin(true, false, -1),
         "per-title live_signin overrides even out-of-range network_mode");
  expect(!ResolveEffectiveLiveSignin(false, false, kNetworkModeXboxLive),
         "network_enabled = false suppresses Netplay Live sign-in");

  const bool netplay_live =
      ResolveEffectiveLiveSignin(false, true, kNetworkModeXboxLive);
  expect(netplay_live, "Xbox Live mode (2) activates out-of-box Live sign-in");
  expect(ResolveAccountLiveEnabled(account, netplay_live),
         "local profile becomes Live-enabled under Xbox Live Netplay");
  expect(ResolveAccountOnlineXuid(kOfflineXuid, account, netplay_live) ==
             derived_online,
         "local profile exposes deterministic online XUID under Netplay");
  expect(ResolveAccountSubscriptionTier(account, netplay_live) ==
             X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierGold,
         "local profile gets Gold tier under Netplay");
  expect((ResolveAccountUserFlags(account, netplay_live) &
          X_XAMACCOUNTINFO::AccountReservedFlags::kLiveEnabled) != 0,
         "local profile user flags include kLiveEnabled under Netplay");
  expect(std::memcmp(&account, &untouched, sizeof(account)) == 0,
         "Netplay Live sign-in never mutates on-disk Account bytes");

  // Disk Live-enabled profile keeps its own xuid_online and explicit tier both
  // with live_signin_override=false and under Netplay (true).
  X_XAMACCOUNTINFO disk_live = {};
  constexpr uint64_t kStoredOnline = 0x0009000076543210ULL;
  disk_live.ToggleLiveFlag(true);
  disk_live.xuid_online = kStoredOnline;
  disk_live.SetSubscriptionTier(
      X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierSilver);
  for (const bool live_override : {false, netplay_live}) {
    expect(ResolveAccountLiveEnabled(disk_live, live_override),
           "disk Live profile stays Live-enabled regardless of override");
    expect(ResolveAccountOnlineXuid(kOfflineXuid, disk_live, live_override) ==
               kStoredOnline,
           "disk Live profile retains stored online XUID");
    expect(ResolveAccountSubscriptionTier(disk_live, live_override) ==
               X_XAMACCOUNTINFO::AccountSubscriptionTier::kSubscriptionTierSilver,
           "disk Live profile retains explicit Silver subscription tier");
    const uint32_t disk_cached_tier =
        (ResolveAccountCachedFlags(disk_live, live_override) &
         X_XAMACCOUNTINFO::AccountUserFlags::kSubscriptionTierMask) >>
        20;
    const uint32_t disk_user_tier =
        (ResolveAccountUserFlags(disk_live, live_override) &
         X_XAMACCOUNTINFO::AccountUserFlags::kSubscriptionTierMask) >>
        20;
    expect(disk_cached_tier ==
               static_cast<uint32_t>(
                   X_XAMACCOUNTINFO::AccountSubscriptionTier::
                       kSubscriptionTierSilver),
           "disk Live cached flags preserve explicit Silver tier");
    expect(disk_user_tier ==
               static_cast<uint32_t>(
                   X_XAMACCOUNTINFO::AccountSubscriptionTier::
                       kSubscriptionTierSilver),
           "disk Live user flags preserve explicit Silver tier");
  }

  // Disk Live profile with unset xuid_online (0) falls back deterministically.
  X_XAMACCOUNTINFO disk_live_zero_xuid = {};
  disk_live_zero_xuid.ToggleLiveFlag(true);
  disk_live_zero_xuid.xuid_online = 0;
  expect(ResolveAccountOnlineXuid(kOfflineXuid, disk_live_zero_xuid, false) ==
             derived_online,
         "disk Live profile with zero xuid_online falls back deterministically (override=false)");
  expect(ResolveAccountOnlineXuid(kOfflineXuid, disk_live_zero_xuid,
                                  netplay_live) == derived_online,
         "disk Live profile with zero xuid_online falls back deterministically (Netplay=true)");

  // 4. Multi-profile collision regression: local profiles created on the same
  // device share identical low 32 bits (mac[2..5]) and differ only in bits
  // 47..32 (random_u16). Derived online XUIDs must mix all 64 bits and be distinct.
  constexpr uint64_t kProfileA = 0xE000123452AABBCCULL;
  constexpr uint64_t kProfileB = 0xE000567852AABBCCULL;
  constexpr uint64_t kZeroLow = 0xE000000000000000ULL;
  constexpr uint64_t kMaxHighZeroLow = 0xE000FFFF00000000ULL;
  const uint64_t online_a = DeriveOfflineLiveXuid(kProfileA);
  const uint64_t online_b = DeriveOfflineLiveXuid(kProfileB);
  const uint64_t online_z0 = DeriveOfflineLiveXuid(kZeroLow);
  const uint64_t online_z1 = DeriveOfflineLiveXuid(kMaxHighZeroLow);
  CheckDerivedXuidFormat(online_a, "kProfileA derived format valid");
  CheckDerivedXuidFormat(online_b, "kProfileB derived format valid");
  CheckDerivedXuidFormat(online_z0, "kZeroLow derived format valid");
  CheckDerivedXuidFormat(online_z1, "kMaxHighZeroLow derived format valid");
  const std::set<uint64_t> unique_xuids = {online_a, online_b, online_z0,
                                           online_z1};
  expect(unique_xuids.size() == 4,
         "profiles sharing mac[2..5] or zero low bits derive distinct online XUIDs");

  // 5. Startup kXNotifyLive notification helper (Halo: Reach / Live titles).
  {
    const auto offline_disabled =
        ResolveLiveStartupNotifications(false, kNetworkModeXboxLive);
    expect(offline_disabled.connection_status == 0x001510F1u &&
               offline_disabled.link_state == 0u,
           "network_enabled=false emits disconnected + link down");

    const auto offline_mode =
        ResolveLiveStartupNotifications(true, kNetworkModeOffline);
    expect(offline_mode.connection_status == 0x001510F1u &&
               offline_mode.link_state == 0u,
           "Offline mode emits disconnected + link down");

    const auto lan_mode = ResolveLiveStartupNotifications(true, kNetworkModeLan);
    expect(lan_mode.connection_status == 0x001510F1u &&
               lan_mode.link_state == 1u,
           "LAN mode emits disconnected + link up");

    const auto live_mode =
        ResolveLiveStartupNotifications(true, kNetworkModeXboxLive);
    expect(live_mode.connection_status == 0x001510F0u &&
               live_mode.link_state == 1u,
           "Xbox Live mode emits connection established + link up");

    const auto invalid_mode = ResolveLiveStartupNotifications(true, 99);
    expect(invalid_mode.connection_status == 0x001510F1u &&
               invalid_mode.link_state == 0u,
           "Out-of-range network_mode falls back to disconnected + link down");
  }

  // 6. XamUserGetXUID resolution (#236 Halo 3 regression guard).
  {
    uint64_t out_xuid = 0xDEADBEEFULL;
    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, false,
                                X_USER_XUID_ONLINE, &out_xuid) ==
                   X_E_NO_SUCH_USER &&
               out_xuid == 0,
           "offline user querying X_USER_XUID_ONLINE gets X_E_NO_SUCH_USER and 0");

    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, false,
                                X_USER_XUID_ONLINE | X_USER_XUID_OFFLINE,
                                &out_xuid) == X_E_SUCCESS &&
               out_xuid == kOfflineXuid,
           "offline user querying ONLINE|OFFLINE gets offline XUID");

    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, true,
                                X_USER_XUID_ONLINE | X_USER_XUID_OFFLINE,
                                &out_xuid) == X_E_SUCCESS &&
               out_xuid == derived_online,
           "Live user querying ONLINE|OFFLINE prefers online XUID");

    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, true,
                                X_USER_XUID_OFFLINE, &out_xuid) == X_E_SUCCESS &&
               out_xuid == kOfflineXuid,
           "Live user querying X_USER_XUID_OFFLINE gets offline XUID");

    out_xuid = 0x1234ULL;
    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, true,
                                X_USER_XUID_GUEST, &out_xuid) ==
                   X_E_NO_SUCH_USER &&
               out_xuid == 0,
           "X_USER_XUID_GUEST returns X_E_NO_SUCH_USER and zeroes out_xuid");

    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, true,
                                X_USER_XUID_ONLINE, nullptr) == X_E_SUCCESS,
           "ResolveGetXuidResult handles null out_xuid cleanly on success (Live)");
    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, false,
                                X_USER_XUID_OFFLINE, nullptr) == X_E_SUCCESS,
           "ResolveGetXuidResult handles null out_xuid cleanly on success (offline)");
    expect(ResolveGetXuidResult(kOfflineXuid, derived_online, false,
                                X_USER_XUID_ONLINE, nullptr) == X_E_NO_SUCH_USER,
           "ResolveGetXuidResult handles null out_xuid cleanly on X_E_NO_SUCH_USER");
  }

  if (failures == 0) {
    std::printf("xam_live_signin_test: ok\n");
  }
  return failures == 0 ? 0 : 1;
}
