/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/net/upnp_manager.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>

#include "igd_desc_parse.h"
#include "miniupnpc.h"
#include "upnpcommands.h"
#include "upnperrors.h"
#include "xenia/base/logging.h"

namespace xe {
namespace kernel {
namespace net {

namespace {

constexpr const char* kDefaultLeaseSeconds = "3600";
constexpr int kUpnpErrConflictInMapping = 718;
constexpr int kUpnpErrOnlyPermanentLeases = 725;
constexpr uint16_t kConflictScanWindow = 16;

std::string SafeStr(const char* s) { return s ? std::string(s) : std::string(); }

}  // namespace

const char* IgdStatusName(IgdStatus status) {
  switch (status) {
    case IgdStatus::NotSearched:
      return "not_searched";
    case IgdStatus::NoIgd:
      return "no_igd";
    case IgdStatus::Connected:
      return "connected";
    case IgdStatus::PrivateIpIgd:
      return "private_ip_igd";
    case IgdStatus::Disconnected:
      return "disconnected";
    case IgdStatus::UnknownDevice:
      return "unknown_device";
    default:
      return "unknown";
  }
}

struct UpnpManager::IgdState {
  UPNPUrls urls = {};
  IGDdatas data = {};
  bool urls_initialized = false;
};

UpnpManager::UpnpManager() : igd_(std::make_unique<IgdState>()) {}

UpnpManager::~UpnpManager() { Shutdown(); }

void UpnpManager::SetLocalIpv6(const std::string& local_v6) {
  std::lock_guard<std::mutex> lock(mutex_);
  local_v6_ = local_v6;
}

void UpnpManager::ResetIgdLocked() {
  if (igd_->urls_initialized) {
    FreeUPNPUrls(&igd_->urls);
    igd_->urls_initialized = false;
  }
  std::memset(&igd_->urls, 0, sizeof(igd_->urls));
  std::memset(&igd_->data, 0, sizeof(igd_->data));
  lan_addr_.clear();
  wan_addr_.clear();
}

bool UpnpManager::Discover(const std::string& local_v4, int delay_ms) {
  std::lock_guard<std::mutex> lock(mutex_);
  ResetIgdLocked();
  last_error_.clear();

  int err = UPNPDISCOVER_SUCCESS;
  const char* multicast_if = local_v4.empty() ? nullptr : local_v4.c_str();
  // Passing minissdpdsock="" skips /var/run/minissdpd.sock probing on
  // Android/Linux so discovery does not stall or log ENOENT.
  UPNPDev* devlist = upnpDiscover(delay_ms, multicast_if, "",
                                  UPNP_LOCAL_PORT_ANY, 0, 2, &err);
  if (!devlist) {
    status_ = IgdStatus::NoIgd;
    last_error_ = "upnpDiscover returned no devices (err=" +
                  std::to_string(err) + ")";
    XELOGI("UPnP: {}", last_error_);
    return false;
  }

  char lanaddr[64] = {};
#if MINIUPNPC_API_VERSION >= 18
  char wanaddr[64] = {};
  const int igd_res = UPNP_GetValidIGD(devlist, &igd_->urls, &igd_->data,
                                       lanaddr, sizeof(lanaddr), wanaddr,
                                       sizeof(wanaddr));
#else
  const int igd_res = UPNP_GetValidIGD(devlist, &igd_->urls, &igd_->data,
                                       lanaddr, sizeof(lanaddr));
#endif
  freeUPNPDevlist(devlist);

  if (igd_res != UPNP_NO_IGD) {
    igd_->urls_initialized = true;
  }

  lan_addr_ = lanaddr;
#if MINIUPNPC_API_VERSION >= 18
  wan_addr_ = wanaddr;
#endif

  switch (igd_res) {
    case UPNP_CONNECTED_IGD:
      status_ = IgdStatus::Connected;
      break;
    case UPNP_PRIVATEIP_IGD:
      status_ = IgdStatus::PrivateIpIgd;
      break;
    case UPNP_DISCONNECTED_IGD:
      status_ = IgdStatus::Disconnected;
      break;
    case UPNP_UNKNOWN_DEVICE:
      status_ = IgdStatus::UnknownDevice;
      break;
    case UPNP_NO_IGD:
    default:
      status_ = IgdStatus::NoIgd;
      break;
  }

  if ((status_ == IgdStatus::Connected || status_ == IgdStatus::PrivateIpIgd) &&
      wan_addr_.empty() && igd_->urls.controlURL &&
      igd_->urls.controlURL[0] != '\0') {
    char ext_ip[40] = {};
    if (UPNP_GetExternalIPAddress(igd_->urls.controlURL,
                                  igd_->data.first.servicetype,
                                  ext_ip) == UPNPCOMMAND_SUCCESS) {
      wan_addr_ = ext_ip;
    }
  }

  XELOGI("UPnP: IGD status={} lan={} wan={} 6fc={}", IgdStatusName(status_),
         lan_addr_.empty() ? "<none>" : lan_addr_,
         wan_addr_.empty() ? "<none>" : wan_addr_,
         (igd_->urls.controlURL_6FC && igd_->urls.controlURL_6FC[0] != '\0')
             ? "yes"
             : "no");

  if (status_ != IgdStatus::Connected && status_ != IgdStatus::PrivateIpIgd) {
    last_error_ = std::string("IGD unavailable: ") + IgdStatusName(status_);
    XELOGI("UPnP: {}", last_error_);
    return false;
  }
  return true;
}

bool UpnpManager::AddPortMappingInternalLocked(uint16_t internal_port,
                                               uint16_t ext_port,
                                               const std::string& protocol,
                                               const std::string& description,
                                               int* upnp_err_out) {
  char ext_port_str[16];
  char int_port_str[16];
  std::snprintf(ext_port_str, sizeof(ext_port_str), "%u", ext_port);
  std::snprintf(int_port_str, sizeof(int_port_str), "%u", internal_port);

  int ret = UPNP_AddPortMapping(
      igd_->urls.controlURL, igd_->data.first.servicetype, ext_port_str,
      int_port_str, lan_addr_.c_str(), description.c_str(), protocol.c_str(),
      nullptr, kDefaultLeaseSeconds);

  if (ret == kUpnpErrOnlyPermanentLeases) {
    XELOGW("UPnP: IGD rejected timed lease (725), retrying permanent lease 0");
    ret = UPNP_AddPortMapping(
        igd_->urls.controlURL, igd_->data.first.servicetype, ext_port_str,
        int_port_str, lan_addr_.c_str(), description.c_str(), protocol.c_str(),
        nullptr, "0");
  }

  if (upnp_err_out) {
    *upnp_err_out = ret;
  }
  return ret == UPNPCOMMAND_SUCCESS;
}

bool UpnpManager::AddPortMapping(uint16_t internal_port,
                                 uint16_t preferred_external_port,
                                 const std::string& protocol,
                                 const std::string& description,
                                 uint16_t* mapped_external_port_out) {
  if (internal_port == 0) {
    return false;
  }
  std::lock_guard<std::mutex> lock(mutex_);
  if (!igd_->urls_initialized || !igd_->urls.controlURL ||
      igd_->urls.controlURL[0] == '\0' || lan_addr_.empty() ||
      (status_ != IgdStatus::Connected && status_ != IgdStatus::PrivateIpIgd)) {
    last_error_ = "UPnP IGD not ready";
    return false;
  }

  const uint16_t base_ext =
      preferred_external_port ? preferred_external_port : internal_port;
  uint16_t chosen_ext = base_ext;
  int upnp_err = UPNPCOMMAND_UNKNOWN_ERROR;
  bool mapped = AddPortMappingInternalLocked(internal_port, chosen_ext,
                                             protocol, description, &upnp_err);

  if (!mapped && upnp_err == kUpnpErrConflictInMapping) {
    // Check whether the conflicting mapping already points to this LAN client
    // and internal port.
    char cur_ext[16];
    std::snprintf(cur_ext, sizeof(cur_ext), "%u", base_ext);
    char cur_client[32] = {};
    char cur_int_port[16] = {};
    char cur_desc[80] = {};
    char cur_enabled[8] = {};
    char cur_lease[16] = {};
    if (UPNP_GetSpecificPortMappingEntry(
            igd_->urls.controlURL, igd_->data.first.servicetype, cur_ext,
            protocol.c_str(), nullptr, cur_client, cur_int_port, cur_desc,
            cur_enabled, cur_lease) == UPNPCOMMAND_SUCCESS &&
        lan_addr_ == cur_client &&
        static_cast<uint16_t>(std::atoi(cur_int_port)) == internal_port) {
      mapped = true;
      chosen_ext = base_ext;
    } else {
      for (uint16_t delta = 1; delta <= kConflictScanWindow; ++delta) {
        const uint32_t candidate = static_cast<uint32_t>(base_ext) + delta;
        if (candidate > 65535u) {
          break;
        }
        chosen_ext = static_cast<uint16_t>(candidate);
        if (AddPortMappingInternalLocked(internal_port, chosen_ext, protocol,
                                         description, &upnp_err)) {
          mapped = true;
          break;
        }
        if (upnp_err != kUpnpErrConflictInMapping) {
          break;
        }
      }
    }
  }

  if (!mapped) {
    last_error_ = "UPNP_AddPortMapping failed (" + std::to_string(upnp_err) +
                  ": " + SafeStr(strupnperror(upnp_err)) + ")";
    XELOGW("UPnP: {}", last_error_);
    return false;
  }

  UpnpMapping entry;
  entry.internal_port = internal_port;
  entry.external_port = chosen_ext;
  entry.protocol = protocol;
  entry.description = description;
  entry.active = true;

  // Optional IPv6 pinhole when WANIPv6FirewallControl is exposed by the IGD.
  if (igd_->urls.controlURL_6FC && igd_->urls.controlURL_6FC[0] != '\0' &&
      !local_v6_.empty()) {
    char int_port_str[16];
    std::snprintf(int_port_str, sizeof(int_port_str), "%u", internal_port);
    const char* proto_num = (protocol == "TCP") ? "6" : "17";
    char unique_id[16] = {};
    const int p6_ret = UPNP_AddPinhole(
        igd_->urls.controlURL_6FC, igd_->data.IPv6FC.servicetype, "", "0",
        local_v6_.c_str(), int_port_str, proto_num, kDefaultLeaseSeconds,
        unique_id);
    if (p6_ret == UPNPCOMMAND_SUCCESS) {
      entry.ipv6_pinhole_id = unique_id;
      XELOGI("UPnP: added IPv6 pinhole id={} for [{}]:{}", entry.ipv6_pinhole_id,
             local_v6_, internal_port);
    } else {
      XELOGW("UPnP: UPNP_AddPinhole failed ({}: {})", p6_ret,
             SafeStr(strupnperror(p6_ret)));
    }
  }

  bool replaced = false;
  for (auto& m : mappings_) {
    if (m.external_port == entry.external_port &&
        m.protocol == entry.protocol) {
      m = entry;
      replaced = true;
      break;
    }
  }
  if (!replaced) {
    mappings_.push_back(entry);
  }

  if (mapped_external_port_out) {
    *mapped_external_port_out = chosen_ext;
  }
  XELOGI("UPnP: mapped {} {}:{} -> {}:{}", protocol,
         wan_addr_.empty() ? "WAN" : wan_addr_, chosen_ext, lan_addr_,
         internal_port);
  return true;
}

bool UpnpManager::RemovePortMapping(uint16_t external_port,
                                    const std::string& protocol) {
  std::lock_guard<std::mutex> lock(mutex_);
  if (!igd_->urls_initialized || !igd_->urls.controlURL ||
      igd_->urls.controlURL[0] == '\0') {
    return false;
  }
  char ext_port_str[16];
  std::snprintf(ext_port_str, sizeof(ext_port_str), "%u", external_port);
  const int ret = UPNP_DeletePortMapping(
      igd_->urls.controlURL, igd_->data.first.servicetype, ext_port_str,
      protocol.c_str(), nullptr);

  for (auto it = mappings_.begin(); it != mappings_.end();) {
    if (it->external_port == external_port && it->protocol == protocol) {
      if (!it->ipv6_pinhole_id.empty() && igd_->urls.controlURL_6FC &&
          igd_->urls.controlURL_6FC[0] != '\0') {
        UPNP_DeletePinhole(igd_->urls.controlURL_6FC,
                           igd_->data.IPv6FC.servicetype,
                           it->ipv6_pinhole_id.c_str());
      }
      it = mappings_.erase(it);
    } else {
      ++it;
    }
  }
  return ret == UPNPCOMMAND_SUCCESS;
}

void UpnpManager::Shutdown() {
  std::lock_guard<std::mutex> lock(mutex_);
  if (igd_->urls_initialized && igd_->urls.controlURL &&
      igd_->urls.controlURL[0] != '\0') {
    for (const auto& m : mappings_) {
      char ext_port_str[16];
      std::snprintf(ext_port_str, sizeof(ext_port_str), "%u", m.external_port);
      UPNP_DeletePortMapping(igd_->urls.controlURL,
                             igd_->data.first.servicetype, ext_port_str,
                             m.protocol.c_str(), nullptr);
      if (!m.ipv6_pinhole_id.empty() && igd_->urls.controlURL_6FC &&
          igd_->urls.controlURL_6FC[0] != '\0') {
        UPNP_DeletePinhole(igd_->urls.controlURL_6FC,
                           igd_->data.IPv6FC.servicetype,
                           m.ipv6_pinhole_id.c_str());
      }
    }
  }
  mappings_.clear();
  ResetIgdLocked();
  status_ = IgdStatus::NotSearched;
}

IgdStatus UpnpManager::status() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return status_;
}

bool UpnpManager::is_connected() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return status_ == IgdStatus::Connected;
}

bool UpnpManager::is_double_nat() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return status_ == IgdStatus::PrivateIpIgd;
}

std::string UpnpManager::lan_address() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return lan_addr_;
}

std::string UpnpManager::wan_address() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return wan_addr_;
}

std::string UpnpManager::last_error() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return last_error_;
}

std::vector<UpnpMapping> UpnpManager::mappings() const {
  std::lock_guard<std::mutex> lock(mutex_);
  return mappings_;
}

}  // namespace net
}  // namespace kernel
}  // namespace xe
