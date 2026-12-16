#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <memory>
#include <sstream>
#include <string>
#include <vector>

#include "xenia/kernel/json/http_response_object_json.h"
#include "xenia/kernel/net/p2p_codec.h"
#include "xenia/kernel/net/stun_probe.h"
#include "xenia/kernel/util/url_utils.h"

namespace url = xe::kernel::util;
namespace stun = xe::kernel::net::stun;
namespace p2p = xe::kernel::systemlink::p2p;

namespace {

std::string ReadFile(const std::string& path) {
  std::ifstream in(path, std::ios::binary);
  assert(in.good());
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

std::vector<std::string> ParseCsvLikeFriendsUtil(std::string_view csv,
                                                 uint32_t limit = 0) {
  std::vector<std::string> out;
  auto trim = [](std::string_view sv) -> std::string {
    size_t start = 0;
    while (start < sv.size() &&
           (sv[start] == ' ' || sv[start] == '\t' || sv[start] == '\r' ||
            sv[start] == '\n')) {
      ++start;
    }
    size_t end = sv.size();
    while (end > start &&
           (sv[end - 1] == ' ' || sv[end - 1] == '\t' || sv[end - 1] == '\r' ||
            sv[end - 1] == '\n')) {
      --end;
    }
    return std::string(sv.substr(start, end - start));
  };

  size_t pos = 0;
  while (pos < csv.size()) {
    size_t line_end = csv.find_first_of("\r\n", pos);
    if (line_end == std::string_view::npos) line_end = csv.size();
    const std::string line = trim(csv.substr(pos, line_end - pos));
    pos = line_end;
    while (pos < csv.size() && (csv[pos] == '\r' || csv[pos] == '\n')) ++pos;
    if (line.empty() || line.front() == '#') continue;

    size_t tok = 0;
    while (tok <= line.size()) {
      size_t comma = line.find(',', tok);
      if (comma == std::string::npos) comma = line.size();
      std::string item = trim(std::string_view(line).substr(tok, comma - tok));
      if (!item.empty()) {
        out.push_back(std::move(item));
        if (limit != 0 && out.size() >= limit) return out;
      }
      tok = comma + 1;
    }
  }
  return out;
}

std::string BuildCsvLikeFriendsUtil(const std::vector<std::string>& items,
                                    uint32_t limit = 0) {
  std::string out;
  size_t count = 0;
  for (const auto& item : items) {
    if (limit != 0 && count >= limit) break;
    if (item.empty()) continue;
    if (!out.empty()) out.push_back(',');
    out.append(item);
    ++count;
  }
  return out;
}

void TestUrlUtils() {
  assert(url::UrlHasScheme("https://xenia-netplay-2a0298c0e3f4.herokuapp.com/"));
  assert(url::UrlHasScheme("http://192.168.0.1:36000/v1/whoami"));
  assert(!url::UrlHasScheme("192.168.0.1:36000/"));
  assert(!url::UrlHasScheme("://missing"));
  assert(!url::UrlHasScheme("1http://bad-start"));

  {
    const url::ParsedUrl p = url::UrlCrack(
        "https://user:p%40ss@api.example.com:8443/v1/title/123?k=v&x=1#top");
    assert(p.valid);
    assert(p.scheme == "https");
    assert(p.username == "user");
    assert(p.password == "p%40ss");
    assert(p.host == "api.example.com");
    assert(p.has_port && p.port == 8443);
    assert(p.port_str == "8443");
    assert(p.path == "/v1/title/123");
    assert(p.query == "?k=v&x=1");
    assert(p.fragment == "#top");
  }

  {
    const url::ParsedUrl p6 =
        url::UrlCrack("http://[2001:db8::1]:36000/v1/sessions");
    assert(p6.valid);
    assert(p6.scheme == "http");
    assert(p6.host == "2001:db8::1");
    assert(p6.has_port && p6.port == 36000);
    assert(p6.path == "/v1/sessions");
  }

  assert(!url::UrlCrack("").valid);
  assert(!url::UrlCrack("no-scheme.com/foo").valid);
  assert(!url::UrlCrack("http://host:99999/badport").valid);
  assert(!url::UrlCrack("http://host with space/path").valid);

  const std::string raw = "folder/save file+100%_test~AZaz09-.bin";
  const std::string encoded = url::UrlEncode(raw);
  assert(encoded.find(' ') == std::string::npos);
  assert(encoded.find('/') == std::string::npos);
  assert(encoded.find('+') == std::string::npos);
  assert(encoded.find("~AZaz09-") != std::string::npos);
  assert(url::UrlDecode(encoded) == raw);
  // Truncated/invalid % sequences stay literal.
  assert(url::UrlDecode("abc%2") == "abc%2");
  assert(url::UrlDecode("abc%ZZdef") == "abc%ZZdef");
}

void TestXLiveJsonHelpers() {
  const std::string err_json =
      R"({"message":"Session not found","error":"Not Found","statusCode":404})";
  auto backing =
      std::make_shared<std::vector<uint8_t>>(err_json.begin(), err_json.end());
  backing->push_back('\0');
  xe::kernel::response_data chunk;
  chunk.backing = backing;
  chunk.response = reinterpret_cast<char*>(backing->data());
  chunk.size = err_json.size();
  chunk.http_code = 404;

  xe::kernel::HTTPResponseObjectJSON resp(chunk);
  assert(resp.Deserialize(err_json));
  assert(resp.Message() == "Session not found");
  assert(resp.Error() == "Not Found");
  assert(resp.StatusCode() == 404);

  xe::kernel::HTTPResponseObjectJSON empty_obj({});
  assert(empty_obj.Deserialize("{}"));
  assert(empty_obj.Deserialize("[]"));
  assert(!empty_obj.Deserialize("not-json"));
}

void TestFriendsCsv() {
  const std::string csv =
      "# comment\n\n  0009000000000001 , 0009000000000002 ,\n"
      "0009000000000003 , 0009000000000004 \n";
  auto parsed = ParseCsvLikeFriendsUtil(csv, 3);
  assert(parsed.size() == 3);
  assert(parsed[0] == "0009000000000001");
  assert(parsed[1] == "0009000000000002");
  assert(parsed[2] == "0009000000000003");
  assert(BuildCsvLikeFriendsUtil(parsed) ==
         "0009000000000001,0009000000000002,0009000000000003");
}

void TestNatMapping() {
  // Xbox Live NAT levels: 1=Open, 2=Moderate, 3=Strict
  assert(stun::NatTypeToXboxLive(stun::NatType::Open) == 1);
  assert(stun::NatTypeToXboxLive(stun::NatType::Cone) == 2);
  assert(stun::NatTypeToXboxLive(stun::NatType::Symmetric) == 3);
  assert(stun::NatTypeToXboxLive(stun::NatType::Blocked) == 3);
  assert(stun::NatTypeToXboxLive(stun::NatType::Unknown) == 3);

  assert(p2p::ClampPortOffset(-50) == 0);
  assert(p2p::ClampPortOffset(150) == 150);
  assert(p2p::ClampPortOffset(9999) == p2p::kMaxPortOffset);

  assert(p2p::ApplyPortOffset(36000, 100) == 36100);
  assert(p2p::ReversePortOffset(36100, 100) == 36000);
  assert(p2p::ApplyPortOffset(88, 10) == 10098);
  assert(p2p::ReversePortOffset(10098, 10) == 88);
}

void TestSourceWiring(const std::string& cpp_root) {
  const std::string xlive =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/XLiveAPI.cpp");
  assert(xlive.find("DEFINE_int32(network_mode, 0,") != std::string::npos);
  assert(xlive.find("https://xenia-netplay-2a0298c0e3f4.herokuapp.com/") !=
         std::string::npos);
  assert(xlive.find("DEFINE_bool(upnp, false,") != std::string::npos);
  assert(xlive.find("HttpClient::PostBinary") != std::string::npos);
  assert(xlive.find("NatTraversalService::Instance()") != std::string::npos);
  assert(xlive.find("libcurl") == std::string::npos);

  const std::string xam_net =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xam/xam_net.cc");
  assert(xam_net.find("DEFINE_bool(\n    network_enabled, true,") !=
             std::string::npos ||
         xam_net.find("DEFINE_bool(network_enabled, true,") !=
             std::string::npos);
  assert(xam_net.find("xeCompleteNetSelectResume") != std::string::npos);
  assert(xam_net.find("util::UrlCrack") != std::string::npos);
  assert(xam_net.find("util::UrlDecode") != std::string::npos);
  assert(xam_net.find("libcurl") == std::string::npos);
  assert(xam_net.find("XLiveAPI::GetCurrentNetworkMode() != NETWORK_MODE::XBOXLIVE") !=
         std::string::npos);
  const auto title_xnaddr_pos =
      xam_net.find("dword_result_t NetDll_XNetGetTitleXnAddr_entry");
  const auto title_sl_pos = xam_net.find("IsSystemLinkLanMode()", title_xnaddr_pos);
  const auto title_off_pos =
      xam_net.find("XLiveAPI::GetCurrentNetworkMode() == NETWORK_MODE::OFFLINE", title_xnaddr_pos);
  assert(title_xnaddr_pos != std::string::npos &&
         title_sl_pos != std::string::npos &&
         title_off_pos != std::string::npos && title_sl_pos < title_off_pos);

  const std::string kernel_cmake =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/CMakeLists.txt");
  assert(kernel_cmake.find("util/http_client_android.cc") !=
         std::string::npos);
  assert(kernel_cmake.find("util/network_adapter_manager_android.cc") !=
         std::string::npos);
  assert(kernel_cmake.find("LibJuice::LibJuiceStatic") != std::string::npos);
  assert(kernel_cmake.find("libminiupnpc-static") != std::string::npos);
  assert(kernel_cmake.find("libcurl") == std::string::npos);
  assert(kernel_cmake.find("rapidcsv") == std::string::npos);

  const std::string root_dir = cpp_root + "/../../../..";
  const std::string bridge_kt = ReadFile(
      root_dir + "/emulator-core/src/main/java/xendroid/emulator/XLiveHttpBridge.kt");
  assert(bridge_kt.find("application/x-www-form-urlencoded") !=
         std::string::npos);

  const std::string friends =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/util/friends_util.cc");
  assert(friends.find("ParseDelimitedList") != std::string::npos);
  assert(friends.find("rapidcsv") == std::string::npos);

  const std::string user_profile_h =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xam/user_profile.h");
  assert(user_profile_h.find("EffectiveLiveSignin()") != std::string::npos);
  assert(user_profile_h.find("DECLARE_int32(network_mode)") ==
         std::string::npos);

  const std::string user_profile =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xam/user_profile.cc");
  assert(user_profile.find("UserProfile::EffectiveLiveSignin()") !=
         std::string::npos);
  assert(user_profile.find("ResolveEffectiveLiveSignin(") != std::string::npos);

  auto extract_between = [](const std::string& haystack,
                            const char* start_marker,
                            const char* end_marker) -> std::string {
    const auto start = haystack.find(start_marker);
    assert(start != std::string::npos);
    const auto end = haystack.find(end_marker, start);
    assert(end != std::string::npos && end > start);
    return haystack.substr(start, end - start);
  };

  const std::string profile_manager =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xam/profile_manager.cc");
  assert(profile_manager.find("UserProfile::EffectiveLiveSignin()") !=
         std::string::npos);
  assert(profile_manager.find("ResolveAccountOnlineXuid(xuid, updated, effective_live)") !=
         std::string::npos);
  assert(profile_manager.find("user_tracker_->RefreshGamerPuid();") !=
         std::string::npos);

  const std::string user_tracker =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xam/user_tracker.cc");
  assert(user_tracker.find("static_cast<int64_t>(user->GetOnlineXUID())") !=
         std::string::npos);
  assert(user_tracker.find("user->account_info_.GetOnlineXUID()") ==
         std::string::npos);
  assert(user_tracker.find("if (!cvars::network_enabled)") !=
         std::string::npos);
  assert(user_tracker.find("UserTracker::RefreshGamerPuid()") !=
         std::string::npos);
  assert(user_tracker.find("tracked_xuids_mutex_") != std::string::npos);
  const std::string refresh_puid_body = extract_between(
      user_tracker, "void UserTracker::RefreshGamerPuid()",
      "void UserTracker::ClearProperties()");
  assert(refresh_puid_body.find("prop_mutex") != std::string::npos);
  assert(refresh_puid_body.find("XPROPERTY_GAMER_PUID") != std::string::npos);
  assert(refresh_puid_body.find("spa_data_") == std::string::npos);
  assert(refresh_puid_body.find("AddProperty(") == std::string::npos);

  assert(xlive.find("NotifyLiveSigninChangeIfNeeded(") != std::string::npos);
  assert(xlive.find("tracker->RefreshGamerPuid();") != std::string::npos);

  const std::string xlive_ctor =
      extract_between(xlive, "XLiveAPI::XLiveAPI()", "XLiveAPI::~XLiveAPI()");
  assert(xlive_ctor.find("!cvars::network_enabled") != std::string::npos);
  assert(xlive_ctor.find("SetCurrentNetworkMode(NETWORK_MODE::OFFLINE)") !=
         std::string::npos);

  const std::string xlive_init_async =
      extract_between(xlive, "void XLiveAPI::InitAsync()", "void XLiveAPI::Shutdown()");
  assert(xlive_init_async.find("!cvars::network_enabled") != std::string::npos);
  assert(xlive_init_async.find("SetCurrentNetworkMode(NETWORK_MODE::OFFLINE)") !=
         std::string::npos);

  const std::string xlive_init =
      extract_between(xlive, "void XLiveAPI::Init()",
                      "NETWORK_MODE XLiveAPI::RefreshNetworkMode(");
  assert(xlive_init.find("GetCurrentNetworkMode() != mode_before_refresh") !=
         std::string::npos);
  assert(xlive_init.find("BroadcastNetworkStatus()") != std::string::npos);

  const std::string select_mode =
      extract_between(xlive, "bool XLiveAPI::SelectNetworkMode(",
                      "void XLiveAPI::SetXHttp(");
  const auto prev_live_pos = select_mode.find("prev_live");
  const auto stop_init_pos = select_mode.find("StopInitThread(false)");
  assert(prev_live_pos != std::string::npos &&
         stop_init_pos != std::string::npos && prev_live_pos < stop_init_pos);
  assert(select_mode.find("RefreshNetworkMode(lan_limit, false);") !=
         std::string::npos);

  const std::string refresh_mode =
      extract_between(xlive, "NETWORK_MODE XLiveAPI::RefreshNetworkMode(",
                      "XLiveAPI::InitState XLiveAPI::GetInitState()");
  assert(refresh_mode.find("adapter_manager->Initialize();") !=
         std::string::npos);
  assert(refresh_mode.find("wait_step < 260") != std::string::npos);
  assert(refresh_mode.find("ProbeNat(") != std::string::npos);
  assert(refresh_mode.find("mode_epoch_.load") != std::string::npos);
  assert(refresh_mode.find("if (notify_live_change && !cancelled && !IsInitCancelled())") !=
         std::string::npos);
  assert(refresh_mode.find("NotifyLiveSigninChangeIfNeeded(prev_live)") !=
         std::string::npos);

  const std::string get_whoami = extract_between(
      xlive, "sockaddr_in XLiveAPI::Getwhoami(", "void XLiveAPI::DownloadPortMappings()");
  assert(get_whoami.find("Get(endpoint, 12)") != std::string::npos);

  const std::string get_xnaddr = extract_between(
      xlive, "void XLiveAPI::IpGetConsoleXnAddr(",
      "void XLiveAPI::GetXnAddrFromSessionObject(");
  const std::string get_xnaddr_live = extract_between(
      get_xnaddr, "if (user_tracker->LoggedInToLive() && xbl_api)",
      "else if (GetCurrentNetworkMode() == NETWORK_MODE::LAN");
  assert(get_xnaddr_live.find("adapter_local_ip.sin_addr") !=
         std::string::npos);

  assert(xlive.find("desired_network_mode_") != std::string::npos);
  assert(xlive.find("XLiveAPI::GetDesiredNetworkMode()") != std::string::npos);
  assert(xlive.find("mode_epoch_") != std::string::npos);

  const std::string emulator_cc =
      ReadFile(cpp_root + "/xenia/src/xenia/emulator.cc");
  assert(emulator_cc.find("network_adapter_manager_->Initialize();") !=
         std::string::npos);

  const std::string adapter_hdr = ReadFile(
      cpp_root + "/xenia/src/xenia/kernel/util/network_adapter_manager_android.h");
  assert(adapter_hdr.find("GetSelectedAdapterLocalIP() const override;") !=
         std::string::npos);
  assert(adapter_hdr.find("IsSelectedAdapterWANRouting() const override;") !=
         std::string::npos);

  const std::string adapter_mgr = ReadFile(
      cpp_root + "/xenia/src/xenia/kernel/util/network_adapter_manager_android.cc");
  assert(adapter_mgr.find("adapter_mutex_") != std::string::npos);

  const std::string periodic_maint = extract_between(
      user_tracker, "void UserTracker::PeriodicMaintenance(",
      "if (!xbox_live_api->IsConnectedToServer())");
  assert(periodic_maint.find("GetDesiredNetworkMode()") != std::string::npos);
  assert(periodic_maint.find("InitState::Pending") != std::string::npos);
  assert(periodic_maint.find("live_maintenance_.Step(") != std::string::npos);
  const auto recover_pos = periodic_maint.find("SelectNetworkMode(");
  assert(recover_pos != std::string::npos);
  assert(periodic_maint.find("static_cast<uint32_t>(desired_mode), false)",
                             recover_pos) != std::string::npos);
  assert(periodic_maint.find("SelectNetworkMode(NETWORK_MODE::LAN, false)") !=
         std::string::npos);

  const std::string stop_maint = extract_between(
      user_tracker, "void UserTracker::StopPeriodicMaintenance(",
      "void UserTracker::SetupDefaultProfileSettings(");
  assert(stop_maint.find("live_maintenance_.Reset()") != std::string::npos);

  const std::string xlive_dtor = extract_between(
      xlive, "XLiveAPI::~XLiveAPI()", "void XLiveAPI::IpGetConsoleXnAddr(");
  assert(xlive_dtor.find("SetCurrentNetworkMode(") != std::string::npos);
  assert(xlive_dtor.find("desired_network_mode_.load") != std::string::npos);
}

}  // namespace

int main(int argc, char** argv) {
  TestUrlUtils();
  TestXLiveJsonHelpers();
  TestFriendsCsv();
  TestNatMapping();
  if (argc > 1 && argv[1] && argv[1][0] != '\0') {
    TestSourceWiring(argv[1]);
  }
  std::puts("netplay_url_xlive_test: PASS");
  return 0;
}
