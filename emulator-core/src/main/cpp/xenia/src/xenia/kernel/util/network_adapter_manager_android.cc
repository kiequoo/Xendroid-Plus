/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/util/network_adapter_manager_android.h"

#include <algorithm>
#include <cctype>
#include <cstring>

#if !defined(XE_PLATFORM_WIN32)
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#endif

#include "xenia/base/cvar.h"
#include "xenia/base/logging.h"
#include "xenia/base/string_util.h"

DEFINE_string(network_interface, "", "Network Interface Identifier", "Live");

DECLARE_string(systemlink_address);

namespace xe {
namespace kernel {

namespace {

bool ParseIpv4Sockaddr(const std::string& ip_text, sockaddr_in* out) {
  in_addr addr = {};
  if (inet_pton(AF_INET, ip_text.c_str(), &addr) != 1 || addr.s_addr == 0) {
    return false;
  }
  *out = {};
  out->sin_family = AF_INET;
  out->sin_addr = addr;
  return true;
}

std::string ReadOptionalCvarString(const char* name) {
  if (!cvar::ConfigVars) {
    return {};
  }
  auto it = cvar::ConfigVars->find(name);
  if (it == cvar::ConfigVars->end() || !it->second) {
    return {};
  }
  auto* typed = dynamic_cast<cvar::ConfigVar<std::string>*>(it->second);
  if (!typed || !typed->current_value()) {
    return {};
  }
  return *typed->current_value();
}

std::vector<std::string> SplitList(std::string_view text) {
  std::vector<std::string> out;
  size_t pos = 0;
  while (pos < text.size()) {
    size_t next = text.find_first_of(",; ", pos);
    if (next == std::string_view::npos) {
      next = text.size();
    }
    std::string item = xe::string_util::trim(std::string(text.substr(pos, next - pos)));
    if (!item.empty()) {
      out.push_back(std::move(item));
    }
    pos = next + 1;
  }
  return out;
}

}  // namespace

NetworkAdapterManager::NetworkAdapterManager() = default;

void NetworkAdapterManager::DiscoverAdaptersLocked() {
  adapters_.clear();

  auto add_entry = [&](const std::string& id, const std::string& name,
                       const sockaddr_in& addr, bool wan) {
    for (const auto& existing : adapters_) {
      if (existing.identifier == id ||
          existing.addr.sin_addr.s_addr == addr.sin_addr.s_addr) {
        return;
      }
    }
    adapters_.push_back({id, name, addr, wan});
  };

  // 1. Android ConnectivityManager-supplied addresses (systemlink_local_addrs)
  const std::string local_addrs_raw =
      ReadOptionalCvarString("systemlink_local_addrs");
  uint32_t idx = 0;
  for (const auto& token : SplitList(local_addrs_raw)) {
    std::string id;
    std::string ip = token;
    const size_t eq = token.find('=');
    if (eq != std::string::npos) {
      id = xe::string_util::trim(token.substr(0, eq));
      ip = xe::string_util::trim(token.substr(eq + 1));
    }
    sockaddr_in sa = {};
    if (ParseIpv4Sockaddr(ip, &sa)) {
      if (id.empty()) {
        id = fmt::format("android{}", idx);
      }
      const bool is_loopback = (ntohl(sa.sin_addr.s_addr) >> 24) == 127;
      add_entry(id, id, sa, !is_loopback);
      ++idx;
    }
  }

  // 2. Explicit systemlink_address cvar.
  if (!cvars::systemlink_address.empty()) {
    sockaddr_in sa = {};
    const std::string trimmed = xe::string_util::trim(cvars::systemlink_address);
    if (ParseIpv4Sockaddr(trimmed, &sa)) {
      const bool is_loopback = (ntohl(sa.sin_addr.s_addr) >> 24) == 127;
      add_entry("systemlink", "systemlink", sa, !is_loopback);
    }
  }

  // 3. POSIX getifaddrs() (API 24+ bionic) — finds wlan0 / rmnet / tun0 etc.
#if !defined(XE_PLATFORM_WIN32)
  ifaddrs* interfaces = nullptr;
  if (getifaddrs(&interfaces) == 0 && interfaces) {
    for (ifaddrs* ifa = interfaces; ifa; ifa = ifa->ifa_next) {
      if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) {
        continue;
      }
      if (!(ifa->ifa_flags & IFF_UP) || (ifa->ifa_flags & IFF_LOOPBACK)) {
        continue;
      }
      const auto* sin = reinterpret_cast<const sockaddr_in*>(ifa->ifa_addr);
      if (sin->sin_addr.s_addr == 0) {
        continue;
      }
      const std::string if_name = ifa->ifa_name ? ifa->ifa_name : "net";
      add_entry(if_name, if_name, *sin, true);
    }
    freeifaddrs(interfaces);
  }
#endif

