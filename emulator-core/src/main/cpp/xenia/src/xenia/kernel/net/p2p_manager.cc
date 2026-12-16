/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/net/p2p_manager.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <random>
#include <sstream>

#include "xenia/base/logging.h"
#include "xenia/kernel/net/nat_traversal.h"
#include "xenia/kernel/net/stun_probe.h"

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
#include <bcrypt.h>
using p2p_socket_t = SOCKET;
constexpr p2p_socket_t kInvalidP2pSocket = INVALID_SOCKET;
#define p2p_close_socket closesocket
#else
#include <arpa/inet.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
#if defined(__linux__) || defined(__ANDROID__)
#include <sys/random.h>
#endif
using p2p_socket_t = int;
constexpr p2p_socket_t kInvalidP2pSocket = -1;
#define p2p_close_socket close
#endif

namespace xe {
namespace kernel {
namespace net {

namespace {

constexpr uint32_t kLoopbackIpHostOrder = 0x7F000001u;

bool FillCsprngBytes(uint8_t* buf, size_t len) {
#ifdef _WIN32
  if (BCryptGenRandom(nullptr, buf, static_cast<ULONG>(len),
                      BCRYPT_USE_SYSTEM_PREFERRED_RNG) == 0) {
    return true;
  }
#elif defined(__linux__) || defined(__ANDROID__)
  size_t off = 0;
  while (off < len) {
    const ssize_t r = getrandom(buf + off, len - off, 0);
    if (r > 0) {
      off += static_cast<size_t>(r);
    } else if (errno == EINTR) {
      continue;
    } else {
      break;
    }
  }
  if (off == len) {
    return true;
  }
  FILE* f = std::fopen("/dev/urandom", "rb");
  if (f) {
    const size_t rd = std::fread(buf, 1, len, f);
    std::fclose(f);
    if (rd == len) {
      return true;
    }
  }
#else
  FILE* f = std::fopen("/dev/urandom", "rb");
  if (f) {
    const size_t rd = std::fread(buf, 1, len, f);
    std::fclose(f);
    if (rd == len) {
      return true;
    }
  }
#endif
  std::random_device rd;
  for (size_t i = 0; i < len; ++i) {
    buf[i] = static_cast<uint8_t>(rd() & 0xFFu);
  }
  return true;
}

// RFC 8445 / libjuice ice_is_valid_string allows [A-Za-z0-9+/].
std::string GenerateIceToken(size_t len) {
  static constexpr char kIceAlphabet[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  std::vector<uint8_t> raw(len);
  FillCsprngBytes(raw.data(), len);
  std::string out;
  out.reserve(len);
  for (size_t i = 0; i < len; ++i) {
    out.push_back(kIceAlphabet[raw[i] & 0x3Fu]);
  }
  return out;
}

std::vector<std::string> SplitCsv(std::string_view csv) {
  std::vector<std::string> out;
  size_t pos = 0;
  while (pos <= csv.size()) {
    size_t sep = csv.find_first_of(",;", pos);
    if (sep == std::string_view::npos) {
      sep = csv.size();
    }
    std::string_view token = csv.substr(pos, sep - pos);
    size_t b = 0;
    size_t e = token.size();
    while (b < e && (token[b] == ' ' || token[b] == '\t')) ++b;
    while (e > b && (token[e - 1] == ' ' || token[e - 1] == '\t')) --e;
    if (b < e) {
      out.emplace_back(token.substr(b, e - b));
    }
    pos = sep + 1;
  }
  return out;
}

uint16_t ProbeFreeUdpPort() {
  // Prefer IPv6 dual-stack probe matching libjuice's bind_address=NULL order.
  p2p_socket_t s = socket(AF_INET6, SOCK_DGRAM, IPPROTO_UDP);
  if (s != kInvalidP2pSocket) {
    const int off = 0;
    setsockopt(s, IPPROTO_IPV6, IPV6_V6ONLY,
               reinterpret_cast<const char*>(&off), sizeof(off));
    sockaddr_in6 addr = {};
    addr.sin6_family = AF_INET6;
    addr.sin6_addr = in6addr_any;
    addr.sin6_port = 0;
    if (bind(s, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) == 0) {
      socklen_t len = sizeof(addr);
      if (getsockname(s, reinterpret_cast<sockaddr*>(&addr), &len) == 0) {
        const uint16_t port = ntohs(addr.sin6_port);
        p2p_close_socket(s);
        return port;
      }
    }
    p2p_close_socket(s);
  }
  s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (s != kInvalidP2pSocket) {
    sockaddr_in addr = {};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_ANY);
    addr.sin_port = 0;
    if (bind(s, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) == 0) {
      socklen_t len = sizeof(addr);
      if (getsockname(s, reinterpret_cast<sockaddr*>(&addr), &len) == 0) {
        const uint16_t port = ntohs(addr.sin_port);
        p2p_close_socket(s);
        return port;
      }
    }
    p2p_close_socket(s);
  }
  return 0;
}

std::string EscapeJsonP2p(std::string_view in) {
  std::string out;
  out.reserve(in.size() + 8);
  for (char c : in) {
    switch (c) {
      case '"':
        out += "\\\"";
        break;
      case '\\':
        out += "\\\\";
        break;
      case '\n':
        out += "\\n";
        break;
      case '\r':
        out += "\\r";
        break;
      case '\t':
        out += "\\t";
        break;
      default:
        out.push_back(c);
        break;
    }
  }
  return out;
}

std::string FormatVirtualIp(uint32_t ip) {
  return std::to_string((ip >> 24) & 0xFF) + "." +
         std::to_string((ip >> 16) & 0xFF) + "." +
         std::to_string((ip >> 8) & 0xFF) + "." + std::to_string(ip & 0xFF);
}

P2pPeerState MapJuiceState(juice_state_t st) {
  switch (st) {
    case JUICE_STATE_GATHERING:
      return P2pPeerState::Gathering;
    case JUICE_STATE_CONNECTING:
      return P2pPeerState::Connecting;
    case JUICE_STATE_CONNECTED:
    case JUICE_STATE_COMPLETED:
      return P2pPeerState::Connected;
    case JUICE_STATE_FAILED:
      return P2pPeerState::Failed;
    case JUICE_STATE_DISCONNECTED:
    default:
      return P2pPeerState::Disconnected;
  }
}

void JuiceLogBridge(juice_log_level_t level, const char* message) {
  if (!message) {
    return;
  }
  switch (level) {
    case JUICE_LOG_LEVEL_FATAL:
    case JUICE_LOG_LEVEL_ERROR:
      XELOGE("libjuice: {}", message);
      break;
    case JUICE_LOG_LEVEL_WARN:
      XELOGW("libjuice: {}", message);
      break;
    case JUICE_LOG_LEVEL_INFO:
      XELOGI("libjuice: {}", message);
      break;
    default:
      break;
  }
}

}  // namespace

struct P2pManager::PeerSession
    : public std::enable_shared_from_this<PeerSession> {
  uint32_t virtual_ip = 0;
  std::mutex agent_mutex;
  std::shared_ptr<juice_agent_t> agent;
  uint16_t local_udp_port = 0;

  std::shared_ptr<juice_agent_t> GetAgent() {
    std::lock_guard<std::mutex> lk(agent_mutex);
    return agent;
  }

  void SetAgent(std::shared_ptr<juice_agent_t> next_agent) {
    std::shared_ptr<juice_agent_t> prev;
    {
      std::lock_guard<std::mutex> lk(agent_mutex);
      prev = std::move(agent);
      agent = std::move(next_agent);
    }
  }

  void ResetAgent() { SetAgent(nullptr); }

  std::mutex mutex;
  std::condition_variable cv;
  P2pPeerState state = P2pPeerState::Disconnected;
  bool gathering_done = false;
  bool answer_applied = false;
  std::string selected_local;
  std::string selected_remote;
  std::atomic<uint64_t> bytes_sent{0};
  std::atomic<uint64_t> bytes_recv{0};
};

struct P2pManager::CallbackToken {
  P2pManager* manager = nullptr;
  std::weak_ptr<PeerSession> session;
};

const char* P2pRoleName(P2pRole role) {
  switch (role) {
    case P2pRole::Host:
      return "host";
    case P2pRole::Client:
      return "client";
    case P2pRole::None:
    default:
      return "none";
  }
}

const char* P2pPeerStateName(P2pPeerState state) {
  switch (state) {
    case P2pPeerState::Gathering:
      return "gathering";
    case P2pPeerState::Connecting:
      return "connecting";
    case P2pPeerState::Connected:
      return "connected";
    case P2pPeerState::Failed:
      return "failed";
    case P2pPeerState::Disconnected:
    default:
      return "disconnected";
  }
}

P2pManager& P2pManager::Instance() {
  static P2pManager instance;
  return instance;
}

P2pManager::P2pManager() {
  static std::once_flag log_once;
  std::call_once(log_once, []() {
    juice_set_log_level(JUICE_LOG_LEVEL_WARN);
    juice_set_log_handler(JuiceLogBridge);
  });
}

P2pManager::~P2pManager() { Shutdown(); }

void P2pManager::EnsureReaperThread() {
  std::lock_guard<std::mutex> lock(destroy_mutex_);
  if (reaper_thread_.joinable()) {
    return;
  }
  reaper_stop_ = false;
  reaper_thread_ = std::thread([this]() {
    for (;;) {
      std::vector<DestroyItem> batch;
      {
        std::unique_lock<std::mutex> lk(destroy_mutex_);
        destroy_cv_.wait(lk, [this]() {
          return (reaper_stop_ && active_agent_count_ == 0) ||
                 !destroy_queue_.empty();
        });
        if (reaper_stop_ && destroy_queue_.empty() &&
            active_agent_count_ == 0) {
          break;
        }
        batch.swap(destroy_queue_);
      }
      for (const auto& item : batch) {
        if (item.agent) {
          juice_destroy(item.agent);
        }
        delete item.token;
        {
          std::lock_guard<std::mutex> lk(destroy_mutex_);
          if (active_agent_count_ > 0) {
            --active_agent_count_;
          }
        }
        destroy_cv_.notify_all();
      }
    }
  });
}

void P2pManager::StopReaperThread() {
  {
    std::lock_guard<std::mutex> lock(destroy_mutex_);
    reaper_stop_ = true;
  }
  destroy_cv_.notify_all();
  if (reaper_thread_.joinable()) {
    reaper_thread_.join();
  }
}

void P2pManager::EnqueueDestroy(juice_agent_t* agent, CallbackToken* token) {
  if (!agent) {
    delete token;
    return;
  }
  {
    std::lock_guard<std::mutex> lock(destroy_mutex_);
    destroy_queue_.push_back({agent, token});
  }
  destroy_cv_.notify_one();
}

bool P2pManager::EnsureInjectorSocket() {
  std::lock_guard<std::mutex> lock(injector_mutex_);
  if (injector_sock_ != -1) {
    return true;
  }
  p2p_socket_t s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (s == kInvalidP2pSocket) {
    XELOGE("P2P: failed to create loopback injector socket");
    return false;
  }
  sockaddr_in addr = {};
  addr.sin_family = AF_INET;
  addr.sin_addr.s_addr = htonl(kLoopbackIpHostOrder);
  addr.sin_port = 0;
  if (bind(s, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
    XELOGE("P2P: failed to bind loopback injector socket");
    p2p_close_socket(s);
    return false;
  }
  socklen_t len = sizeof(addr);
  if (getsockname(s, reinterpret_cast<sockaddr*>(&addr), &len) != 0) {
    p2p_close_socket(s);
    return false;
  }
  injector_sock_ = static_cast<intptr_t>(s);
  injector_port_.store(ntohs(addr.sin_port));
  XELOGI("P2P: loopback injector bound to 127.0.0.1:{}",
         injector_port_.load());
  return true;
}

void P2pManager::CloseInjectorSocket() {
  std::lock_guard<std::mutex> lock(injector_mutex_);
  if (injector_sock_ != -1) {
    p2p_close_socket(static_cast<p2p_socket_t>(injector_sock_));
    injector_sock_ = -1;
  }
  injector_port_.store(0);
}

std::shared_ptr<P2pManager::PeerSession> P2pManager::CreateAgentSession(
    uint32_t peer_virtual_ip, const std::string& stun_server,
    uint16_t* chosen_local_port_out, bool enable_upnp) {
  EnsureReaperThread();
  std::string stun_host;
  uint16_t stun_port = stun::kDefaultPort;
  const std::string effective_stun =
      stun_server.empty() ? std::string(stun::kDefaultPrimaryServer)
                          : stun_server;
  if (!stun::ParseHostPort(effective_stun, &stun_host, &stun_port,
                           stun::kDefaultPort)) {
    stun_host = "stun.l.google.com";
    stun_port = stun::kDefaultPort;
  }

  auto session = std::make_shared<PeerSession>();
  session->virtual_ip = peer_virtual_ip;

  const uint16_t probed_port = ProbeFreeUdpPort();
  session->local_udp_port = probed_port;

  auto wrap_agent = [this](juice_agent_t* raw,
                           CallbackToken* tok) -> std::shared_ptr<juice_agent_t> {
    if (!raw) {
      delete tok;
      return nullptr;
    }
    {
      std::lock_guard<std::mutex> lk(destroy_mutex_);
      ++active_agent_count_;
    }
    return std::shared_ptr<juice_agent_t>(
        raw, [this, tok](juice_agent_t* a) { EnqueueDestroy(a, tok); });
  };

  auto* token = new CallbackToken{this, session};

  juice_config_t cfg = {};
  cfg.concurrency_mode = JUICE_CONCURRENCY_MODE_POLL;
  cfg.stun_server_host = stun_host.c_str();
  cfg.stun_server_port = stun_port;
  cfg.bind_address = nullptr;  // Dual-stack [::] with IPV6_V6ONLY=0
  cfg.local_port_range_begin = probed_port;
  cfg.local_port_range_end = probed_port;
  cfg.cb_state_changed = &P2pManager::OnJuiceStateChanged;
  cfg.cb_candidate = &P2pManager::OnJuiceCandidate;
  cfg.cb_gathering_done = &P2pManager::OnJuiceGatheringDone;
  cfg.cb_recv = &P2pManager::OnJuiceRecv;
  cfg.user_ptr = token;

  std::shared_ptr<juice_agent_t> agent = wrap_agent(juice_create(&cfg), token);
  if (!agent) {
    return nullptr;
  }

  // CSPRNG ufrag & pwd (override defaults with platform CSPRNG tokens).
  const std::string ufrag = GenerateIceToken(8);
  const std::string pwd = GenerateIceToken(24);
  juice_set_local_ice_attributes(agent.get(), ufrag.c_str(), pwd.c_str());

  if (juice_gather_candidates(agent.get()) != JUICE_ERR_SUCCESS) {
    // Retry once with unconstrained ephemeral port in case probed_port raced.
    agent.reset();
    token = new CallbackToken{this, session};
    session->local_udp_port = 0;
    cfg.local_port_range_begin = 0;
    cfg.local_port_range_end = 0;
    cfg.user_ptr = token;
    agent = wrap_agent(juice_create(&cfg), token);
    if (agent) {
      juice_set_local_ice_attributes(agent.get(), ufrag.c_str(), pwd.c_str());
    }
    if (!agent || juice_gather_candidates(agent.get()) != JUICE_ERR_SUCCESS) {
      agent.reset();
      return nullptr;
    }
  }

  session->SetAgent(std::move(agent));
  if (enable_upnp && session->local_udp_port != 0) {
    NatTraversalService::Instance().EnsureUpnpMappingAsync(
        session->local_udp_port, "", "", "UDP");
  }
  if (chosen_local_port_out) {
    *chosen_local_port_out = session->local_udp_port;
  }
  return session;
}

bool P2pManager::StartHost(const std::string& stun_server,
                           const std::string& local_addrs_csv,
                           uint16_t port_offset) {
  (void)stun_server;
  (void)local_addrs_csv;
  EnsureReaperThread();
  if (!EnsureInjectorSocket()) {
    return false;
  }
  port_offset_.store(systemlink::p2p::ClampPortOffset(port_offset));
  if (role_.load() != P2pRole::Host) {
    std::vector<std::shared_ptr<PeerSession>> old_peers;
    {
      std::lock_guard<std::mutex> lock(peers_mutex_);
      old_peers.swap(peers_);
      last_invite_.clear();
      next_peer_host_octet_ = 2;
      role_.store(P2pRole::Host);
      local_virtual_ip_.store(systemlink::p2p::kHostVirtualIp);
    }
    for (auto& p : old_peers) {
      p->ResetAgent();
    }
  }
  active_.store(true);
  XELOGI("P2P: Host initialized at {}",
         FormatVirtualIp(local_virtual_ip_.load()));
  return true;
}

std::string P2pManager::CreateHostOffer(const std::string& stun_server,
                                        const std::string& local_addrs_csv,
                                        uint16_t port_offset,
                                        int gather_timeout_ms,
                                        uint32_t* assigned_peer_ip_out,
                                        bool enable_upnp) {
  if (!StartHost(stun_server, local_addrs_csv, port_offset)) {
    return {};
  }

  uint32_t assigned_ip = 0;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    if (next_peer_host_octet_ > 254) {
      XELOGW("P2P: peer virtual subnet exhausted");
      return {};
    }
    assigned_ip = systemlink::p2p::kSubnetPrefix | next_peer_host_octet_++;
  }

  uint16_t local_port = 0;
  auto session =
      CreateAgentSession(assigned_ip, stun_server, &local_port, enable_upnp);
  if (!session) {
    XELOGE("P2P: failed to create Host ICE agent");
    return {};
  }

  {
    std::unique_lock<std::mutex> lk(session->mutex);
    session->cv.wait_for(lk, std::chrono::milliseconds(gather_timeout_ms),
                         [&session]() { return session->gathering_done; });
  }

  auto agent = session->GetAgent();
  if (!agent) {
    return {};
  }

  char sdp_buf[JUICE_MAX_SDP_STRING_LEN] = {};
  if (juice_get_local_description(agent.get(), sdp_buf, sizeof(sdp_buf)) !=
      JUICE_ERR_SUCCESS) {
    session->ResetAgent();
    return {};
  }

  systemlink::p2p::IceDescription desc;
  if (!systemlink::p2p::ParseSdp(sdp_buf, &desc)) {
    session->ResetAgent();
    return {};
  }
  desc.is_answer = false;
  desc.virtual_ip = assigned_ip;

  uint16_t inject_port = local_port;
  if (inject_port == 0) {
    for (const auto& c : desc.candidates) {
      if (c.type == systemlink::p2p::CandidateType::Host && c.port != 0) {
        inject_port = c.port;
        break;
      }
    }
  }
  systemlink::p2p::InjectHostCandidates(&desc, SplitCsv(local_addrs_csv),
                                        inject_port);

  const std::string invite = systemlink::p2p::EncodeInvite(desc);
  if (invite.empty()) {
    session->ResetAgent();
    return {};
  }

  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    peers_.push_back(session);
    last_invite_ = invite;
  }
  if (assigned_peer_ip_out) {
    *assigned_peer_ip_out = assigned_ip;
  }
  XELOGI("P2P: Host created offer for peer {} ({} candidate(s))",
         FormatVirtualIp(assigned_ip), desc.candidates.size());
  return invite;
}

bool P2pManager::ApplyPeerAnswer(const std::string& answer_invite) {
  systemlink::p2p::IceDescription desc;
  if (!systemlink::p2p::DecodeInvite(answer_invite, &desc) || !desc.is_answer) {
    XELOGW("P2P: invalid answer invite");
    return false;
  }

  std::shared_ptr<PeerSession> target;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    for (const auto& p : peers_) {
      if (desc.virtual_ip != 0 && p->virtual_ip == desc.virtual_ip) {
        target = p;
        break;
      }
    }
    if (!target) {
      for (const auto& p : peers_) {
        std::lock_guard<std::mutex> sl(p->mutex);
        if (!p->answer_applied) {
          target = p;
          break;
        }
      }
    }
  }
  std::shared_ptr<juice_agent_t> agent = target ? target->GetAgent() : nullptr;
  if (!target || !agent) {
    XELOGW("P2P: no matching pending peer session for answer");
    return false;
  }

