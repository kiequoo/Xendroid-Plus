/**
 * Unit tests for XStorage backend compatibility filtering
 * (`xenia/kernel/xam/xstorage_compat.h`).
 */

#include "xenia/kernel/xam/xam_loader_util.h"
#include "xenia/kernel/xam/xstorage_compat.h"

#include <cassert>
#include <cstdio>

namespace {

using xe::kernel::xam::kRdrTitleId;
using xe::kernel::xam::kRdrTu8MinPeTimestamp;
using xe::kernel::xam::ShouldSkipIncompatibleBackendXStorage;

void TestRdrPreTu8SkipsArchiveTms() {
  // Exact RDR TU0 (2010-04-21 UTC) timestamp + version=base=1.
  constexpr uint32_t kRdrTu0Timestamp = 0x4BCF6672u;
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", kRdrTu0Timestamp, 1,
      1));
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "xstorage/title/5454082B/360_archive_tms.rpf",
      kRdrTu0Timestamp, 1, 1));
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title\\5454082B\\360_ARCHIVE_TMS.RPF", kRdrTu0Timestamp, 1,
      1));
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "360_archive_tms.rpf", kRdrTu0Timestamp, 1, 1));

  // RDR GOTY 2011 and timestamp right before TU8 boundary.
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", 0x4E800000u, 1, 1));
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf",
      kRdrTu8MinPeTimestamp - 1, 1, 1));
}

void TestRdrTu8AndNewerAllowArchiveTms() {
  assert(!ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", kRdrTu8MinPeTimestamp,
      1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", 0x538E0000u, 1, 1));
}

void TestMissingTimestampFallbackUsesVersionComparison() {
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", 0, 1, 1));
  assert(ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", 0, 0, 0));
  assert(!ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/360_archive_tms.rpf", 0, 9, 1));
}

void TestNonTmsPathsAndOtherTitlesUnaffected() {
  constexpr uint32_t kRdrTu0Timestamp = 0x4BCF6672u;
  assert(!ShouldSkipIncompatibleBackendXStorage(kRdrTitleId, "title/5454082B/*",
                                                kRdrTu0Timestamp, 1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(
      kRdrTitleId, "title/5454082B/other.rpf", kRdrTu0Timestamp, 1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(kRdrTitleId, "",
                                                kRdrTu0Timestamp, 1, 1));

  // Halo: Reach, Prototype, DiRT 3, and unknown title ID 0.
  assert(!ShouldSkipIncompatibleBackendXStorage(
      0x4D53085Bu, "360_archive_tms.rpf", kRdrTu0Timestamp, 1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(
      0x4156084Eu, "360_archive_tms.rpf", kRdrTu0Timestamp, 1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(
      0x434D083Du, "360_archive_tms.rpf", kRdrTu0Timestamp, 1, 1));
  assert(!ShouldSkipIncompatibleBackendXStorage(0u, "360_archive_tms.rpf",
                                                kRdrTu0Timestamp, 1, 1));
}

}  // namespace

int main() {
  TestRdrPreTu8SkipsArchiveTms();
  TestRdrTu8AndNewerAllowArchiveTms();
  TestMissingTimestampFallbackUsesVersionComparison();
  TestNonTmsPathsAndOtherTitlesUnaffected();
  std::puts("xstorage_compat_test: PASS");
  return 0;
}
