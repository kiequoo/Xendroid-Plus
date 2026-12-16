#include "lsfg_dll.h"

#include <cassert>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <string>

namespace {

namespace fs = std::filesystem;

struct TempDir {
  fs::path path;
  TempDir() {
    path = fs::temp_directory_path() / "xendroid_lsfg_dll_status_test";
    std::error_code ec;
    fs::remove_all(path, ec);
    fs::create_directories(path, ec);
  }
  ~TempDir() {
    std::error_code ec;
    fs::remove_all(path, ec);
  }
};

}  // namespace

int main() {
  TempDir tmp;
  const fs::path cache = tmp.path / "out.cache";

  // 1. Missing path -> NotInstalled (ENOENT).
  const fs::path missing = tmp.path / "does_not_exist_Lossless.dll";
  assert(lsfg::validateDll(missing.string()) == lsfg::DllStatus::NotInstalled);
  assert(lsfg::buildCache(missing.string(), cache.string(), false) ==
         lsfg::DllStatus::NotInstalled);

  // 2. Existing 0-byte file -> UnreadableFile (not NotInstalled).
  const fs::path empty_file = tmp.path / "empty_Lossless.dll";
  {
    std::ofstream out(empty_file, std::ios::binary | std::ios::trunc);
    assert(out.good());
  }
  assert(lsfg::validateDll(empty_file.string()) ==
         lsfg::DllStatus::UnreadableFile);
  assert(lsfg::buildCache(empty_file.string(), cache.string(), false) ==
         lsfg::DllStatus::UnreadableFile);

  // 3. Directory passed as DLL path -> UnreadableFile (mmap/fstat fails).
  const fs::path dir_as_dll = tmp.path / "dir_as_dll";
  fs::create_directories(dir_as_dll);
  assert(lsfg::validateDll(dir_as_dll.string()) ==
         lsfg::DllStatus::UnreadableFile);
  assert(lsfg::buildCache(dir_as_dll.string(), cache.string(), false) ==
         lsfg::DllStatus::UnreadableFile);

  // 4. Non-PE payload -> NotPortableExecutable.
  const fs::path bogus_pe = tmp.path / "bogus_Lossless.dll";
  {
    std::ofstream out(bogus_pe, std::ios::binary | std::ios::trunc);
    out << "NOT_A_PE_FILE_1234567890";
    assert(out.good());
  }
  assert(lsfg::validateDll(bogus_pe.string()) ==
         lsfg::DllStatus::NotPortableExecutable);
  assert(lsfg::buildCache(bogus_pe.string(), cache.string(), false) ==
         lsfg::DllStatus::NotPortableExecutable);

  std::puts("lsfg_dll_status_test: PASS");
  return 0;
}