  const std::string sdp = systemlink::p2p::BuildSdp(desc);
  if (juice_set_remote_description(agent.get(), sdp.c_str()) !=
      JUICE_ERR_SUCCESS) {
    XELOGW("P2P: juice_set_remote_description failed on Host");
    return false;
  }
  juice_set_remote_gathering_done(agent.get());
  {
    std::lock_guard<std::mutex> sl(target->mutex);
    target->answer_applied = true;
  }
  XELOGI("P2P: Host applied answer for peer {} ({} candidate(s))",
         FormatVirtualIp(target->virtual_ip), desc.candidates.size());
  return true;
}

std::string P2pManager::AcceptHostOffer(const std::string& offer_invite,
                                        const std::string& stun_server,
                                        const std::string& local_addrs_csv,
                                        uint16_t port_offset,
                                        int gather_timeout_ms,
                                        bool enable_upnp) {
  systemlink::p2p::IceDescription remote_desc;
  if (!systemlink::p2p::DecodeInvite(offer_invite, &remote_desc) ||
      remote_desc.is_answer) {
    XELOGW("P2P: invalid offer invite");
    return {};
  }

  EnsureReaperThread();
  if (!EnsureInjectorSocket()) {
    return {};
  }

  port_offset_.store(systemlink::p2p::ClampPortOffset(port_offset));
  const uint32_t my_vip =
      systemlink::p2p::IsP2pSubnet(remote_desc.virtual_ip) &&
              remote_desc.virtual_ip != systemlink::p2p::kHostVirtualIp
          ? remote_desc.virtual_ip
          : (systemlink::p2p::kSubnetPrefix | 2u);

  // Reset previous Client/Host sessions cleanly via async reaper.
  {
    std::vector<std::shared_ptr<PeerSession>> old_peers;
    {
      std::lock_guard<std::mutex> lock(peers_mutex_);
      old_peers.swap(peers_);
      last_invite_.clear();
    }
    for (auto& p : old_peers) {
      p->ResetAgent();
    }
  }

  role_.store(P2pRole::Client);
  local_virtual_ip_.store(my_vip);
  active_.store(true);

  uint16_t local_port = 0;
  auto session = CreateAgentSession(systemlink::p2p::kHostVirtualIp,
                                    stun_server, &local_port, enable_upnp);
  auto agent = session ? session->GetAgent() : nullptr;
  if (!session || !agent) {
    XELOGE("P2P: failed to create Client ICE agent");
    Shutdown();
    return {};
  }

  const std::string remote_sdp = systemlink::p2p::BuildSdp(remote_desc);
  if (juice_set_remote_description(agent.get(), remote_sdp.c_str()) !=
      JUICE_ERR_SUCCESS) {
    XELOGE("P2P: Client juice_set_remote_description failed");
    session->ResetAgent();
    agent.reset();
    Shutdown();
    return {};
  }
  juice_set_remote_gathering_done(agent.get());

  {
    std::unique_lock<std::mutex> lk(session->mutex);
    session->cv.wait_for(lk, std::chrono::milliseconds(gather_timeout_ms),
                         [&session]() { return session->gathering_done; });
  }

  char local_sdp_buf[JUICE_MAX_SDP_STRING_LEN] = {};
  if (juice_get_local_description(agent.get(), local_sdp_buf,
                                  sizeof(local_sdp_buf)) != JUICE_ERR_SUCCESS) {
    session->ResetAgent();
    agent.reset();
    Shutdown();
    return {};
  }

  systemlink::p2p::IceDescription local_desc;
  if (!systemlink::p2p::ParseSdp(local_sdp_buf, &local_desc)) {
    session->ResetAgent();
    agent.reset();
    Shutdown();
    return {};
  }
  local_desc.is_answer = true;
  local_desc.virtual_ip = my_vip;

  uint16_t inject_port = local_port;
  if (inject_port == 0) {
    for (const auto& c : local_desc.candidates) {
      if (c.type == systemlink::p2p::CandidateType::Host && c.port != 0) {
        inject_port = c.port;
        break;
      }
    }
  }
  systemlink::p2p::InjectHostCandidates(&local_desc, SplitCsv(local_addrs_csv),
                                        inject_port);

  const std::string answer = systemlink::p2p::EncodeInvite(local_desc);
  if (answer.empty()) {
    session->ResetAgent();
    agent.reset();
    Shutdown();
    return {};
  }

  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    peers_.push_back(session);
    last_invite_ = answer;
  }
  XELOGI("P2P: Client joined as {} ({} local candidate(s))",
         FormatVirtualIp(my_vip), local_desc.candidates.size());
  return answer;
}

