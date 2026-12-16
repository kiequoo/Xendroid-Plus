/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_P2P_CODEC_H_
#define XENIA_KERNEL_NET_P2P_CODEC_H_

#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <sstream>
#include <string>
#include <string_view>
#include <vector>

namespace xe {
namespace kernel {
namespace systemlink {
namespace p2p {

// Virtual P2P subnet (10.251.0.0/24), separate from XDR1 relay (10.250.0.0/24).
constexpr uint32_t kSubnetPrefix = 0x0AFB0000u;     // 10.251.0.0
constexpr uint32_t kSubnetMask = 0xFFFFFF00u;       // /24
constexpr uint32_t kSubnetBroadcast = 0x0AFB00FFu;  // 10.251.0.255
constexpr uint32_t kHostVirtualIp = 0x0AFB0001u;    // 10.251.0.1

// XDP2 10-byte wire header:
//   [0..3]  Magic: 0xF1 'X' 'P' '2'
//   [4]     Kind:  1=DATA, 2=FWD_DATA (+4B orig_src_ipv4), 3=QOS, 4=HELLO
//   [5]     Flags: bit 0 = broadcast
//   [6..7]  src_port (uint16_t BE, guest port)
//   [8..9]  dst_port (uint16_t BE, guest port)
constexpr uint8_t kWireMagic[4] = {0xF1, 'X', 'P', '2'};
constexpr uint8_t kKindData = 0x01;
constexpr uint8_t kKindFwdData = 0x02;
constexpr uint8_t kKindQos = 0x03;
constexpr uint8_t kKindHello = 0x04;
constexpr uint8_t kFlagBroadcast = 0x01;

constexpr size_t kWireHeaderSize = 10;
constexpr size_t kFwdExtraHeaderSize = 4;
constexpr size_t kMaxPayload = 1450;

// XDL2 13-byte loopback injector header:
//   [0..3]  Magic: 0xF1 'X' 'L' '2'
//   [4]     Flags (bit 0 = broadcast, bit 1 = qos)
//   [5..8]  src_ipv4 (uint32_t BE, host byte order value)
//   [9..10] src_port (uint16_t BE, guest port)
//   [11..12] dst_port (uint16_t BE, guest port)
constexpr uint8_t kLoopbackMagic[4] = {0xF1, 'X', 'L', '2'};
constexpr uint8_t kLoopbackFlagBroadcast = 0x01;
constexpr uint8_t kLoopbackFlagQos = 0x02;
constexpr size_t kLoopbackHeaderSize = 13;

// Port-offset bounds for multi-instance / same-NAT separation.
constexpr uint16_t kMaxPortOffset = 2000;
constexpr uint16_t kPrivilegedPorts = 1024;
constexpr uint16_t kPrivilegedPortShift = 10000;

constexpr std::string_view kOfferPrefix = "XDP2O:";
constexpr std::string_view kAnswerPrefix = "XDP2A:";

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

inline bool IsP2pSubnet(uint32_t ipv4_host_order) {
  return (ipv4_host_order & kSubnetMask) == kSubnetPrefix;
}

inline uint16_t ClampPortOffset(int32_t offset) {
  if (offset <= 0) {
    return 0;
  }
  if (offset > static_cast<int32_t>(kMaxPortOffset)) {
    return kMaxPortOffset;
  }
  return static_cast<uint16_t>(offset);
}

inline uint16_t ApplyPortOffset(uint16_t guest_port, uint16_t port_offset) {
  if (guest_port == 0) {
    return 0;
  }
  const uint16_t clamped = ClampPortOffset(port_offset);
  uint32_t host_port = guest_port < kPrivilegedPorts
                           ? static_cast<uint32_t>(guest_port) +
                                 kPrivilegedPortShift
                           : static_cast<uint32_t>(guest_port);
  if (clamped > 0 && host_port + clamped <= 65535u) {
    host_port += clamped;
  }
  return static_cast<uint16_t>(host_port);
}

inline uint16_t ReversePortOffset(uint16_t host_port, uint16_t port_offset) {
  if (host_port == 0) {
    return 0;
  }
  const uint16_t clamped = ClampPortOffset(port_offset);
  uint16_t base = host_port;
  if (clamped > 0 && base > clamped) {
    const uint16_t unshifted = static_cast<uint16_t>(base - clamped);
    if (unshifted >= kPrivilegedPorts ||
        (unshifted > kPrivilegedPortShift &&
         unshifted < kPrivilegedPortShift + kPrivilegedPorts)) {
      base = unshifted;
    }
  }
  if (base > kPrivilegedPortShift &&
      base < kPrivilegedPortShift + kPrivilegedPorts) {
    return static_cast<uint16_t>(base - kPrivilegedPortShift);
  }
  return base;
}

inline bool HasWireMagic(const uint8_t* data, size_t len) {
  return data != nullptr && len >= kWireHeaderSize &&
         std::memcmp(data, kWireMagic, 4) == 0;
}

inline bool HasLoopbackMagic(const uint8_t* data, size_t len) {
  return data != nullptr && len >= kLoopbackHeaderSize &&
         std::memcmp(data, kLoopbackMagic, 4) == 0;
}

inline std::vector<uint8_t> EncodeWirePacket(uint8_t kind, uint8_t flags,
                                             uint16_t src_port,
                                             uint16_t dst_port,
                                             const uint8_t* payload,
                                             size_t payload_len) {
  if (kind == kKindFwdData || payload_len > kMaxPayload ||
      (payload_len > 0 && !payload)) {
    return {};
  }
  std::vector<uint8_t> out(kWireHeaderSize + payload_len, 0);
  std::memcpy(out.data(), kWireMagic, 4);
  out[4] = kind;
  out[5] = flags;
  WriteBe16(&out[6], src_port);
  WriteBe16(&out[8], dst_port);
  if (payload_len > 0) {
    std::memcpy(&out[kWireHeaderSize], payload, payload_len);
  }
  return out;
}

inline std::vector<uint8_t> EncodeFwdWirePacket(uint8_t flags,
                                                uint32_t orig_src_ipv4,
                                                uint16_t src_port,
                                                uint16_t dst_port,
                                                const uint8_t* payload,
                                                size_t payload_len) {
  if (payload_len > kMaxPayload - kFwdExtraHeaderSize ||
      (payload_len > 0 && !payload)) {
    return {};
  }
  std::vector<uint8_t> out(kWireHeaderSize + kFwdExtraHeaderSize + payload_len,
                           0);
  std::memcpy(out.data(), kWireMagic, 4);
  out[4] = kKindFwdData;
  out[5] = flags;
  WriteBe16(&out[6], src_port);
  WriteBe16(&out[8], dst_port);
  WriteBe32(&out[10], orig_src_ipv4);
  if (payload_len > 0) {
    std::memcpy(&out[kWireHeaderSize + kFwdExtraHeaderSize], payload,
                payload_len);
  }
  return out;
}

struct WirePacket {
  uint8_t kind = 0;
  uint8_t flags = 0;
  uint16_t src_port = 0;
  uint16_t dst_port = 0;
  uint32_t orig_src_ipv4 = 0;
  const uint8_t* payload = nullptr;
  size_t payload_len = 0;
};

inline bool DecodeWirePacket(const uint8_t* data, size_t len, WirePacket* out) {
  if (!HasWireMagic(data, len)) {
    return false;
  }
  const uint8_t kind = data[4];
  if (kind != kKindData && kind != kKindFwdData && kind != kKindQos &&
      kind != kKindHello) {
    return false;
  }
  const size_t body_offset =
      (kind == kKindFwdData) ? (kWireHeaderSize + kFwdExtraHeaderSize)
                             : kWireHeaderSize;
  if (len < body_offset) {
    return false;
  }
  const size_t payload_len = len - body_offset;
  if (len - kWireHeaderSize > kMaxPayload) {
    return false;
  }
  if (out) {
    out->kind = kind;
    out->flags = data[5];
    out->src_port = ReadBe16(&data[6]);
    out->dst_port = ReadBe16(&data[8]);
    out->orig_src_ipv4 =
        (kind == kKindFwdData) ? ReadBe32(&data[10]) : 0u;
    out->payload = data + body_offset;
    out->payload_len = payload_len;
  }
  return true;
}

inline std::vector<uint8_t> EncodeLoopbackPacket(uint8_t flags,
                                                 uint32_t src_ipv4,
                                                 uint16_t src_port,
                                                 uint16_t dst_port,
                                                 const uint8_t* payload,
                                                 size_t payload_len) {
  if (payload_len > kMaxPayload || (payload_len > 0 && !payload)) {
    return {};
  }
  std::vector<uint8_t> out(kLoopbackHeaderSize + payload_len, 0);
  std::memcpy(out.data(), kLoopbackMagic, 4);
  out[4] = flags;
  WriteBe32(&out[5], src_ipv4);
  WriteBe16(&out[9], src_port);
  WriteBe16(&out[11], dst_port);
  if (payload_len > 0) {
    std::memcpy(&out[kLoopbackHeaderSize], payload, payload_len);
  }
  return out;
}

struct LoopbackPacket {
  uint8_t flags = 0;
  uint32_t src_ipv4 = 0;
  uint16_t src_port = 0;
  uint16_t dst_port = 0;
  const uint8_t* payload = nullptr;
  size_t payload_len = 0;
};

inline bool DecodeLoopbackPacket(const uint8_t* data, size_t len,
                                 LoopbackPacket* out) {
  if (!HasLoopbackMagic(data, len)) {
    return false;
  }
  const size_t payload_len = len - kLoopbackHeaderSize;
  if (payload_len > kMaxPayload) {
    return false;
  }
  if (out) {
    out->flags = data[4];
    out->src_ipv4 = ReadBe32(&data[5]);
    out->src_port = ReadBe16(&data[9]);
    out->dst_port = ReadBe16(&data[11]);
    out->payload = data + kLoopbackHeaderSize;
    out->payload_len = payload_len;
  }
  return true;
}

// --- Portable IPv4 / IPv6 address parsing & formatting (no winsock header) ---

inline bool ParseIpv4Bytes(std::string_view text, uint8_t out[4]) {
  if (text.empty()) {
    return false;
  }
  size_t pos = 0;
  for (int part = 0; part < 4; ++part) {
    if (pos >= text.size()) {
      return false;
    }
    uint32_t val = 0;
    size_t digits = 0;
    while (pos < text.size() && text[pos] >= '0' && text[pos] <= '9') {
      if (digits == 1 && val == 0) {
        return false;  // disallow leading zero
      }
      val = val * 10u + static_cast<uint32_t>(text[pos] - '0');
      if (val > 255u) {
        return false;
      }
      ++pos;
      ++digits;
    }
    if (digits == 0) {
      return false;
    }
    out[part] = static_cast<uint8_t>(val);
    if (part < 3) {
      if (pos >= text.size() || text[pos] != '.') {
        return false;
      }
      ++pos;
    }
  }
  return pos == text.size();
}

inline std::string FormatIpv4Bytes(const uint8_t in[4]) {
  char buf[24];
  std::snprintf(buf, sizeof(buf), "%u.%u.%u.%u", in[0], in[1], in[2], in[3]);
  return std::string(buf);
}

inline bool ParseIpv6Bytes(std::string_view text, uint8_t out[16]) {
  // Strip optional zone id (%wlan0) if present.
  const size_t pct = text.find('%');
  if (pct != std::string_view::npos) {
    text = text.substr(0, pct);
  }
  if (text.size() < 2) {
    return false;
  }
  uint16_t words[8] = {};
  int word_count = 0;
  int double_colon_idx = -1;

  size_t i = 0;
  if (text[0] == ':') {
    if (text[1] != ':') {
      return false;
    }
    double_colon_idx = 0;
    i = 2;
  }

  while (i < text.size()) {
    if (word_count >= 8) {
      return false;
    }
    // Check trailing embedded IPv4 (e.g. ::ffff:192.0.2.1)
    const size_t colon = text.find(':', i);
    std::string_view token =
        (colon == std::string_view::npos) ? text.substr(i)
                                          : text.substr(i, colon - i);
    if (token.empty()) {
      return false;
    }
    if (token.find('.') != std::string_view::npos) {
      if (colon != std::string_view::npos || word_count > 6) {
        return false;
      }
      uint8_t v4[4];
      if (!ParseIpv4Bytes(token, v4)) {
        return false;
      }
      words[word_count++] =
          static_cast<uint16_t>((uint16_t(v4[0]) << 8) | v4[1]);
      words[word_count++] =
          static_cast<uint16_t>((uint16_t(v4[2]) << 8) | v4[3]);
      i = text.size();
      break;
    }
    if (token.size() > 4) {
      return false;
    }
    uint16_t val = 0;
    for (char c : token) {
      val <<= 4;
      if (c >= '0' && c <= '9') {
        val |= static_cast<uint16_t>(c - '0');
      } else if (c >= 'a' && c <= 'f') {
        val |= static_cast<uint16_t>(c - 'a' + 10);
      } else if (c >= 'A' && c <= 'F') {
        val |= static_cast<uint16_t>(c - 'A' + 10);
      } else {
        return false;
      }
    }
    words[word_count++] = val;
    if (colon == std::string_view::npos) {
      break;
    }
    i = colon + 1;
    if (i == text.size()) {
      return false;  // trailing single colon
    }
    if (text[i] == ':') {
      if (double_colon_idx != -1) {
        return false;  // only one :: allowed
      }
      double_colon_idx = word_count;
      ++i;
    }
  }

  uint16_t final_words[8] = {};
  if (double_colon_idx == -1) {
    if (word_count != 8) {
      return false;
    }
    std::memcpy(final_words, words, sizeof(final_words));
  } else {
    if (word_count >= 8) {
      return false;
    }
    const int tail_count = word_count - double_colon_idx;
    for (int k = 0; k < double_colon_idx; ++k) {
      final_words[k] = words[k];
    }
    for (int k = 0; k < tail_count; ++k) {
      final_words[8 - tail_count + k] = words[double_colon_idx + k];
    }
  }

  for (int k = 0; k < 8; ++k) {
    WriteBe16(&out[k * 2], final_words[k]);
  }
  return true;
}

inline std::string FormatIpv6Bytes(const uint8_t in[16]) {
  uint16_t words[8];
  for (int k = 0; k < 8; ++k) {
    words[k] = ReadBe16(&in[k * 2]);
  }
  // Find longest run of >= 2 zeros (RFC 5952).
  int best_start = -1;
  int best_len = 0;
  int cur_start = -1;
  int cur_len = 0;
  for (int k = 0; k < 8; ++k) {
    if (words[k] == 0) {
      if (cur_start == -1) {
        cur_start = k;
        cur_len = 1;
      } else {
        ++cur_len;
      }
      if (cur_len >= 2 && cur_len > best_len) {
        best_start = cur_start;
        best_len = cur_len;
      }
    } else {
      cur_start = -1;
      cur_len = 0;
    }
  }
  std::string out;
  for (int k = 0; k < 8;) {
    if (k == best_start) {
      out += "::";
      k += best_len;
      continue;
    }
    if (k > 0 && k != best_start + best_len) {
      out.push_back(':');
    }
    char hex[8];
    std::snprintf(hex, sizeof(hex), "%x", words[k]);
    out += hex;
    ++k;
  }
  return out;
}

// --- Base64url (RFC 4648 Section 5) ---

inline std::string Base64UrlEncode(const uint8_t* data, size_t len) {
  static constexpr char kAlphabet[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
  std::string out;
  out.reserve(((len + 2) / 3) * 4);
  for (size_t i = 0; i < len; i += 3) {
    const uint32_t b0 = data[i];
    const uint32_t b1 = (i + 1 < len) ? data[i + 1] : 0;
    const uint32_t b2 = (i + 2 < len) ? data[i + 2] : 0;
    const uint32_t triple = (b0 << 16) | (b1 << 8) | b2;
    out.push_back(kAlphabet[(triple >> 18) & 0x3Fu]);
    out.push_back(kAlphabet[(triple >> 12) & 0x3Fu]);
    if (i + 1 < len) {
      out.push_back(kAlphabet[(triple >> 6) & 0x3Fu]);
    }
    if (i + 2 < len) {
      out.push_back(kAlphabet[triple & 0x3Fu]);
    }
  }
  return out;
}

inline int Base64UrlVal(unsigned char c) {
  if (c >= 'A' && c <= 'Z') return c - 'A';
  if (c >= 'a' && c <= 'z') return c - 'a' + 26;
  if (c >= '0' && c <= '9') return c - '0' + 52;
  if (c == '-' || c == '+') return 62;
  if (c == '_' || c == '/') return 63;
  return -1;
}

inline bool Base64UrlDecode(std::string_view input, std::vector<uint8_t>* out) {
  if (!out) {
    return false;
  }
  out->clear();
  while (!input.empty() && input.back() == '=') {
    input.remove_suffix(1);
  }
  if (input.size() % 4 == 1) {
    return false;
  }
  out->reserve((input.size() * 3) / 4);
  for (size_t i = 0; i < input.size(); i += 4) {
    const size_t rem = input.size() - i;
    const int v0 = Base64UrlVal(static_cast<unsigned char>(input[i]));
    const int v1 = Base64UrlVal(static_cast<unsigned char>(input[i + 1]));
    if (v0 < 0 || v1 < 0) {
      return false;
    }
    const int v2 =
        (rem >= 3) ? Base64UrlVal(static_cast<unsigned char>(input[i + 2])) : 0;
    const int v3 =
        (rem >= 4) ? Base64UrlVal(static_cast<unsigned char>(input[i + 3])) : 0;
    if (v2 < 0 || v3 < 0) {
      return false;
    }
    const uint32_t triple = (uint32_t(v0) << 18) | (uint32_t(v1) << 12) |
                            (uint32_t(v2) << 6) | uint32_t(v3);
    out->push_back(static_cast<uint8_t>((triple >> 16) & 0xFFu));
    if (rem >= 3) {
      out->push_back(static_cast<uint8_t>((triple >> 8) & 0xFFu));
    }
    if (rem >= 4) {
      out->push_back(static_cast<uint8_t>(triple & 0xFFu));
    }
  }
  return true;
}

// --- RFC 8445 SDP & Compact Binary Invite (XDP2O: / XDP2A:) ---

enum class CandidateType : uint8_t {
  Host = 0,
  Srflx = 1,
  Prflx = 2,
  Relay = 3,
};

struct IceCandidate {
  std::string foundation = "1";
  uint32_t component = 1;
  uint32_t priority = 0;
  std::string ip;
  uint16_t port = 0;
  CandidateType type = CandidateType::Host;
  bool is_ipv6 = false;
};

struct IceDescription {
  bool is_answer = false;
  bool ice_lite = false;
  uint32_t virtual_ip = 0;
  std::string ufrag;
  std::string pwd;
  std::vector<IceCandidate> candidates;
};

inline const char* CandidateTypeName(CandidateType t) {
  switch (t) {
    case CandidateType::Host:
      return "host";
    case CandidateType::Srflx:
      return "srflx";
    case CandidateType::Prflx:
      return "prflx";
    case CandidateType::Relay:
      return "relay";
    default:
      return "host";
  }
}

inline uint32_t ComputeCandidatePriority(CandidateType type, bool is_ipv6,
                                         uint32_t component, uint32_t index) {
  uint32_t type_pref = 126;
  switch (type) {
    case CandidateType::Host:
      type_pref = 126;
      break;
    case CandidateType::Prflx:
      type_pref = 110;
      break;
    case CandidateType::Srflx:
      type_pref = 100;
      break;
    case CandidateType::Relay:
      type_pref = 0;
      break;
  }
  const uint32_t local_pref =
      (is_ipv6 ? 8191u : 4095u) - std::min<uint32_t>(index, 4095u);
  const uint32_t comp = std::clamp<uint32_t>(component, 1u, 256u);
  return (type_pref << 24) | (local_pref << 8) | (256u - comp);
}

inline bool ParseSdp(std::string_view sdp, IceDescription* out) {
  if (!out) {
    return false;
  }
  IceDescription parsed;
  size_t pos = 0;
  while (pos < sdp.size()) {
    size_t eol = sdp.find('\n', pos);
    if (eol == std::string_view::npos) {
      eol = sdp.size();
    }
    std::string_view line = sdp.substr(pos, eol - pos);
    if (!line.empty() && line.back() == '\r') {
      line.remove_suffix(1);
    }
    pos = eol + 1;

    if (line.rfind("a=ice-ufrag:", 0) == 0) {
      parsed.ufrag = std::string(line.substr(12));
    } else if (line.rfind("a=ice-pwd:", 0) == 0) {
      parsed.pwd = std::string(line.substr(10));
    } else if (line == "a=ice-lite") {
      parsed.ice_lite = true;
    } else if (line.rfind("a=candidate:", 0) == 0) {
      std::istringstream ls(std::string(line.substr(12)));
      std::string foundation, transport, ip, typ_kw, type_str;
      uint32_t component = 0;
      uint32_t priority = 0;
      uint16_t port = 0;
      if (!(ls >> foundation >> component >> transport >> priority >> ip >>
            port >> typ_kw >> type_str)) {
        continue;
      }
      if (typ_kw != "typ") {
        continue;
      }
      // Only UDP candidates are used for System Link P2P.
      if (transport != "UDP" && transport != "udp") {
        continue;
      }
      uint8_t v4[4];
      uint8_t v6[16];
      bool is_v6 = false;
      if (ParseIpv4Bytes(ip, v4)) {
        is_v6 = false;
      } else if (ParseIpv6Bytes(ip, v6)) {
        is_v6 = true;
        ip = FormatIpv6Bytes(v6);
      } else {
        continue;
      }
      CandidateType ctype = CandidateType::Host;
      if (type_str == "host") {
        ctype = CandidateType::Host;
      } else if (type_str == "srflx") {
        ctype = CandidateType::Srflx;
      } else if (type_str == "prflx") {
        ctype = CandidateType::Prflx;
      } else if (type_str == "relay") {
        ctype = CandidateType::Relay;
      } else {
        continue;
      }
      IceCandidate c;
      c.foundation = std::move(foundation);
      c.component = component ? component : 1;
      c.priority = priority;
      c.ip = std::move(ip);
      c.port = port;
      c.type = ctype;
      c.is_ipv6 = is_v6;
      parsed.candidates.push_back(std::move(c));
    }
  }
  if (parsed.ufrag.empty() || parsed.pwd.empty()) {
    return false;
  }
  *out = std::move(parsed);
  return true;
}

inline std::string BuildSdp(const IceDescription& desc) {
  std::ostringstream ss;
  ss << "a=ice-ufrag:" << desc.ufrag << "\r\n";
  ss << "a=ice-pwd:" << desc.pwd << "\r\n";
  if (desc.ice_lite) {
    ss << "a=ice-lite\r\n";
  }
  for (size_t i = 0; i < desc.candidates.size(); ++i) {
    const auto& c = desc.candidates[i];
    const std::string& foundation =
        c.foundation.empty() ? std::to_string(i + 1) : c.foundation;
    const uint32_t priority =
        c.priority
            ? c.priority
            : ComputeCandidatePriority(c.type, c.is_ipv6, c.component,
                                       static_cast<uint32_t>(i));
    ss << "a=candidate:" << foundation << " " << (c.component ? c.component : 1)
       << " UDP " << priority << " " << c.ip << " " << c.port << " typ "
       << CandidateTypeName(c.type);
    if (c.type == CandidateType::Srflx || c.type == CandidateType::Relay) {
      ss << " raddr 0.0.0.0 rport 0";
    }
    ss << "\r\n";
  }
  ss << "a=end-of-candidates\r\n";
  return ss.str();
}

inline void InjectHostCandidates(IceDescription* desc,
                                 const std::vector<std::string>& local_addrs,
                                 uint16_t host_port) {
  if (!desc || host_port == 0) {
    return;
  }
  for (const auto& raw : local_addrs) {
    size_t b = 0;
    size_t e = raw.size();
    while (b < e && (raw[b] == ' ' || raw[b] == '\t')) ++b;
    while (e > b && (raw[e - 1] == ' ' || raw[e - 1] == '\t')) --e;
    if (b >= e) {
      continue;
    }
    std::string_view sv(raw.data() + b, e - b);
    // Strip optional CIDR suffix (e.g. 192.168.1.10/24).
    const size_t slash = sv.find('/');
    if (slash != std::string_view::npos) {
      sv = sv.substr(0, slash);
    }
    uint8_t v4[4];
    uint8_t v6[16];
    std::string normalized;
    bool is_v6 = false;
    if (ParseIpv4Bytes(sv, v4)) {
      if (v4[0] == 127 || v4[0] == 0) {
        continue;
      }
      normalized = FormatIpv4Bytes(v4);
      is_v6 = false;
    } else if (ParseIpv6Bytes(sv, v6)) {
      // Skip ::1 loopback and fe80:: link-local without scope
      bool all_zero_prefix = true;
      for (int i = 0; i < 15; ++i) {
        if (v6[i] != 0) {
          all_zero_prefix = false;
          break;
        }
      }
      if (all_zero_prefix && (v6[15] == 0 || v6[15] == 1)) {
        continue;
      }
      if (v6[0] == 0xFE && (v6[1] & 0xC0u) == 0x80u) {
        continue;
      }
      normalized = FormatIpv6Bytes(v6);
      is_v6 = true;
    } else {
      continue;
    }

    bool duplicate = false;
    for (const auto& existing : desc->candidates) {
      if (existing.type == CandidateType::Host &&
          existing.port == host_port && existing.ip == normalized) {
        duplicate = true;
        break;
      }
    }
    if (duplicate) {
      continue;
    }
    IceCandidate c;
    c.foundation = std::to_string(desc->candidates.size() + 1);
    c.component = 1;
    c.type = CandidateType::Host;
    c.is_ipv6 = is_v6;
    c.ip = std::move(normalized);
    c.port = host_port;
    c.priority = ComputeCandidatePriority(
        CandidateType::Host, is_v6, 1,
        static_cast<uint32_t>(desc->candidates.size()));
    desc->candidates.push_back(std::move(c));
  }
}

inline std::string EncodeInvite(const IceDescription& desc) {
  if (desc.ufrag.empty() || desc.ufrag.size() > 255 || desc.pwd.empty() ||
      desc.pwd.size() > 255 || desc.candidates.size() > 64) {
    return {};
  }
  std::vector<uint8_t> bin;
  bin.reserve(64 + desc.candidates.size() * 14);
  bin.push_back(0x01);  // codec version 1
  const uint8_t flags = static_cast<uint8_t>((desc.is_answer ? 0x01 : 0x00) |
                                             (desc.ice_lite ? 0x02 : 0x00));
  bin.push_back(flags);

  uint8_t vip[4];
  WriteBe32(vip, desc.virtual_ip);
  bin.insert(bin.end(), vip, vip + 4);

  bin.push_back(static_cast<uint8_t>(desc.ufrag.size()));
  bin.insert(bin.end(), desc.ufrag.begin(), desc.ufrag.end());

  bin.push_back(static_cast<uint8_t>(desc.pwd.size()));
  bin.insert(bin.end(), desc.pwd.begin(), desc.pwd.end());

  // Count serializable candidates first.
  std::vector<std::array<uint8_t, 24>> serialized_cands;
  std::vector<size_t> serialized_lens;
  for (const auto& c : desc.candidates) {
    std::array<uint8_t, 24> item{};
    item[0] = static_cast<uint8_t>(c.type);
    item[1] = c.is_ipv6 ? 6 : 4;
    size_t pos = 2;
    if (c.is_ipv6) {
      if (!ParseIpv6Bytes(c.ip, &item[pos])) {
        continue;
      }
      pos += 16;
    } else {
      if (!ParseIpv4Bytes(c.ip, &item[pos])) {
        continue;
      }
      pos += 4;
    }
    WriteBe16(&item[pos], c.port);
    pos += 2;
    WriteBe32(&item[pos], c.priority);
    pos += 4;
    serialized_cands.push_back(item);
    serialized_lens.push_back(pos);
  }
  bin.push_back(static_cast<uint8_t>(serialized_cands.size()));
  for (size_t i = 0; i < serialized_cands.size(); ++i) {
    bin.insert(bin.end(), serialized_cands[i].begin(),
               serialized_cands[i].begin() + serialized_lens[i]);
  }

  const std::string_view prefix =
      desc.is_answer ? kAnswerPrefix : kOfferPrefix;
  return std::string(prefix) + Base64UrlEncode(bin.data(), bin.size());
}

inline bool DecodeInvite(std::string_view invite, IceDescription* out) {
  if (!out) {
    return false;
  }
  size_t b = 0;
  size_t e = invite.size();
  while (b < e && (invite[b] == ' ' || invite[b] == '\t' ||
                   invite[b] == '\r' || invite[b] == '\n' ||
                   invite[b] == '"')) {
    ++b;
  }
  while (e > b && (invite[e - 1] == ' ' || invite[e - 1] == '\t' ||
                   invite[e - 1] == '\r' || invite[e - 1] == '\n' ||
                   invite[e - 1] == '"')) {
    --e;
  }
  std::string_view sv = invite.substr(b, e - b);

  bool expected_answer = false;
  if (sv.rfind(kOfferPrefix, 0) == 0) {
    expected_answer = false;
    sv.remove_prefix(kOfferPrefix.size());
  } else if (sv.rfind(kAnswerPrefix, 0) == 0) {
    expected_answer = true;
    sv.remove_prefix(kAnswerPrefix.size());
  } else {
    return false;
  }

  std::vector<uint8_t> bin;
  if (!Base64UrlDecode(sv, &bin) || bin.size() < 9) {
    return false;
  }
  if (bin[0] != 0x01) {
    return false;
  }
  size_t pos = 1;
  const uint8_t flags = bin[pos++];
  IceDescription desc;
  desc.is_answer = ((flags & 0x01u) != 0) || expected_answer;
  desc.ice_lite = (flags & 0x02u) != 0;

  if (pos + 4 > bin.size()) return false;
  desc.virtual_ip = ReadBe32(&bin[pos]);
  pos += 4;

  if (pos >= bin.size()) return false;
  const uint8_t ufrag_len = bin[pos++];
  if (ufrag_len == 0 || pos + ufrag_len > bin.size()) return false;
  desc.ufrag.assign(reinterpret_cast<const char*>(&bin[pos]), ufrag_len);
  pos += ufrag_len;

  if (pos >= bin.size()) return false;
  const uint8_t pwd_len = bin[pos++];
  if (pwd_len == 0 || pos + pwd_len > bin.size()) return false;
  desc.pwd.assign(reinterpret_cast<const char*>(&bin[pos]), pwd_len);
  pos += pwd_len;

  if (pos >= bin.size()) return false;
  const uint8_t cand_count = bin[pos++];
  for (uint8_t i = 0; i < cand_count; ++i) {
    if (pos + 2 > bin.size()) return false;
    const uint8_t ctype_raw = bin[pos++];
    const uint8_t family = bin[pos++];
    if (ctype_raw > static_cast<uint8_t>(CandidateType::Relay)) return false;

    IceCandidate c;
    c.foundation = std::to_string(i + 1);
    c.component = 1;
    c.type = static_cast<CandidateType>(ctype_raw);
    if (family == 4) {
      if (pos + 4 + 2 + 4 > bin.size()) return false;
      c.is_ipv6 = false;
      c.ip = FormatIpv4Bytes(&bin[pos]);
      pos += 4;
    } else if (family == 6) {
      if (pos + 16 + 2 + 4 > bin.size()) return false;
      c.is_ipv6 = true;
      c.ip = FormatIpv6Bytes(&bin[pos]);
      pos += 16;
    } else {
      return false;
    }
    c.port = ReadBe16(&bin[pos]);
    pos += 2;
    c.priority = ReadBe32(&bin[pos]);
    pos += 4;
    desc.candidates.push_back(std::move(c));
  }
  if (pos != bin.size()) {
    return false;
  }
  *out = std::move(desc);
  return true;
}

}  // namespace p2p
}  // namespace systemlink
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_P2P_CODEC_H_
