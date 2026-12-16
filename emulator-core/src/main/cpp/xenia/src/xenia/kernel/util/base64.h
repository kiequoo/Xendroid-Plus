/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_UTIL_BASE64_H_
#define XENIA_KERNEL_UTIL_BASE64_H_

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace xe {
namespace kernel {
namespace util {

inline std::string Base64Encode(const uint8_t* data, size_t len) {
  static constexpr char kTable[] =
      "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  std::string out;
  out.reserve(((len + 2) / 3) * 4);
  for (size_t i = 0; i < len; i += 3) {
    const uint32_t b0 = data[i];
    const uint32_t b1 = (i + 1 < len) ? data[i + 1] : 0;
    const uint32_t b2 = (i + 2 < len) ? data[i + 2] : 0;
    const uint32_t triple = (b0 << 16) | (b1 << 8) | b2;
    out.push_back(kTable[(triple >> 18) & 0x3F]);
    out.push_back(kTable[(triple >> 12) & 0x3F]);
    out.push_back((i + 1 < len) ? kTable[(triple >> 6) & 0x3F] : '=');
    out.push_back((i + 2 < len) ? kTable[triple & 0x3F] : '=');
  }
  return out;
}

inline std::optional<std::vector<uint8_t>> Base64Decode(
    std::string_view input) {
  auto val = [](unsigned char c) -> int {
    if (c >= 'A' && c <= 'Z') return c - 'A';
    if (c >= 'a' && c <= 'z') return c - 'a' + 26;
    if (c >= '0' && c <= '9') return c - '0' + 52;
    if (c == '+') return 62;
    if (c == '/') return 63;
    return -1;
  };

  std::string clean;
  clean.reserve(input.size());
  for (char c : input) {
    if (c == '\r' || c == '\n' || c == ' ' || c == '\t') continue;
    clean.push_back(c);
  }
  if (clean.empty()) {
    return std::vector<uint8_t>{};
  }
  if (clean.size() % 4 != 0) {
    return std::nullopt;
  }

  size_t padding = 0;
  if (clean.back() == '=') padding++;
  if (clean.size() >= 2 && clean[clean.size() - 2] == '=') padding++;

  std::vector<uint8_t> out;
  out.reserve((clean.size() / 4) * 3 - padding);
  for (size_t i = 0; i < clean.size(); i += 4) {
    const int v0 = val(static_cast<unsigned char>(clean[i]));
    const int v1 = val(static_cast<unsigned char>(clean[i + 1]));
    const bool p2 = (clean[i + 2] == '=');
    const bool p3 = (clean[i + 3] == '=');
    if (v0 < 0 || v1 < 0) return std::nullopt;
    if (p2 && !p3) return std::nullopt;
    if ((p2 || p3) && (i + 4 != clean.size())) return std::nullopt;

    const int v2 = p2 ? 0 : val(static_cast<unsigned char>(clean[i + 2]));
    const int v3 = p3 ? 0 : val(static_cast<unsigned char>(clean[i + 3]));
    if (v2 < 0 || v3 < 0) return std::nullopt;

    const uint32_t triple = (static_cast<uint32_t>(v0) << 18) |
                            (static_cast<uint32_t>(v1) << 12) |
                            (static_cast<uint32_t>(v2) << 6) |
                            static_cast<uint32_t>(v3);
    out.push_back(static_cast<uint8_t>((triple >> 16) & 0xFF));
    if (!p2) out.push_back(static_cast<uint8_t>((triple >> 8) & 0xFF));
    if (!p3) out.push_back(static_cast<uint8_t>(triple & 0xFF));
  }
  return out;
}

}  // namespace util
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_UTIL_BASE64_H_