std::string P2pManager::LastGeneratedInvite() const {
  std::lock_guard<std::mutex> lock(peers_mutex_);
  return last_invite_;
}

bool P2pManager::RemovePeer(uint32_t peer_virtual_ip) {
  if (peer_virtual_ip == 0) {
    if (!active_.load()) {
      return false;
    }
    Shutdown();
    return true;
  }
  std::shared_ptr<PeerSession> removed;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    for (auto it = peers_.begin(); it != peers_.end(); ++it) {
      if ((*it)->virtual_ip == peer_virtual_ip) {
        removed = *it;
        peers_.erase(it);
        break;
      }
    }
  }
  if (!removed) {
    return false;
  }
  removed->ResetAgent();
  return true;
}

void P2pManager::Shutdown() {
  active_.store(false);
  role_.store(P2pRole::None);
  local_virtual_ip_.store(0);

  std::vector<std::shared_ptr<PeerSession>> to_destroy;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    to_destroy.swap(peers_);
    last_invite_.clear();
    next_peer_host_octet_ = 2;
  }
  for (auto& p : to_destroy) {
    p->ResetAgent();
  }
  to_destroy.clear();
  StopReaperThread();
  CloseInjectorSocket();

  std::lock_guard<std::mutex> slock(sockets_mutex_);
  registered_host_ports_.clear();
}

