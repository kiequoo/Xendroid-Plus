/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_UTIL_NETWORK_ADAPTER_MANAGER_ANDROID_H_
#define XENIA_KERNEL_UTIL_NETWORK_ADAPTER_MANAGER_ANDROID_H_

#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include "xenia/kernel/util/network_adapter_manager_interface.h"

namespace xe {
namespace kernel {

class NetworkAdapterManager : public NetworkAdapterManagerInterface {
 public:
  NetworkAdapterManager();

  void Initialize() override;

  void SelectBestInterface() override;

  void SetSelectedAdapterIdentifier(
      const std::string adapter_identifier) override;

  std::string GetSelectedAdapterIdentifier() const override;

  std::string GetSelectedAdapterDescription() const override;

  std::string GetSelectedAdapterLocalIPString() const override;

  std::unordered_map<std::string, std::string> GetAdaptersIdentifiers()
      const override;

  bool IsInterfaceSelected() const override;

  sockaddr_in GetSelectedAdapterLocalIP() const override;

  bool IsSelectedAdapterWANRouting() const override;

 private:
  void ResetSelectedAdapter() override;

  bool IsInterfaceWANRouting(const sockaddr_in interface_addr) override;

  bool SelectSavedNetworkAdapter() override;

  struct AdapterEntry {
    std::string identifier;
    std::string name;
    sockaddr_in addr = {};
    bool wan_routing = false;
  };

  void InitializeLocked();
  void DiscoverAdaptersLocked();
  bool SelectAdapterByIdentifierLocked(const std::string& identifier);
  void ResetSelectedAdapterLocked();
  bool SelectSavedNetworkAdapterLocked();
  std::string GetSelectedAdapterDescriptionLocked() const;

  mutable std::mutex adapter_mutex_;
  std::vector<AdapterEntry> adapters_;
  std::string selected_identifier_;
};

}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_UTIL_NETWORK_ADAPTER_MANAGER_ANDROID_H_
