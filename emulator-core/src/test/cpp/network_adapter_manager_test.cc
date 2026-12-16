#include "xenia/kernel/util/network_adapter_manager_android.h"

#include <atomic>
#include <cassert>
#include <cstdio>
#include <map>
#include <set>
#include <string>
#include <thread>
#include <vector>

#include "xenia/base/cvar.h"

DECLARE_string(network_interface);
DEFINE_string(systemlink_address, "", "SystemLink Address", "Live");
DEFINE_string(systemlink_local_addrs, "", "SystemLink Local Addrs", "Live");

namespace xe {
namespace kernel {

std::string ip_to_string(sockaddr_in sockaddr) {
  char buf[INET_ADDRSTRLEN] = {};
  if (!inet_ntop(AF_INET, &sockaddr.sin_addr, buf, sizeof(buf))) {
    return "0.0.0.0";
  }
  return std::string(buf);
}

}  // namespace kernel
}  // namespace xe

namespace {

uint32_t ParseIpv4NetworkOrder(const char* ip_text) {
  in_addr addr = {};
  const int ok = inet_pton(AF_INET, ip_text, &addr);
  assert(ok == 1);
  return addr.s_addr;
}

void RegisterTestCvars() {
  static std::map<std::string, cvar::IConfigVar*> vars_map;
  static cvar::ConfigVar<std::string> sl_local_var(
      &cvars::systemlink_local_addrs);
  vars_map["systemlink_local_addrs"] = &sl_local_var;
  cvar::ConfigVars = &vars_map;
}

void TestDefaultAndSelection() {
  cvars::systemlink_local_addrs.clear();
  cvars::systemlink_address.clear();
  cvars::network_interface.clear();

  xe::kernel::NetworkAdapterManager concrete;
  xe::kernel::NetworkAdapterManagerInterface* iface = &concrete;

  assert(!iface->IsInterfaceSelected());
  assert(iface->GetSelectedAdapterLocalIP().sin_addr.s_addr == 0);
  assert(!iface->IsSelectedAdapterWANRouting());

  cvars::systemlink_local_addrs =
      "lo=127.0.0.1,wlan0=192.168.1.55,rmnet0=10.20.30.40";
  iface->Initialize();

  assert(iface->IsInterfaceSelected());
  assert(iface->GetSelectedAdapterIdentifier() == "wlan0");
  assert(iface->GetSelectedAdapterLocalIP().sin_addr.s_addr ==
         ParseIpv4NetworkOrder("192.168.1.55"));
  assert(iface->GetSelectedAdapterLocalIPString() == "192.168.1.55");
  assert(iface->IsSelectedAdapterWANRouting());

  iface->SetSelectedAdapterIdentifier("rmnet0");
  assert(iface->IsInterfaceSelected());
  assert(iface->GetSelectedAdapterIdentifier() == "rmnet0");
  assert(iface->GetSelectedAdapterLocalIP().sin_addr.s_addr ==
         ParseIpv4NetworkOrder("10.20.30.40"));
  assert(iface->IsSelectedAdapterWANRouting());

  iface->SetSelectedAdapterIdentifier("lo");
  assert(iface->IsInterfaceSelected());
  assert(iface->GetSelectedAdapterIdentifier() == "lo");
  assert(iface->GetSelectedAdapterLocalIP().sin_addr.s_addr ==
         ParseIpv4NetworkOrder("127.0.0.1"));
  assert(!iface->IsSelectedAdapterWANRouting());

  cvars::systemlink_local_addrs.clear();
  cvars::network_interface.clear();
  iface->SelectBestInterface();
  assert(iface->IsInterfaceSelected());
  const sockaddr_in fallback_ip = iface->GetSelectedAdapterLocalIP();
  assert(fallback_ip.sin_family == AF_INET);
  assert(fallback_ip.sin_addr.s_addr != 0);
#if defined(XE_PLATFORM_WIN32)
  assert(fallback_ip.sin_addr.s_addr == ParseIpv4NetworkOrder("127.0.0.1"));
  assert(!iface->IsSelectedAdapterWANRouting());
#else
  if (iface->GetSelectedAdapterIdentifier() == "lo") {
    assert(fallback_ip.sin_addr.s_addr == ParseIpv4NetworkOrder("127.0.0.1"));
    assert(!iface->IsSelectedAdapterWANRouting());
  } else {
    assert(iface->IsSelectedAdapterWANRouting());
  }
#endif
}

void TestConcurrentReadersAndWriters() {
  cvars::systemlink_local_addrs =
      "lo=127.0.0.1,wlan0=192.168.1.55,rmnet0=10.20.30.40";
  cvars::systemlink_address.clear();
  cvars::network_interface.clear();

  xe::kernel::NetworkAdapterManager concrete;
  xe::kernel::NetworkAdapterManagerInterface* iface = &concrete;
  iface->Initialize();

  const uint32_t kLo = ParseIpv4NetworkOrder("127.0.0.1");
  const uint32_t kWlan = ParseIpv4NetworkOrder("192.168.1.55");
  const uint32_t kRmnet = ParseIpv4NetworkOrder("10.20.30.40");

  std::set<std::string> valid_ids = {"", "lo", "wlan0", "rmnet0"};
  std::set<uint32_t> valid_ips = {0, kLo, kWlan, kRmnet};
  std::set<std::string> valid_ip_strs = {"0.0.0.0", "127.0.0.1", "192.168.1.55",
                                         "10.20.30.40"};
  for (const auto& kv : iface->GetAdaptersIdentifiers()) {
    iface->SetSelectedAdapterIdentifier(kv.first);
    valid_ids.insert(kv.first);
    valid_ips.insert(iface->GetSelectedAdapterLocalIP().sin_addr.s_addr);
    valid_ip_strs.insert(iface->GetSelectedAdapterLocalIPString());
  }
  iface->SelectBestInterface();

  std::atomic<bool> stop{false};
  std::vector<std::thread> threads;

  for (int w = 0; w < 4; ++w) {
    threads.emplace_back([&, w]() {
      for (int i = 0; i < 400; ++i) {
        const int mode = (i + w) % 4;
        if (mode == 0) {
          iface->Initialize();
        } else if (mode == 1) {
          iface->SelectBestInterface();
        } else if (mode == 2) {
          iface->SetSelectedAdapterIdentifier("rmnet0");
        } else {
          iface->SetSelectedAdapterIdentifier("wlan0");
        }
      }
    });
  }

  for (int r = 0; r < 4; ++r) {
    threads.emplace_back([&]() {
      while (!stop.load(std::memory_order_acquire)) {
        const sockaddr_in ip = iface->GetSelectedAdapterLocalIP();
        const uint32_t s = ip.sin_addr.s_addr;
        assert(valid_ips.count(s) == 1);
        if (s != 0) {
          assert(ip.sin_family == AF_INET);
        }
        (void)iface->IsSelectedAdapterWANRouting();
        (void)iface->IsInterfaceSelected();
        const std::string id = iface->GetSelectedAdapterIdentifier();
        assert(valid_ids.count(id) == 1);
        const std::string ip_str = iface->GetSelectedAdapterLocalIPString();
        assert(valid_ip_strs.count(ip_str) == 1);
        (void)iface->GetAdaptersIdentifiers();
      }
    });
  }

  for (size_t i = 0; i < 4; ++i) {
    threads[i].join();
  }
  stop.store(true, std::memory_order_release);
  for (size_t i = 4; i < threads.size(); ++i) {
    threads[i].join();
  }
}

}  // namespace

int main() {
  RegisterTestCvars();
  TestDefaultAndSelection();
  TestConcurrentReadersAndWriters();
  std::puts("network_adapter_manager_test: PASS");
  return 0;
}
