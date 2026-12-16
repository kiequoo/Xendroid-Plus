// SPDX-License-Identifier: BSD-3-Clause
// Unit & source-contract tests for PR #193: ZPD slot index in CommandProcessor.
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

namespace fs = std::filesystem;

#define ZPD_CHECK(cond)                                                       \
  do {                                                                        \
    if (!(cond)) {                                                            \
      std::fprintf(stderr, "zpd_slot_index_test failed (%s:%d): %s\n",       \
                   __FILE__, __LINE__, #cond);                                \
      std::abort();                                                           \
    }                                                                         \
  } while (false)

using ReportHandle = uint64_t;
constexpr ReportHandle kInvalidReportHandle = 0;

struct FakeZPDReport {
  uint32_t slot_base = 0;
  uint32_t end_record = 0;
  uint32_t pending_segments = 0;
  uint32_t cached_delta = 0;
  bool has_cached_delta = false;
  bool ended = false;
};

struct FakePendingZPDSlot {
  ReportHandle report_handle = kInvalidReportHandle;
  uint32_t cached_delta = 0;
  bool has_cached_delta = false;
};

struct FakeZPDIndexModel {
  std::unordered_map<ReportHandle, FakeZPDReport> logical_zpd_reports_;
  std::unordered_map<uint32_t, std::vector<ReportHandle>>
      zpd_slot_report_handles_;
  std::unordered_map<uint32_t, uint32_t> fast_zpd_report_cached_values_;

  void EraseZPDReport(
      std::unordered_map<ReportHandle, FakeZPDReport>::iterator report_it) {
    auto slot_it = zpd_slot_report_handles_.find(report_it->second.slot_base);
    if (slot_it != zpd_slot_report_handles_.end()) {
      std::vector<ReportHandle>& handles = slot_it->second;
      for (size_t i = 0; i < handles.size(); ++i) {
        if (handles[i] == report_it->first) {
          handles[i] = handles.back();
          handles.pop_back();
          break;
        }
      }
    }
    logical_zpd_reports_.erase(report_it);
  }

  void EraseZPDReport(ReportHandle report_handle) {
    auto report_it = logical_zpd_reports_.find(report_handle);
    if (report_it != logical_zpd_reports_.end()) {
      EraseZPDReport(report_it);
    }
  }

  FakeZPDReport& InsertZPDReport(ReportHandle report_handle,
                                 uint32_t slot_base) {
    EraseZPDReport(report_handle);
    zpd_slot_report_handles_[slot_base].push_back(report_handle);
    FakeZPDReport& report = logical_zpd_reports_[report_handle];
    report.slot_base = slot_base;
    return report;
  }

  void ResetZPDState() {
    logical_zpd_reports_.clear();
    zpd_slot_report_handles_.clear();
    fast_zpd_report_cached_values_.clear();
  }

  FakePendingZPDSlot GetPendingZPDSlot(uint32_t slot_base,
                                       uint32_t end_record) const {
    FakePendingZPDSlot pending_slot;
    auto slot_it = zpd_slot_report_handles_.find(slot_base);
    const size_t slot_report_count =
        slot_it != zpd_slot_report_handles_.end() ? slot_it->second.size() : 0;
    for (size_t i = 0; i < slot_report_count; ++i) {
      const ReportHandle report_handle = slot_it->second[i];
      auto report_it = logical_zpd_reports_.find(report_handle);
      if (report_it == logical_zpd_reports_.end()) {
        continue;
      }
      const FakeZPDReport& report = report_it->second;
      if (!report.ended || report.pending_segments == 0) {
        continue;
      }
      if (pending_slot.report_handle == kInvalidReportHandle ||
          report_handle < pending_slot.report_handle) {
        pending_slot.report_handle = report_handle;
      }
      if (report.has_cached_delta) {
        if (!pending_slot.has_cached_delta ||
            report.cached_delta > pending_slot.cached_delta) {
          pending_slot.cached_delta = report.cached_delta;
        }
        pending_slot.has_cached_delta = true;
      }
      if (report.end_record) {
        auto cache_it = fast_zpd_report_cached_values_.find(report.end_record);
        if (cache_it != fast_zpd_report_cached_values_.end()) {
          if (!pending_slot.has_cached_delta ||
              cache_it->second > pending_slot.cached_delta) {
            pending_slot.cached_delta = cache_it->second;
          }
          pending_slot.has_cached_delta = true;
        }
      }
    }
    auto end_cache_it = fast_zpd_report_cached_values_.find(end_record);
    if (end_cache_it != fast_zpd_report_cached_values_.end()) {
      if (!pending_slot.has_cached_delta ||
          end_cache_it->second > pending_slot.cached_delta) {
        pending_slot.cached_delta = end_cache_it->second;
      }
      pending_slot.has_cached_delta = true;
    }
    return pending_slot;
  }
};

void TestInsertLookupAndBiggestDelta() {
  FakeZPDIndexModel model;
  auto& r10 = model.InsertZPDReport(10, 0x1000);
  r10.ended = true;
  r10.pending_segments = 1;
  r10.end_record = 0x1004;
  r10.has_cached_delta = true;
  r10.cached_delta = 120;

  auto& r20 = model.InsertZPDReport(20, 0x1000);
  r20.ended = true;
  r20.pending_segments = 2;
  r20.end_record = 0x1008;
  r20.has_cached_delta = true;
  r20.cached_delta = 0;

  model.fast_zpd_report_cached_values_[0x1008] = 450;

  // Unrelated slot must not pollute 0x1000 lookup.
  auto& other = model.InsertZPDReport(5, 0x2000);
  other.ended = true;
  other.pending_segments = 1;
  other.has_cached_delta = true;
  other.cached_delta = 9999;

  const FakePendingZPDSlot got = model.GetPendingZPDSlot(0x1000, 0x100C);
  ZPD_CHECK(got.report_handle == 10);
  ZPD_CHECK(got.has_cached_delta);
  ZPD_CHECK(got.cached_delta == 450);
}

void TestSwapPopEraseAndHandleWraparound() {
  FakeZPDIndexModel model;
  for (ReportHandle h = 1; h <= 4; ++h) {
    auto& r = model.InsertZPDReport(h, 0x3000);
    r.ended = true;
    r.pending_segments = 1;
  }
  ZPD_CHECK(model.zpd_slot_report_handles_[0x3000].size() == 4);

  // Swap-and-pop removes handle 2 while keeping 1, 3, 4 intact.
  model.EraseZPDReport(2);
  const auto& vec = model.zpd_slot_report_handles_[0x3000];
  ZPD_CHECK(vec.size() == 3);
  ZPD_CHECK(std::find(vec.begin(), vec.end(), 2) == vec.end());
  ZPD_CHECK(model.GetPendingZPDSlot(0x3000, 0).report_handle == 1);

  // Wraparound reusing handle 3 into a different slot removes it from 0x3000.
  auto& wrapped = model.InsertZPDReport(3, 0x4000);
  wrapped.ended = true;
  wrapped.pending_segments = 1;
  ZPD_CHECK(model.zpd_slot_report_handles_[0x3000].size() == 2);
  ZPD_CHECK(std::find(model.zpd_slot_report_handles_[0x3000].begin(),
                      model.zpd_slot_report_handles_[0x3000].end(),
                      3) == model.zpd_slot_report_handles_[0x3000].end());
  ZPD_CHECK(model.GetPendingZPDSlot(0x4000, 0).report_handle == 3);

  model.ResetZPDState();
  ZPD_CHECK(model.logical_zpd_reports_.empty());
  ZPD_CHECK(model.zpd_slot_report_handles_.empty());
}

std::string ReadNormalizedFile(const fs::path& path) {
  std::ifstream in(path, std::ios::binary);
  ZPD_CHECK(in.good());
  std::ostringstream ss;
  ss << in.rdbuf();
  std::string raw = ss.str();
  raw.erase(std::remove(raw.begin(), raw.end(), '\r'), raw.end());
  return raw;
}

void TestSourceContracts(const fs::path& cpp_dir) {
  const std::string hdr = ReadNormalizedFile(
      cpp_dir / "xenia/src/xenia/gpu/command_processor.h");
  const std::string src = ReadNormalizedFile(
      cpp_dir / "xenia/src/xenia/gpu/command_processor.cc");

  ZPD_CHECK(hdr.find("zpd_slot_report_handles_;") != std::string::npos);
  ZPD_CHECK(hdr.find("InsertZPDReport(") != std::string::npos);
  ZPD_CHECK(hdr.find("EraseZPDReport(") != std::string::npos);
  // ResetZPDState must clear zpd_slot_report_handles_.
  const auto reset_pos = hdr.find("void ResetZPDState()");
  ZPD_CHECK(reset_pos != std::string::npos);
  const auto clear_pos = hdr.find("zpd_slot_report_handles_.clear();", reset_pos);
  ZPD_CHECK(clear_pos != std::string::npos && clear_pos - reset_pos < 500);

  // No direct logical_zpd_reports_.erase or operator[] outside helpers.
  const auto erase_helper_pos =
      src.find("void CommandProcessor::EraseZPDReport(");
  ZPD_CHECK(erase_helper_pos != std::string::npos);
  size_t direct_erases = 0;
  size_t search = 0;
  while ((search = src.find("logical_zpd_reports_.erase(", search)) !=
         std::string::npos) {
    ++direct_erases;
    search += 10;
  }
  ZPD_CHECK(direct_erases == 1);
  ZPD_CHECK(src.find("logical_zpd_reports_[report_handle]") !=
            std::string::npos);
  // Preserve v0.5.1 ClearStrictZpdPendingRetire guards alongside dying_handle/failed_handle.
  ZPD_CHECK(src.find("EraseZPDReport(dying_handle);") != std::string::npos);
  ZPD_CHECK(src.find("EraseZPDReport(failed_handle);") != std::string::npos);
}

}  // namespace

int main(int argc, char** argv) {
  TestInsertLookupAndBiggestDelta();
  TestSwapPopEraseAndHandleWraparound();
  if (argc >= 2 && argv[1] && argv[1][0] != '\0') {
    TestSourceContracts(fs::path(argv[1]));
  }
  std::printf("zpd_slot_index_test: PASS\n");
  return 0;
}