bool P2pManager::IsActive() const { return active_.load(); }

bool P2pManager::HasConnectedPeer() const {
  if (!active_.load()) {
    return false;
  }
  std::lock_guard<std::mutex> lock(peers_mutex_);
  for (const auto& p : peers_) {
    std::lock_guard<std::mutex> sl(p->mutex);
    if (p->state == P2pPeerState::Connected) {
      return true;
    }
  }
  return false;
}

P2pRole P2pManager::Role() const { return role_.load(); }

uint32_t P2pManager::LocalVirtualIp() const { return local_virtual_ip_.load(); }

uint16_t P2pManager::InjectorPort() const { return injector_port_.load(); }

void P2pManager::SetPortOffset(uint16_t port_offset) {
  port_offset_.store(systemlink::p2p::ClampPortOffset(port_offset));
}

uint16_t P2pManager::PortOffset() const { return port_offset_.load(); }

void P2pManager::RegisterSocket(uint16_t host_port) {
  if (host_port == 0) {
    return;
  }
  std::lock_guard<std::mutex> lock(sockets_mutex_);
  registered_host_ports_.insert(host_port);
}

void P2pManager::UnregisterSocket(uint16_t host_port) {
  if (host_port == 0) {
    return;
  }
  std::lock_guard<std::mutex> lock(sockets_mutex_);
  registered_host_ports_.erase(host_port);
}