  // 4. Safe fallback to loopback if no external interface was reported.
  if (adapters_.empty()) {
    sockaddr_in lo = {};
    if (ParseIpv4Sockaddr("127.0.0.1", &lo)) {
      add_entry("lo", "lo", lo, false);
    }
  }
}

void NetworkAdapterManager::Initialize() {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  InitializeLocked();
}

void NetworkAdapterManager::InitializeLocked() {
  DiscoverAdaptersLocked();

  if (adapters_.empty()) {
    ResetSelectedAdapterLocked();
    XELOGI("NetworkAdapterManager: No network interfaces available.");
    return;
  }

  if (SelectSavedNetworkAdapterLocked()) {
    XELOGI("{}", GetSelectedAdapterDescriptionLocked());
    return;
  }

  // Prefer WAN-routing interface (e.g. wlan0 / Android link), else first entry.
  const AdapterEntry* best = &adapters_.front();
  for (const auto& entry : adapters_) {
    if (entry.wan_routing) {
      best = &entry;
      break;
    }
  }
  SelectAdapterByIdentifierLocked(best->identifier);
  XELOGI("{}", GetSelectedAdapterDescriptionLocked());
}

void NetworkAdapterManager::SelectBestInterface() {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  ResetSelectedAdapterLocked();
  InitializeLocked();
}

bool NetworkAdapterManager::SelectAdapterByIdentifierLocked(
    const std::string& identifier) {
  for (const auto& entry : adapters_) {
    if (entry.identifier == identifier || entry.name == identifier) {
      local_ip_ = entry.addr;
      is_WAN_routing_ = entry.wan_routing;
      selected_identifier_ = entry.identifier;
      OVERRIDE_string(network_interface, entry.identifier);
      return true;
    }
  }
  return false;
}

void NetworkAdapterManager::SetSelectedAdapterIdentifier(
    const std::string adapter_identifier) {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  ResetSelectedAdapterLocked();
  if (adapters_.empty()) {
    DiscoverAdaptersLocked();
  }
  SelectAdapterByIdentifierLocked(adapter_identifier);
  XELOGI("{}", GetSelectedAdapterDescriptionLocked());
}

std::string NetworkAdapterManager::GetSelectedAdapterIdentifier() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return selected_identifier_.empty() ? cvars::network_interface
                                      : selected_identifier_;
}

std::string NetworkAdapterManager::GetSelectedAdapterDescriptionLocked() const {
  const std::string& identifier =
      selected_identifier_.empty() ? cvars::network_interface
                                   : selected_identifier_;
  return fmt::format("Network Interface: {} {} {}", identifier,
                     ip_to_string(local_ip_),
                     is_WAN_routing_ ? "(WAN Routing)" : "(Non-WAN Routing)");
}

std::string NetworkAdapterManager::GetSelectedAdapterDescription() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return GetSelectedAdapterDescriptionLocked();
}

std::string NetworkAdapterManager::GetSelectedAdapterLocalIPString() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return ip_to_string(local_ip_);
}

std::unordered_map<std::string, std::string>
NetworkAdapterManager::GetAdaptersIdentifiers() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  std::unordered_map<std::string, std::string> result;
  for (const auto& entry : adapters_) {
    result[entry.identifier] = entry.name;
  }
  return result;
}

bool NetworkAdapterManager::IsInterfaceSelected() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return local_ip_.sin_addr.s_addr != 0;
}

sockaddr_in NetworkAdapterManager::GetSelectedAdapterLocalIP() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return local_ip_;
}

bool NetworkAdapterManager::IsSelectedAdapterWANRouting() const {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return is_WAN_routing_;
}

void NetworkAdapterManager::ResetSelectedAdapterLocked() {
  local_ip_ = {};
  is_WAN_routing_ = false;
  selected_identifier_.clear();
  OVERRIDE_string(network_interface, "");
}

void NetworkAdapterManager::ResetSelectedAdapter() {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  ResetSelectedAdapterLocked();
}

bool NetworkAdapterManager::IsInterfaceWANRouting(
    const sockaddr_in interface_addr) {
  const uint32_t host_ip = ntohl(interface_addr.sin_addr.s_addr);
  return host_ip != 0 && (host_ip >> 24) != 127;
}

bool NetworkAdapterManager::SelectSavedNetworkAdapterLocked() {
  if (cvars::network_interface.empty()) {
    return false;
  }
  return SelectAdapterByIdentifierLocked(cvars::network_interface);
}

bool NetworkAdapterManager::SelectSavedNetworkAdapter() {
  std::lock_guard<std::mutex> lock(adapter_mutex_);
  return SelectSavedNetworkAdapterLocked();
}

}  // namespace kernel
}  // namespace xe
