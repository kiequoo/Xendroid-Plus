/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_XAM_XSTORAGE_COMPAT_H_
#define XENIA_KERNEL_XAM_XSTORAGE_COMPAT_H_

#include <cctype>
#include <cstdint>
#include <string_view>

namespace xe {
namespace kernel {
namespace xam {

inline constexpr uint32_t kRdrTitleId = 0x5454082Bu;
// Public Xenia Netplay XStorage hosts the final 2014 (TU8/TU9, ID 07312014)
// 360_archive_tms.rpf unconditionally. RDR TU0 (2010-04-21) lacks 7 script
// natives referenced by tms_run_360/tms_boot_360 inside that archive and hits
// rage::Quitf -> XLaunchNewImage("", 0) when entering gameplay.
inline constexpr uint32_t kRdrTu8MinPeTimestamp = 0x53618680u;  // 2014-05-01 UTC

namespace xstorage_compat_detail {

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

inline std::string_view XStorageBasename(std::string_view path) {
  const size_t sep = path.find_last_of("/\\");
  return sep == std::string_view::npos ? path : path.substr(sep + 1);
}

}  // namespace xstorage_compat_detail

inline bool ShouldSkipIncompatibleBackendXStorage(uint32_t title_id,
                                                  std::string_view path,
                                                  uint32_t pe_timestamp,
                                                  uint32_t version_value,
                                                  uint32_t base_version_value) {
  if (title_id != kRdrTitleId) {
    return false;
  }
  if (!xstorage_compat_detail::EqualsIgnoreCaseAscii(
          xstorage_compat_detail::XStorageBasename(path),
          "360_archive_tms.rpf")) {
    return false;
  }
  if (pe_timestamp != 0) {
    return pe_timestamp < kRdrTu8MinPeTimestamp;
  }
  return version_value <= base_version_value;
}

}  // namespace xam
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_XAM_XSTORAGE_COMPAT_H_