bool P2pManager::SendPacket(uint32_t dst_ipv4, uint16_t src_guest_port,
                            uint16_t dst_guest_port, const uint8_t* data,
                            size_t len, bool is_broadcast, bool is_qos) {
  if (!active_.load()) {
    return false;
  }
  const uint8_t flags = is_broadcast ? systemlink::p2p::kFlagBroadcast : 0u;
  const uint8_t kind =
      is_qos ? systemlink::p2p::kKindQos : systemlink::p2p::kKindData;
  const P2pRole cur_role = role_.load();

  std::vector<std::shared_ptr<PeerSession>> snapshot;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    snapshot = peers_;
  }
  if (snapshot.empty()) {
    return false;
  }

  if (cur_role == P2pRole::Host) {
    const std::vector<uint8_t> pkt = systemlink::p2p::EncodeWirePacket(
        kind, flags, src_guest_port, dst_guest_port, data, len);
    if (pkt.empty()) {
      return false;
    }
    bool any_sent = false;
    for (const auto& p : snapshot) {
      auto agent = p->GetAgent();
      if (!agent) {
        continue;
      }
      if (!is_broadcast && p->virtual_ip != dst_ipv4) {
        continue;
      }
      if (juice_send(agent.get(), reinterpret_cast<const char*>(pkt.data()),
                     pkt.size()) == JUICE_ERR_SUCCESS) {
        p->bytes_sent.fetch_add(pkt.size(), std::memory_order_relaxed);
        any_sent = true;
      }
    }
    return any_sent;
  }

  // Client mode: single link to Host (snapshot[0]).
  const auto& host_session = snapshot[0];
  std::shared_ptr<juice_agent_t> host_agent =
      host_session ? host_session->GetAgent() : nullptr;
  if (!host_session || !host_agent) {
    return false;
  }
  std::vector<uint8_t> pkt;
  if (!is_broadcast && !is_qos &&
      dst_ipv4 != systemlink::p2p::kHostVirtualIp &&
      systemlink::p2p::IsP2pSubnet(dst_ipv4)) {
    // Unicast from Client -> another Client via Host-hub FWD_DATA.
    pkt = systemlink::p2p::EncodeFwdWirePacket(flags, dst_ipv4, src_guest_port,
                                               dst_guest_port, data, len);
  } else {
    pkt = systemlink::p2p::EncodeWirePacket(kind, flags, src_guest_port,
                                            dst_guest_port, data, len);
  }
  if (pkt.empty()) {
    return false;
  }
  if (juice_send(host_agent.get(), reinterpret_cast<const char*>(pkt.data()),
                 pkt.size()) == JUICE_ERR_SUCCESS) {
    host_session->bytes_sent.fetch_add(pkt.size(), std::memory_order_relaxed);
    return true;
  }
  return false;
}

