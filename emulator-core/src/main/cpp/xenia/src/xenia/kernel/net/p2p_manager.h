/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_P2P_MANAGER_H_
#define XENIA_KERNEL_NET_P2P_MANAGER_H_

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include "juice/juice.h"
#include "xenia/kernel/net/p2p_codec.h"

namespace xe {
namespace kernel {
namespace net {

enum class P2pRole {
  None = 0,
  Host,
  Client,
};

enum class P2pPeerState {
  Disconnected = 0,
  Gathering,
  Connecting,
  Connected,
  Failed,
};

const char* P2pRoleName(P2pRole role);
const char* P2pPeerStateName(P2pPeerState state);

struct P2pPeerInfo {
  uint32_t virtual_ip = 0;
  P2pPeerState state = P2pPeerState::Disconnected;
  std::string selected_local;
  std::string selected_remote;
  uint64_t bytes_sent = 0;
  uint64_t bytes_recv = 0;
};

class P2pManager {
 public:
  static P2pManager& Instance();

  P2pManager(const P2pManager&) = delete;
  P2pManager& operator=(const P2pManager&) = delete;

  // Initializes Host mode (virtual IP 10.251.0.1) without creating an offer yet.
  bool StartHost(const std::string& stun_server,
                 const std::string& local_addrs_csv, uint16_t port_offset);

  // Creates a new ICE Offer invite (`XDP2O:...`) for the next peer slot
  // (10.251.0.2..254). Automatically starts Host mode if not already started.
  std::string CreateHostOffer(const std::string& stun_server,
                              const std::string& local_addrs_csv,
                              uint16_t port_offset,
                              int gather_timeout_ms = 3000,
                              uint32_t* assigned_peer_ip_out = nullptr,
                              bool enable_upnp = false);

  // Applies a remote peer's Answer (`XDP2A:...`) on the Host.
  bool ApplyPeerAnswer(const std::string& answer_invite);

  // Client joins a Host using an Offer invite (`XDP2O:...`), returning an
  // Answer invite (`XDP2A:...`) to send back to the Host.
  std::string AcceptHostOffer(const std::string& offer_invite,
                              const std::string& stun_server,
                              const std::string& local_addrs_csv,
                              uint16_t port_offset,
                              int gather_timeout_ms = 3000,
                              bool enable_upnp = false);

  std::string LastGeneratedInvite() const;

  bool RemovePeer(uint32_t peer_virtual_ip);
  void Shutdown();

  bool IsActive() const;
  bool HasConnectedPeer() const;
  P2pRole Role() const;
  uint32_t LocalVirtualIp() const;
  uint16_t InjectorPort() const;

  void SetPortOffset(uint16_t port_offset);
  uint16_t PortOffset() const;

  void RegisterSocket(uint16_t host_port);
  void UnregisterSocket(uint16_t host_port);

  // Sends a guest datagram (or QoS packet when is_qos=true) over ICE.
  bool SendPacket(uint32_t dst_ipv4, uint16_t src_guest_port,
                  uint16_t dst_guest_port, const uint8_t* data, size_t len,
                  bool is_broadcast, bool is_qos = false);

  std::vector<P2pPeerInfo> GetPeers() const;
  std::string GetStatusJson() const;

 private:
  struct PeerSession;
  struct CallbackToken;
  struct DestroyItem {
    juice_agent_t* agent = nullptr;
    CallbackToken* token = nullptr;
  };

  P2pManager();
  ~P2pManager();

  bool EnsureInjectorSocket();
  void CloseInjectorSocket();
  void EnsureReaperThread();
  void StopReaperThread();
  void EnqueueDestroy(juice_agent_t* agent, CallbackToken* token);

  std::shared_ptr<PeerSession> CreateAgentSession(
      uint32_t peer_virtual_ip, const std::string& stun_server,
      uint16_t* chosen_local_port_out, bool enable_upnp = false);

  void InjectLoopback(uint8_t flags, uint32_t src_ipv4, uint16_t src_guest_port,
                      uint16_t dst_guest_port, const uint8_t* payload,
                      size_t payload_len);

  void HandleReceivedWire(PeerSession* source_peer, const uint8_t* data,
                          size_t size);

  static void OnJuiceStateChanged(juice_agent_t* agent, juice_state_t state,
                                  void* user_ptr);
  static void OnJuiceCandidate(juice_agent_t* agent, const char* sdp,
                               void* user_ptr);
  static void OnJuiceGatheringDone(juice_agent_t* agent, void* user_ptr);
  static void OnJuiceRecv(juice_agent_t* agent, const char* data, size_t size,
                          void* user_ptr);

  std::atomic<bool> active_{false};
  std::atomic<P2pRole> role_{P2pRole::None};
  std::atomic<uint32_t> local_virtual_ip_{0};
  std::atomic<uint16_t> port_offset_{0};
  std::atomic<uint16_t> injector_port_{0};

  mutable std::mutex injector_mutex_;
  intptr_t injector_sock_ = -1;

  mutable std::mutex sockets_mutex_;
  std::set<uint16_t> registered_host_ports_;

  mutable std::mutex peers_mutex_;
  std::vector<std::shared_ptr<PeerSession>> peers_;
  std::string last_invite_;
  uint32_t next_peer_host_octet_ = 2;

  std::mutex destroy_mutex_;
  std::condition_variable destroy_cv_;
  std::vector<DestroyItem> destroy_queue_;
  size_t active_agent_count_ = 0;
  bool reaper_stop_ = false;
  std::thread reaper_thread_;
};

}  // namespace net
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_P2P_MANAGER_H_
