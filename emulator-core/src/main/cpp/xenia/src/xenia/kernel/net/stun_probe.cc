/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/net/stun_probe.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <random>
#include <sstream>
#include <vector>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
using stun_socket_t = SOCKET;
constexpr stun_socket_t kInvalidStunSocket = INVALID_SOCKET;
#define stun_close_socket closesocket
#define stun_poll WSAPoll
#else
#include <arpa/inet.h>
#include <netdb.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
using stun_socket_t = int;
constexpr stun_socket_t kInvalidStunSocket = -1;
#define stun_close_socket close
#define stun_poll poll
#endif

namespace xe {
namespace kernel {
namespace net {
namespace stun {

namespace {

inline uint16_t ReadBe16(const uint8_t* p) {
  return static_cast<uint16_t>((uint16_t(p[0]) << 8) | uint16_t(p[1]));
}

inline uint32_t ReadBe32(const uint8_t* p) {
  return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) |
         (uint32_t(p[2]) << 8) | uint32_t(p[3]);
}

inline void WriteBe16(uint8_t* p, uint16_t v) {
  p[0] = static_cast<uint8_t>(v >> 8);
  p[1] = static_cast<uint8_t>(v & 0xFF);
}

inline void WriteBe32(uint8_t* p, uint32_t v) {
  p[0] = static_cast<uint8_t>(v >> 24);
  p[1] = static_cast<uint8_t>((v >> 16) & 0xFF);
  p[2] = static_cast<uint8_t>((v >> 8) & 0xFF);
  p[3] = static_cast<uint8_t>(v & 0xFF);
}

std::string EscapeJson(std::string_view in) {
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

#ifdef _WIN32
struct WsaScope {
  bool ok = false;
  WsaScope() {
    WSADATA wsa = {};
    ok = (WSAStartup(MAKEWORD(2, 2), &wsa) == 0);
  }
  ~WsaScope() {
    if (ok) {
      WSACleanup();
    }
  }
};
#endif

void GenerateTxId(uint8_t tx_id[12]) {
  std::random_device rd;
  for (size_t i = 0; i < 12; i += 4) {
    const uint32_t v = rd();
    const size_t n = std::min<size_t>(4, 12 - i);
    std::memcpy(tx_id + i, &v, n);
  }
}

bool DecodeAddressAttribute(const uint8_t* val, uint16_t attr_len,
                            bool xored, const uint8_t tx_id[12],
                            MappedAddress* out) {
  if (attr_len < 4) {
    return false;
  }
  const uint8_t family = val[1];
  uint16_t port = ReadBe16(val + 2);
  if (xored) {
    port ^= static_cast<uint16_t>(kMagicCookie >> 16);
  }

  if (family == 0x01) {
    if (attr_len < 8) {
      return false;
    }
    uint32_t ip_be = ReadBe32(val + 4);
    if (xored) {
      ip_be ^= kMagicCookie;
    }
    uint8_t ip_bytes[4];
    WriteBe32(ip_bytes, ip_be);
    char buf[INET_ADDRSTRLEN] = {};
    if (!inet_ntop(AF_INET, ip_bytes, buf, sizeof(buf))) {
      return false;
    }
    out->valid = true;
    out->is_ipv6 = false;
    out->ip = buf;
    out->port = port;
    out->ipv4_host_order = ip_be;
    return true;
  }

  if (family == 0x02) {
    if (attr_len < 20) {
      return false;
    }
    uint8_t ip6[16];
    std::memcpy(ip6, val + 4, 16);
    if (xored) {
      uint8_t mask[16];
      WriteBe32(mask, kMagicCookie);
      std::memcpy(mask + 4, tx_id, 12);
      for (size_t i = 0; i < 16; ++i) {
        ip6[i] ^= mask[i];
      }
    }
    char buf[INET6_ADDRSTRLEN] = {};
    if (!inet_ntop(AF_INET6, ip6, buf, sizeof(buf))) {
      return false;
    }
    out->valid = true;
    out->is_ipv6 = true;
    out->ip = buf;
    out->port = port;
    out->ipv4_host_order = 0;
    return true;
  }

  return false;
}

bool ResolveTarget(const std::string& host, uint16_t port, int family,
                   sockaddr_storage* addr_out, socklen_t* len_out) {
  addrinfo hints = {};
  hints.ai_family = family;
  hints.ai_socktype = SOCK_DGRAM;
  hints.ai_protocol = IPPROTO_UDP;
  char port_str[16];
  std::snprintf(port_str, sizeof(port_str), "%u", port);
  addrinfo* res = nullptr;
  if (getaddrinfo(host.c_str(), port_str, &hints, &res) != 0 || !res) {
    return false;
  }
  std::memcpy(addr_out, res->ai_addr, res->ai_addrlen);
  *len_out = static_cast<socklen_t>(res->ai_addrlen);
  freeaddrinfo(res);
  return true;
}

std::string DetectOutboundLocalIp(int family, const sockaddr_storage& target,
                                  socklen_t target_len) {
  const stun_socket_t s = socket(family, SOCK_DGRAM, IPPROTO_UDP);
  if (s == kInvalidStunSocket) {
    return {};
  }
  std::string out;
  if (connect(s, reinterpret_cast<const sockaddr*>(&target), target_len) == 0) {
    sockaddr_storage local = {};
    socklen_t local_len = sizeof(local);
    if (getsockname(s, reinterpret_cast<sockaddr*>(&local), &local_len) == 0) {
      if (local.ss_family == AF_INET) {
        char buf[INET_ADDRSTRLEN] = {};
        const auto* sin = reinterpret_cast<const sockaddr_in*>(&local);
        if (inet_ntop(AF_INET, &sin->sin_addr, buf, sizeof(buf))) {
          out = buf;
        }
      } else if (local.ss_family == AF_INET6) {
        char buf[INET6_ADDRSTRLEN] = {};
        const auto* sin6 = reinterpret_cast<const sockaddr_in6*>(&local);
        if (inet_ntop(AF_INET6, &sin6->sin6_addr, buf, sizeof(buf))) {
          out = buf;
        }
      }
    }
  }
  stun_close_socket(s);
  return out;
}

bool QueryOnSocket(stun_socket_t sock, int family, const std::string& server,
                   int timeout_ms, MappedAddress* mapped_out,
                   std::string* local_ip_out, uint32_t* rtt_ms_out) {
  std::string host;
  uint16_t port = kDefaultPort;
  if (!ParseHostPort(server, &host, &port, kDefaultPort)) {
    return false;
  }

  sockaddr_storage target = {};
  socklen_t target_len = 0;
  if (!ResolveTarget(host, port, family, &target, &target_len)) {
    return false;
  }

  if (local_ip_out && local_ip_out->empty()) {
    *local_ip_out = DetectOutboundLocalIp(family, target, target_len);
  }

  uint8_t tx_id[12];
  GenerateTxId(tx_id);
  const auto req = BuildBindingRequest(tx_id);

  using Clock = std::chrono::steady_clock;
  const int per_try_ms = std::max(250, timeout_ms / 2);

  uint8_t rx[1024];
  for (int attempt = 0; attempt < 2; ++attempt) {
    const auto t0 = Clock::now();
    const auto sent = sendto(
        sock, reinterpret_cast<const char*>(req.data()),
        static_cast<int>(req.size()), 0,
        reinterpret_cast<const sockaddr*>(&target), target_len);
    if (sent < 0 || static_cast<size_t>(sent) != req.size()) {
      return false;
    }

    const auto deadline = t0 + std::chrono::milliseconds(per_try_ms);
    for (;;) {
      const auto left = std::chrono::duration_cast<std::chrono::milliseconds>(
                            deadline - Clock::now())
                            .count();
      if (left <= 0) {
        break;
      }
      pollfd pfd = {};
      pfd.fd = sock;
      pfd.events = POLLIN;
      if (stun_poll(&pfd, 1, static_cast<int>(left)) <= 0) {
        break;
      }
      sockaddr_storage from = {};
      socklen_t from_len = sizeof(from);
      const auto n = recvfrom(sock, reinterpret_cast<char*>(rx), sizeof(rx), 0,
                              reinterpret_cast<sockaddr*>(&from), &from_len);
      if (n < 0 || static_cast<size_t>(n) < kHeaderSize) {
        continue;
      }
      if (ParseBindingResponse(rx, static_cast<size_t>(n), tx_id, mapped_out)) {
        if (rtt_ms_out) {
          *rtt_ms_out = static_cast<uint32_t>(
              std::chrono::duration_cast<std::chrono::milliseconds>(
                  Clock::now() - t0)
                  .count());
        }
        return true;
      }
    }
  }
  return false;
}

}  // namespace

const char* NatTypeName(NatType type) {
  switch (type) {
    case NatType::Open:
      return "open";
    case NatType::Cone:
      return "cone";
    case NatType::Symmetric:
      return "symmetric";
    case NatType::Blocked:
      return "blocked";
    case NatType::Unknown:
    default:
      return "unknown";
  }
}

int NatTypeToXboxLive(NatType type) {
  switch (type) {
    case NatType::Open:
      return 1;
    case NatType::Cone:
      return 2;
    case NatType::Symmetric:
    case NatType::Blocked:
    case NatType::Unknown:
    default:
      return 3;
  }
}

std::string ProbeResult::ToJson() const {
  std::ostringstream ss;
  ss << "{";
  ss << "\"nat_type\":\"" << NatTypeName(nat_type) << "\",";
  ss << "\"xbox_nat\":" << NatTypeToXboxLive(nat_type) << ",";
  ss << "\"ipv4_reachable\":" << (ipv4_reachable ? "true" : "false") << ",";
  ss << "\"ipv6_reachable\":" << (ipv6_reachable ? "true" : "false") << ",";
  ss << "\"rtt_ms\":" << rtt_ms << ",";
  ss << "\"local_v4\":\"" << EscapeJson(local_v4) << "\",";
  ss << "\"local_v6\":\"" << EscapeJson(local_v6) << "\",";
  ss << "\"primary_server\":\"" << EscapeJson(primary_server) << "\",";
  ss << "\"secondary_server\":\"" << EscapeJson(secondary_server) << "\",";
  ss << "\"mapped_v4\":\"" << EscapeJson(primary_v4.ip) << "\",";
  ss << "\"mapped_v4_port\":" << primary_v4.port << ",";
  ss << "\"secondary_v4\":\"" << EscapeJson(secondary_v4.ip) << "\",";
  ss << "\"secondary_v4_port\":" << secondary_v4.port << ",";
  ss << "\"mapped_v6\":\"" << EscapeJson(primary_v6.ip) << "\",";
  ss << "\"mapped_v6_port\":" << primary_v6.port << ",";
  ss << "\"error\":\"" << EscapeJson(error) << "\"";
  ss << "}";
  return ss.str();
}

bool ParseHostPort(std::string_view input, std::string* host_out,
                   uint16_t* port_out, uint16_t default_port) {
  size_t begin = 0;
  size_t end = input.size();
  while (begin < end &&
         (input[begin] == ' ' || input[begin] == '\t' || input[begin] == '"')) {
    ++begin;
  }
  while (end > begin && (input[end - 1] == ' ' || input[end - 1] == '\t' ||
                         input[end - 1] == '"')) {
    --end;
  }
  std::string_view sv = input.substr(begin, end - begin);
  if (sv.rfind("stun:", 0) == 0) {
    sv.remove_prefix(5);
  }
  if (sv.empty()) {
    return false;
  }

  std::string_view host;
  uint16_t port = default_port;

  if (sv.front() == '[') {
    const size_t close_br = sv.find(']');
    if (close_br == std::string_view::npos || close_br <= 1) {
      return false;
    }
    host = sv.substr(1, close_br - 1);
    std::string_view rest = sv.substr(close_br + 1);
    if (!rest.empty()) {
      if (rest.front() != ':') {
        return false;
      }
      rest.remove_prefix(1);
      if (rest.empty() || rest.size() > 5) {
        return false;
      }
      uint32_t parsed = 0;
      for (char c : rest) {
        if (c < '0' || c > '9') {
          return false;
        }
        parsed = parsed * 10u + static_cast<uint32_t>(c - '0');
      }
      if (parsed == 0 || parsed > 65535u) {
        return false;
      }
      port = static_cast<uint16_t>(parsed);
    }
  } else {
    const size_t first_colon = sv.find(':');
    const size_t last_colon = sv.rfind(':');
    if (first_colon != std::string_view::npos && first_colon == last_colon) {
      host = sv.substr(0, last_colon);
      std::string_view port_sv = sv.substr(last_colon + 1);
      if (port_sv.empty() || port_sv.size() > 5) {
        return false;
      }
      uint32_t parsed = 0;
      for (char c : port_sv) {
        if (c < '0' || c > '9') {
          return false;
        }
        parsed = parsed * 10u + static_cast<uint32_t>(c - '0');
      }
      if (parsed == 0 || parsed > 65535u) {
        return false;
      }
      port = static_cast<uint16_t>(parsed);
    } else {
      host = sv;
    }
  }

  if (host.empty()) {
    return false;
  }
  for (unsigned char c : host) {
    if (c <= 0x20 || c >= 0x7F || c == '/') {
      return false;
    }
  }
  if (host_out) {
    *host_out = std::string(host);
  }
  if (port_out) {
    *port_out = port;
  }
  return true;
}

std::array<uint8_t, kHeaderSize> BuildBindingRequest(const uint8_t tx_id[12]) {
  std::array<uint8_t, kHeaderSize> req{};
  WriteBe16(req.data(), kBindingRequest);
  WriteBe16(req.data() + 2, 0);
  WriteBe32(req.data() + 4, kMagicCookie);
  if (tx_id) {
    std::memcpy(req.data() + 8, tx_id, 12);
  }
  return req;
}

bool ParseBindingResponse(const uint8_t* data, size_t len,
                          const uint8_t expected_tx_id[12], MappedAddress* out,
                          uint16_t* error_code_out) {
  if (!data || len < kHeaderSize) {
    return false;
  }
  // Top two bits of a STUN message type MUST be 0b00 (RFC 5389 Section 6).
  if ((data[0] & 0xC0u) != 0) {
    return false;
  }
  const uint16_t msg_type = ReadBe16(data);
  const uint16_t msg_len = ReadBe16(data + 2);
  const uint32_t cookie = ReadBe32(data + 4);
  if (cookie != kMagicCookie) {
    return false;
  }
  if (expected_tx_id && std::memcmp(data + 8, expected_tx_id, 12) != 0) {
    return false;
  }
  if ((msg_len & 0x03u) != 0 || kHeaderSize + msg_len > len) {
    return false;
  }

  const size_t total = kHeaderSize + msg_len;
  size_t pos = kHeaderSize;
  MappedAddress fallback_mapped;
  MappedAddress xor_mapped;
  uint16_t err_code = 0;

  while (pos + 4 <= total) {
    const uint16_t attr_type = ReadBe16(data + pos);
    const uint16_t attr_len = ReadBe16(data + pos + 2);
    pos += 4;
    if (pos + attr_len > total) {
      return false;
    }
    const uint8_t* attr_val = data + pos;

    if (attr_type == kAttrXorMappedAddress) {
      DecodeAddressAttribute(attr_val, attr_len, true, data + 8, &xor_mapped);
    } else if (attr_type == kAttrMappedAddress) {
      DecodeAddressAttribute(attr_val, attr_len, false, data + 8,
                             &fallback_mapped);
    } else if (attr_type == kAttrErrorCode && attr_len >= 4) {
      const uint8_t err_class = attr_val[2] & 0x07u;
      const uint8_t err_num = attr_val[3];
      err_code = static_cast<uint16_t>(err_class * 100u + err_num);
    }

    const size_t padded = (static_cast<size_t>(attr_len) + 3u) & ~size_t(3u);
    if (pos + padded > total) {
      break;
    }
    pos += padded;
  }

  if (error_code_out) {
    *error_code_out = err_code;
  }
  if (msg_type == kBindingError || msg_type != kBindingSuccess) {
    return false;
  }

  const MappedAddress& chosen = xor_mapped.valid ? xor_mapped : fallback_mapped;
  if (!chosen.valid) {
    return false;
  }
  if (out) {
    *out = chosen;
  }
  return true;
}

NatType ClassifyNatType(bool primary_ok, const MappedAddress& primary,
                        bool secondary_ok, const MappedAddress& secondary,
                        std::string_view local_ip) {
  if (!primary_ok || !primary.valid) {
    return NatType::Blocked;
  }
  const bool matches_local = !local_ip.empty() && primary.ip == local_ip;
  if (secondary_ok && secondary.valid) {
    if (primary.ip == secondary.ip && primary.port == secondary.port) {
      return matches_local ? NatType::Open : NatType::Cone;
    }
    return NatType::Symmetric;
  }
  return matches_local ? NatType::Open : NatType::Cone;
}

ProbeResult Probe(const std::string& primary_server,
                  const std::string& secondary_server,
                  const std::string& fallback_server, int timeout_ms) {
#ifdef _WIN32
  WsaScope wsa;
#endif
  ProbeResult result;
  const std::string primary =
      primary_server.empty() ? kDefaultPrimaryServer : primary_server;
  const std::string secondary =
      secondary_server.empty() ? kDefaultSecondaryServer : secondary_server;
  const std::string fallback =
      fallback_server.empty() ? kDefaultFallbackServer : fallback_server;

  result.primary_server = primary;
  result.secondary_server = secondary;

  // Dual-server IPv4 probe on the SAME UDP socket to detect Cone vs Symmetric.
  const stun_socket_t v4_sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  bool primary_ok = false;
  bool secondary_ok = false;
  if (v4_sock != kInvalidStunSocket) {
    sockaddr_in bind_addr = {};
    bind_addr.sin_family = AF_INET;
    bind_addr.sin_addr.s_addr = htonl(INADDR_ANY);
    bind_addr.sin_port = 0;
    if (bind(v4_sock, reinterpret_cast<const sockaddr*>(&bind_addr),
             sizeof(bind_addr)) == 0) {
      uint32_t rtt = 0;
      primary_ok = QueryOnSocket(v4_sock, AF_INET, primary, timeout_ms,
                                 &result.primary_v4, &result.local_v4, &rtt);
      if (!primary_ok && !fallback.empty() && fallback != primary) {
        if (QueryOnSocket(v4_sock, AF_INET, fallback, timeout_ms,
                          &result.primary_v4, &result.local_v4, &rtt)) {
          primary_ok = true;
          result.primary_server = fallback;
        }
      }
      if (primary_ok) {
        result.ipv4_reachable = true;
        result.rtt_ms = rtt;
        if (!secondary.empty() && secondary != result.primary_server) {
          secondary_ok =
              QueryOnSocket(v4_sock, AF_INET, secondary, timeout_ms,
                            &result.secondary_v4, nullptr, nullptr);
        }
      }
    } else {
      result.error = "ipv4 socket bind failed";
    }
    stun_close_socket(v4_sock);
  } else {
    result.error = "ipv4 socket create failed";
  }

  // IPv6 reachability probe (best-effort; absence of IPv6 is not an error).
  const stun_socket_t v6_sock = socket(AF_INET6, SOCK_DGRAM, IPPROTO_UDP);
  if (v6_sock != kInvalidStunSocket) {
    sockaddr_in6 bind6 = {};
    bind6.sin6_family = AF_INET6;
    bind6.sin6_addr = in6addr_any;
    bind6.sin6_port = 0;
    if (bind(v6_sock, reinterpret_cast<const sockaddr*>(&bind6),
             sizeof(bind6)) == 0) {
      uint32_t rtt6 = 0;
      if (QueryOnSocket(v6_sock, AF_INET6, primary, timeout_ms,
                        &result.primary_v6, &result.local_v6, &rtt6)) {
        result.ipv6_reachable = true;
        if (!result.ipv4_reachable) {
          result.rtt_ms = rtt6;
        }
      }
    }
    stun_close_socket(v6_sock);
  }

  if (primary_ok) {
    result.nat_type = ClassifyNatType(primary_ok, result.primary_v4,
                                      secondary_ok, result.secondary_v4,
                                      result.local_v4);
  } else if (result.ipv6_reachable) {
    result.nat_type = NatType::Open;
  } else {
    result.nat_type = NatType::Blocked;
    if (result.error.empty()) {
      result.error = "stun probe timed out";
    }
  }

  return result;
}

std::string ProbeJson(const std::string& primary_server, int timeout_ms) {
  return Probe(primary_server.empty() ? std::string(kDefaultPrimaryServer)
                                      : primary_server,
               kDefaultSecondaryServer, kDefaultFallbackServer, timeout_ms)
      .ToJson();
}

}  // namespace stun
}  // namespace net
}  // namespace kernel
}  // namespace xe