void P2pManager::InjectLoopback(uint8_t flags, uint32_t src_ipv4,
                                uint16_t src_guest_port,
                                uint16_t dst_guest_port, const uint8_t* payload,
                                size_t payload_len) {
  const uint16_t target_host_port =
      systemlink::p2p::ApplyPortOffset(dst_guest_port, port_offset_.load());
  if (target_host_port == 0) {
    return;
  }
  {
    std::lock_guard<std::mutex> slock(sockets_mutex_);
    if (registered_host_ports_.find(target_host_port) ==
        registered_host_ports_.end()) {
      return;
    }
  }

  const std::vector<uint8_t> xdl = systemlink::p2p::EncodeLoopbackPacket(
      flags, src_ipv4, src_guest_port, dst_guest_port, payload, payload_len);
  if (xdl.empty()) {
    return;
  }

  std::lock_guard<std::mutex> ilock(injector_mutex_);
  if (injector_sock_ == -1) {
    return;
  }
  sockaddr_in dst = {};
  dst.sin_family = AF_INET;
  dst.sin_addr.s_addr = htonl(kLoopbackIpHostOrder);
  dst.sin_port = htons(target_host_port);
  sendto(static_cast<p2p_socket_t>(injector_sock_),
         reinterpret_cast<const char*>(xdl.data()),
         static_cast<int>(xdl.size()), 0,
         reinterpret_cast<const sockaddr*>(&dst), sizeof(dst));
}

