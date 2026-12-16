#include "xenia/kernel/xam/xam_loader_util.h"

#include <cassert>
#include <cstdio>

namespace {

using xe::kernel::xam::DeriveRelaunchModuleFromHostPath;
using xe::kernel::xam::IsXexExtension;
using xe::kernel::xam::LaunchTitleAction;
using xe::kernel::xam::ReplacePathFilename;
using xe::kernel::xam::ResolveLaunchTitleTarget;
using xe::kernel::xam::StripGuestDrivePrefix;

void TestNullAndSmallIntSentinelsExitToDashboard() {
  for (uint32_t addr : {0x0u, 0x1u, 0x4u, 0xFFFFu}) {
    const auto res = ResolveLaunchTitleTarget(
        addr, "", "/storage/games/RDR.iso", "/storage/games/RDR.iso", true);
    assert(res.action == LaunchTitleAction::kExitToDashboard);
    assert(res.host_path.empty());
    assert(res.launch_module.empty());
  }
}

void TestDefaultAppOnIsoUsesHostOrLastLaunchPath() {
  const auto res1 = ResolveLaunchTitleTarget(
      0x82010000u, "", "/storage/games/Red Dead Redemption.iso", "", false);
  assert(res1.action == LaunchTitleAction::kRelaunchDefaultApp);
  assert(res1.host_path == "/storage/games/Red Dead Redemption.iso");
  assert(res1.launch_module.empty());

  // Empty current_host_path falls back to last_launch_path.
  const auto res2 = ResolveLaunchTitleTarget(
      0x82010000u, "", "", "/storage/games/Red Dead Redemption.iso", false);
  assert(res2.action == LaunchTitleAction::kRelaunchDefaultApp);
  assert(res2.host_path == "/storage/games/Red Dead Redemption.iso");
  assert(res2.launch_module.empty());
}

void TestDefaultAppOnXexHandlesDefaultSiblingAndFallback() {
  const auto with_default = ResolveLaunchTitleTarget(
      0x82010000u, "", "/storage/scda/SC4_Offline.XEX", "", true);
  assert(with_default.action == LaunchTitleAction::kRelaunchDefaultApp);
  assert(with_default.host_path == "/storage/scda/default.xex");
  assert(with_default.launch_module.empty());

  const auto without_default = ResolveLaunchTitleTarget(
      0x82010000u, "", "/storage/scda/SC4_Offline.xex", "", false);
  assert(without_default.action == LaunchTitleAction::kRelaunchDefaultApp);
  assert(without_default.host_path == "/storage/scda/SC4_Offline.xex");
  assert(without_default.launch_module.empty());
}

void TestExplicitModuleOnIsoAndXex() {
  const auto on_iso = ResolveLaunchTitleTarget(
      0x82020000u, "GAME:\\mp_sp.xex", "/storage/games/RDR.iso", "", false);
  assert(on_iso.action == LaunchTitleAction::kLaunchModule);
  assert(on_iso.host_path == "/storage/games/RDR.iso");
  assert(on_iso.launch_module == "mp_sp.xex");

  const auto on_xex = ResolveLaunchTitleTarget(
      0x82020000u, "d:\\SC4_Offline.xex", "/storage/scda/default.xex", "", true);
  assert(on_xex.action == LaunchTitleAction::kLaunchModule);
  assert(on_xex.host_path == "/storage/scda/SC4_Offline.xex");
  assert(on_xex.launch_module.empty());

  const auto subdir_on_xex = ResolveLaunchTitleTarget(
      0x82020000u, "game:\\sub\\mp.xex", "/storage/title/default.xex", "", true);
  assert(subdir_on_xex.action == LaunchTitleAction::kLaunchModule);
  assert(subdir_on_xex.host_path == "/storage/title/sub/mp.xex");
  assert(subdir_on_xex.launch_module.empty());
}

void TestDeriveRelaunchModuleFromHostPath() {
  assert(DeriveRelaunchModuleFromHostPath(
             "", "/storage/games/Red Dead Redemption.iso")
             .empty());
  assert(DeriveRelaunchModuleFromHostPath("", "/storage/games/Game.zar")
             .empty());
  assert(DeriveRelaunchModuleFromHostPath("", "/storage/games/container")
             .empty());
  assert(DeriveRelaunchModuleFromHostPath("", "/storage/scda/SC4_Offline.XEX") ==
         "SC4_Offline.XEX");
  assert(DeriveRelaunchModuleFromHostPath("mp.xex", "/storage/games/RDR.iso") ==
         "mp.xex");
}

void TestHelpers() {
  assert(IsXexExtension("default.xex"));
  assert(IsXexExtension("C:\\games\\DEFAULT.XEX"));
  assert(!IsXexExtension("/storage/games/RDR.iso"));
  assert(!IsXexExtension("xex"));
  assert(IsXexExtension(".xex"));
  assert(StripGuestDrivePrefix("GAME:\\foo.xex") == "foo.xex");
  assert(StripGuestDrivePrefix("D:/bar.xex") == "bar.xex");
  assert(StripGuestDrivePrefix("baz.xex") == "baz.xex");
  assert(ReplacePathFilename("C:\\dir\\a.xex", "sub/b.xex") ==
         "C:\\dir\\sub\\b.xex");
}

}  // namespace

int main() {
  TestNullAndSmallIntSentinelsExitToDashboard();
  TestDefaultAppOnIsoUsesHostOrLastLaunchPath();
  TestDefaultAppOnXexHandlesDefaultSiblingAndFallback();
  TestExplicitModuleOnIsoAndXex();
  TestDeriveRelaunchModuleFromHostPath();
  TestHelpers();
  std::printf("xam_loader_util_test: ok\n");
  return 0;
}
