#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <memory>
#include <sstream>
#include <string>

#ifndef _WIN32
#include <arpa/inet.h>
#include <netinet/in.h>
#include <sys/socket.h>
#include <unistd.h>
#endif

#include "xenia/kernel/host_transport.h"
#include "xenia/kernel/socket_transport.h"
#include "xenia/kernel/xam/xstorage_pagination.h"
#include "xenia/kernel/xsocket.h"
#include "xenia/xbox.h"

#ifndef _WIN32
namespace xe {
namespace kernel {
namespace {
thread_local uint32_t g_test_wsa_last_error = 0;
}  // namespace

uint32_t XSocket::XWSAGetLastError() { return g_test_wsa_last_error; }
void XSocket::XWSASetLastError(uint32_t error) { g_test_wsa_last_error = error; }
}  // namespace kernel
}  // namespace xe
#endif

namespace {

std::string ReadTextFile(const std::filesystem::path& path) {
  std::ifstream in(path, std::ios::binary);
  assert(in.is_open());
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

void TestNativeSentinelSemantics() {
  // Guest 32-bit sentinel stays 0xFFFFFFFF; host native sentinel is 64-bit ~0ULL.
  assert(static_cast<uint64_t>(X_INVALID_SOCKET) == 0x00000000FFFFFFFFULL);
  assert(xe::kernel::kInvalidNativeSocket == 0xFFFFFFFFFFFFFFFFULL);
  assert(xe::kernel::kInvalidNativeSocket !=
         static_cast<uint64_t>(X_INVALID_SOCKET));

  // Sign-extended POSIX int(-1) matches kInvalidNativeSocket and NOT X_INVALID_SOCKET.
  const int posix_err = -1;
  const uint64_t sign_extended = static_cast<uint64_t>(posix_err);
  assert(!xe::kernel::IsValidNativeSocket(sign_extended));
  assert(sign_extended == xe::kernel::kInvalidNativeSocket);

  assert(xe::kernel::IsValidNativeSocket(0));
  assert(xe::kernel::IsValidNativeSocket(42));
}

void TestXStoragePagination() {
  using xe::kernel::xam::ComputeXStoragePageRange;

  // Empty / zero bounds return empty range.
  auto empty_total = ComputeXStoragePageRange(0, 0, 10, 10);
  assert(empty_total.count == 0);
  auto zero_max = ComputeXStoragePageRange(5, 0, 0, 10);
  assert(zero_max.count == 0);
  auto zero_avail = ComputeXStoragePageRange(5, 0, 10, 0);
  assert(zero_avail.count == 0);

  // StartingIndex == 0 capped by min(max_results, available_to_return_items).
  auto first_page = ComputeXStoragePageRange(5, 0, 2, 10);
  assert(first_page.start_index == 0);
  assert(first_page.count == 2);

  // StartingIndex > 0 slices from start_index without truncating tail.
  auto mid_page = ComputeXStoragePageRange(5, 2, 2, 10);
  assert(mid_page.start_index == 2);
  assert(mid_page.count == 2);

  auto tail_page = ComputeXStoragePageRange(5, 4, 3, 10);
  assert(tail_page.start_index == 4);
  assert(tail_page.count == 1);

  // StartingIndex >= available_to_return_items (still < total) must return items
  // into output buffer slots [0..count-1].
  auto past_avail = ComputeXStoragePageRange(10, 5, 3, 3);
  assert(past_avail.start_index == 5);
  assert(past_avail.count == 3);

  // StartingIndex >= total_items returns empty range.
  auto at_end = ComputeXStoragePageRange(5, 5, 3, 10);
  assert(at_end.count == 0);
  auto past_end = ComputeXStoragePageRange(5, 9, 3, 10);
  assert(past_end.count == 0);
}

void TestSourceContracts(const std::filesystem::path& repo_cpp_dir) {
  const auto xenia_kernel =
      repo_cpp_dir / "xenia" / "src" / "xenia" / "kernel";

  for (const char* rel : {"host_transport.h", "host_transport.cc",
                          "host_transport_posix.cc", "xsocket.h",
                          "xsocket.cc", "xam/xam_net.cc"}) {
    const std::string src = ReadTextFile(xenia_kernel / rel);
    assert(src.find("== X_INVALID_SOCKET") == std::string::npos);
    assert(src.find("!= X_INVALID_SOCKET") == std::string::npos);
    assert(src.find("= X_INVALID_SOCKET") == std::string::npos);
    assert(src.find(": X_INVALID_SOCKET") == std::string::npos);
  }

  // UPnP calls during NetDll_bind and DownloadPortMappings must be non-blocking async.
  const std::string xam_net = ReadTextFile(xenia_kernel / "xam" / "xam_net.cc");
  assert(xam_net.find(".EnsureUpnpMapping(") == std::string::npos);
  assert(xam_net.find(".EnsureUpnpMappingAsync(") != std::string::npos);

  const std::string xlive_api = ReadTextFile(xenia_kernel / "XLiveAPI.cpp");
  assert(xlive_api.find(".EnsureUpnpMapping(") == std::string::npos);
  assert(xlive_api.find(".EnsureUpnpMappingAsync(") != std::string::npos);

  // Upstream c5a98a3db: XNQOS::count set immediately before worker thread runs.
  const size_t qos_svc = xam_net.find("NetDll_XNetQosServiceLookup_entry");
  assert(qos_svc != std::string::npos);
  const size_t qos_svc_worker = xam_net.find("auto run =", qos_svc);
  assert(qos_svc_worker != std::string::npos);
  const std::string qos_svc_pre =
      xam_net.substr(qos_svc, qos_svc_worker - qos_svc);
  assert(qos_svc_pre.find("qos->count = 1;") != std::string::npos);

  const size_t qos_lookup = xam_net.find("NetDll_XNetQosLookup_entry");
  assert(qos_lookup != std::string::npos);
  const size_t qos_lookup_worker = xam_net.find("auto run =", qos_lookup);
  assert(qos_lookup_worker != std::string::npos);
  const std::string qos_lookup_pre =
      xam_net.substr(qos_lookup, qos_lookup_worker - qos_lookup);
  assert(qos_lookup_pre.find("qos->count = count;") != std::string::npos);

  // Upstream 83f55d511: XOnlineGetTaskProgress guest-endian writes & IO_PENDING check.
  const std::string xlivebase =
      ReadTextFile(xenia_kernel / "xam" / "apps" / "xlivebase_app.cc");
  const size_t prog_pos = xlivebase.find("XLiveBaseApp::XOnlineGetTaskProgress");
  assert(prog_pos != std::string::npos);
  const std::string prog_fn = xlivebase.substr(prog_pos, 1600);
  assert(prog_fn.find("X_ERROR_IO_PENDING") != std::string::npos);
  assert(prog_fn.find("xe::store_and_swap<uint32_t>") != std::string::npos);
  assert(prog_fn.find("xe::store_and_swap<uint64_t>") != std::string::npos);

  // XSTORAGE: VFS device mounted on startup in Emulator::MountStandardDrives,
  // and NatTraversalService reset before each title launch.
  const std::string emu =
      ReadTextFile(repo_cpp_dir / "xenia" / "src" / "xenia" / "emulator.cc");
  assert(emu.find("!fs->ResolvePath(\"\\\\XSTORAGE\")") != std::string::npos);
  assert(emu.find("RegisterSymbolicLink(\"XSTORAGE:\", \"\\\\XSTORAGE\\\\\")") !=
         std::string::npos);
  assert(emu.find("NatTraversalService::Instance().PrepareForLaunch()") !=
         std::string::npos);

  const std::string nat = ReadTextFile(
      xenia_kernel / "net" / "nat_traversal.cc");
  const size_t prep_pos = nat.find("NatTraversalService::PrepareForLaunch");
  assert(prep_pos != std::string::npos);
  assert(nat.find("shutting_down_.store(false)", prep_pos) != std::string::npos);

  assert(xlivebase.find("ComputeXStoragePageRange") != std::string::npos);

  // Android initial boot mounts XSTORAGE: in xendroid_emu.cpp as well.
  const std::string xendroid_emu =
      ReadTextFile(repo_cpp_dir / "xendroid_emu.cpp");
  assert(xendroid_emu.find("!fs->ResolvePath(\"\\\\XSTORAGE\")") !=
         std::string::npos);
  assert(xendroid_emu.find(
             "RegisterSymbolicLink(\"XSTORAGE:\", \"\\\\XSTORAGE\\\\\")") !=
         std::string::npos);
}

#ifndef _WIN32
void TestPosixAcceptOpenCloseSelectBehavior() {
  using xe::X_RESULT;
  using namespace xe::kernel;

  // 1. Unopened HostTransport: safe sentinel, Close succeeds, Select -> WSAENOTSOCK.
  {
    HostTransport unopened;
    assert(unopened.native_handle() == kInvalidNativeSocket);
    assert(!IsValidNativeSocket(unopened.native_handle()));
    assert(unopened.Close() == X_ERROR_SUCCESS);
    assert(unopened.native_handle() == kInvalidNativeSocket);

    XSocket::XWSASetLastError(0);
    assert(unopened.Select(false, 0) == X_SOCKET_ERROR);
    assert(XSocket::XWSAGetLastError() == X_WSA_ERROR::X_WSAENOTSOCK);

    TransportSelect sel(true, true, true);
    sel.AddRead(nullptr);
    sel.AddRead(&unopened);
    sel.AddWrite(&unopened);
    sel.AddWriteWake(&unopened);
    sel.AddExcept(&unopened);
    assert(!sel.IsReadable(nullptr));
    assert(!sel.IsReadable(&unopened));
    assert(!sel.IsWritable(&unopened));
    assert(!sel.IsExcepted(&unopened));
  }

  // 2. HostTransport::Open failure must return false & keep kInvalidNativeSocket.
  {
    HostTransport invalid_open;
    XSocket::XWSASetLastError(0);
    assert(!invalid_open.Open(-1, -1, -1));
    assert(invalid_open.native_handle() == kInvalidNativeSocket);
    assert(XSocket::XWSAGetLastError() != 0);
  }

  // 3. Non-blocking TCP Accept with 0 pending clients must return nullptr + WSAEWOULDBLOCK
  //    every single call (reproduces the UE3/GoW3 PartyBeacon spin condition).
  HostTransport listener;
  assert(listener.Open(AF_INET, SOCK_STREAM, IPPROTO_TCP));
  assert(IsValidNativeSocket(listener.native_handle()));
  const int reuse = 1;
  assert(listener.SetOption(SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse)) == 0);
  listener.SetNonBlocking(true);

  sockaddr_in bind_addr = {};
  bind_addr.sin_family = AF_INET;
  bind_addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  bind_addr.sin_port = 0;
  assert(listener.Bind(reinterpret_cast<const sockaddr*>(&bind_addr),
                       sizeof(bind_addr)) == 0);
  assert(listener.Listen(8) == 0);

  sockaddr_in bound_sin = {};
  socklen_t bound_len = sizeof(bound_sin);
  assert(listener.GetSockName(reinterpret_cast<sockaddr*>(&bound_sin),
                              &bound_len) == 0);
  const uint16_t port_net = bound_sin.sin_port;
  assert(port_net != 0);

  for (int i = 0; i < 100; ++i) {
    XSocket::XWSASetLastError(0);
    std::unique_ptr<SocketTransport> accepted = listener.Accept(nullptr, nullptr);
    assert(accepted == nullptr);
    assert(XSocket::XWSAGetLastError() == X_WSA_ERROR::X_WSAEWOULDBLOCK);
  }

  // 4. Connect a real loopback client -> Accept returns valid transport, then EAGAIN again.
  const int client_fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
  assert(client_fd >= 0);
  sockaddr_in connect_addr = {};
  connect_addr.sin_family = AF_INET;
  connect_addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
  connect_addr.sin_port = port_net;
  assert(connect(client_fd, reinterpret_cast<const sockaddr*>(&connect_addr),
                 sizeof(connect_addr)) == 0);

  std::unique_ptr<SocketTransport> accepted;
  for (int attempt = 0; attempt < 50 && !accepted; ++attempt) {
    sockaddr_in peer = {};
    socklen_t peer_len = sizeof(peer);
    accepted = listener.Accept(reinterpret_cast<sockaddr*>(&peer), &peer_len);
    if (!accepted) {
      assert(XSocket::XWSAGetLastError() == X_WSA_ERROR::X_WSAEWOULDBLOCK);
      usleep(1000);
    }
  }
  assert(accepted != nullptr);
  assert(IsValidNativeSocket(accepted->native_handle()));

  // 5. Real POSIX TransportSelect::Wait() readiness and loopback Recv.
  {
    const char payload[] = "ping";
    assert(send(client_fd, payload, 4, 0) == 4);

    TransportSelect sel(true, false, false);
    sel.AddRead(accepted.get());
    sel.AddRead(&listener);
    timeval tv = {};
    tv.tv_sec = 0;
    tv.tv_usec = 200000;
    const int ready = sel.Wait(0, &tv);
    assert(ready == 1);
    assert(sel.IsReadable(accepted.get()));
    assert(!sel.IsReadable(&listener));

    uint8_t buf[8] = {};
    const int nread = accepted->Recv(buf, static_cast<uint32_t>(sizeof(buf)));
    assert(nread == 4);
    assert(std::memcmp(buf, "ping", 4) == 0);
  }

  XSocket::XWSASetLastError(0);
  assert(listener.Accept(nullptr, nullptr) == nullptr);
  assert(XSocket::XWSAGetLastError() == X_WSA_ERROR::X_WSAEWOULDBLOCK);

  assert(accepted->Close() == 0);
  close(client_fd);
  assert(listener.Close() == 0);
}
#endif

}  // namespace

int main(int argc, char** argv) {
  assert(argc >= 2);
  TestNativeSentinelSemantics();
  TestXStoragePagination();
  TestSourceContracts(std::filesystem::path(argv[1]));
#ifndef _WIN32
  TestPosixAcceptOpenCloseSelectBehavior();
#endif
  std::puts("host_transport_accept_test: PASS");
  return 0;
}