void P2pManager::HandleReceivedWire(PeerSession* source_peer,
                                    const uint8_t* data, size_t size) {
  if (!source_peer || !active_.load()) {
    return;
  }
  source_peer->bytes_recv.fetch_add(size, std::memory_order_relaxed);

  systemlink::p2p::WirePacket pkt;
  if (!systemlink::p2p::DecodeWirePacket(data, size, &pkt)) {
    return;
  }
  if (pkt.kind == systemlink::p2p::kKindHello) {
    return;
  }

  const P2pRole cur_role = role_.load();
  const uint8_t lb_flags = static_cast<uint8_t>(
      ((pkt.flags & systemlink::p2p::kFlagBroadcast)
           ? systemlink::p2p::kLoopbackFlagBroadcast
           : 0u) |
      ((pkt.kind == systemlink::p2p::kKindQos)
           ? systemlink::p2p::kLoopbackFlagQos
           : 0u));

  if (cur_role == P2pRole::Host) {
    if (pkt.kind == systemlink::p2p::kKindFwdData) {
      // Client -> Host -> Target Client (pkt.orig_src_ipv4 carries dst_ipv4).
      const uint32_t dst_vip = pkt.orig_src_ipv4;
      if (dst_vip == local_virtual_ip_.load()) {
        InjectLoopback(lb_flags, source_peer->virtual_ip, pkt.src_port,
                       pkt.dst_port, pkt.payload, pkt.payload_len);
        return;
      }
      const std::vector<uint8_t> fwd = systemlink::p2p::EncodeFwdWirePacket(
          pkt.flags, source_peer->virtual_ip, pkt.src_port, pkt.dst_port,
          pkt.payload, pkt.payload_len);
      if (fwd.empty()) {
        return;
      }
      std::shared_ptr<PeerSession> target;
      {
        std::lock_guard<std::mutex> lock(peers_mutex_);
        for (const auto& p : peers_) {
          if (p->virtual_ip == dst_vip) {
            target = p;
            break;
          }
        }
      }
      std::shared_ptr<juice_agent_t> target_agent =
          target ? target->GetAgent() : nullptr;
      if (target && target_agent) {
        if (juice_send(target_agent.get(),
                       reinterpret_cast<const char*>(fwd.data()),
                       fwd.size()) == JUICE_ERR_SUCCESS) {
          target->bytes_sent.fetch_add(fwd.size(), std::memory_order_relaxed);
        }
      }
      return;
    }

    // Normal DATA or QOS from Peer -> deliver to Host locally.
    InjectLoopback(lb_flags, source_peer->virtual_ip, pkt.src_port,
                   pkt.dst_port, pkt.payload, pkt.payload_len);

    // If broadcast DATA from a Client, fan out to all OTHER Clients via FWD_DATA.
    if (pkt.kind == systemlink::p2p::kKindData &&
        (pkt.flags & systemlink::p2p::kFlagBroadcast) != 0) {
      const std::vector<uint8_t> fwd = systemlink::p2p::EncodeFwdWirePacket(
          pkt.flags, source_peer->virtual_ip, pkt.src_port, pkt.dst_port,
          pkt.payload, pkt.payload_len);
      if (!fwd.empty()) {
        std::vector<std::shared_ptr<PeerSession>> snapshot;
        {
          std::lock_guard<std::mutex> lock(peers_mutex_);
          snapshot = peers_;
        }
        for (const auto& other : snapshot) {
          if (other.get() == source_peer) {
            continue;
          }
          auto other_agent = other->GetAgent();
          if (!other_agent) {
            continue;
          }
          if (juice_send(other_agent.get(),
                         reinterpret_cast<const char*>(fwd.data()),
                         fwd.size()) == JUICE_ERR_SUCCESS) {
            other->bytes_sent.fetch_add(fwd.size(), std::memory_order_relaxed);
          }
        }
      }
    }
    return;
  }

  // Client mode: packet arrived from Host (either directly from Host, or
  // Host-forwarded from another Client via kKindFwdData).
  const uint32_t src_vip = (pkt.kind == systemlink::p2p::kKindFwdData)
                               ? pkt.orig_src_ipv4
                               : systemlink::p2p::kHostVirtualIp;
  InjectLoopback(lb_flags, src_vip, pkt.src_port, pkt.dst_port, pkt.payload,
                 pkt.payload_len);
}

