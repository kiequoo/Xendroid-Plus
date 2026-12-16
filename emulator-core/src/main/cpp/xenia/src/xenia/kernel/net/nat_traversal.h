/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_NAT_TRAVERSAL_H_
#define XENIA_KERNEL_NET_NAT_TRAVERSAL_H_

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <mutex>
#include <string>

#include "xenia/kernel/net/stun_probe.h"
#include "xenia/kernel/net/upnp_manager.h"

namespace xe {
namespace kernel {
namespace net {

// Xbox Live NAT type codes (matching XNADDR / XNetGetTitleXnAddr / XLive API).
enum class XboxNatLevel : int {
  Open = 1,
  Moderate = 2,
  Strict = 3,
};

// Shared NAT traversal service combining RFC 5389 STUN probing, UPnP IGD
// port mapping, PortOffset translation, and UDP hole-punch bursts.
class NatTraversalService {
 public:
  static NatTraversalService& Instance();

  NatTraversalService(const NatTraversalService&) = delete;
  NatTraversalService& operator=(const NatTraversalService&) = delete;

  // PortOffset (0..2000) configuration & translation.
  void SetPortOffset(int32_t offset);
  uint16_t PortOffset() const;
  uint16_t TranslateGuestPort(uint16_t guest_port) const;
  uint16_t TranslateHostPort(uint16_t host_port) const;

  // Runs dual-server STUN probe and caches the result.
  stun::ProbeResult ProbeNat(
      const std::string& primary_server = stun::kDefaultPrimaryServer,
      int timeout_ms = 1500);
  // Runs dual-server STUN probe plus optional UPnP IGD discovery, returning
  // combined JSON with `upnp_status`, `upnp_available`, `upnp_double_nat`,
  // `upnp_wan_ip`, and `upnp_error`.
  std::string ProbeNatWithUpnpJson(
      const std::string& primary_server = stun::kDefaultPrimaryServer,
      const std::string& local_v4 = "", int timeout_ms = 1500,
      bool check_upnp = true);
  stun::ProbeResult LastStunResult() const;

  // Discovers UPnP IGD and maps internal_port -> external port (with offset).
  bool EnsureUpnpMapping(uint16_t internal_port,
                         const std::string& local_v4 = "",
                         const std::string& local_v6 = "",
                         const std::string& protocol = "UDP",
                         uint16_t* mapped_external_port_out = nullptr);
  bool RemoveUpnpMapping(uint16_t external_port,
                         const std::string& protocol = "UDP");
  void EnsureUpnpMappingAsync(
      uint16_t internal_port, const std::string& local_v4 = "",
      const std::string& local_v6 = "", const std::string& protocol = "UDP",
      std::function<void(bool, uint16_t)> on_done = {});
  void RemoveUpnpMappingAsync(uint16_t external_port,
                              const std::string& protocol = "UDP");
  bool UpnpMapped() const;
  IgdStatus UpnpIgdStatus() const;
  std::string UpnpWanAddress() const;

  // Returns Open=1, Moderate=2, Strict=3 based on UPnP + STUN observations.
  int XboxLiveNatType() const;

  // Sends `bursts` small UDP hole-punch datagrams to `peer_ip:peer_port`
  // spaced by `interval_ms` using an existing bound socket `sock_fd` (or a
  // temporary socket when sock_fd < 0). Supports IPv4 and IPv6 literals.
  bool SendHolePunchBurst(const std::string& peer_ip, uint16_t peer_port,
                          intptr_t sock_fd, int bursts = 5,
                          int interval_ms = 50);

  bool SendHolePunchBurst(uint32_t peer_ipv4_host_order, uint16_t peer_port,
                          intptr_t sock_fd, int bursts = 5,
                          int interval_ms = 50);

  std::string GetStatusJson() const;
  void PrepareForLaunch();
  void Shutdown();

 private:
  NatTraversalService() = default;
  ~NatTraversalService();

  mutable std::mutex mutex_;
  uint16_t port_offset_ = 0;
  stun::ProbeResult last_stun_;
  bool has_stun_ = false;
  UpnpManager upnp_;
  bool has_upnp_mapping_ = false;
  mutable std::mutex async_mutex_;
  std::condition_variable async_cv_;
  size_t active_async_ops_ = 0;
  std::atomic<bool> shutting_down_{false};
};

}  // namespace net
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_NAT_TRAVERSAL_H_
