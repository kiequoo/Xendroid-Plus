/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Ben Vanik. All rights reserved.                             *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_XAM_XAM_LOADER_UTIL_H_
#define XENIA_KERNEL_XAM_XAM_LOADER_UTIL_H_

#include <algorithm>
#include <cctype>
#include <cstdint>
#include <string>
#include <string_view>

namespace xe {
namespace kernel {
namespace xam {

enum class LaunchTitleAction {
  kExitToDashboard,
  kRelaunchDefaultApp,
  kLaunchModule,
};

struct LaunchTitleResolution {
  LaunchTitleAction action = LaunchTitleAction::kExitToDashboard;
  std::string host_path;
  std::string launch_module;
};

namespace detail {

inline bool EqualsIgnoreCaseAscii(std::string_view a, std::string_view b) {
  if (a.size() != b.size()) {
    return false;
  }
  for (size_t i = 0; i < a.size(); ++i) {
    if (std::tolower(static_cast<unsigned char>(a[i])) !=
        std::tolower(static_cast<unsigned char>(b[i]))) {
      return false;
    }
  }
  return true;
}

inline bool StartsWithIgnoreCaseAscii(std::string_view s,
                                      std::string_view prefix) {
  if (s.size() < prefix.size()) {
    return false;
  }
  return EqualsIgnoreCaseAscii(s.substr(0, prefix.size()), prefix);
}

inline std::string_view PathBasename(std::string_view path) {
  const size_t sep = path.find_last_of("/\\");
  return sep == std::string_view::npos ? path : path.substr(sep + 1);
}

}  // namespace detail

// Case-insensitive check for a trailing `.xex` filename extension.
inline bool IsXexExtension(std::string_view path) {
  const std::string_view name = detail::PathBasename(path);
  if (name.size() < 4) {
    return false;
  }
  return detail::EqualsIgnoreCaseAscii(name.substr(name.size() - 4), ".xex");
}

// Replaces the trailing filename of `path` with `new_filename`, matching the
// existing directory separator style when `new_filename` contains slashes.
inline std::string ReplacePathFilename(std::string_view path,
                                       std::string_view new_filename) {
  const size_t sep = path.find_last_of("/\\");
  const char preferred_sep =
      (sep != std::string_view::npos)
          ? path[sep]
          : (path.find('\\') != std::string_view::npos ? '\\' : '/');
  std::string normalized_new(new_filename);
  const char other_sep = preferred_sep == '/' ? '\\' : '/';
  std::replace(normalized_new.begin(), normalized_new.end(), other_sep,
               preferred_sep);

  if (sep == std::string_view::npos) {
    return normalized_new;
  }
  std::string result(path.substr(0, sep + 1));
  result += normalized_new;
  return result;
}

// Strips Xbox 360 guest root prefixes (`game:\`, `game:/`, `d:\`, `d:/`).
inline std::string StripGuestDrivePrefix(std::string_view raw) {
  for (std::string_view prefix : {"game:\\", "game:/", "d:\\", "d:/"}) {
    if (detail::StartsWithIgnoreCaseAscii(raw, prefix)) {
      return std::string(raw.substr(prefix.size()));
    }
  }
  return std::string(raw);
}

// Resolves XamLoaderLaunchTitle's target according to Xbox 360 XDK semantics:
// - `raw_name_guest_addr < 0x10000`: XLAUNCH_KEYWORD_DASH (nullptr or small
//   integer dashboard sentinel) -> exit to dashboard.
// - Non-null empty string (`""`): XLAUNCH_KEYWORD_DEFAULT_APP -> relaunch the
//   current title's default executable (sibling `default.xex` for `.xex`
//   launches when present, otherwise the same host target/image).
// - Non-empty string: launch the specified module relative to the current
//   title container or directory.
inline LaunchTitleResolution ResolveLaunchTitleTarget(
    uint32_t raw_name_guest_addr, std::string_view raw_name,
    std::string_view current_host_path, std::string_view last_launch_path,
    bool has_default_xex_sibling = false) {
  LaunchTitleResolution res;
  if (raw_name_guest_addr < 0x10000u) {
    res.action = LaunchTitleAction::kExitToDashboard;
    return res;
  }

  const std::string_view base_host =
      !current_host_path.empty() ? current_host_path : last_launch_path;

  if (raw_name.empty()) {
    res.action = LaunchTitleAction::kRelaunchDefaultApp;
    if (IsXexExtension(base_host)) {
      res.host_path = has_default_xex_sibling
                          ? ReplacePathFilename(base_host, "default.xex")
                          : std::string(base_host);
    } else {
      res.host_path = std::string(base_host);
    }
    res.launch_module.clear();
    return res;
  }

  res.action = LaunchTitleAction::kLaunchModule;
  const std::string module = StripGuestDrivePrefix(raw_name);
  if (IsXexExtension(base_host)) {
    res.host_path = !module.empty() ? ReplacePathFilename(base_host, module)
                                    : std::string(base_host);
    res.launch_module.clear();
  } else {
    res.host_path = std::string(base_host);
    res.launch_module = module;
  }
  return res;
}

// Derives `cvars::launch_module` during Android in-process relaunch only when
// launching a `.xex` directly, never from an archive/image filename like `.iso`
// or `.zar`.
inline std::string DeriveRelaunchModuleFromHostPath(
    std::string_view launch_module, std::string_view host_path) {
  if (!launch_module.empty()) {
    return std::string(launch_module);
  }
  if (!host_path.empty() && IsXexExtension(host_path)) {
    return std::string(detail::PathBasename(host_path));
  }
  return {};
}

}  // namespace xam
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_XAM_XAM_LOADER_UTIL_H_
