// SPDX-License-Identifier: BSD-3-Clause
// Regression & source-contract tests for XSAV content/XFile restore guards:
//   1. Null-safe ContentManager::CloseOpenedFilesFromContent
//   2. Null-safe file->entry() / file->device() / root_file->entry() in
//      xboxkrnl_io_info.cc
//   3. KernelState::PrepareForRestore resetting is_xam_dialog_present_ and
//      closing XContentType::kSavedGame packages while preserving DLC & UPDATE
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <memory>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

namespace fs = std::filesystem;

#define XSAV_GUARD_CHECK(cond)                                              \
  do {                                                                      \
    if (!(cond)) {                                                          \
      std::fprintf(stderr, "xsav_content_xfile_guard_test (%s:%d): %s\n",   \
                   __FILE__, __LINE__, #cond);                              \
      std::abort();                                                         \
    }                                                                       \
  } while (false)

std::string NormalizeNewlines(std::string s) {
  s.erase(std::remove(s.begin(), s.end(), '\r'), s.end());
  return s;
}

std::string ReadText(const fs::path& p) {
  std::ifstream in(p, std::ios::binary);
  XSAV_GUARD_CHECK(in.good());
  std::ostringstream ss;
  ss << in.rdbuf();
  return NormalizeNewlines(ss.str());
}

std::string ExtractFunctionBody(const std::string& src,
                                const std::string& anchor) {
  const size_t pos = src.find(anchor);
  XSAV_GUARD_CHECK(pos != std::string::npos);
  const size_t brace = src.find('{', pos);
  XSAV_GUARD_CHECK(brace != std::string::npos);
  int depth = 0;
  for (size_t i = brace; i < src.size(); ++i) {
    if (src[i] == '{') {
      ++depth;
    } else if (src[i] == '}') {
      --depth;
      if (depth == 0) {
        return src.substr(brace, i - brace + 1);
      }
    }
  }
  XSAV_GUARD_CHECK(false);
  return {};
}

// Behavioral model for ContentManager::CloseOpenedFilesFromContent and
// ClosePackagesByTypeForRestore / CloseSavedGamePackagesForRestore.
enum class FakeContentType : uint32_t {
  kSavedGame = 0x00000001,
  kMarketplaceContent = 0x00000002,
  kInstaller = 0x00000003,
};

struct FakeVfsEntry {
  std::string abs_path;
  const std::string& absolute_path() const { return abs_path; }
};

struct FakeXFile {
  FakeVfsEntry* entry_ptr = nullptr;
  std::string saved_path;
  bool released = false;

  const FakeVfsEntry* entry() const { return entry_ptr; }
  const std::string& path() const { return saved_path; }
  void ReleaseHandle() { released = true; }
};

struct FakePackage {
  std::string dev_path;
  FakeContentType type;
  const std::string& device_path() const { return dev_path; }
};

void CloseOpenedFilesModel(const FakePackage& pkg,
                           const std::vector<FakeXFile*>& files) {
  for (FakeXFile* file : files) {
    if (!file) {
      continue;
    }
    const FakeVfsEntry* entry = file->entry();
    const std::string file_path = entry ? entry->absolute_path() : file->path();
    if (file_path.empty()) {
      continue;
    }
    if (file_path.rfind(pkg.device_path(), 0) == 0) {
      file->ReleaseHandle();
    }
  }
}

void ClosePackagesByTypeModel(
    std::unordered_map<std::string, std::unique_ptr<FakePackage>>& open_pkgs,
    const std::vector<FakeXFile*>& files, FakeContentType type) {
  for (auto it = open_pkgs.begin(); it != open_pkgs.end();) {
    FakePackage* pkg = it->second.get();
    if (pkg && pkg->type == type) {
      CloseOpenedFilesModel(*pkg, files);
      it = open_pkgs.erase(it);
    } else {
      ++it;
    }
  }
}

void TestContentAndRestoreModel() {
  FakeVfsEntry save_entry{"\\Device\\Content\\1\\oblivion.ess"};
  FakeVfsEntry dlc_entry{"\\Device\\Content\\2\\shivering.bsa"};
  FakeVfsEntry upd_entry{"\\Device\\Content\\3\\default.xexp"};

  FakeXFile attached_save{&save_entry, "", false};
  FakeXFile detached_save{nullptr, "\\Device\\Content\\1\\autosave.ess", false};
  FakeXFile detached_empty{nullptr, "", false};
  FakeXFile attached_dlc{&dlc_entry, "", false};
  FakeXFile detached_dlc{nullptr, "\\Device\\Content\\2\\knights.bsa", false};
  FakeXFile attached_upd{&upd_entry, "", false};

  std::vector<FakeXFile*> files = {
      nullptr,        &attached_save, &detached_save, &detached_empty,
      &attached_dlc,  &detached_dlc,  &attached_upd,
  };

  std::unordered_map<std::string, std::unique_ptr<FakePackage>> open_pkgs;
  open_pkgs.emplace("save", std::make_unique<FakePackage>(FakePackage{
                                "\\Device\\Content\\1\\",
                                FakeContentType::kSavedGame}));
  open_pkgs.emplace("dlc01", std::make_unique<FakePackage>(FakePackage{
                                 "\\Device\\Content\\2\\",
                                 FakeContentType::kMarketplaceContent}));
  open_pkgs.emplace("UPDATE", std::make_unique<FakePackage>(FakePackage{
                                  "\\Device\\Content\\3\\",
                                  FakeContentType::kInstaller}));

  ClosePackagesByTypeModel(open_pkgs, files, FakeContentType::kSavedGame);

  // Only saved-game package is closed; DLC and UPDATE stay mounted.
  XSAV_GUARD_CHECK(open_pkgs.find("save") == open_pkgs.end());
  XSAV_GUARD_CHECK(open_pkgs.find("dlc01") != open_pkgs.end());
  XSAV_GUARD_CHECK(open_pkgs.find("UPDATE") != open_pkgs.end());

  // Both attached and detached save files are released; empty & DLC/UPDATE
  // handles remain untouched.
  XSAV_GUARD_CHECK(attached_save.released);
  XSAV_GUARD_CHECK(detached_save.released);
  XSAV_GUARD_CHECK(!detached_empty.released);
  XSAV_GUARD_CHECK(!attached_dlc.released);
  XSAV_GUARD_CHECK(!detached_dlc.released);
  XSAV_GUARD_CHECK(!attached_upd.released);
}

void TestSourceContracts(const fs::path& cpp_root) {
  const fs::path xenia = cpp_root / "xenia/src/xenia";

  // 1. ContentManager header & implementation contracts.
  const std::string cm_h =
      ReadText(xenia / "kernel/xam/content_manager.h");
  XSAV_GUARD_CHECK(cm_h.find("ClosePackagesByTypeForRestore") !=
                   std::string::npos);
  XSAV_GUARD_CHECK(cm_h.find("CloseSavedGamePackagesForRestore") !=
                   std::string::npos);

  const std::string cm_cc =
      ReadText(xenia / "kernel/xam/content_manager.cc");
  const std::string close_files_body = ExtractFunctionBody(
      cm_cc, "void ContentManager::CloseOpenedFilesFromContent(");
  XSAV_GUARD_CHECK(close_files_body.find("file->entry()->") ==
                   std::string::npos);
  XSAV_GUARD_CHECK(close_files_body.find("if (!file)") != std::string::npos);
  XSAV_GUARD_CHECK(close_files_body.find("entry ? entry->absolute_path() : file->path()") !=
                   std::string::npos);
  XSAV_GUARD_CHECK(close_files_body.find("file_path.empty()") !=
                   std::string::npos);

  const std::string close_type_body = ExtractFunctionBody(
      cm_cc, "void ContentManager::ClosePackagesByTypeForRestore(");
  XSAV_GUARD_CHECK(close_type_body.find("global_critical_region_.Acquire()") !=
                   std::string::npos);
  XSAV_GUARD_CHECK(close_type_body.find("open_packages_.erase(it)") !=
                   std::string::npos);
  XSAV_GUARD_CHECK(close_type_body.find("CloseOpenedFilesFromContent(*package)") !=
                   std::string::npos);

  const std::string close_save_body = ExtractFunctionBody(
      cm_cc, "void ContentManager::CloseSavedGamePackagesForRestore()");
  XSAV_GUARD_CHECK(close_save_body.find("XContentType::kSavedGame") !=
                   std::string::npos);

  // 2. KernelState::PrepareForRestore contracts.
  const std::string ks_cc = ReadText(xenia / "kernel/kernel_state.cc");
  const std::string prep_body =
      ExtractFunctionBody(ks_cc, "void KernelState::PrepareForRestore()");
  const size_t dialog_reset_pos =
      prep_body.find("is_xam_dialog_present_.store(false)");
  const size_t close_saves_pos =
      prep_body.find("CloseSavedGamePackagesForRestore()");
  const size_t obj_reset_pos = prep_body.find("object_table_.Reset()");
  XSAV_GUARD_CHECK(dialog_reset_pos != std::string::npos);
  XSAV_GUARD_CHECK(close_saves_pos != std::string::npos);
  XSAV_GUARD_CHECK(obj_reset_pos != std::string::npos);
  XSAV_GUARD_CHECK(close_saves_pos < obj_reset_pos);

  // 3. xboxkrnl_io_info.cc null-safe entry()/device() audit.
  const std::string io_cc =
      ReadText(xenia / "kernel/xboxkrnl/xboxkrnl_io_info.cc");
  XSAV_GUARD_CHECK(io_cc.find("entry()->") == std::string::npos);
  XSAV_GUARD_CHECK(io_cc.find("device()->") == std::string::npos);
  XSAV_GUARD_CHECK(io_cc.find("if (!root_entry)") != std::string::npos);
  XSAV_GUARD_CHECK(io_cc.find("X_STATUS_FILE_CLOSED") != std::string::npos);

  // 4. Deferred overlapped requests cleared on restore + SetThumbnail null-guards.
  const size_t deferred_clear_pos =
      prep_body.find("deferred_overlapped_requests_.clear()");
  XSAV_GUARD_CHECK(deferred_clear_pos != std::string::npos);
  const std::string xam_content_cc =
      ReadText(xenia / "kernel/xam/xam_content.cc");
  const std::string set_thumb_body = ExtractFunctionBody(
      xam_content_cc, "dword_result_t XamContentSetThumbnail_entry(");
  XSAV_GUARD_CHECK(set_thumb_body.find("!content_data_ptr") !=
                   std::string::npos);
  XSAV_GUARD_CHECK(set_thumb_body.find("buffer_size && !buffer_ptr") !=
                   std::string::npos);
}

}  // namespace

int main(int argc, char** argv) {
  XSAV_GUARD_CHECK(argc >= 2);
  TestContentAndRestoreModel();
  TestSourceContracts(fs::path(argv[1]));
  std::puts("xsav content xfile guard: passed");
  return 0;
}
