/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_XAM_XSTORAGE_PAGINATION_H_
#define XENIA_KERNEL_XAM_XSTORAGE_PAGINATION_H_

#include <algorithm>
#include <cstddef>
#include <cstdint>

namespace xe {
namespace kernel {
namespace xam {

struct XStoragePageRange {
  size_t start_index = 0;
  size_t count = 0;
};

// Computes the slice [start_index, start_index + count) from all enumerated
// items; callers write those `count` items into output slots [0 .. count - 1].
inline XStoragePageRange ComputeXStoragePageRange(
    size_t total_items, uint32_t starting_index, uint32_t max_results_to_return,
    uint32_t available_to_return_items) {
  if (starting_index >= total_items || max_results_to_return == 0 ||
      available_to_return_items == 0) {
    return {};
  }
  const size_t remaining = total_items - starting_index;
  const size_t cap =
      std::min<size_t>(max_results_to_return, available_to_return_items);
  return {starting_index, std::min(remaining, cap)};
}

}  // namespace xam
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_XAM_XSTORAGE_PAGINATION_H_
