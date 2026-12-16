/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_STUN_PROBE_H_
#define XENIA_KERNEL_NET_STUN_PROBE_H_

#include <array>
#include <cstdint>
#include <string>
#include <string_view>

namespace xe {
namespace kernel {
namespace net {
namespace stun {

constexpr uint32_t kMagicCookie = 0x2112A442u;
constexpr uint16_t kBindingRequest = 0x0001u;
constexpr uint16_t kBindingSuccess = 0x0101u;
constexpr uint16_t kBindingError = 0x0111u;

constexpr uint16_t kAttrMappedAddress = 0x0001u;
constexpr uint16_t kAttrErrorCode = 0x0009u;
constexpr uint16_t kAttrXorMappedAddress = 0x0020u;

constexpr size_t kHeaderSize = 20;
constexpr uint16_t kDefaultPort = 19302;

constexpr const char* kDefaultPrimaryServer = "stun.l.google.com:19302";
constexpr const char* kDefaultSecondaryServer = "stun.cloudflare.com:3478";
constexpr const char* kDefaultFallbackServer = "stun1.l.google.com:19302";

enum class NatType {
  Unknown = 0,
  Open,
  Cone,
  Symmetric,
  Blocked,
};

const char* NatTypeName(NatType type);
int NatTypeToXboxLive(NatType type);

struct MappedAddress {
  bool valid = false;
  bool is_ipv6 = false;
  std::string ip;
  uint16_t port = 0;
  uint32_t ipv4_host_order = 0;
};

struct ProbeResult {
  NatType nat_type = NatType::Unknown;
  MappedAddress primary_v4;
  MappedAddress secondary_v4;
  MappedAddress primary_v6;
  std::string local_v4;
  std::string local_v6;
  uint32_t rtt_ms = 0;
  std::string primary_server;
  std::string secondary_server;
  std::string error;
  bool ipv4_reachable = false;
  bool ipv6_reachable = false;

  std::string ToJson() const;
};

// Parses "host", "host:port", "[ipv6]", or "[ipv6]:port".
bool ParseHostPort(std::string_view input, std::string* host_out,
                   uint16_t* port_out, uint16_t default_port = kDefaultPort);

// Builds a 20-byte RFC 5389 STUN Binding Request.
std::array<uint8_t, kHeaderSize> BuildBindingRequest(const uint8_t tx_id[12]);

// Parses a STUN Binding Response, verifying magic cookie and transaction ID.
// Prefers XOR-MAPPED-ADDRESS (0x0020) and falls back to MAPPED-ADDRESS (0x0001).
bool ParseBindingResponse(const uint8_t* data, size_t len,
                          const uint8_t expected_tx_id[12], MappedAddress* out,
                          uint16_t* error_code_out = nullptr);

// Classifies NAT behavior from two STUN observations on the same local socket.
NatType ClassifyNatType(bool primary_ok, const MappedAddress& primary,
                        bool secondary_ok, const MappedAddress& secondary,
                        std::string_view local_ip);

// Runs a dual-server STUN probe (IPv4 same-socket Cone/Symmetric test + IPv6
// reachability check).
ProbeResult Probe(
    const std::string& primary_server = kDefaultPrimaryServer,
    const std::string& secondary_server = kDefaultSecondaryServer,
    const std::string& fallback_server = kDefaultFallbackServer,
    int timeout_ms = 1500);

// Convenience helper returning ProbeResult::ToJson().
std::string ProbeJson(const std::string& primary_server = "",
                      int timeout_ms = 1500);

}  // namespace stun
}  // namespace net
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_STUN_PROBE_H_