void P2pManager::OnJuiceStateChanged(juice_agent_t* agent, juice_state_t state,
                                     void* user_ptr) {
  auto* token = static_cast<CallbackToken*>(user_ptr);
  if (!token) {
    return;
  }
  auto session = token->session.lock();
  if (!session) {
    return;
  }

  char local_addr[JUICE_MAX_ADDRESS_STRING_LEN] = {};
  char remote_addr[JUICE_MAX_ADDRESS_STRING_LEN] = {};
  if (state == JUICE_STATE_CONNECTED || state == JUICE_STATE_COMPLETED) {
    juice_get_selected_addresses(agent, local_addr, sizeof(local_addr),
                                 remote_addr, sizeof(remote_addr));
  }

  {
    std::lock_guard<std::mutex> lk(session->mutex);
    session->state = MapJuiceState(state);
    if (local_addr[0] != '\0') {
      session->selected_local = local_addr;
    }
    if (remote_addr[0] != '\0') {
      session->selected_remote = remote_addr;
    }
  }
  XELOGI("P2P: peer {} ICE state -> {} (local={} remote={})",
         FormatVirtualIp(session->virtual_ip), juice_state_to_string(state),
         local_addr[0] ? local_addr : "-", remote_addr[0] ? remote_addr : "-");
}

void P2pManager::OnJuiceCandidate(juice_agent_t* /*agent*/, const char* /*sdp*/,
                                  void* /*user_ptr*/) {}

void P2pManager::OnJuiceGatheringDone(juice_agent_t* /*agent*/,
                                      void* user_ptr) {
  auto* token = static_cast<CallbackToken*>(user_ptr);
  if (!token) {
    return;
  }
  auto session = token->session.lock();
  if (!session) {
    return;
  }
  {
    std::lock_guard<std::mutex> lk(session->mutex);
    session->gathering_done = true;
  }
  session->cv.notify_all();
}

void P2pManager::OnJuiceRecv(juice_agent_t* /*agent*/, const char* data,
                             size_t size, void* user_ptr) {
  auto* token = static_cast<CallbackToken*>(user_ptr);
  if (!token || !token->manager || !data || size == 0) {
    return;
  }
  auto session = token->session.lock();
  if (!session) {
    return;
  }
  token->manager->HandleReceivedWire(
      session.get(), reinterpret_cast<const uint8_t*>(data), size);
}

std::vector<P2pPeerInfo> P2pManager::GetPeers() const {
  std::vector<std::shared_ptr<PeerSession>> snapshot;
  {
    std::lock_guard<std::mutex> lock(peers_mutex_);
    snapshot = peers_;
  }
  std::vector<P2pPeerInfo> out;
  out.reserve(snapshot.size());
  for (const auto& p : snapshot) {
    P2pPeerInfo info;
    info.virtual_ip = p->virtual_ip;
    info.bytes_sent = p->bytes_sent.load(std::memory_order_relaxed);
    info.bytes_recv = p->bytes_recv.load(std::memory_order_relaxed);
    std::lock_guard<std::mutex> sl(p->mutex);
    info.state = p->state;
    info.selected_local = p->selected_local;
    info.selected_remote = p->selected_remote;
    out.push_back(std::move(info));
  }
  return out;
}

std::string P2pManager::GetStatusJson() const {
  const auto peers = GetPeers();
  const std::string last_invite = LastGeneratedInvite();
  std::ostringstream ss;
  ss << "{";
  ss << "\"active\":" << (active_.load() ? "true" : "false") << ",";
  ss << "\"role\":\"" << P2pRoleName(role_.load()) << "\",";
  ss << "\"virtual_ip\":\"" << FormatVirtualIp(local_virtual_ip_.load())
     << "\",";
  ss << "\"port_offset\":" << port_offset_.load() << ",";
  ss << "\"injector_port\":" << injector_port_.load() << ",";
  ss << "\"last_invite\":\"" << EscapeJsonP2p(last_invite) << "\",";
  ss << "\"peers\":[";
  for (size_t i = 0; i < peers.size(); ++i) {
    if (i > 0) ss << ",";
    const auto& p = peers[i];
    ss << "{";
    ss << "\"virtual_ip\":\"" << FormatVirtualIp(p.virtual_ip) << "\",";
    ss << "\"state\":\"" << P2pPeerStateName(p.state) << "\",";
    ss << "\"local\":\"" << p.selected_local << "\",";
    ss << "\"remote\":\"" << p.selected_remote << "\",";
    ss << "\"bytes_sent\":" << p.bytes_sent << ",";
    ss << "\"bytes_recv\":" << p.bytes_recv;
    ss << "}";
  }
  ss << "]}";
  return ss.str();
}

}  // namespace net
}  // namespace kernel
}  // namespace xe
