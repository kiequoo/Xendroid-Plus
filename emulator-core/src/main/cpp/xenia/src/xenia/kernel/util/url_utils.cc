/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/util/url_utils.h"

#include <cctype>
#include <cstdlib>

namespace xe {
namespace kernel {
namespace util {

namespace {

bool IsSchemeChar(unsigned char c, bool first) {
  if (std::isalpha(c)) {
    return true;
  }
  if (first) {
    return false;
  }
  return std::isdigit(c) || c == '+' || c == '-' || c == '.';
}

bool IsUnreserved(unsigned char c) {
  return std::isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~';
}

int HexDigit(unsigned char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

std::string LowerAscii(std::string_view s) {
  std::string out(s);
  for (char& ch : out) {
    ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
  }
  return out;
}

}  // namespace

bool UrlHasScheme(std::string_view url) {
  const size_t sep = url.find("://");
  if (sep == std::string_view::npos || sep == 0) {
    return false;
  }
  for (size_t i = 0; i < sep; ++i) {
    if (!IsSchemeChar(static_cast<unsigned char>(url[i]), i == 0)) {
      return false;
    }
  }
  return true;
}

ParsedUrl UrlCrack(std::string_view url) {
  ParsedUrl result;
  if (url.empty()) {
    return result;
  }

  for (unsigned char ch : url) {
    if (ch <= 0x20 || ch == 0x7F) {
      return result;
    }
  }

  const size_t scheme_sep = url.find("://");
  if (scheme_sep == std::string_view::npos || scheme_sep == 0) {
    return result;
  }
  for (size_t i = 0; i < scheme_sep; ++i) {
    if (!IsSchemeChar(static_cast<unsigned char>(url[i]), i == 0)) {
      return result;
    }
  }

  result.scheme = std::string(url.substr(0, scheme_sep));
  result.scheme_span = {0, scheme_sep, true};

  const size_t authority_start = scheme_sep + 3;
  if (authority_start >= url.size()) {
    return result;
  }

  // Authority ends at '/', '?', '#', or end of string.
  size_t authority_end = url.find_first_of("/?#", authority_start);
  if (authority_end == std::string_view::npos) {
    authority_end = url.size();
  }
  if (authority_end == authority_start) {
    return result;
  }

  const std::string_view authority =
      url.substr(authority_start, authority_end - authority_start);

  size_t host_start_rel = 0;
  const size_t at_pos = authority.rfind('@');
  if (at_pos != std::string_view::npos) {
    const std::string_view userinfo = authority.substr(0, at_pos);
    if (userinfo.empty()) {
      return result;
    }
    const size_t colon_pos = userinfo.find(':');
    if (colon_pos != std::string_view::npos) {
      result.username = std::string(userinfo.substr(0, colon_pos));
      result.username_span = {authority_start, colon_pos, !result.username.empty()};
      result.password = std::string(userinfo.substr(colon_pos + 1));
      result.password_span = {authority_start + colon_pos + 1,
                              userinfo.size() - colon_pos - 1, true};
    } else {
      result.username = std::string(userinfo);
      result.username_span = {authority_start, userinfo.size(), true};
    }
    host_start_rel = at_pos + 1;
    if (host_start_rel >= authority.size()) {
      return result;
    }
  }

  const std::string_view hostport = authority.substr(host_start_rel);
  const size_t host_abs = authority_start + host_start_rel;

  if (hostport.front() == '[') {
    const size_t close_bracket = hostport.find(']');
    if (close_bracket == std::string_view::npos || close_bracket <= 1) {
      return result;
    }
    result.host = std::string(hostport.substr(1, close_bracket - 1));
    result.host_span = {host_abs + 1, close_bracket - 1, true};
    if (close_bracket + 1 < hostport.size()) {
      if (hostport[close_bracket + 1] != ':') {
        return result;
      }
      const std::string_view port_sv = hostport.substr(close_bracket + 2);
      if (port_sv.empty()) {
        return result;
      }
      result.port_str = std::string(port_sv);
      result.port_span = {host_abs + close_bracket + 2, port_sv.size(), true};
      result.has_port = true;
    }
  } else {
    const size_t colon_pos = hostport.find(':');
    if (colon_pos != std::string_view::npos) {
      if (colon_pos == 0 ||
          hostport.find(':', colon_pos + 1) != std::string_view::npos) {
        return result;
      }
      result.host = std::string(hostport.substr(0, colon_pos));
      result.host_span = {host_abs, colon_pos, true};
      const std::string_view port_sv = hostport.substr(colon_pos + 1);
      if (port_sv.empty()) {
        return result;
      }
      result.port_str = std::string(port_sv);
      result.port_span = {host_abs + colon_pos + 1, port_sv.size(), true};
      result.has_port = true;
    } else {
      result.host = std::string(hostport);
      result.host_span = {host_abs, hostport.size(), true};
    }
  }

  if (result.host.empty()) {
    return result;
  }

  if (result.has_port) {
    uint32_t port_val = 0;
    for (unsigned char ch : result.port_str) {
      if (!std::isdigit(ch)) {
        return result;
      }
      port_val = port_val * 10u + static_cast<uint32_t>(ch - '0');
      if (port_val > 65535u) {
        return result;
      }
    }
    result.port = static_cast<uint16_t>(port_val);
  } else {
    const std::string lower_scheme = LowerAscii(result.scheme);
    if (lower_scheme == "http") {
      result.port = 80;
    } else if (lower_scheme == "https") {
      result.port = 443;
    }
  }

  size_t cursor = authority_end;
  if (cursor < url.size() && url[cursor] == '/') {
    size_t path_end = url.find_first_of("?#", cursor);
    if (path_end == std::string_view::npos) {
      path_end = url.size();
    }
    result.path = std::string(url.substr(cursor, path_end - cursor));
    result.path_span = {cursor, path_end - cursor, true};
    cursor = path_end;
  }

  if (cursor < url.size() && url[cursor] == '?') {
    size_t query_end = url.find('#', cursor);
    if (query_end == std::string_view::npos) {
      query_end = url.size();
    }
    result.query = std::string(url.substr(cursor, query_end - cursor));
    result.query_span = {cursor, query_end - cursor, true};
    cursor = query_end;
  }

  if (cursor < url.size() && url[cursor] == '#') {
    result.fragment = std::string(url.substr(cursor));
  }

  result.valid = true;
  return result;
}

std::string UrlEncode(std::string_view input) {
  static constexpr char kHex[] = "0123456789ABCDEF";
  std::string out;
  out.reserve(input.size());
  for (unsigned char ch : input) {
    if (IsUnreserved(ch)) {
      out.push_back(static_cast<char>(ch));
    } else {
      out.push_back('%');
      out.push_back(kHex[(ch >> 4) & 0xF]);
      out.push_back(kHex[ch & 0xF]);
    }
  }
  return out;
}

std::string UrlDecode(std::string_view input) {
  std::string out;
  out.reserve(input.size());
  for (size_t i = 0; i < input.size(); ++i) {
    if (input[i] == '%' && i + 2 < input.size()) {
      const int hi = HexDigit(static_cast<unsigned char>(input[i + 1]));
      const int lo = HexDigit(static_cast<unsigned char>(input[i + 2]));
      if (hi >= 0 && lo >= 0) {
        out.push_back(static_cast<char>((hi << 4) | lo));
        i += 2;
        continue;
      }
    }
    out.push_back(input[i]);
  }
  return out;
}

}  // namespace util
}  // namespace kernel
}  // namespace xe
