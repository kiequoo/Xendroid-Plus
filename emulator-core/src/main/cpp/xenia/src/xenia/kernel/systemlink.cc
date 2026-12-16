/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/systemlink.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <mutex>
#include <string>
#include <thread>

#include "xenia/base/cvar.h"
#include "xenia/base/logging.h"
#include "xenia/base/platform.h"
#include "xenia/kernel/net/nat_traversal.h"
#include "xenia/kernel/net/p2p_codec.h"
#include "xenia/kernel/net/p2p_manager.h"
#include "xenia/kernel/systemlink_relay_codec.h"

#ifdef XE_PLATFORM_WIN32
#include <winsock2.h>  // NOLINT(build/include_order)
#include <ws2tcpip.h>  // NOLINT(build/include_order)
#define poll WSAPoll
#define close_socket closesocket
using socket_t = SOCKET;
#else
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <netdb.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
#define close_socket close
using socket_t = int;
constexpr socket_t INVALID_SOCKET = -1;
#endif

DEFINE_bool(systemlink, false,
            "System link: play with the consoles on the local network (the "
            "same Wi-Fi), or named in systemlink_peers.",
            "Network");
DEFINE_string(systemlink_peers, "",
              "Consoles also reached directly, by IPv4 address, separated by "
              "commas: those on another subnet or a VPN (ZeroTier, Tailscale) "
              "that the local network's broadcasts don't reach. Naming one on "
              "either console is enough.",
              "Network");
DEFINE_string(systemlink_relay, "",
              "UDP room-code relay server host[:port] for online System Link "
              "(e.g. relay.example.com:30740). Empty: LAN/VPN only.",
              "Network");
DEFINE_string(systemlink_room, "",
              "Room code (1-8 alphanumeric characters) for online System Link "
              "relay.",
              "Network");
DEFINE_transient_string(systemlink_address, "",
              "This console's IPv4 address on the network (the app sets it at "
              "launch); empty: the first Wi-Fi or Ethernet interface's.",
              "Network");
DEFINE_transient_string(systemlink_broadcast, "",
              "The local network's broadcast address and prefix, A.B.C.D/BITS "
              "(the app sets it at launch); empty: from the interface.",
              "Network");
DEFINE_transient_string(systemlink_mac, "",
              "This console's Ethernet address, XX:XX:XX:XX:XX:XX, its own on "
              "each device (the app keeps one); empty: one made from its IPv4 "
              "address.",
              "Network");
DEFINE_string(systemlink_mode, "auto",
              "System link transport mode: auto, lan, relay, or p2p.",
              "Network");
DEFINE_bool(systemlink_upnp, true,
            "Attempt UPnP IGD port mapping when P2P System Link is active.",
            "Network");
DEFINE_int32(systemlink_port_offset, 0,
             "Host UDP/TCP port offset (0..2000) for running multiple "
             "consoles behind one NAT or host. 0 in pure LAN unless set.",
             "Network");
DEFINE_string(systemlink_signaling_url, "",
              "Optional HTTP signaling server URL for P2P System Link invite "
              "exchange. Empty: manual invite exchange.",
              "Network");
DEFINE_string(systemlink_stun_server, "stun.l.google.com:19302",
              "STUN server host[:port] for P2P ICE gathering and NAT probe.",
              "Network");
DEFINE_transient_string(systemlink_local_addrs, "",
                        "Comma-separated local IPv4/IPv6 addresses injected as "
                        "ICE host candidates (set by the app at launch).",
                        "Network");
DEFINE_transient_string(systemlink_p2p_invite, "",
                        "Transient P2P invite token (XDP2O:... or XDP2A:...) "
                        "applied automatically when System Link initializes.",
                        "Network");

namespace xe {
namespace kernel {
namespace systemlink {

namespace {

constexpr uint32_t kAllOnes = 0xFFFFFFFFu;
constexpr uint32_t kLoopbackNet = 0x7F000000u;
// Consoles heard from outside the local network: how many, and how long one
// stays without a word.
constexpr size_t kRemotesMax = 16;
constexpr auto kRemoteTtl = std::chrono::minutes(5);

using Clock = std::chrono::steady_clock;

struct Remote {
  uint32_t address;
  Clock::time_point seen;
};

struct State {
  uint32_t local = 0;
  uint32_t broadcast = kAllOnes;
  uint32_t mask = 0;  // 0: not known
  uint8_t mac[6] = {};
  std::vector<uint32_t> peers;

  bool relay_active = false;
  uint32_t relay_ip = 0;
  uint16_t relay_port = 0;
  std::string relay_room;
  socket_t relay_ctrl_sock = INVALID_SOCKET;
  std::atomic<bool> relay_stop{false};
  std::thread relay_thread;
  std::mutex relay_cv_mutex;
  std::condition_variable relay_cv;
  std::mutex relay_sockets_mutex;
  std::map<uint64_t, uint16_t> relay_sockets;

  ~State() {
    relay_stop.store(true);
    relay_cv.notify_all();
    if (relay_thread.joinable()) {
      relay_thread.join();
    }
    if (relay_ctrl_sock != INVALID_SOCKET) {
      close_socket(relay_ctrl_sock);
      relay_ctrl_sock = INVALID_SOCKET;
    }
  }

