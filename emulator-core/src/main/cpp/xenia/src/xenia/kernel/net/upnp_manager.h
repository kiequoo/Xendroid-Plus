/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_UPNP_MANAGER_H_
#define XENIA_KERNEL_NET_UPNP_MANAGER_H_

#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace xe {
namespace kernel {
namespace net {

enum class IgdStatus {
  NotSearched = 0,
  NoIgd,
  Connected,
  PrivateIpIgd,
  Disconnected,
  UnknownDevice,
};

const char* IgdStatusName(IgdStatus status);

struct UpnpMapping {
  uint16_t internal_port = 0;
  uint16_t external_port = 0;
  std::string protocol = "UDP";
  std::string description;
  std::string ipv6_pinhole_id;
  bool active = false;
};

class UpnpManager {
 public:
  UpnpManager();
  ~UpnpManager();

  UpnpManager(const UpnpManager&) = delete;
  UpnpManager& operator=(const UpnpManager&) = delete;

  void SetLocalIpv6(const std::string& local_v6);

  // Discovers an IGD on the LAN using the specified local IPv4 interface
  // (or default if empty). Passing minissdpdsock="" avoids minissdpd socket
  // delays on Android/Linux.
  bool Discover(const std::string& local_v4 = "", int delay_ms = 2000);

  // Maps internal_port -> preferred_external_port (or internal_port when 0).
  // Retries with lease "0" on UPnP 725 (OnlyPermanentLeasesSupported) and
  // resolves UPnP 718 (ConflictInMappingEntry) by reusing our own mapping or
  // trying adjacent ports. Also adds an IPv6 firewall pinhole if
  // controlURL_6FC and local_v6 are present.
  bool AddPortMapping(uint16_t internal_port,
                      uint16_t preferred_external_port = 0,
                      const std::string& protocol = "UDP",
                      const std::string& description = "Xendroid System Link",
                      uint16_t* mapped_external_port_out = nullptr);

  bool RemovePortMapping(uint16_t external_port,
                         const std::string& protocol = "UDP");

  // Unmaps all active IPv4 port mappings and IPv6 pinholes and frees IGD URLs.
  void Shutdown();

  IgdStatus status() const;
  bool is_connected() const;
  bool is_double_nat() const;
  std::string lan_address() const;
  std::string wan_address() const;
  std::string last_error() const;
  std::vector<UpnpMapping> mappings() const;

 private:
  struct IgdState;
  void ResetIgdLocked();
  bool AddPortMappingInternalLocked(uint16_t internal_port,
                                    uint16_t ext_port,
                                    const std::string& protocol,
                                    const std::string& description,
                                    int* upnp_err_out);

  mutable std::mutex mutex_;
  std::unique_ptr<IgdState> igd_;
  IgdStatus status_ = IgdStatus::NotSearched;
  std::string lan_addr_;
  std::string wan_addr_;
  std::string local_v6_;
  std::string last_error_;
  std::vector<UpnpMapping> mappings_;
};

}  // namespace net
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_UPNP_MANAGER_H_
