/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_UTIL_URL_UTILS_H_
#define XENIA_KERNEL_UTIL_URL_UTILS_H_

#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

namespace xe {
namespace kernel {
namespace util {

struct UrlPartSpan {
  size_t offset = 0;
  size_t length = 0;
  bool present = false;
};

struct ParsedUrl {
  std::string scheme;
  std::string username;
  std::string password;
  std::string host;
  std::string port_str;
  std::string path;
  std::string query;     // Includes leading '?' if present
  std::string fragment;  // Includes leading '#' if present
  uint16_t port = 0;
  bool has_port = false;
  bool valid = false;

  UrlPartSpan scheme_span;
  UrlPartSpan username_span;
  UrlPartSpan password_span;
  UrlPartSpan host_span;
  UrlPartSpan port_span;
  UrlPartSpan path_span;
  UrlPartSpan query_span;
};

// Pure C++17 RFC 3986 URL parser.
ParsedUrl UrlCrack(std::string_view url);

// Pure C++17 RFC 3986 percent-encoding (unreserved A-Z a-z 0-9 - _ . ~ kept).
std::string UrlEncode(std::string_view input);

// Pure C++17 RFC 3986 percent-decoding.
std::string UrlDecode(std::string_view input);

// Returns true if |url| begins with an ASCII scheme followed by "://".
bool UrlHasScheme(std::string_view url);

}  // namespace util
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_UTIL_URL_UTILS_H_