  std::mutex mutex;
  std::vector<Remote> remotes;
};

std::atomic<bool> state_initialized{false};

bool ParseAddress(const std::string& text, uint32_t* out) {
  in_addr a;
  if (inet_pton(AF_INET, text.c_str(), &a) != 1) {
    return false;
  }
  *out = ntohl(a.s_addr);
  return true;
}

std::string Trim(const std::string& s) {
  const auto begin = s.find_first_not_of(" \t");
  if (begin == std::string::npos) {
    return {};
  }
  return s.substr(begin, s.find_last_not_of(" \t") - begin + 1);
}

std::string LowerTrim(const std::string& s) {
  std::string out = Trim(s);
  for (char& c : out) {
    if (c >= 'A' && c <= 'Z') {
      c = static_cast<char>(c - 'A' + 'a');
    }
  }
  return out;
}

bool InitP2p(State& s) {
  const std::string invite = Trim(cvars::systemlink_p2p_invite);
  const std::string mode = LowerTrim(cvars::systemlink_mode);
  if (!cvars::systemlink || mode == "lan" || mode == "relay") {
    return false;
  }
  const uint16_t offset = p2p::ClampPortOffset(cvars::systemlink_port_offset);
  auto& p2p_mgr = net::P2pManager::Instance();
  p2p_mgr.SetPortOffset(offset);
  if (!invite.empty()) {
    if (invite.rfind(p2p::kOfferPrefix, 0) == 0) {
      const std::string answer = p2p_mgr.AcceptHostOffer(
          invite, cvars::systemlink_stun_server, cvars::systemlink_local_addrs,
          offset, 3000, UpnpEnabled());
      if (!answer.empty()) {
        s.local = p2p_mgr.LocalVirtualIp();
        s.mask = p2p::kSubnetMask;
        s.broadcast = p2p::kSubnetBroadcast;
        return true;
      }
    } else if (invite.rfind(p2p::kAnswerPrefix, 0) == 0) {
      if (p2p_mgr.ApplyPeerAnswer(invite)) {
        s.local = p2p_mgr.LocalVirtualIp();
        s.mask = p2p::kSubnetMask;
        s.broadcast = p2p::kSubnetBroadcast;
        return true;
      }
    }
  } else if (mode == "p2p") {
    if (p2p_mgr.StartHost(cvars::systemlink_stun_server,
                          cvars::systemlink_local_addrs, offset)) {
      s.local = p2p_mgr.LocalVirtualIp();
      s.mask = p2p::kSubnetMask;
      s.broadcast = p2p::kSubnetBroadcast;
      return true;
    }
  }
  return false;
}

uint32_t PrefixMask(unsigned bits) {
  return bits == 0 ? 0 : bits >= 32 ? kAllOnes : kAllOnes << (32 - bits);
}

std::string AddressText(uint32_t address) {
  return fmt::format("{}.{}.{}.{}", address >> 24, (address >> 16) & 0xFF,
                     (address >> 8) & 0xFF, address & 0xFF);
}

bool ResolveIpv4(const std::string& host, uint32_t* out) {
  if (ParseAddress(host, out)) {
    return true;
  }
  addrinfo hints = {};
  hints.ai_family = AF_INET;
  hints.ai_socktype = SOCK_DGRAM;
  addrinfo* res = nullptr;
  if (getaddrinfo(host.c_str(), nullptr, &hints, &res) != 0 || !res) {
    return false;
  }
  const auto* sin = reinterpret_cast<const sockaddr_in*>(res->ai_addr);
  *out = ntohl(sin->sin_addr.s_addr);
  freeaddrinfo(res);
  return true;
}

void SendRelayPacket(socket_t sock, uint32_t relay_ip, uint16_t relay_port,
                     const std::vector<uint8_t>& pkt) {
  if (sock == INVALID_SOCKET || pkt.empty()) {
    return;
  }
  sockaddr_in to = {};
  to.sin_family = AF_INET;
  to.sin_addr.s_addr = htonl(relay_ip);
  to.sin_port = htons(relay_port);
  sendto(sock, reinterpret_cast<const char*>(pkt.data()),
         static_cast<int>(pkt.size()), 0,
         reinterpret_cast<const sockaddr*>(&to), sizeof(to));
}

void InitRelay(State& s) {
  const std::string relay_raw = Trim(cvars::systemlink_relay);
  const std::string room_raw = Trim(cvars::systemlink_room);
  if (!cvars::systemlink || relay_raw.empty() || room_raw.empty()) {
    return;
  }
  std::string host;
  uint16_t port = relay::kDefaultPort;
  if (!relay::ParseRelayAddress(relay_raw, &host, &port)) {
    XELOGW("System link: invalid systemlink_relay '{}'", relay_raw);
    return;
  }
  const std::string room = relay::NormalizeRoom(room_raw);
  if (room.empty()) {
    XELOGW("System link: invalid systemlink_room '{}'", room_raw);
    return;
  }
  uint32_t relay_ip = 0;
  if (!ResolveIpv4(host, &relay_ip)) {
    XELOGW("System link: failed to resolve relay host '{}'", host);
    return;
  }

  const socket_t ctrl = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (ctrl == INVALID_SOCKET) {
    XELOGW("System link: failed to create relay control socket");
    return;
  }

  const std::vector<uint8_t> join_pkt = relay::EncodeJoin(room, s.mac, 0);
  uint8_t rx[64];
  relay::JoinAck ack = {};
  bool joined = false;

  for (int attempt = 0; attempt < 3 && !joined; ++attempt) {
    SendRelayPacket(ctrl, relay_ip, port, join_pkt);
    const auto deadline = Clock::now() + std::chrono::milliseconds(400);
    for (;;) {
      const auto left = std::chrono::duration_cast<std::chrono::milliseconds>(
                            deadline - Clock::now())
                            .count();
      if (left <= 0) {
        break;
      }
      pollfd pfd = {};
      pfd.fd = ctrl;
      pfd.events = POLLIN;
      if (poll(&pfd, 1, static_cast<int>(left)) <= 0) {
        break;
      }
      sockaddr_in from = {};
      socklen_t from_len = sizeof(from);
      const auto len =
          recvfrom(ctrl, reinterpret_cast<char*>(rx), sizeof(rx), 0,
                   reinterpret_cast<sockaddr*>(&from), &from_len);
      if (len > 0 && relay::DecodeJoinAck(rx, static_cast<size_t>(len), &ack) &&
          ack.room == room && ack.virtual_ip != 0) {
        joined = true;
        break;
      }
    }
  }

  if (!joined) {
    XELOGW("System link: relay handshake timed out for {}:{} room {}", host,
           port, room);
    close_socket(ctrl);
    return;
  }

  if (s.relay_thread.joinable()) {
    s.relay_stop.store(true);
    s.relay_cv.notify_all();
    s.relay_thread.join();
  }
  if (s.relay_ctrl_sock != INVALID_SOCKET) {
    close_socket(s.relay_ctrl_sock);
    s.relay_ctrl_sock = INVALID_SOCKET;
  }

  s.local = ack.virtual_ip;
  s.mask = relay::kSubnetMask;
  s.broadcast = relay::kSubnetBroadcast;
  s.relay_active = true;
  s.relay_ip = relay_ip;
  s.relay_port = port;
  s.relay_room = room;
  s.relay_ctrl_sock = ctrl;
  s.relay_stop.store(false);

  XELOGI("System link: relay connected to {}:{} room {} as {} ({} peer(s))",
         host, port, room, AddressText(s.local), ack.peer_count);

  s.relay_thread = std::thread([&s]() {
    while (!s.relay_stop.load()) {
      {
        std::unique_lock<std::mutex> cv_lock(s.relay_cv_mutex);
        s.relay_cv.wait_for(cv_lock, std::chrono::seconds(5),
                            [&s]() { return s.relay_stop.load(); });
      }
      if (s.relay_stop.load()) {
        break;
      }
      const std::vector<uint8_t> ctrl_join =
          relay::EncodeJoin(s.relay_room, s.mac, 0);
      SendRelayPacket(s.relay_ctrl_sock, s.relay_ip, s.relay_port, ctrl_join);

      std::lock_guard<std::mutex> lock(s.relay_sockets_mutex);
      for (const auto& kv : s.relay_sockets) {
        const std::vector<uint8_t> sock_join =
            relay::EncodeJoin(s.relay_room, s.mac, kv.second);
        SendRelayPacket(static_cast<socket_t>(kv.first), s.relay_ip,
                        s.relay_port, sock_join);
      }
    }
  });
}

// The interface to play on: the one with systemlink_address, else the first
// Wi-Fi one up, else any other one up that isn't loopback.
void FindInterface(State& s) {
#ifndef XE_PLATFORM_WIN32
  ifaddrs* list;
  if (getifaddrs(&list) != 0) {
    return;
  }
  const ifaddrs* chosen = nullptr;
  for (const ifaddrs* i = list; i; i = i->ifa_next) {
    if (!i->ifa_addr || i->ifa_addr->sa_family != AF_INET ||
        !(i->ifa_flags & IFF_UP) || (i->ifa_flags & IFF_LOOPBACK)) {
      continue;
    }
    const uint32_t address =
        ntohl(reinterpret_cast<const sockaddr_in*>(i->ifa_addr)->sin_addr.s_addr);
    if (s.local) {
      if (address == s.local) {
        chosen = i;
        break;
      }
      continue;
    }
    const bool wifi = i->ifa_name && !std::strncmp(i->ifa_name, "wlan", 4);
    if (!chosen || (wifi && std::strncmp(chosen->ifa_name, "wlan", 4))) {
      chosen = i;
    }
  }
  if (chosen) {
    s.local = ntohl(
        reinterpret_cast<const sockaddr_in*>(chosen->ifa_addr)->sin_addr.s_addr);
    if (!s.mask && chosen->ifa_netmask) {
      s.mask = ntohl(reinterpret_cast<const sockaddr_in*>(chosen->ifa_netmask)
                         ->sin_addr.s_addr);
      if (s.mask) {
        s.broadcast = (s.local & s.mask) | ~s.mask;
      }
    }
  }
  freeifaddrs(list);
#endif  // XE_PLATFORM_WIN32
}

State& Get() {
  static State state;
  static std::once_flag once;
  std::call_once(once, []() {
    State& s = state;
    if (!cvars::systemlink_address.empty() &&
        !ParseAddress(Trim(cvars::systemlink_address), &s.local)) {
      XELOGW("System link: systemlink_address {} is not an IPv4 address",
             cvars::systemlink_address);
    }

    const std::string bcast = Trim(cvars::systemlink_broadcast);
    if (!bcast.empty()) {
      const auto slash = bcast.find('/');
      uint32_t address;
      if (ParseAddress(bcast.substr(0, slash), &address)) {
        s.broadcast = address;
        if (slash != std::string::npos) {
          s.mask = PrefixMask(
              static_cast<unsigned>(std::strtoul(bcast.c_str() + slash + 1,
                                                 nullptr, 10)));
        }
      } else {
        XELOGW("System link: systemlink_broadcast {} is not A.B.C.D/BITS",
               bcast);
      }
    }

    FindInterface(s);

    std::string peers = cvars::systemlink_peers;
    size_t at = 0;
    while (at <= peers.size()) {
      size_t end = peers.find_first_of(", ;", at);
      if (end == std::string::npos) {
        end = peers.size();
      }
      // A port after the address is the title's own; the address is enough.
      const std::string item = Trim(peers.substr(at, end - at));
      const std::string host = item.substr(0, item.find(':'));
      uint32_t address;
      if (!host.empty()) {
        if (ParseAddress(host, &address)) {
          s.peers.push_back(address);
        } else {
          XELOGW("System link: peer {} is not an IPv4 address", item);
        }
      }
      at = end + 1;
    }

    unsigned mac[6];
    if (std::sscanf(cvars::systemlink_mac.c_str(),
                    "%2x:%2x:%2x:%2x:%2x:%2x", &mac[0], &mac[1], &mac[2],
                    &mac[3], &mac[4], &mac[5]) == 6) {
      for (int i = 0; i < 6; i++) {
        s.mac[i] = static_cast<uint8_t>(mac[i]);
      }
    } else {
      // Microsoft's prefix marked locally administered (no real console has
      // it), then the address: two devices on one network never share it.
      s.mac[0] = 0x02;
      s.mac[1] = 0x22;
      s.mac[2] = 0x48;
      s.mac[3] = static_cast<uint8_t>(s.local >> 16);
      s.mac[4] = static_cast<uint8_t>(s.local >> 8);
      s.mac[5] = static_cast<uint8_t>(s.local);
    }

    net::NatTraversalService::Instance().SetPortOffset(
        cvars::systemlink_port_offset);
    net::P2pManager::Instance().SetPortOffset(
        p2p::ClampPortOffset(cvars::systemlink_port_offset));

    const std::string mode = LowerTrim(cvars::systemlink_mode);
    if (mode != "lan") {
      if (!InitP2p(s) && mode != "p2p") {
        InitRelay(s);
      }
    }
    state_initialized.store(true);

    if (cvars::systemlink) {
      XELOGI(
          "System link: this console is {} ({:02X}:{:02X}:{:02X}:{:02X}:{:02X}:"
          "{:02X}) (.{}), broadcasts to {} (/{}), {} peers named",
          s.local ? AddressText(s.local) : std::string("not on a network"),
          s.mac[0], s.mac[1], s.mac[2], s.mac[3], s.mac[4], s.mac[5],
          s.local & 0xFF, AddressText(s.broadcast), __builtin_popcount(s.mask),
          s.peers.size());
    }
  });
  return state;
}

bool InLocalNetwork(const State& s, uint32_t address) {
  return s.mask && s.local && (address & s.mask) == (s.local & s.mask);
}

}  // namespace

bool Enabled() { return cvars::systemlink; }

bool UpnpEnabled() { return Enabled() && cvars::systemlink_upnp; }

uint32_t LocalAddress() {
  if (P2pActive()) {
    return net::P2pManager::Instance().LocalVirtualIp();
  }
  return Get().local;
}

uint32_t BroadcastAddress() {
  if (P2pActive()) {
    return p2p::kSubnetBroadcast;
  }
  return Get().broadcast;
}

bool IsBroadcast(uint32_t address) {
  return address == kAllOnes || address == BroadcastAddress();
}

bool IsLocalAddress(uint32_t address) {
  // The address broadcasts leave from. Asked of every datagram from a
  // console's port, so no interface listing here.
  return address == LocalAddress();
}

void MacAddress(uint8_t mac[6]) { std::memcpy(mac, Get().mac, 6); }

std::vector<uint32_t> BroadcastPeers() {
  State& s = Get();
  std::vector<uint32_t> out = s.peers;
  const auto now = Clock::now();
  std::lock_guard<std::mutex> lock(s.mutex);
  for (const Remote& r : s.remotes) {
    if (now - r.seen < kRemoteTtl &&
        std::find(out.begin(), out.end(), r.address) == out.end()) {
      out.push_back(r.address);
    }
  }
  return out;
}

void Heard(uint32_t address) {
  if (!Enabled()) {
    return;
  }
  State& s = Get();
  // Only those outside the local network need telling of broadcasts.
  if (!s.mask || InLocalNetwork(s, address) ||
      (address & 0xFF000000u) == kLoopbackNet || address == s.local) {
    return;
  }
  const auto now = Clock::now();
  std::lock_guard<std::mutex> lock(s.mutex);
  Remote* oldest = nullptr;
  for (Remote& r : s.remotes) {
    if (r.address == address) {
      r.seen = now;
      return;
    }
    if (!oldest || r.seen < oldest->seen) {
      oldest = &r;
    }
  }
  XELOGI("System link: console at {} (outside the local network, .{})",
         AddressText(address), address & 0xFF);
  if (s.remotes.size() < kRemotesMax) {
    s.remotes.push_back({address, now});
  } else {
    *oldest = {address, now};
  }
}

bool IsConsole(uint32_t address) {
  if ((address & 0xFF000000u) == kLoopbackNet) {
    return true;
  }
  if (!Enabled()) {
    return false;
  }
  State& s = Get();
  if (P2pActive() && p2p::IsP2pSubnet(address)) {
    return true;
  }
  if (IsBroadcast(address) || address == LocalAddress() ||
      InLocalNetwork(s, address) ||
      std::find(s.peers.begin(), s.peers.end(), address) != s.peers.end()) {
    return true;
  }
  std::lock_guard<std::mutex> lock(s.mutex);
  for (const Remote& r : s.remotes) {
    if (r.address == address) {
      return true;
    }
  }
  return false;
}

uint16_t EffectivePortOffset() {
  return p2p::ClampPortOffset(cvars::systemlink_port_offset);
}

uint16_t HostPort(uint16_t guest_port) {
  return p2p::ApplyPortOffset(guest_port, EffectivePortOffset());
}

uint16_t GuestPort(uint16_t host_port) {
  return p2p::ReversePortOffset(host_port, EffectivePortOffset());
}

std::string Describe(uint32_t address) {
  State& s = Get();
  const char* what =
      address == LocalAddress()               ? "this console"
      : IsBroadcast(address)                  ? "broadcast"
      : (address & 0xFF000000u) == kLoopbackNet ? "loopback"
      : (P2pActive() && p2p::IsP2pSubnet(address)) ? "p2p peer"
      : InLocalNetwork(s, address)            ? "local network"
      : std::find(s.peers.begin(), s.peers.end(), address) != s.peers.end()
          ? "named peer"
          : IsConsole(address) ? "console heard outside"
                               : "not a console";
  if (!IsConsole(address)) {
    // Its first byte too, to tell a mangled address from a server's.
    return fmt::format("{} {}.x.x.{}", what, address >> 24, address & 0xFF);
  }
  return fmt::format("{} .{}", what, address & 0xFF);
}

void Trace(bool sent, uint32_t address, uint16_t port, uint16_t local_port,
           const uint8_t* data, size_t size) {
  constexpr uint32_t kPerFlow = 3;
  constexpr size_t kBytesShown = 16;
  static std::mutex mutex;
  static std::map<uint64_t, uint32_t> flows;
  const uint64_t key = (uint64_t(sent) << 63) | (uint64_t(address) << 31) |
                       (uint64_t(port) << 15) | (local_port & 0x7FFF);
  uint32_t n;
  {
    std::lock_guard<std::mutex> lock(mutex);
    if (flows.size() >= 256 && !flows.count(key)) {
      return;
    }
    n = flows[key]++;
  }
  if (n >= kPerFlow) {
    return;
  }
  std::string bytes;
  for (size_t i = 0; i < std::min(size, kBytesShown); i++) {
    bytes += fmt::format("{:02X}", data[i]);
  }
  XELOGI("System link: #{} {} {} port {} (title's {}), socket on port {}, {} "
         "bytes: {}{}",
         n + 1, sent ? "to" : "from", Describe(address), port,
         GuestPort(port), local_port, size, bytes,
         size > kBytesShown ? ".." : "");
}

namespace {

// A probe: magic, kind, sequence, the session's XNKID; an answer adds the
// data's length (big-endian) and the data.
constexpr uint8_t kQosMagic[4] = {'X', 'Q', 'O', 'S'};
constexpr uint8_t kQosProbe = 1;
constexpr uint8_t kQosAnswer = 2;
constexpr uint8_t kQosDisabled = 3;
constexpr size_t kQosHeader = 4 + 1 + 1 + 8;
constexpr size_t kQosDataMax = 1024;
constexpr unsigned kQosProbesMax = 8;
constexpr int kQosProbeTimeoutMs = 500;

struct Listener {
  bool enabled = false;
  std::vector<uint8_t> data;
  Clock::time_point changed;
};

std::mutex qos_mutex;
std::map<uint64_t, Listener> listeners;

uint64_t KidValue(const uint8_t kid[8]) {
  uint64_t v;
  std::memcpy(&v, kid, 8);
  return v;
}

bool IsQosPacket(const uint8_t* p, size_t len) {
  return len >= kQosHeader && !std::memcmp(p, kQosMagic, 4);
}

void AnswerProbes() {
  const socket_t s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (s == INVALID_SOCKET) {
    XELOGE("System link: no socket for QoS answers");
    return;
  }
  const int one = 1;
  setsockopt(s, SOL_SOCKET, SO_REUSEADDR,
             reinterpret_cast<const char*>(&one), sizeof(one));
  const uint16_t qos_host_port = HostPort(kQosPort);
  sockaddr_in local = {};
  local.sin_family = AF_INET;
  local.sin_port = htons(qos_host_port);
  local.sin_addr.s_addr = htonl(INADDR_ANY);
  if (bind(s, reinterpret_cast<sockaddr*>(&local), sizeof(local)) != 0) {
    XELOGE("System link: port {} for QoS answers is taken", qos_host_port);
    close_socket(s);
    return;
  }
  XELOGI("System link: answering QoS probes on port {} (guest {})",
         qos_host_port, kQosPort);
  if (RelayActive()) {
    RelayRegisterSocket(static_cast<uint64_t>(s), qos_host_port);
  }
  P2pRegisterSocket(qos_host_port);
  std::vector<uint8_t> in(relay::kDataHeaderSize + kQosHeader + 2 +
                          kQosDataMax);
  std::vector<uint8_t> out;
  for (;;) {
    sockaddr_in from = {};
    socklen_t from_len = sizeof(from);
    const auto len =
        recvfrom(s, reinterpret_cast<char*>(in.data()),
                 static_cast<int>(in.size()), 0,
                 reinterpret_cast<sockaddr*>(&from), &from_len);
    if (len < 0) {
      continue;
    }
    const uint8_t* payload = in.data();
    size_t payload_len = static_cast<size_t>(len);
    bool from_relay = false;
    bool from_p2p = false;
    uint32_t prober = ntohl(from.sin_addr.s_addr);
    uint16_t prober_port = ntohs(from.sin_port);
    uint32_t p2p_src_ip = 0;
    uint16_t p2p_src_guest_port = 0;
    const uint8_t* p2p_payload = nullptr;
    size_t p2p_payload_len = 0;
    if (UnwrapP2pLoopbackPacket(prober, prober_port, in.data(), payload_len,
                                &p2p_src_ip, &p2p_src_guest_port, &p2p_payload,
                                &p2p_payload_len)) {
      from_p2p = true;
      prober = p2p_src_ip;
      prober_port = p2p_src_guest_port;
      payload = p2p_payload;
      payload_len = p2p_payload_len;
    } else if (RelayActive() && relay::HasMagic(in.data(), payload_len)) {
      if (in[4] == relay::kMsgJoinAck) {
        continue;
      }
      relay::DataPacket pkt;
      if (!relay::DecodeData(in.data(), payload_len, &pkt)) {
        continue;
      }
      from_relay = true;
      prober = pkt.src_ipv4;
      prober_port = pkt.src_port;
      payload = pkt.payload;
      payload_len = pkt.payload_len;
    }
    if (!IsQosPacket(payload, payload_len) || payload[4] != kQosProbe) {
      continue;
    }
    out.assign(payload, payload + kQosHeader);
    {
      std::lock_guard<std::mutex> lock(qos_mutex);
      auto it = listeners.find(KidValue(&payload[6]));
      if (it == listeners.end()) {
        // A title that probes with another key than the one it published
        // under still means this console's session: the latest one taking
        // players.
        for (auto i = listeners.begin(); i != listeners.end(); ++i) {
          if (i->second.enabled &&
              (it == listeners.end() || i->second.changed > it->second.changed)) {
            it = i;
          }
        }
      }
      static std::vector<uint32_t> logged;
      if (std::find(logged.begin(), logged.end(), prober) == logged.end() &&
          logged.size() < 64) {
        logged.push_back(prober);
        XELOGI("System link: QoS probe from {}: {}", Describe(prober),
               it == listeners.end() ? "no session published, not answering"
               : it->second.enabled  ? "answering, taking players"
                                     : "answering, not taking players");
      }
      if (it == listeners.end()) {
        continue;
      }
      out[4] = it->second.enabled ? kQosAnswer : kQosDisabled;
      const auto& data = it->second.data;
      out.push_back(static_cast<uint8_t>(data.size() >> 8));
      out.push_back(static_cast<uint8_t>(data.size()));
      out.insert(out.end(), data.begin(), data.end());
    }
    if (from_p2p) {
      net::P2pManager::Instance().SendPacket(prober, kQosPort, prober_port,
                                             out.data(), out.size(), false,
                                             true);
    } else if (from_relay) {
      const std::vector<uint8_t> wrapped = relay::EncodeData(
          RelayRoom(), prober, kQosPort, prober_port, out.data(), out.size());
      SendRelayPacket(s, RelayServerAddress(), RelayServerPort(), wrapped);
    } else {
      sendto(s, reinterpret_cast<const char*>(out.data()),
             static_cast<int>(out.size()), 0,
             reinterpret_cast<sockaddr*>(&from), from_len);
    }
  }
}

// The answering thread, started by the first session published.
void StartAnswering() {
  static std::once_flag once;
  std::call_once(once, []() { std::thread(AnswerProbes).detach(); });
}

}  // namespace

void QosSetEnabled(const uint8_t kid[8], bool enabled) {
  if (!Enabled()) {
    return;
  }
  StartAnswering();
  std::lock_guard<std::mutex> lock(qos_mutex);
  Listener& l = listeners[KidValue(kid)];
  l.enabled = enabled;
  l.changed = Clock::now();
}

void QosSetData(const uint8_t kid[8], const uint8_t* data, size_t size) {
  if (!Enabled()) {
    return;
  }
  StartAnswering();
  std::lock_guard<std::mutex> lock(qos_mutex);
  Listener& l = listeners[KidValue(kid)];
  l.data.assign(data, data + std::min(size, kQosDataMax));
  l.changed = Clock::now();
}

void QosRelease(const uint8_t kid[8]) {
  std::lock_guard<std::mutex> lock(qos_mutex);
  listeners.erase(KidValue(kid));
}

void Shutdown() {
  {
    std::lock_guard<std::mutex> lock(qos_mutex);
    listeners.clear();
  }
  net::P2pManager::Instance().Shutdown();
  net::NatTraversalService::Instance().Shutdown();
  if (state_initialized.load()) {
    State& s = Get();
    s.relay_stop.store(true);
    s.relay_cv.notify_all();
    if (s.relay_thread.joinable()) {
      s.relay_thread.join();
    }
    if (s.relay_active) {
      const std::vector<uint8_t> leave_pkt =
          relay::EncodeLeave(s.relay_room, s.mac);
      SendRelayPacket(s.relay_ctrl_sock, s.relay_ip, s.relay_port, leave_pkt);
      s.relay_active = false;
    }
    if (s.relay_ctrl_sock != INVALID_SOCKET) {
      close_socket(s.relay_ctrl_sock);
      s.relay_ctrl_sock = INVALID_SOCKET;
    }
  }
}

bool RelayActive() { return Enabled() && Get().relay_active; }

uint32_t RelayServerAddress() { return Get().relay_ip; }

uint16_t RelayServerPort() { return Get().relay_port; }

std::string RelayRoom() { return Get().relay_room; }

void RelayRegisterSocket(uint64_t native_fd, uint16_t bind_port) {
  if (!RelayActive() || native_fd == static_cast<uint64_t>(-1)) {
    return;
  }
  State& s = Get();
  {
    std::lock_guard<std::mutex> lock(s.relay_sockets_mutex);
    s.relay_sockets[native_fd] = bind_port;
  }
  const std::vector<uint8_t> join_pkt =
      relay::EncodeJoin(s.relay_room, s.mac, bind_port);
  SendRelayPacket(static_cast<socket_t>(native_fd), s.relay_ip, s.relay_port,
                  join_pkt);
}

void RelayUnregisterSocket(uint64_t native_fd) {
  if (!state_initialized.load() || native_fd == static_cast<uint64_t>(-1)) {
    return;
  }
  State& s = Get();
  std::lock_guard<std::mutex> lock(s.relay_sockets_mutex);
  s.relay_sockets.erase(native_fd);
}

bool RelayShouldWrap(uint32_t dst_ipv4) {
  return RelayActive() &&
         (IsBroadcast(dst_ipv4) || relay::IsRelaySubnet(dst_ipv4));
}

bool P2pActive() {
  return Enabled() && net::P2pManager::Instance().IsActive();
}

bool P2pShouldWrap(uint32_t dst_ipv4) {
  return P2pActive() &&
         (IsBroadcast(dst_ipv4) || p2p::IsP2pSubnet(dst_ipv4));
}

bool P2pSendTo(uint32_t dst_ipv4, uint16_t src_guest_port,
               uint16_t dst_guest_port, const uint8_t* data, size_t size) {
  if (!P2pActive()) {
    return false;
  }
  const bool bcast = IsBroadcast(dst_ipv4);
  return net::P2pManager::Instance().SendPacket(
      dst_ipv4, src_guest_port, dst_guest_port, data, size, bcast, false);
}

void P2pRegisterSocket(uint16_t host_port) {
  if (!Enabled() || host_port == 0) {
    return;
  }
  net::P2pManager::Instance().RegisterSocket(host_port);
}

void P2pUnregisterSocket(uint16_t host_port) {
  if (host_port == 0) {
    return;
  }
  net::P2pManager::Instance().UnregisterSocket(host_port);
}

uint16_t P2pInjectorPort() { return net::P2pManager::Instance().InjectorPort(); }

bool UnwrapP2pLoopbackPacket(uint32_t src_ipv4, uint16_t src_host_port,
                             const uint8_t* data, size_t len,
                             uint32_t* out_src_ipv4,
                             uint16_t* out_src_guest_port,
                             const uint8_t** out_payload,
                             size_t* out_payload_len) {
  const uint16_t inj_port = P2pInjectorPort();
  if (inj_port == 0 || src_ipv4 != 0x7F000001u ||
      src_host_port != inj_port) {
    return false;
  }
  p2p::LoopbackPacket pkt;
  if (!p2p::DecodeLoopbackPacket(data, len, &pkt)) {
    return false;
  }
  if (out_src_ipv4) {
    *out_src_ipv4 = pkt.src_ipv4;
  }
  if (out_src_guest_port) {
    *out_src_guest_port = pkt.src_port;
  }
  if (out_payload) {
    *out_payload = pkt.payload;
  }
  if (out_payload_len) {
    *out_payload_len = pkt.payload_len;
  }
  return true;
}

uint32_t RewriteBindAddress(uint32_t bind_ipv4) {
  if (bind_ipv4 == 0) {
    return 0;
  }
  if (P2pActive() &&
      (p2p::IsP2pSubnet(bind_ipv4) || bind_ipv4 == LocalAddress())) {
    return 0;
  }
  if (RelayActive() &&
      (relay::IsRelaySubnet(bind_ipv4) || bind_ipv4 == LocalAddress())) {
    return 0;
  }
  return bind_ipv4;
}

std::string P2pCreateHostInvite(int gather_timeout_ms) {
  if (!Enabled()) {
    return {};
  }
  return net::P2pManager::Instance().CreateHostOffer(
      cvars::systemlink_stun_server, cvars::systemlink_local_addrs,
      EffectivePortOffset(), gather_timeout_ms, nullptr, UpnpEnabled());
}

bool P2pApplyAnswerInvite(const std::string& answer_invite) {
  if (!Enabled()) {
    return false;
  }
  return net::P2pManager::Instance().ApplyPeerAnswer(answer_invite);
}

std::string P2pAcceptOfferInvite(const std::string& offer_invite,
                                 int gather_timeout_ms) {
  if (!Enabled()) {
    return {};
  }
  return net::P2pManager::Instance().AcceptHostOffer(
      offer_invite, cvars::systemlink_stun_server,
      cvars::systemlink_local_addrs, EffectivePortOffset(), gather_timeout_ms,
      UpnpEnabled());
}

std::string P2pStatusJson() {
  return net::P2pManager::Instance().GetStatusJson();
}

QosResult QosProbe(uint32_t address, const uint8_t kid[8], unsigned probes) {
  QosResult result;
  probes = std::clamp(probes, 1u, kQosProbesMax);
  const socket_t s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  if (s == INVALID_SOCKET) {
    return result;
  }
  const bool via_p2p = P2pShouldWrap(address);
  const bool via_relay = !via_p2p && RelayShouldWrap(address);
  uint16_t local_port = 0;
  uint16_t local_guest_port = 0;
  sockaddr_in to = {};
  to.sin_family = AF_INET;
  if (via_p2p) {
    sockaddr_in local = {};
    local.sin_family = AF_INET;
    local.sin_addr.s_addr = htonl(INADDR_ANY);
    local.sin_port = 0;
    bind(s, reinterpret_cast<const sockaddr*>(&local), sizeof(local));
    socklen_t local_len = sizeof(local);
    if (getsockname(s, reinterpret_cast<sockaddr*>(&local), &local_len) == 0) {
      local_port = ntohs(local.sin_port);
      local_guest_port = GuestPort(local_port);
    }
    P2pRegisterSocket(local_port);
  } else if (via_relay) {
    sockaddr_in local = {};
    local.sin_family = AF_INET;
    local.sin_addr.s_addr = htonl(INADDR_ANY);
    local.sin_port = 0;
    bind(s, reinterpret_cast<const sockaddr*>(&local), sizeof(local));
    socklen_t local_len = sizeof(local);
    if (getsockname(s, reinterpret_cast<sockaddr*>(&local), &local_len) == 0) {
      local_port = ntohs(local.sin_port);
    }
    uint8_t mac[6];
    MacAddress(mac);
    const std::vector<uint8_t> join_pkt =
        relay::EncodeJoin(RelayRoom(), mac, local_port);
    SendRelayPacket(s, RelayServerAddress(), RelayServerPort(), join_pkt);
    to.sin_port = htons(RelayServerPort());
    to.sin_addr.s_addr = htonl(RelayServerAddress());
  } else {
    to.sin_port = htons(kQosPort);
    to.sin_addr.s_addr = htonl(address);
  }

  std::vector<uint8_t> probe(kQosHeader);
  std::memcpy(probe.data(), kQosMagic, 4);
  probe[4] = kQosProbe;
  std::memcpy(&probe[6], kid, 8);
  std::vector<uint8_t> in(relay::kDataHeaderSize + kQosHeader + 2 +
                          kQosDataMax);
  std::vector<Clock::time_point> sent(probes);
  std::vector<int> rtts;

  for (unsigned i = 0; i < probes; i++) {
    probe[5] = static_cast<uint8_t>(i);
    sent[i] = Clock::now();
    if (via_p2p) {
      net::P2pManager::Instance().SendPacket(address, local_guest_port, kQosPort,
                                             probe.data(), probe.size(), false,
                                             true);
    } else if (via_relay) {
      const std::vector<uint8_t> wrapped = relay::EncodeData(
          RelayRoom(), address, local_port, kQosPort, probe.data(),
          probe.size());
      sendto(s, reinterpret_cast<const char*>(wrapped.data()),
             static_cast<int>(wrapped.size()), 0,
             reinterpret_cast<sockaddr*>(&to), sizeof(to));
    } else {
      sendto(s, reinterpret_cast<const char*>(probe.data()),
             static_cast<int>(probe.size()), 0,
             reinterpret_cast<sockaddr*>(&to), sizeof(to));
    }
    result.probes_sent++;
    // Wait for this probe's answer; an earlier one's counts too.
    const auto deadline =
        sent[i] + std::chrono::milliseconds(kQosProbeTimeoutMs);
    for (;;) {
      const auto left = std::chrono::duration_cast<std::chrono::milliseconds>(
                            deadline - Clock::now())
                            .count();
      if (left <= 0) {
        break;
      }
      pollfd pfd = {};
      pfd.fd = s;
      pfd.events = POLLIN;
      if (poll(&pfd, 1, static_cast<int>(left)) <= 0) {
        break;
      }
      sockaddr_in from = {};
      socklen_t from_len = sizeof(from);
      const auto len = recvfrom(s, reinterpret_cast<char*>(in.data()),
                                static_cast<int>(in.size()), 0,
                                reinterpret_cast<sockaddr*>(&from), &from_len);
      if (len < 0) {
        continue;
      }
      const uint8_t* payload = in.data();
      size_t payload_len = static_cast<size_t>(len);
      if (via_p2p) {
        uint32_t p2p_src_ip = 0;
        uint16_t p2p_src_port = 0;
        const uint8_t* p2p_payload = nullptr;
        size_t p2p_payload_len = 0;
        if (!UnwrapP2pLoopbackPacket(ntohl(from.sin_addr.s_addr),
                                     ntohs(from.sin_port), in.data(),
                                     payload_len, &p2p_src_ip, &p2p_src_port,
                                     &p2p_payload, &p2p_payload_len)) {
          continue;
        }
        payload = p2p_payload;
        payload_len = p2p_payload_len;
      } else if (via_relay && relay::HasMagic(in.data(), payload_len)) {
        if (in[4] == relay::kMsgJoinAck) {
          continue;
        }
        relay::DataPacket pkt;
        if (!relay::DecodeData(in.data(), payload_len, &pkt)) {
          continue;
        }
        payload = pkt.payload;
        payload_len = pkt.payload_len;
      }
      if (!IsQosPacket(payload, payload_len) ||
          (payload[4] != kQosAnswer && payload[4] != kQosDisabled) ||
          payload[5] > i) {
        continue;
      }
      const unsigned seq = payload[5];
      rtts.push_back(static_cast<int>(
          std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() -
                                                                sent[seq])
              .count()));
      result.probes_received++;
      result.contacted = true;
      result.disabled = payload[4] == kQosDisabled;
      if (payload_len >= kQosHeader + 2) {
        const size_t size = std::min<size_t>(
            (size_t(payload[kQosHeader]) << 8) | payload[kQosHeader + 1],
            payload_len - kQosHeader - 2);
        result.data.assign(payload + kQosHeader + 2,
                           payload + kQosHeader + 2 + size);
      }
      if (seq == i) {
        break;
      }
    }
  }
  if (via_p2p) {
    P2pUnregisterSocket(local_port);
  }
  close_socket(s);

  if (!rtts.empty()) {
    std::sort(rtts.begin(), rtts.end());
    result.rtt_min_ms = static_cast<uint16_t>(rtts.front());
    result.rtt_med_ms = static_cast<uint16_t>(rtts[rtts.size() / 2]);
  }
  XELOGI("System link: QoS probe of {}: {}, {}/{} answers, {} bytes, {} ms",
         Describe(address),
         !result.contacted   ? "no answer"
         : result.disabled   ? "not taking players"
                             : "taking players",
         result.probes_received, result.probes_sent, result.data.size(),
         result.rtt_med_ms);
  return result;
}

}  // namespace systemlink
}  // namespace kernel
}  // namespace xe
