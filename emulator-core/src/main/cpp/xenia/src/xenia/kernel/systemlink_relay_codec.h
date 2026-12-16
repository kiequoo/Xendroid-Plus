/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_SYSTEMLINK_RELAY_CODEC_H_
#define XENIA_KERNEL_SYSTEMLINK_RELAY_CODEC_H_

#include <algorithm>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

namespace xe {
namespace kernel {
namespace systemlink {
namespace relay {

// Binary XDR1 UDP room-code relay protocol (standalone C++17, zero Xenia/ASIO deps).
constexpr uint8_t kMagic[4] = {'X', 'D', 'R', '1'};
constexpr uint8_t kMsgJoin = 0x01;
constexpr uint8_t kMsgJoinAck = 0x02;
constexpr uint8_t kMsgData = 0x03;
constexpr uint8_t kMsgPing = 0x04;
constexpr uint8_t kMsgPong = 0x05;
constexpr uint8_t kMsgLeave = 0x06;

constexpr size_t kRoomSize = 8;
constexpr size_t kMacSize = 6;
constexpr size_t kJoinSize = 19;
constexpr size_t kJoinWithPortSize = 21;
constexpr size_t kJoinAckSize = 18;
constexpr size_t kDataHeaderSize = 21;
constexpr size_t kLeaveSize = 19;
constexpr size_t kMaxPayload = 1460;

constexpr uint16_t kDefaultPort = 30740;
constexpr uint32_t kSubnetPrefix = 0x0AFA0000u;     // 10.250.0.0
constexpr uint32_t kSubnetMask = 0xFFFFFF00u;       // /24
constexpr uint32_t kSubnetBroadcast = 0x0AFA00FFu;  // 10.250.0.255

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

// Normalizes a room code: strips whitespace/hyphens, uppercases ASCII letters,
// validates [A-Z0-9]{1,8}. Returns empty string if invalid.
inline std::string NormalizeRoom(std::string_view input) {
  std::string out;
  out.reserve(kRoomSize);
  for (unsigned char ch : input) {
    if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '-') {
      continue;
    }
    if (ch >= 'a' && ch <= 'z') {
      ch = static_cast<unsigned char>(ch - 'a' + 'A');
    }
    if (!((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9'))) {
      return {};
    }
    if (out.size() >= kRoomSize) {
      return {};
    }
    out.push_back(static_cast<char>(ch));
  }
  return out;
}

// Parses "host" or "host:port" (optional "udp://" prefix).
inline bool ParseRelayAddress(std::string_view input, std::string* host_out,
                              uint16_t* port_out) {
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
  std::string_view trimmed = input.substr(begin, end - begin);
  if (trimmed.rfind("udp://", 0) == 0) {
    trimmed.remove_prefix(6);
  }
  if (trimmed.empty()) {
    return false;
  }
  const size_t colon = trimmed.rfind(':');
  std::string_view host = trimmed;
  uint16_t port = kDefaultPort;
  if (colon != std::string_view::npos) {
    host = trimmed.substr(0, colon);
    std::string_view port_sv = trimmed.substr(colon + 1);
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

inline bool IsRelaySubnet(uint32_t ipv4_host_order) {
  return (ipv4_host_order & kSubnetMask) == kSubnetPrefix;
}

inline bool HasMagic(const uint8_t* data, size_t len) {
  return data != nullptr && len >= 5 && std::memcmp(data, kMagic, 4) == 0;
}

inline bool DecodeRoomField(const uint8_t* p, std::string* room_out) {
  size_t len = kRoomSize;
  for (size_t i = 0; i < kRoomSize; ++i) {
    if (p[i] == 0) {
      len = i;
      for (size_t j = i + 1; j < kRoomSize; ++j) {
        if (p[j] != 0) {
          return false;
        }
      }
      break;
    }
  }
  if (len == 0) {
    return false;
  }
  for (size_t i = 0; i < len; ++i) {
    const uint8_t c = p[i];
    if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
      return false;
    }
  }
  if (room_out) {
    room_out->assign(reinterpret_cast<const char*>(p), len);
  }
  return true;
}

inline void WriteRoomField(uint8_t* p, std::string_view norm_room) {
  std::memset(p, 0, kRoomSize);
  std::memcpy(p, norm_room.data(), std::min(norm_room.size(), kRoomSize));
}

inline std::vector<uint8_t> EncodeJoin(std::string_view room,
                                       const uint8_t mac[6],
                                       uint16_t bind_port = 0) {
  const std::string norm = NormalizeRoom(room);
  if (norm.empty() || !mac) {
    return {};
  }
  std::vector<uint8_t> buf(kJoinWithPortSize, 0);
  std::memcpy(buf.data(), kMagic, 4);
  buf[4] = kMsgJoin;
  WriteRoomField(&buf[5], norm);
  std::memcpy(&buf[13], mac, kMacSize);
  WriteBe16(&buf[19], bind_port);
  return buf;
}

struct JoinAck {
  std::string room;
  uint32_t virtual_ip = 0;
  uint8_t peer_count = 0;
};

inline bool DecodeJoinAck(const uint8_t* data, size_t len, JoinAck* out) {
  if (!HasMagic(data, len) || len < kJoinAckSize || data[4] != kMsgJoinAck) {
    return false;
  }
  std::string room;
  if (!DecodeRoomField(&data[5], &room)) {
    return false;
  }
  if (out) {
    out->room = std::move(room);
    out->virtual_ip = ReadBe32(&data[13]);
    out->peer_count = data[17];
  }
  return true;
}

inline std::vector<uint8_t> EncodeData(std::string_view room, uint32_t dst_ipv4,
                                       uint16_t src_port, uint16_t dst_port,
                                       const uint8_t* payload,
                                       size_t payload_len) {
  const std::string norm = NormalizeRoom(room);
  if (norm.empty() || payload_len > kMaxPayload ||
      (payload_len > 0 && !payload)) {
    return {};
  }
  std::vector<uint8_t> buf(kDataHeaderSize + payload_len, 0);
  std::memcpy(buf.data(), kMagic, 4);
  buf[4] = kMsgData;
  WriteRoomField(&buf[5], norm);
  WriteBe32(&buf[13], dst_ipv4);
  WriteBe16(&buf[17], src_port);
  WriteBe16(&buf[19], dst_port);
  if (payload_len > 0) {
    std::memcpy(&buf[kDataHeaderSize], payload, payload_len);
  }
  return buf;
}

struct DataPacket {
  std::string room;
  uint32_t src_ipv4 = 0;
  uint16_t src_port = 0;
  uint16_t dst_port = 0;
  const uint8_t* payload = nullptr;
  size_t payload_len = 0;
};

inline bool DecodeData(const uint8_t* data, size_t len, DataPacket* out) {
  if (!HasMagic(data, len) || len < kDataHeaderSize || data[4] != kMsgData) {
    return false;
  }
  const size_t payload_len = len - kDataHeaderSize;
  if (payload_len > kMaxPayload) {
    return false;
  }
  std::string room;
  if (!DecodeRoomField(&data[5], &room)) {
    return false;
  }
  if (out) {
    out->room = std::move(room);
    out->src_ipv4 = ReadBe32(&data[13]);
    out->src_port = ReadBe16(&data[17]);
    out->dst_port = ReadBe16(&data[19]);
    out->payload = data + kDataHeaderSize;
    out->payload_len = payload_len;
  }
  return true;
}

inline std::vector<uint8_t> EncodeLeave(std::string_view room,
                                        const uint8_t mac[6]) {
  const std::string norm = NormalizeRoom(room);
  if (norm.empty() || !mac) {
    return {};
  }
  std::vector<uint8_t> buf(kLeaveSize, 0);
  std::memcpy(buf.data(), kMagic, 4);
  buf[4] = kMsgLeave;
  WriteRoomField(&buf[5], norm);
  std::memcpy(&buf[13], mac, kMacSize);
  return buf;
}

}  // namespace relay
}  // namespace systemlink
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_SYSTEMLINK_RELAY_CODEC_H_
