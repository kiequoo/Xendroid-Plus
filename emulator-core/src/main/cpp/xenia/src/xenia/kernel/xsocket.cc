/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/xsocket.h"

#include <algorithm>
#include <condition_variable>
#include <cstring>
#include <mutex>
#include <ranges>
#include <thread>

#include "xenia/base/byte_stream.h"
#include "xenia/base/clock.h"
#include "xenia/base/cvar.h"
#include "xenia/base/logging.h"
#include "xenia/base/platform.h"
#include "xenia/kernel/XLiveAPI.h"
#include "xenia/kernel/guest_scheduler.h"
#include "xenia/kernel/host_transport.h"
#include "xenia/kernel/kernel_state.h"
#include "xenia/kernel/net/nat_traversal.h"
#include "xenia/kernel/net/p2p_codec.h"
#include "xenia/kernel/systemlink.h"
#include "xenia/kernel/systemlink_relay_codec.h"
#include "xenia/kernel/util/net_utils.h"
#include "xenia/kernel/xam/xam_module.h"
#include "xenia/kernel/xboxkrnl/xboxkrnl_threading.h"
#include "xenia/kernel/xevent.h"
#include "xenia/kernel/xthread.h"

DECLARE_bool(upnp);
DECLARE_int32(network_mode);

using namespace std::chrono_literals;

namespace xe {
namespace kernel {

namespace {

std::mutex g_socket_io_mutex;
std::condition_variable g_socket_io_cv;
uint32_t g_active_socket_io_tasks = 0;

struct ScopedSocketIoTask {
  ScopedSocketIoTask() {
    std::lock_guard<std::mutex> lock(g_socket_io_mutex);
    ++g_active_socket_io_tasks;
  }
  ~ScopedSocketIoTask() {
    std::lock_guard<std::mutex> lock(g_socket_io_mutex);
    if (g_active_socket_io_tasks > 0) {
      --g_active_socket_io_tasks;
    }
    if (g_active_socket_io_tasks == 0) {
      g_socket_io_cv.notify_all();
    }
  }
};

uint64_t BroadcastHash(const uint8_t* data, size_t size) {
  uint64_t hash = 14695981039346656037ULL;
  for (size_t i = 0; i < size; i++) {
    hash ^= data[i];
    hash *= 1099511628211ULL;
  }
  return hash;
}

bool IsRfc1918OrLoopback(uint32_t ipv4_host) {
  return (ipv4_host >> 24) == 127 || (ipv4_host >> 24) == 10 ||
         ((ipv4_host >> 16) >= 0xAC10u && (ipv4_host >> 16) <= 0xAC1Fu) ||
         (ipv4_host >> 16) == 0xC0A8u;
}

}  // namespace

void DrainSocketIo() {
  std::unique_lock<std::mutex> lock(g_socket_io_mutex);
  g_socket_io_cv.wait_for(lock, 500ms,
                          [] { return g_active_socket_io_tasks == 0; });
}

const std::map<uint32_t, uint32_t> supported_socket_options = {
    {0x0004, SO_REUSEADDR},   {X_SO_BROADCAST, SO_BROADCAST},
    {X_SO_LINGER, SO_LINGER}, {0x1001, SO_SNDBUF},
    {0x1002, SO_RCVBUF},      {0x1005, SO_SNDTIMEO},
    {0x1006, SO_RCVTIMEO},    {~X_SO_LINGER, ~SO_LINGER},
    {~0x0004, ~SO_REUSEADDR}};

const std::map<uint32_t, uint32_t> supported_get_socket_options = {
    {0x0002, SO_ACCEPTCONN},
    {0x0004, SO_REUSEADDR},
    {X_SO_BROADCAST, SO_BROADCAST},
    {X_SO_LINGER, SO_LINGER},
    {0x1001, SO_SNDBUF},
    {0x1002, SO_RCVBUF},
    {0x1005, SO_SNDTIMEO},
    {0x1006, SO_RCVTIMEO},
    {0x1008, SO_TYPE},
    {~X_SO_LINGER, ~SO_LINGER},
    {~0x0004, ~SO_REUSEADDR}};

const std::map<uint32_t, uint32_t> supported_tcp_options = {
    {0x0001, TCP_NODELAY}};

const std::map<uint32_t, uint32_t> supported_levels = {
    {X_SOL_SOCKET, SOL_SOCKET}, {0x6, IPPROTO_TCP}};

const std::map<uint32_t, uint32_t> supported_controls = {
    {X_FIONBIO, FIONBIO}, {X_FIONREAD, FIONREAD}};

constexpr bool IsReservedDatagramPort(uint16_t port) {
  return port == 68 || port == 1256 || port == 1900 || port == 3074 ||
         (port >= 50000 && port <= 50100);
}

static bool IsAnyAddressDatagram(XSocket::Type type, const XSOCKADDR_IN* to) {
  return type == XSocket::X_SOCK_DGRAM && to && !to->address_ip.s_addr;
}

static void RouteLoopbackToBoundInterface(sockaddr* addr) {
  sockaddr_in* addr_in = reinterpret_cast<sockaddr_in*>(addr);
  const std::optional<in_addr> interface_addr = GetBoundInterfaceAddress();

  if (interface_addr && addr_in->sin_addr.s_addr == xe::byte_swap(LOOPBACK)) {
    addr_in->sin_addr = *interface_addr;
  }
}

constexpr std::chrono::microseconds kOverlappedPollInterval = 10ms;

XSocket::XSocket() : XObject(nullptr, kObjectType) {}

XSocket::XSocket(KernelState* kernel_state)
    : XObject(kernel_state, kObjectType),
      transport_(std::make_unique<HostTransport>()) {}

XSocket::XSocket(KernelState* kernel_state,
                 std::unique_ptr<SocketTransport> transport)
    : XObject(kernel_state, kObjectType), transport_(std::move(transport)) {}

XSocket::~XSocket() {
  if (!socket_closed_) {
    Close();
  }
  std::lock_guard<std::mutex> lock(incoming_packet_mutex_);
  while (!incoming_packets_.empty()) {
    delete[] incoming_packets_.front();
    incoming_packets_.pop();
  }
}

int XSocket::Initialize(AddressFamily af, Type type, Protocol proto) {
  af_ = af;
  type_ = type;
  proto_ = proto;
  vdp_ = false;

  if (!type) {
    if (proto == X_IPPROTO_UDP || proto == X_IPPROTO_VDP) {
      type_ = X_SOCK_DGRAM;
    } else if (proto == X_IPPROTO_TCP) {
      type_ = X_SOCK_STREAM;
    }
  }

  if (!proto) {
    if (type_ == X_SOCK_DGRAM) {
      proto_ = X_IPPROTO_UDP;
    } else if (type_ == X_SOCK_STREAM) {
      proto_ = X_IPPROTO_TCP;
    }
  } else if (proto == X_IPPROTO_VDP) {
    proto_ = X_IPPROTO_UDP;
    vdp_ = true;
  }

  if (!type && !proto) {
    type_ = X_SOCK_STREAM;
    proto_ = X_IPPROTO_TCP;
  }

  if (!transport_) {
    transport_ = std::make_unique<HostTransport>();
  }

  if (!transport_->Open(af ? af : X_AF_INET, type_, proto_)) {
    return X_SOCKET_ERROR;
  }

  return X_ERROR_SUCCESS;
}

int XSocket::Close() {
  if (socket_closed_) {
    return X_ERROR_SUCCESS;
  }

  CancelOverlappedIO(X_WSA_ERROR::X_WSAESHUTDOWN);

  if (type_ == X_SOCK_DGRAM) {
    if (IsValidNativeSocket(native_handle())) {
      systemlink::RelayUnregisterSocket(native_handle());
    }
    if (host_bound_port_ != 0) {
      systemlink::P2pUnregisterSocket(host_bound_port_);
    }
  }

  if (upnp_mapped_ && upnp_state_) {
    upnp_state_->cancelled.store(true);
    const uint16_t ext_port = upnp_state_->port.exchange(0);
    if (ext_port != 0) {
      net::NatTraversalService::Instance().RemoveUpnpMappingAsync(
          ext_port, GetUPnPProtocol());
    }
    upnp_mapped_ = false;
    upnp_state_.reset();
  }

  int ret = transport_ ? transport_->Close() : 0;

  if (ret == X_ERROR_SUCCESS) {
    socket_closed_ = true;
  } else {
    XELOGE("Socket close failed: {}", XWSAGetLastError());
  }

  return ret;
}

int XSocket::RunCooperatively(RetryMode mode,
                              const std::function<int()>& attempt) {
  XThread* self =
      GuestScheduler::enabled() ? XThread::GetCurrentFiberThread() : nullptr;
  if (!self || guest_non_blocking_ || !transport_) {
    return attempt();
  }

  uint32_t timeout_ms = 0;
  if (mode == RetryMode::kReceive) {
    timeout_ms = recv_timeout_ms_;
  } else if (mode == RetryMode::kSend) {
    timeout_ms = send_timeout_ms_;
  }
  const uint64_t deadline_ms =
      timeout_ms ? Clock::QueryHostUptimeMillis() + timeout_ms : 0;

  if (cooperative_io_depth_.fetch_add(1) == 0) {
    transport_->SetNonBlocking(true);
  }
  auto* scheduler = self->kernel_state()->guest_scheduler();
  int ret = X_SOCKET_ERROR;
  for (bool retried = false;; retried = true) {
    ret = attempt();
    if (ret >= 0) {
      break;
    }
    const uint32_t err = XWSAGetLastError();
    bool retry = err == X_WSA_ERROR::X_WSAEWOULDBLOCK ||
                 err == X_WSA_ERROR::X_WSAEINPROGRESS;
    if (mode == RetryMode::kConnect) {
      if (err == X_WSA_ERROR::X_WSAEISCONN && retried) {
        XWSASetLastError(X_WSA_ERROR::X_WSA_NO_ERROR);
        ret = X_ERROR_SUCCESS;
        break;
      }
      retry = retry || err == X_WSA_ERROR::X_WSAEALREADY;
    }
    if (!retry) {
      break;
    }
    if (deadline_ms && Clock::QueryHostUptimeMillis() >= deadline_ms) {
      XWSASetLastError(X_WSA_ERROR::X_WSAETIMEDOUT);
      ret = X_SOCKET_ERROR;
      break;
    }
    scheduler->BlockCurrentThread();
  }
  if (cooperative_io_depth_.fetch_sub(1) == 1) {
    transport_->SetNonBlocking(false);
  }
  return ret;
}

int XSocket::GetOption(uint32_t level, uint32_t optname, void* optval_ptr,
                       uint32_t* optlen) {
  if (!supported_levels.contains(level)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  const auto& supported_options = level == X_SOL_SOCKET
                                      ? supported_get_socket_options
                                      : supported_tcp_options;

  if (!supported_options.contains(optname)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAENOPROTOOPT);
    return X_SOCKET_ERROR;
  }

  if (level == X_SOL_SOCKET &&
      (optname == X_SO_LINGER || optname == ~X_SO_LINGER) &&
      type_ == X_SOCK_DGRAM) {
    XWSASetLastError(X_WSA_ERROR::X_WSAENOPROTOOPT);
    return X_SOCKET_ERROR;
  }

  if (level == X_SOL_SOCKET && optname == X_SO_LINGER &&
      *optlen >= sizeof(X_LINGER)) {
    linger native_linger = {};
    socklen_t native_linger_len = sizeof(native_linger);

    if (transport_->GetOption(SOL_SOCKET, SO_LINGER, &native_linger,
                              &native_linger_len) < 0) {
      return X_SOCKET_ERROR;
    }

    X_LINGER* x_linger = static_cast<X_LINGER*>(optval_ptr);
    x_linger->l_onoff = static_cast<uint16_t>(native_linger.l_onoff);
    x_linger->l_linger = static_cast<uint16_t>(native_linger.l_linger);
    *optlen = sizeof(X_LINGER);

    return X_ERROR_SUCCESS;
  }

  if (*optlen && *optlen < sizeof(uint32_t)) {
    uint32_t value = 0;
    socklen_t value_len = sizeof(value);

    if (transport_->GetOption(supported_levels.at(level),
                              supported_options.at(optname), &value,
                              &value_len) < 0) {
      return X_SOCKET_ERROR;
    }

    std::memset(optval_ptr, 0, *optlen);
    *static_cast<uint8_t*>(optval_ptr) = static_cast<uint8_t>(value);
    *optlen = 1;

    return X_ERROR_SUCCESS;
  }

  int ret = transport_->GetOption(supported_levels.at(level),
                                  supported_options.at(optname), optval_ptr,
                                  reinterpret_cast<socklen_t*>(optlen));

  if (ret < 0) {
    return X_SOCKET_ERROR;
  }

  switch (*optlen) {
    case 1:
      xe::copy_and_swap<uint8_t>(reinterpret_cast<uint8_t*>(optval_ptr),
                                 reinterpret_cast<uint8_t*>(optval_ptr), 1);
      break;
    case 4:
      xe::copy_and_swap<uint32_t>(reinterpret_cast<uint32_t*>(optval_ptr),
                                  reinterpret_cast<uint32_t*>(optval_ptr), 1);
      break;
    case 8:
      xe::copy_and_swap<uint64_t>(reinterpret_cast<uint64_t*>(optval_ptr),
                                  reinterpret_cast<uint64_t*>(optval_ptr), 1);
      break;
    default:
      XELOGE("XSocket::GetOption - Unhandled optlen: {}", *optlen);
      break;
  }

  return X_ERROR_SUCCESS;
}

int XSocket::SetOption(uint32_t level, uint32_t optname, void* optval_ptr,
                       uint32_t optlen) {
  if (level == X_SOL_SOCKET &&
      (optname == SO_MARKINSECURE || optname == SO_PRIVATE ||
       optname == SO_GRANTINSECURE)) {
    secure_ = false;
    return X_ERROR_SUCCESS;
  }

  if (!supported_levels.contains(level)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  const int native_level = supported_levels.at(level);

  const auto& supported_options =
      level == X_SOL_SOCKET ? supported_socket_options : supported_tcp_options;

  if (!supported_options.contains(optname)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAENOPROTOOPT);
    return X_SOCKET_ERROR;
  }

  if (level == X_SOL_SOCKET &&
      (optname == X_SO_LINGER || optname == ~X_SO_LINGER) &&
      type_ == X_SOCK_DGRAM) {
    XWSASetLastError(X_WSA_ERROR::X_WSAENOPROTOOPT);
    return X_SOCKET_ERROR;
  }

  const int native_optname = supported_options.at(optname);

  int ret = 0;

  if (level == X_SOL_SOCKET && optname == X_SO_LINGER &&
      optlen >= sizeof(X_LINGER)) {
    const X_LINGER* x_linger = static_cast<const X_LINGER*>(optval_ptr);

    linger native_linger = {};
    native_linger.l_onoff = x_linger->l_onoff;
    native_linger.l_linger = x_linger->l_linger;

    ret = transport_->SetOption(SOL_SOCKET, SO_LINGER, &native_linger,
                                sizeof(native_linger));
  } else if (optlen && optlen < sizeof(uint32_t)) {
    const uint32_t value = *static_cast<uint8_t*>(optval_ptr);

    ret = transport_->SetOption(native_level, native_optname, &value,
                                sizeof(value));
  } else {
    void* proper_ptr =
        GetOptValueWithProperEndianness(optval_ptr, optname, optlen);

    if (level == X_SOL_SOCKET && optlen >= sizeof(uint32_t)) {
      uint32_t val = 0;
      std::memcpy(&val, proper_ptr, sizeof(val));
      if (optname == 0x1005) {
        send_timeout_ms_ = val;
      } else if (optname == 0x1006) {
        recv_timeout_ms_ = val;
      }
    }

    ret =
        transport_->SetOption(native_level, native_optname, proper_ptr, optlen);

    if (optval_ptr != proper_ptr) {
      free(proper_ptr);
    }
  }

  if (ret < 0) {
    XELOGE("XSocket::SetOption: failed with error {:08X}", XWSAGetLastError());
    return X_SOCKET_ERROR;
  }

  if (level == X_SOL_SOCKET && optname == X_SO_BROADCAST) {
    broadcast_socket_ = true;
  }

  return X_ERROR_SUCCESS;
}

int XSocket::IOControl(uint32_t cmd, uint32_t* arg_ptr) {
  if (!supported_controls.contains(cmd)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAENOPROTOOPT);
    return X_SOCKET_ERROR;
  }

  if (transport_->IOControl(supported_controls.at(cmd), arg_ptr) < 0) {
    return X_SOCKET_ERROR;
  }

  if (cmd == X_FIONBIO && arg_ptr) {
    guest_non_blocking_ = xe::load_and_swap<uint32_t>(arg_ptr) != 0;
  }

  return X_ERROR_SUCCESS;
}

int XSocket::Connect(const XSOCKADDR_IN* name, int name_len) {
  if (listening_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  if (!name || !name->address_ip.s_addr) {
    XWSASetLastError(!name ? X_WSA_ERROR::X_WSAEFAULT
                          : X_WSA_ERROR::X_WSAEADDRNOTAVAIL);
    return X_SOCKET_ERROR;
  }

  XSOCKADDR_IN sa_in = *name;
  const uint32_t dst_ip_host = ntohl(sa_in.address_ip.s_addr);
  const uint16_t dst_guest_port = sa_in.address_port.get();

  if (systemlink::IsConsole(dst_ip_host)) {
    sa_in.address_port = systemlink::HostPort(dst_guest_port);
  } else if (auto offset = net::NatTraversalService::Instance().PortOffset();
             offset != 0 &&
             XLiveAPI::GetCurrentNetworkMode() == NETWORK_MODE::XBOXLIVE) {
    sa_in.address_port =
        net::NatTraversalService::Instance().TranslateGuestPort(dst_guest_port);
  }

  if (type_ == X_SOCK_DGRAM && !IsRfc1918OrLoopback(dst_ip_host) &&
      XLiveAPI::GetCurrentNetworkMode() == NETWORK_MODE::XBOXLIVE) {
    MaybeSendHolePunch(dst_ip_host, sa_in.address_port.get());
  }

  sockaddr addr = sa_in.to_host();
  int ret = RunCooperatively(RetryMode::kConnect,
                             [&] { return transport_->Connect(&addr); });

  BindImplicitly();

  if (ret < 0) {
    const uint32_t connect_error = XWSAGetLastError();

    if (connect_error != X_WSA_ERROR::X_WSAEWOULDBLOCK) {
      connect_error_ = connect_error;
    }

    return X_SOCKET_ERROR;
  }

  return X_ERROR_SUCCESS;
}

int XSocket::Bind(const XSOCKADDR_IN* name, int name_len) {
  if (!name) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEFAULT);
    return X_SOCKET_ERROR;
  }
  const uint16_t original_port = name->address_port.get();
  if (type_ == X_SOCK_DGRAM && IsReservedDatagramPort(original_port)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEADDRINUSE);
    return X_SOCKET_ERROR;
  }

  const uint16_t shifted_port = systemlink::HostPort(original_port);
  const uint16_t host_port =
      (shifted_port != original_port)
          ? shifted_port
          : net::NatTraversalService::Instance().TranslateGuestPort(
                original_port);
  port_shifted_ = (host_port != original_port);
  if (port_shifted_) {
    XELOGW("XSocket::Bind: remapping guest port {} -> host port {}",
           original_port, host_port);
  }

  // Reject duplicate active binds on the same host port & socket type.
  if (host_port != 0 && kernel_state()) {
    auto sockets =
        kernel_state()->object_table()->GetObjectsByType<XSocket>(kObjectType);
    for (auto& s : sockets) {
      if (s.get() != this && s->bound_ && s->host_bound_port_ == host_port &&
          s->type_ == type_) {
        XWSASetLastError(X_WSA_ERROR::X_WSAEADDRINUSE);
        return X_SOCKET_ERROR;
      }
    }
  }

  XSOCKADDR_IN sa_in = *name;
  sa_in.address_port = host_port;

  const uint32_t requested_ip_host = ntohl(name->address_ip.s_addr);
  const uint32_t rewritten_ip_host =
      systemlink::RewriteBindAddress(requested_ip_host);
  sa_in.address_ip.s_addr = htonl(rewritten_ip_host);

  sockaddr addr = sa_in.to_host();
  if (rewritten_ip_host == 0 && !systemlink::P2pActive() &&
      !systemlink::RelayActive()) {
    if (const std::optional<in_addr> interface_addr =
            GetBoundInterfaceAddress()) {
      reinterpret_cast<sockaddr_in*>(&addr)->sin_addr = *interface_addr;
    }
  }

  if (transport_->Bind(&addr, name_len) < 0) {
    return X_SOCKET_ERROR;
  }

  host_bound_port_ = transport_->GetBoundPort();
  if (!host_bound_port_) {
    host_bound_port_ = host_port;
  }
  bound_port_ = original_port ? original_port
                              : systemlink::GuestPort(host_bound_port_);
  bound_ = true;

  if (type_ == X_SOCK_DGRAM && host_bound_port_ != 0) {
    systemlink::P2pRegisterSocket(host_bound_port_);
    if (systemlink::RelayActive() && IsValidNativeSocket(native_handle())) {
      systemlink::RelayRegisterSocket(native_handle(), host_bound_port_);
    }
  }

  if ((cvars::upnp || systemlink::UpnpEnabled()) && host_bound_port_ != 0) {
    const uint16_t bind_port = host_bound_port_;
    const std::string proto = GetUPnPProtocol();
    upnp_mapped_ = true;
    auto state = std::make_shared<AsyncUpnpState>();
    upnp_state_ = state;
    net::NatTraversalService::Instance().EnsureUpnpMappingAsync(
        bind_port, "", "", proto, [bind_port, proto, state](bool ok, uint16_t mapped_port) {
          if (!ok) {
            return;
          }
          const uint16_t effective_ext = mapped_port ? mapped_port : bind_port;
          state->port.store(effective_ext);
          if (state->cancelled.load()) {
            const uint16_t claim = state->port.exchange(0);
            if (claim != 0) {
              net::NatTraversalService::Instance().RemoveUpnpMapping(claim,
                                                                     proto);
            }
          }
        });
  }

  return X_ERROR_SUCCESS;
}

void XSocket::BindImplicitly() {
  if (!bound_) {
    host_bound_port_ = transport_->GetBoundPort();
    bound_port_ = systemlink::GuestPort(host_bound_port_);
    bound_ = true;
    if (type_ == X_SOCK_DGRAM && host_bound_port_ != 0) {
      systemlink::P2pRegisterSocket(host_bound_port_);
      if (systemlink::RelayActive() && IsValidNativeSocket(native_handle())) {
        systemlink::RelayRegisterSocket(native_handle(), host_bound_port_);
      }
    }
  }
}

int XSocket::Listen(int backlog) {
  if (connect_error_) {
    XWSASetLastError(connect_error_);
    return X_SOCKET_ERROR;
  }

  if (!bound_ || type_ == X_SOCK_DGRAM) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  if (transport_->Listen(backlog) < 0) {
    return X_SOCKET_ERROR;
  }

  listening_ = true;

  return X_ERROR_SUCCESS;
}

object_ref<XSocket> XSocket::Accept(XSOCKADDR_IN* name, int* name_len) {
  sockaddr sa = {};
  socklen_t addrlen = 0;
  const bool is_name_and_name_len_available = name && name_len;

  if (is_name_and_name_len_available) {
    addrlen = xe::byte_swap(*name_len);
  }

  std::unique_ptr<SocketTransport> accepted;
  const int wait_ret = RunCooperatively(RetryMode::kAccept, [&] {
    accepted = transport_->Accept(name ? &sa : nullptr,
                                  name_len ? &addrlen : nullptr);
    return accepted ? 0 : X_SOCKET_ERROR;
  });
  if (wait_ret < 0 || !accepted) {
    return nullptr;
  }

  if (is_name_and_name_len_available) {
    name->to_guest(&sa);
    const uint32_t peer_ip = ntohl(name->address_ip.s_addr);
    if (systemlink::IsConsole(peer_ip)) {
      name->address_port = systemlink::GuestPort(name->address_port.get());
    }
    *name_len = xe::byte_swap(addrlen);
  }

  auto socket =
      object_ref<XSocket>(new XSocket(kernel_state_, std::move(accepted)));
  socket->af_ = af_;
  socket->type_ = type_;
  socket->proto_ = proto_;
  socket->vdp_ = vdp_;

  socket->host_bound_port_ = socket->transport_->GetBoundPort();
  socket->bound_port_ = systemlink::GuestPort(socket->host_bound_port_);
  socket->bound_ = true;

  if (event_select_handle_) {
    socket->WSAEventSelect(event_select_handle_, event_select_native_handle_,
                           event_select_flags_);
  }

  return socket;
}

int XSocket::Shutdown(int how) {
  if (how < 0 || how > 2) {
    how = 2;
  }

  const int ret = transport_->Shutdown(how);

  if (!ret && how != 1) {
    shutdown_receive_ = true;
  }

  if (!ret && how != 0) {
    shutdown_send_ = true;
  }

  return ret;
}

int XSocket::Recv(uint8_t* buf, uint32_t buf_len, uint32_t flags) {
  if (type_ == X_SOCK_STREAM && shutdown_receive_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAESHUTDOWN);
    return X_SOCKET_ERROR;
  }

  return RunCooperatively(RetryMode::kReceive,
                          [&] { return transport_->Recv(buf, buf_len); });
}

bool XSocket::ProcessReceivedDatagram(uint8_t* buf, uint32_t buf_len,
                                      int* bytes_io, sockaddr* from_sa,
                                      bool* out_drop) {
  *out_drop = false;
  if (*bytes_io < 0 || type_ != X_SOCK_DGRAM || !from_sa) {
    return false;
  }

  const auto* sin = reinterpret_cast<const sockaddr_in*>(from_sa);
  uint32_t sender_ip = ntohl(sin->sin_addr.s_addr);
  uint16_t sender_port = ntohs(sin->sin_port);
  const size_t recv_len = static_cast<size_t>(*bytes_io);

  // Unwrap direct P2P ICE (XDP2 / XDL2) loopback injector packets.
  if (systemlink::P2pActive()) {
    uint32_t unwrapped_ip = 0;
    uint16_t unwrapped_guest_port = 0;
    const uint8_t* unwrapped_payload = nullptr;
    size_t unwrapped_len = 0;
    if (systemlink::UnwrapP2pLoopbackPacket(
            sender_ip, sender_port, buf, recv_len, &unwrapped_ip,
            &unwrapped_guest_port, &unwrapped_payload, &unwrapped_len)) {
      const size_t copy_len = std::min<size_t>(unwrapped_len, buf_len);
      if (copy_len > 0 && unwrapped_payload != buf) {
        std::memmove(buf, unwrapped_payload, copy_len);
      }
      *bytes_io = static_cast<int>(copy_len);
      auto* mut_sin = reinterpret_cast<sockaddr_in*>(from_sa);
      mut_sin->sin_family = AF_INET;
      mut_sin->sin_addr.s_addr = htonl(unwrapped_ip);
      mut_sin->sin_port = htons(unwrapped_guest_port);
      systemlink::Heard(unwrapped_ip);
      if (systemlink::Enabled()) {
        systemlink::Trace(false, unwrapped_ip, unwrapped_guest_port, bound_port_,
                          buf, copy_len);
      }
      return true;
    }
  }

  // Unwrap XDR1 relay packets.
  if (systemlink::RelayActive() &&
      systemlink::relay::HasMagic(buf, recv_len)) {
    if (recv_len >= 5 && buf[4] == systemlink::relay::kMsgJoinAck) {
      *out_drop = true;
      return true;
    }
    systemlink::relay::DataPacket pkt;
    if (!systemlink::relay::DecodeData(buf, recv_len, &pkt)) {
      *out_drop = true;
      return true;
    }
    const size_t copy_len = std::min<size_t>(pkt.payload_len, buf_len);
    if (copy_len > 0) {
      std::memmove(buf, pkt.payload, copy_len);
    }
    *bytes_io = static_cast<int>(copy_len);
    const uint16_t guest_port =
        systemlink::IsConsole(pkt.src_ipv4)
            ? systemlink::GuestPort(pkt.src_port)
            : pkt.src_port;
    auto* mut_sin = reinterpret_cast<sockaddr_in*>(from_sa);
    mut_sin->sin_family = AF_INET;
    mut_sin->sin_addr.s_addr = htonl(pkt.src_ipv4);
    mut_sin->sin_port = htons(guest_port);
    systemlink::Heard(pkt.src_ipv4);
    if (systemlink::Enabled()) {
      systemlink::Trace(false, pkt.src_ipv4, pkt.src_port, bound_port_, buf,
                        copy_len);
    }
    return true;
  }

  // Drop non-blocking UDP hole-punch keepalives ("XDPN") before guest reads.
  if (recv_len == 4 && buf[0] == 'X' && buf[1] == 'D' && buf[2] == 'P' &&
      buf[3] == 'N') {
    *out_drop = true;
    return true;
  }

  if (IsOwnBroadcast(sender_ip, sender_port, buf, recv_len)) {
    *out_drop = true;
    return true;
  }

  systemlink::Heard(sender_ip);
  if (systemlink::Enabled()) {
    systemlink::Trace(false, sender_ip, sender_port, host_bound_port_, buf,
                      recv_len);
  }

  if (systemlink::IsConsole(sender_ip)) {
    reinterpret_cast<sockaddr_in*>(from_sa)->sin_port =
        htons(systemlink::GuestPort(sender_port));
  }
  return false;
}

int XSocket::RecvFrom(uint8_t* buf, uint32_t buf_len, uint32_t flags,
                      XSOCKADDR_IN* from, socklen_t* from_len) {
  if (type_ == X_SOCK_DGRAM && !bound_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  if (type_ == X_SOCK_STREAM && shutdown_receive_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAESHUTDOWN);
    return X_SOCKET_ERROR;
  }

  sockaddr sa = {};
  if (from) {
    sa = from->to_host();
  }

  int ret = X_SOCKET_ERROR;
  for (;;) {
    socklen_t sa_len = from_len ? *from_len : sizeof(sockaddr_in);
    ret = RunCooperatively(RetryMode::kReceive, [&] {
      return transport_->RecvFrom(buf, buf_len, &sa, &sa_len);
    });
    if (ret < 0) {
      break;
    }
    if (from_len) {
      *from_len = sa_len;
    }
    bool drop = false;
    ProcessReceivedDatagram(buf, buf_len, &ret, &sa, &drop);
    if (!drop) {
      break;
    }
  }

  if (proto_ == X_IPPROTO_TCP && ret >= 0) {
    socklen_t peer_addr_len = sizeof(sockaddr);
    transport_->GetPeerName(&sa, &peer_addr_len);
  }

  if (from && ret >= 0) {
    from->to_guest(&sa);
  }

  return ret;
}

void XSocket::MaybeSendHolePunch(uint32_t dst_ipv4_host,
                                 uint16_t dst_host_port) {
  if (!IsValidNativeSocket(native_handle())) {
    return;
  }
  const uint64_t key =
      (static_cast<uint64_t>(dst_ipv4_host) << 16) | dst_host_port;
  {
    std::lock_guard<std::mutex> lock(punched_peers_mutex_);
    if (!punched_peers_.insert(key).second) {
      return;
    }
  }
  net::NatTraversalService::Instance().SendHolePunchBurst(
      dst_ipv4_host, dst_host_port, static_cast<intptr_t>(native_handle()), 2,
      0);
}

bool XSocket::TrySendRoutedUdp(const uint8_t* buf, uint32_t buf_len,
                               const XSOCKADDR_IN& to, int* out_bytes_or_err,
                               sockaddr* out_addr, bool* out_is_broadcast) {
  const uint32_t dst_ip_host = ntohl(to.address_ip.s_addr);
  const uint16_t dst_guest_port = to.address_port.get();

  uint16_t dst_host_port = dst_guest_port;
  if (systemlink::IsConsole(dst_ip_host)) {
    dst_host_port = systemlink::HostPort(dst_guest_port);
  } else if (XLiveAPI::GetCurrentNetworkMode() == NETWORK_MODE::XBOXLIVE) {
    dst_host_port = net::NatTraversalService::Instance().TranslateGuestPort(
        dst_guest_port);
  }

  const bool broadcast =
      systemlink::Enabled() && systemlink::IsBroadcast(dst_ip_host);
  *out_is_broadcast = broadcast;

  if (type_ == X_SOCK_DGRAM && systemlink::P2pShouldWrap(dst_ip_host)) {
    if (buf_len > systemlink::p2p::kMaxPayload) {
      XWSASetLastError(X_WSA_ERROR::X_WSAEMSGSIZE);
      *out_bytes_or_err = X_SOCKET_ERROR;
      return true;
    }
    uint16_t src_guest_port = bound_port_;
    if (src_guest_port == 0) {
      src_guest_port = systemlink::GuestPort(transport_->GetBoundPort());
    }
    const bool p2p_sent = systemlink::P2pSendTo(
        dst_ip_host, src_guest_port, dst_guest_port, buf, buf_len);
    if (broadcast) {
      // Do not fall through to raw 10.251.0.255 (ENETUNREACH on Android);
      // UDP broadcast succeeds locally even while waiting for peers to join.
      if (p2p_sent) {
        systemlink::Trace(true, dst_ip_host, dst_host_port, host_bound_port(),
                          buf, buf_len);
      }
      *out_bytes_or_err = static_cast<int>(buf_len);
      return true;
    }
    if (p2p_sent) {
      systemlink::Trace(true, dst_ip_host, dst_host_port, host_bound_port(),
                        buf, buf_len);
      *out_bytes_or_err = static_cast<int>(buf_len);
    } else {
      XWSASetLastError(X_WSA_ERROR::X_WSAEHOSTUNREACH);
      *out_bytes_or_err = X_SOCKET_ERROR;
    }
    return true;
  }

  if (type_ == X_SOCK_DGRAM && systemlink::RelayShouldWrap(dst_ip_host)) {
    uint16_t src_port = host_bound_port_;
    if (src_port == 0) {
      src_port = transport_->GetBoundPort();
    }
    const std::vector<uint8_t> wrapped = systemlink::relay::EncodeData(
        systemlink::RelayRoom(), dst_ip_host, src_port, dst_host_port, buf,
        buf_len);
    if (wrapped.empty()) {
      XWSASetLastError(X_WSA_ERROR::X_WSAEMSGSIZE);
      *out_bytes_or_err = X_SOCKET_ERROR;
      return true;
    }
    sockaddr_in relay_sin = {};
    relay_sin.sin_family = AF_INET;
    relay_sin.sin_addr.s_addr = htonl(systemlink::RelayServerAddress());
    relay_sin.sin_port = htons(systemlink::RelayServerPort());
    const int ret = RunCooperatively(RetryMode::kSend, [&] {
      return transport_->SendTo(wrapped.data(),
                                static_cast<uint32_t>(wrapped.size()),
                                reinterpret_cast<const sockaddr*>(&relay_sin),
                                sizeof(relay_sin));
    });
    if (ret >= 0) {
      systemlink::Trace(true, dst_ip_host, dst_host_port, host_bound_port_, buf,
                        buf_len);
      *out_bytes_or_err = static_cast<int>(buf_len);
    } else {
      *out_bytes_or_err = X_SOCKET_ERROR;
    }
    return true;
  }

  if (type_ == X_SOCK_DGRAM && !broadcast &&
      !IsRfc1918OrLoopback(dst_ip_host) &&
      XLiveAPI::GetCurrentNetworkMode() == NETWORK_MODE::XBOXLIVE) {
    MaybeSendHolePunch(dst_ip_host, dst_host_port);
  }

  XSOCKADDR_IN target = to;
  target.address_port = dst_host_port;
  if (broadcast) {
    target.address_ip.s_addr = htonl(systemlink::BroadcastAddress());
    NoteBroadcast(buf, buf_len);
  }
  *out_addr = target.to_host();
  RouteLoopbackToBoundInterface(out_addr);
  return false;
}

void XSocket::SendBroadcastFanOut(const uint8_t* buf, uint32_t buf_len,
                                  uint16_t dst_host_port) {
  for (uint32_t peer : systemlink::BroadcastPeers()) {
    sockaddr_in peer_sin = {};
    peer_sin.sin_family = AF_INET;
    peer_sin.sin_addr.s_addr = htonl(peer);
    peer_sin.sin_port = htons(dst_host_port);
    transport_->SendTo(buf, buf_len,
                       reinterpret_cast<const sockaddr*>(&peer_sin),
                       sizeof(peer_sin));
  }
}

int XSocket::WSASelectWrite(bool wait, X_WSA_ERROR* error) {
  int activity = 0;

  if (wait) {
    XELOGNETD("{} Blocking...", __func__);
  }

  do {
    activity = transport_->Select(
        true, wait ? static_cast<long>(kOverlappedPollInterval.count()) : 0);

    if (cancel_overlapped_ || cancel_send_) {
      if (error) {
        *error = X_WSA_ERROR::X_WSAECANCELLED;
      }

      activity = X_SOCKET_ERROR;
    }
  } while (activity == 0 && wait);

  return activity;
}

int XSocket::PollWSASendTo(bool wait, WSASendToData send_async_data,
                           uint32_t* num_bytes_sent) {
  ScopedSocketIoTask io_task_guard;
  std::unique_lock<std::mutex> lock;

  X_WSA_ERROR poll_write_error = X_WSA_ERROR::X_WSA_NO_ERROR;

  const int data_available = send_async_data.overlapped
                                 ? WSASelectWrite(wait, &poll_write_error)
                                 : true;

  if (wait) {
    lock = std::unique_lock<std::mutex>(send_socket_mutex_);
  }

  if (data_available == X_SOCKET_ERROR) {
    uint32_t error = (poll_write_error != X_WSA_ERROR::X_WSA_NO_ERROR)
                         ? poll_write_error
                         : XWSAGetLastError();

    XELOGE("WSASelectWrite failed with error {}", error);

    if (send_async_data.overlapped &&
        poll_write_error != X_WSA_ERROR::X_WSAECANCELLED) {
      send_async_data.overlapped->internal = X_HRESULT_FROM_WIN32(error);
    }

    return X_SOCKET_ERROR;
  }

  if (data_available == X_ERROR_SUCCESS) {
    if (send_async_data.overlapped) {
      send_async_data.overlapped->internal = X_STATUS_PENDING;
    }

    return X_SOCKET_ERROR;
  }

  std::vector<HostBuffer> buffers(send_async_data.num_buffers);
  std::vector<uint8_t> flat_payload;

  for (uint32_t i = 0; i < send_async_data.num_buffers; i++) {
    buffers[i].len = send_async_data.buffers[i].len;
    buffers[i].data = kernel_state()->memory()->TranslateVirtual<char*>(
        send_async_data.buffers[i].buf_ptr);
    if (type_ == X_SOCK_DGRAM && send_async_data.to) {
      const size_t prev = flat_payload.size();
      flat_payload.resize(prev + buffers[i].len);
      if (buffers[i].len > 0) {
        std::memcpy(flat_payload.data() + prev, buffers[i].data,
                    buffers[i].len);
      }
    }
  }

  sockaddr saddr = {};
  sockaddr* saddr_ptr = nullptr;
  int saddr_len = 0;
  bool routed_handled = false;
  int routed_ret = 0;
  bool is_broadcast = false;

  if (send_async_data.to) {
    if (type_ == X_SOCK_DGRAM) {
      routed_handled = TrySendRoutedUdp(
          flat_payload.data(), static_cast<uint32_t>(flat_payload.size()),
          *send_async_data.to, &routed_ret, &saddr, &is_broadcast);
    } else {
      XSOCKADDR_IN target = *send_async_data.to;
      const uint32_t dst_ip = ntohl(target.address_ip.s_addr);
      if (systemlink::IsConsole(dst_ip)) {
        target.address_port = systemlink::HostPort(target.address_port.get());
      }
      saddr = target.to_host();
      RouteLoopbackToBoundInterface(&saddr);
    }
    saddr_ptr = &saddr;
    saddr_len = sizeof(sockaddr_in);
  }

  uint32_t bytes_sent = 0;
  int result = X_ERROR_SUCCESS;
  if (routed_handled) {
    if (routed_ret < 0) {
      result = X_SOCKET_ERROR;
    } else {
      bytes_sent = static_cast<uint32_t>(routed_ret);
    }
  } else {
    result =
        transport_->SendBuffers(buffers, saddr_ptr, saddr_len, &bytes_sent);
    if (result == X_ERROR_SUCCESS && is_broadcast && !flat_payload.empty()) {
      SendBroadcastFanOut(
          flat_payload.data(), static_cast<uint32_t>(flat_payload.size()),
          ntohs(reinterpret_cast<const sockaddr_in*>(&saddr)->sin_port));
    }
  }

  BindImplicitly();

  const bool pending = XWSAGetLastError() == X_WSA_ERROR::X_WSA_IO_PENDING ||
                       XWSAGetLastError() == X_WSA_ERROR::X_WSAEWOULDBLOCK;

  if (result == X_SOCKET_ERROR && !pending) {
    XELOGI("WSASendTo failed with error {}", XWSAGetLastError());
  }

  if (send_async_data.overlapped && result == X_SOCKET_ERROR) {
    if (pending) {
      send_async_data.overlapped->internal = X_STATUS_PENDING;
    } else {
      send_async_data.overlapped->internal =
          X_HRESULT_FROM_WIN32(XWSAGetLastError());
    }
  }

  if (result == X_ERROR_SUCCESS) {
    if (send_async_data.overlapped) {
      send_async_data.overlapped->internal_high = bytes_sent;
    }

    if (num_bytes_sent) {
      *num_bytes_sent = bytes_sent;
    }
  }

  if (send_async_data.overlapped) {
    send_async_data.overlapped->offset = 0;
  }

  if (send_async_data.overlapped && result == X_ERROR_SUCCESS) {
    send_async_data.overlapped->internal = X_WSA_ERROR::X_WSA_NO_ERROR;
  }

  if (send_async_data.overlapped &&
      (result == X_ERROR_SUCCESS || (wait && !pending))) {
    xboxkrnl::xeNtSetEvent(send_async_data.overlapped->event_handle, nullptr);
  }

  return result;
}

int XSocket::WSASendTo(XWSABUF* buffers, uint32_t num_buffers,
                       xe::be<uint32_t>* num_bytes_sent_ptr, uint32_t flags,
                       XSOCKADDR_IN* to_ptr, uint32_t to_len,
                       XWSAOVERLAPPED* overlapped_ptr) {
  std::lock_guard socket_lock(send_socket_mutex_);

  if (!buffers || !num_buffers || !num_bytes_sent_ptr || flags ||
      (to_ptr && to_ptr->address_family != X_AF_INET)) {
    XWSASetLastError(X_WSA_ERROR::X_WSA_INVALID_PARAMETER);
    return X_SOCKET_ERROR;
  }

  if (IsAnyAddressDatagram(type_, to_ptr) ||
      (type_ == X_SOCK_DGRAM && to_ptr && !to_ptr->address_port)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEADDRNOTAVAIL);
    return X_SOCKET_ERROR;
  }

  WSASendToData send_async_data = {};

  send_async_data.buffers = std::make_shared<XWSABUF[]>(num_buffers);
  std::memcpy(send_async_data.buffers.get(), buffers,
              num_buffers * sizeof(XWSABUF));

  send_async_data.num_buffers = num_buffers;
  send_async_data.to = to_ptr;
  send_async_data.overlapped = overlapped_ptr;

  uint32_t num_bytes_sent = 0;

  const uint32_t previous_internal =
      overlapped_ptr ? overlapped_ptr->internal.get() : 0;

  const int result = PollWSASendTo(false, send_async_data, &num_bytes_sent);

  if (!overlapped_ptr) {
    if (result == X_ERROR_SUCCESS && num_bytes_sent_ptr) {
      *num_bytes_sent_ptr = num_bytes_sent;
    }

    return result;
  }

  if (result == X_ERROR_SUCCESS) {
    XELOGNETD("{} completed immediately", __func__);

    if (num_bytes_sent_ptr) {
      *num_bytes_sent_ptr = num_bytes_sent;
    }

    return result;
  }

  const uint32_t wsa_error =
      X_WIN32_FROM_HRESULT(send_async_data.overlapped->internal.get());

  if (wsa_error == X_STATUS_PENDING) {
    xboxkrnl::xeNtClearEvent(overlapped_ptr->event_handle);

    send_polling_tasks_[send_async_data.overlapped] =
        std::async(std::launch::async, &XSocket::PollWSASendTo, this, true,
                   send_async_data, nullptr);

    XWSASetLastError(X_WSA_ERROR::X_WSA_IO_PENDING);
  } else {
    overlapped_ptr->internal = previous_internal;
    XWSASetLastError(wsa_error);
    XELOGI("{}:: failed with error code {}", __func__, wsa_error);
  }

  return result;
}

int XSocket::WSASelectRead(bool wait, X_WSA_ERROR* error) {
  int activity = 0;

  if (wait) {
    XELOGNETD("{} Blocking...", __func__);
  }

  do {
    activity = transport_->Select(
        false, wait ? static_cast<long>(kOverlappedPollInterval.count()) : 0);

    if (cancel_overlapped_ || cancel_receive_) {
      if (error) {
        *error = X_WSA_ERROR::X_WSAECANCELLED;
      }

      activity = X_SOCKET_ERROR;
    }
  } while (activity == 0 && wait);

  return activity;
}

int XSocket::PollWSARecvFrom(bool wait, WSARecvFromData receive_async_data) {
  ScopedSocketIoTask io_task_guard;
  std::unique_lock<std::mutex> lock;

  X_WSA_ERROR poll_read_error = X_WSA_ERROR::X_WSA_NO_ERROR;

  const int data_available = receive_async_data.overlapped
                                 ? WSASelectRead(wait, &poll_read_error)
                                 : true;

  if (wait) {
    lock = std::unique_lock<std::mutex>(receive_socket_mutex_);
  }

  if (data_available == X_SOCKET_ERROR) {
    uint32_t error = (poll_read_error != X_WSA_ERROR::X_WSA_NO_ERROR)
                         ? poll_read_error
                         : XWSAGetLastError();

    XELOGE("WSASelectRead failed with error {}", error);

    if (receive_async_data.overlapped) {
      receive_async_data.overlapped->internal = X_HRESULT_FROM_WIN32(error);
    }

    return X_SOCKET_ERROR;
  }

  if (data_available == X_ERROR_SUCCESS) {
    if (receive_async_data.overlapped) {
      receive_async_data.overlapped->internal = X_STATUS_PENDING;
    }

    return X_SOCKET_ERROR;
  }

  HostBuffer recv_buffer = {};
  recv_buffer.data = kernel_state()->memory()->TranslateVirtual<char*>(
      receive_async_data.buffers->buf_ptr);
  recv_buffer.len = receive_async_data.buffers->len;

  sockaddr saddr = {};
  if (receive_async_data.from) {
    saddr = receive_async_data.from->to_host();
  }

  uint32_t bytes_received = 0;
  uint32_t flags = 0;

  const bool has_from = receive_async_data.from && receive_async_data.from_len;
  int from_len = has_from ? receive_async_data.from_len->get() : 0;

  int result = X_SOCKET_ERROR;
  for (;;) {
    int cur_from_len = has_from ? from_len : sizeof(sockaddr_in);
    flags = 0;
    result = transport_->ReceiveBuffer(
        recv_buffer, &saddr, &cur_from_len, &bytes_received, &flags);
    if (result != X_ERROR_SUCCESS) {
      break;
    }
    if (has_from) {
      from_len = cur_from_len;
    }
    int tmp_bytes = static_cast<int>(bytes_received);
    bool drop = false;
    ProcessReceivedDatagram(reinterpret_cast<uint8_t*>(recv_buffer.data),
                            recv_buffer.len, &tmp_bytes, &saddr, &drop);
    if (!drop) {
      bytes_received = static_cast<uint32_t>(std::max(0, tmp_bytes));
      break;
    }
  }

  const bool pending = XWSAGetLastError() == X_WSA_ERROR::X_WSA_IO_PENDING ||
                       XWSAGetLastError() == X_WSA_ERROR::X_WSAEWOULDBLOCK;

  if (result == X_SOCKET_ERROR && !pending) {
    XELOGI("WSARecvFrom failed with error {}", XWSAGetLastError());
  }

  const bool truncated = result == X_SOCKET_ERROR && type_ == X_SOCK_DGRAM &&
                         XWSAGetLastError() == X_WSA_ERROR::X_WSAEMSGSIZE;

  if (truncated) {
    flags |= X_MSG_PARTIAL;
  }

  if (receive_async_data.overlapped && result == X_SOCKET_ERROR) {
    if (pending) {
      receive_async_data.overlapped->internal = X_STATUS_PENDING;
    } else {
      receive_async_data.overlapped->internal =
          X_HRESULT_FROM_WIN32(XWSAGetLastError());
    }

    if (truncated) {
      receive_async_data.overlapped->internal_high =
          receive_async_data.buffers->len;
    }
  }

  if (result == X_ERROR_SUCCESS) {
    if (receive_async_data.from) {
      if (proto_ == X_IPPROTO_TCP) {
        socklen_t peer_addr_len = sizeof(sockaddr);
        transport_->GetPeerName(&saddr, &peer_addr_len);
      }

      receive_async_data.from->to_guest(&saddr);
    }

    if (receive_async_data.from_len && receive_async_data.from) {
      *receive_async_data.from_len = from_len;
    }

    if (!wait && receive_async_data.num_bytes_recv) {
      *receive_async_data.num_bytes_recv = bytes_received;
    }

    if (receive_async_data.overlapped) {
      receive_async_data.overlapped->internal_high = bytes_received;
    }
  }

  if (!wait && receive_async_data.flags) {
    *receive_async_data.flags = flags;
  }

  if (receive_async_data.overlapped) {
    receive_async_data.overlapped->offset = flags;
  }

  if (receive_async_data.overlapped && result == X_ERROR_SUCCESS) {
    receive_async_data.overlapped->internal = X_WSA_ERROR::X_WSA_NO_ERROR;
  }

  if (receive_async_data.overlapped &&
      (result == X_ERROR_SUCCESS || (wait && !pending))) {
    xboxkrnl::xeNtSetEvent(receive_async_data.overlapped->event_handle,
                           nullptr);
  }

  return result;
}

int XSocket::WSARecvFrom(XWSABUF* buffers, uint32_t num_buffers,
                         xe::be<uint32_t>* num_bytes_recv_ptr,
                         xe::be<uint32_t>* flags_ptr, XSOCKADDR_IN* from_ptr,
                         xe::be<uint32_t>* fromlen_ptr,
                         XWSAOVERLAPPED* overlapped_ptr) {
  std::lock_guard socket_lock(receive_socket_mutex_);

  if (!buffers || !num_buffers || !flags_ptr || (from_ptr && !fromlen_ptr)) {
    XWSASetLastError(X_WSA_ERROR::X_WSA_INVALID_PARAMETER);
    return X_SOCKET_ERROR;
  }

  if (!bound_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  if (type_ == X_SOCK_STREAM) {
    sockaddr_storage peer = {};
    socklen_t peer_len = sizeof(peer);

    if (listening_ || transport_->GetPeerName(
                          reinterpret_cast<sockaddr*>(&peer), &peer_len) != 0) {
      XWSASetLastError(X_WSA_ERROR::X_WSAENOTCONN);
      return X_SOCKET_ERROR;
    }
  }

  if (overlapped_ptr && ReceivePending()) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEWOULDBLOCK);
    return X_SOCKET_ERROR;
  }

  WSARecvFromData receive_async_data = {};

  receive_async_data.buffers = std::make_shared<XWSABUF>();
  std::memcpy(receive_async_data.buffers.get(), buffers, sizeof(XWSABUF));

  receive_async_data.num_buffers = num_buffers;
  receive_async_data.flags = flags_ptr;
  receive_async_data.num_bytes_recv = num_bytes_recv_ptr;
  receive_async_data.from = from_ptr;
  receive_async_data.from_len = fromlen_ptr;
  receive_async_data.overlapped = overlapped_ptr;

  const uint32_t previous_internal =
      overlapped_ptr ? overlapped_ptr->internal.get() : 0;

  int result = PollWSARecvFrom(false, receive_async_data);

  if (!overlapped_ptr) {
    return result;
  }

  if (result == X_ERROR_SUCCESS) {
    XELOGNETD("{} completed immediately", __func__);
    return result;
  }

  const uint32_t wsa_error =
      X_WIN32_FROM_HRESULT(receive_async_data.overlapped->internal.get());

  if (wsa_error == X_STATUS_PENDING) {
    xboxkrnl::xeNtClearEvent(overlapped_ptr->event_handle);

    receive_overlapped_ = overlapped_ptr;
    receive_task_ = std::async(std::launch::async, &XSocket::PollWSARecvFrom,
                               this, true, receive_async_data);

    XWSASetLastError(X_WSA_ERROR::X_WSA_IO_PENDING);
  } else {
    if (wsa_error != X_WSA_ERROR::X_WSAEMSGSIZE) {
      overlapped_ptr->internal = previous_internal;
    }

    XWSASetLastError(wsa_error);
    XELOGI("{}:: failed with error code {}", __func__, wsa_error);
  }

  return result;
}

bool XSocket::WSAGetOverlappedResult(XWSAOVERLAPPED* overlapped_ptr,
                                     xe::be<uint32_t>* bytes_transferred,
                                     bool wait, xe::be<uint32_t>* flags_ptr) {
  if (!overlapped_ptr || !bytes_transferred || !flags_ptr) {
    XWSASetLastError(X_WSA_ERROR::X_WSA_INVALID_PARAMETER);
    return false;
  }

  std::unique_lock<std::mutex> task_mutex;

  bool sending_io = false;
  bool receiving_io = false;

  {
    std::lock_guard lock(send_socket_mutex_);
    sending_io = send_polling_tasks_.contains(overlapped_ptr);
  }

  {
    std::lock_guard lock(receive_socket_mutex_);
    receiving_io =
        receive_overlapped_ == overlapped_ptr && receive_task_.valid();
  }

  if (sending_io) {
    task_mutex = std::unique_lock(send_socket_mutex_);
  } else if (receiving_io) {
    task_mutex = std::unique_lock(receive_socket_mutex_);
  }

  const bool pending_io = sending_io || receiving_io;

  if (!pending_io) {
    XELOGNETD("Overlap not in operation!");

    const uint32_t internal = overlapped_ptr->internal;

    if (internal == X_STATUS_PENDING) {
      XWSASetLastError(X_WSA_ERROR::X_WSA_IO_INCOMPLETE);
      return false;
    }

    if (X_HRESULT_FACILITY(internal) == X_FACILITY_WIN32 && XFAILED(internal)) {
      XWSASetLastError(X_WIN32_FROM_HRESULT(internal));
      return false;
    }

    *bytes_transferred = overlapped_ptr->internal_high;
    *flags_ptr = overlapped_ptr->offset;

    return true;
  }

  uint32_t internal_result =
      X_WIN32_FROM_HRESULT(overlapped_ptr->internal.get());

  if (wait) {
    auto event = kernel_state()->object_table()->LookupObject<XEvent>(
        overlapped_ptr->event_handle);

    bool pending = internal_result == X_STATUS_PENDING;

    if (pending && !event) {
      std::atomic<bool>& cancel = sending_io ? cancel_send_ : cancel_receive_;

      std::future<int32_t> task;
      if (sending_io) {
        auto it = send_polling_tasks_.find(overlapped_ptr);
        if (it != send_polling_tasks_.end()) {
          task = std::move(it->second);
          send_polling_tasks_.erase(it);
        }
      } else {
        task = std::move(receive_task_);
        receive_overlapped_ = nullptr;
      }

      task_mutex.unlock();

      cancel = true;
      if (task.valid()) {
        task.wait();
      }
      cancel = false;

      overlapped_ptr->internal =
          X_HRESULT_FROM_WIN32(X_WSA_ERROR::X_WSAECANCELLED);

      XWSASetLastError(X_WSA_ERROR::X_WSAECANCELLED);
      return false;
    }

    if (pending) {
      task_mutex.unlock();
      event->Wait(3, 1, 0, nullptr);
    }

    if (pending) {
      task_mutex.lock();
      internal_result = X_WIN32_FROM_HRESULT(overlapped_ptr->internal.get());
    }
  }

  bool result = false;

  switch (internal_result) {
    case X_WSA_ERROR::X_WSA_NO_ERROR: {
      *bytes_transferred = overlapped_ptr->internal_high;
      *flags_ptr = overlapped_ptr->offset;

      if (sending_io) {
        send_polling_tasks_.erase(overlapped_ptr);
      } else if (receiving_io) {
        receive_overlapped_ = nullptr;
        receive_task_ = {};
      }

      result = true;
    } break;
    case X_WSA_ERROR::X_WSAECANCELLED: {
      XELOGD("{}:: Operation Cancelled!", __func__);
      XWSASetLastError(internal_result);
      result = false;
    } break;
    case X_STATUS_PENDING:
    case X_WSA_ERROR::X_WSAEWOULDBLOCK: {
      XWSASetLastError(X_WSA_ERROR::X_WSA_IO_INCOMPLETE);
      result = false;
    } break;
    default: {
      XWSASetLastError(internal_result);
      XELOGI("{}:: failed with error code {}", __func__,
             overlapped_ptr->internal.get());
      result = false;
    } break;
  }

  return result;
}

int XSocket::WSACancelOverlappedIO() {
  return CancelOverlappedIO(X_WSA_ERROR::X_WSAECANCELLED);
}

int XSocket::CancelOverlappedIO(uint32_t send_error) {
  cancel_overlapped_ = true;

  auto set_cancelled_state = [](XWSAOVERLAPPED* overlapped_ptr,
                                uint32_t error) {
    overlapped_ptr->internal = X_HRESULT_FROM_WIN32(error);
    xboxkrnl::xeNtSetEvent(overlapped_ptr->event_handle, nullptr);
  };

  std::future<int32_t> receive_task;
  {
    std::lock_guard receive_lock(receive_socket_mutex_);
    if (ReceivePending()) {
      set_cancelled_state(receive_overlapped_, X_WSA_ERROR::X_WSAECANCELLED);
    }
    receive_task = std::move(receive_task_);
    receive_overlapped_ = nullptr;
  }

  if (receive_task.valid()) {
    receive_task.wait();
  }

  std::map<XWSAOVERLAPPED*, std::future<int32_t>> send_tasks;
  {
    std::lock_guard send_lock(send_socket_mutex_);
    for (auto& [overlapped_ptr, task] : send_polling_tasks_) {
      if (task.valid() && task.wait_for(0s) != std::future_status::ready) {
        set_cancelled_state(overlapped_ptr, send_error);
      }
    }
    send_tasks = std::move(send_polling_tasks_);
    send_polling_tasks_.clear();
  }

  for (auto& [overlapped_ptr, task] : send_tasks) {
    if (task.valid()) {
      task.wait();
    }
  }

  cancel_overlapped_ = false;
  XWSASetLastError(X_WSA_ERROR::X_WSA_NO_ERROR);
  return 0;
}

int XSocket::Send(const uint8_t* buf, uint32_t buf_len, uint32_t flags) {
  return RunCooperatively(RetryMode::kSend,
                          [&] { return transport_->Send(buf, buf_len); });
}

int XSocket::SendTo(uint8_t* buf, uint32_t buf_len, uint32_t flags,
                    XSOCKADDR_IN* to, uint32_t to_len) {
  if (IsAnyAddressDatagram(type_, to) ||
      (type_ == X_SOCK_DGRAM && to && !to->address_port)) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEADDRNOTAVAIL);
    return X_SOCKET_ERROR;
  }

  sockaddr addr = {};
  sockaddr* addr_ptr = nullptr;
  bool is_broadcast = false;

  if (to) {
    if (type_ == X_SOCK_DGRAM) {
      int routed_ret = 0;
      if (TrySendRoutedUdp(buf, buf_len, *to, &routed_ret, &addr,
                           &is_broadcast)) {
        BindImplicitly();
        return routed_ret;
      }
    } else {
      XSOCKADDR_IN target = *to;
      const uint32_t dst_ip = ntohl(target.address_ip.s_addr);
      if (systemlink::IsConsole(dst_ip)) {
        target.address_port = systemlink::HostPort(target.address_port.get());
      }
      addr = target.to_host();
      RouteLoopbackToBoundInterface(&addr);
    }
    addr_ptr = &addr;
  }

  int ret = RunCooperatively(RetryMode::kSend, [&] {
    return transport_->SendTo(buf, buf_len, addr_ptr,
                              to ? sizeof(sockaddr_in) : 0);
  });

  if (ret >= 0 && is_broadcast && addr_ptr) {
    SendBroadcastFanOut(
        buf, buf_len,
        ntohs(reinterpret_cast<const sockaddr_in*>(addr_ptr)->sin_port));
  }

  if (ret >= 0 && systemlink::Enabled() && to) {
    const uint32_t dst_ip = ntohl(to->address_ip.s_addr);
    const uint16_t dst_port =
        ntohs(reinterpret_cast<const sockaddr_in*>(&addr)->sin_port);
    systemlink::Trace(true, dst_ip, dst_port, host_bound_port_, buf, ret);
  }

  BindImplicitly();
  return ret;
}

int XSocket::WSAEventSelect(uint32_t event_handle, uint64_t native_event_handle,
                            uint32_t flags) {
  const int ret = transport_->EventSelect(
      native_event_handle, flags,
      [event_handle] { xboxkrnl::xeNtSetEvent(event_handle, nullptr); });

  if (ret == X_ERROR_SUCCESS) {
    event_select_handle_ = flags ? event_handle : 0;
    event_select_native_handle_ = flags ? native_event_handle : 0;
    event_select_flags_ = flags;
    if (flags != 0) {
      guest_non_blocking_ = true;
    }
  }

  return ret;
}

void XSocket::EventReset(uint32_t event_handle) {
  if (!socket_closed_ && event_handle && event_select_handle_ == event_handle) {
    transport_->EventReset();
  }
}

bool XSocket::QueuePacket(uint32_t src_ip, uint16_t src_port,
                          const uint8_t* buf, size_t len) {
  packet* pkt = reinterpret_cast<packet*>(new uint8_t[sizeof(packet) + len]);
  pkt->src_ip = src_ip;
  pkt->src_port = src_port;
  pkt->data_len = static_cast<uint16_t>(len);
  std::memcpy(pkt->data, buf, len);

  std::lock_guard<std::mutex> lock(incoming_packet_mutex_);
  incoming_packets_.push(reinterpret_cast<uint8_t*>(pkt));
  return true;
}

int XSocket::GetPeerName(XSOCKADDR_IN* name, socklen_t* name_len) {
  sockaddr addr = name->to_host();

  int ret = transport_->GetPeerName(&addr, name_len);
  if (ret < 0) {
    return X_SOCKET_ERROR;
  }

  name->to_guest(&addr);
  const uint32_t peer_ip = ntohl(name->address_ip.s_addr);
  if (systemlink::IsConsole(peer_ip)) {
    name->address_port = systemlink::GuestPort(name->address_port.get());
  }
  return X_ERROR_SUCCESS;
}

int XSocket::GetSockName(XSOCKADDR_IN* name, socklen_t* name_len) {
  if (!bound_) {
    XWSASetLastError(X_WSA_ERROR::X_WSAEINVAL);
    return X_SOCKET_ERROR;
  }

  sockaddr addr = name->to_host();

  int ret = transport_->GetSockName(&addr, name_len);
  if (ret < 0) {
    return X_SOCKET_ERROR;
  }

  name->to_guest(&addr);
  if (port_shifted_) {
    name->address_port = systemlink::GuestPort(name->address_port.get());
  }
  return X_ERROR_SUCCESS;
}

void XSocket::NoteBroadcast(const uint8_t* buf, size_t len) {
  std::lock_guard<std::mutex> lock(broadcasts_mutex_);
  broadcasts_sent_[broadcasts_next_++ % broadcasts_sent_.size()] =
      BroadcastHash(buf, len);
}

bool XSocket::IsOwnBroadcast(uint32_t sender_ipv4_host,
                             uint16_t sender_port_host, const uint8_t* buf,
                             size_t len) {
  if (!systemlink::Enabled() || sender_port_host != host_bound_port() ||
      !systemlink::IsLocalAddress(sender_ipv4_host)) {
    return false;
  }
  const uint64_t hash = BroadcastHash(buf, len);
  std::lock_guard<std::mutex> lock(broadcasts_mutex_);
  for (uint64_t& sent : broadcasts_sent_) {
    if (sent == hash) {
      sent = 0;
      return true;
    }
  }
  return false;
}

namespace {
thread_local uint32_t last_error = 0;
}  // namespace

uint32_t XSocket::XWSAGetLastError() { return last_error; }

void XSocket::XWSASetLastError(uint32_t error) { last_error = error; }

bool XSocket::Save(ByteStream* stream) {
  if (!SaveObject(stream)) {
    return false;
  }
  stream->Write<uint32_t>(static_cast<uint32_t>(af_));
  stream->Write<uint32_t>(static_cast<uint32_t>(type_));
  stream->Write<uint32_t>(static_cast<uint32_t>(proto_));
  stream->Write<bool>(vdp_);
  stream->Write<bool>(secure_);
  stream->Write<bool>(bound_);
  stream->Write<uint16_t>(bound_port_);
  stream->Write<uint16_t>(host_bound_port_);
  stream->Write<bool>(port_shifted_);
  stream->Write<bool>(broadcast_socket_);
  stream->Write<bool>(listening_);
  stream->Write<uint32_t>(connect_error_);
  stream->Write<bool>(shutdown_receive_);
  stream->Write<bool>(shutdown_send_);
  stream->Write<bool>(guest_non_blocking_);
  stream->Write<uint32_t>(recv_timeout_ms_);
  stream->Write<uint32_t>(send_timeout_ms_);
  stream->Write<uint32_t>(XWSAGetLastError());
  stream->Write<bool>(!socket_closed_);
  stream->Write<uint32_t>(event_select_handle_);
  stream->Write<uint32_t>(event_select_flags_);

  {
    std::lock_guard<std::mutex> lock(incoming_packet_mutex_);
    std::queue<uint8_t*> copy = incoming_packets_;
    stream->Write<uint32_t>(static_cast<uint32_t>(copy.size()));
    while (!copy.empty()) {
      auto* pkt = reinterpret_cast<const packet*>(copy.front());
      stream->Write<uint32_t>(pkt->src_ip);
      stream->Write<uint16_t>(pkt->src_port);
      stream->Write<uint16_t>(pkt->data_len);
      if (pkt->data_len > 0) {
        stream->Write(pkt->data, pkt->data_len);
      }
      copy.pop();
    }
  }
  return true;
}

object_ref<XSocket> XSocket::Restore(KernelState* kernel_state,
                                     ByteStream* stream) {
  auto sock = new XSocket();
  sock->kernel_state_ = kernel_state;
  if (!sock->RestoreObject(stream)) {
    delete sock;
    return nullptr;
  }

  sock->af_ = static_cast<AddressFamily>(stream->Read<uint32_t>());
  sock->type_ = static_cast<Type>(stream->Read<uint32_t>());
  sock->proto_ = static_cast<Protocol>(stream->Read<uint32_t>());
  sock->vdp_ = stream->Read<bool>();
  sock->secure_ = stream->Read<bool>();
  sock->bound_ = stream->Read<bool>();
  sock->bound_port_ = stream->Read<uint16_t>();
  sock->host_bound_port_ = stream->Read<uint16_t>();
  sock->port_shifted_ = stream->Read<bool>();
  sock->broadcast_socket_ = stream->Read<bool>();
  sock->listening_ = stream->Read<bool>();
  sock->connect_error_ = stream->Read<uint32_t>();
  sock->shutdown_receive_ = stream->Read<bool>();
  sock->shutdown_send_ = stream->Read<bool>();
  sock->guest_non_blocking_ = stream->Read<bool>();
  sock->recv_timeout_ms_ = stream->Read<uint32_t>();
  sock->send_timeout_ms_ = stream->Read<uint32_t>();
  const uint32_t saved_err = stream->Read<uint32_t>();
  XWSASetLastError(saved_err);
  const bool is_open = stream->Read<bool>();
  sock->pending_event_select_handle_ = stream->Read<uint32_t>();
  sock->pending_event_select_flags_ = stream->Read<uint32_t>();

  const uint32_t pkt_count = stream->Read<uint32_t>();
  for (uint32_t i = 0; i < pkt_count; ++i) {
    const uint32_t src_ip = stream->Read<uint32_t>();
    const uint16_t src_port = stream->Read<uint16_t>();
    const uint16_t data_len = stream->Read<uint16_t>();
    std::vector<uint8_t> data(data_len);
    if (data_len > 0) {
      stream->Read(data.data(), data_len);
    }
    sock->QueuePacket(src_ip, src_port, data.data(), data_len);
  }

  if (is_open) {
    const bool was_bound = sock->bound_;
    const uint16_t saved_guest_port = sock->bound_port_;
    const uint16_t saved_host_port = sock->host_bound_port_;
    const bool saved_non_blocking = sock->guest_non_blocking_;
    sock->bound_ = false;
    const Protocol init_proto = sock->vdp_ ? X_IPPROTO_VDP : sock->proto_;
    if (sock->Initialize(sock->af_, sock->type_, init_proto) ==
        X_ERROR_SUCCESS) {
      if (sock->broadcast_socket_) {
        uint32_t on = 1;
        sock->transport_->SetOption(SOL_SOCKET, SO_BROADCAST, &on, sizeof(on));
      }
      if (was_bound && (saved_host_port || saved_guest_port)) {
        XSOCKADDR_IN addr = {};
        addr.address_family = AF_INET;
        addr.address_port = saved_guest_port
                                ? saved_guest_port
                                : systemlink::GuestPort(saved_host_port);
        addr.address_ip.s_addr = 0;
        sock->Bind(&addr, sizeof(addr));
      }
      if (saved_non_blocking) {
        sock->transport_->SetNonBlocking(true);
      }
    }
  } else {
    sock->socket_closed_ = true;
  }

  return object_ref<XSocket>(sock);
}

bool XSocket::PostRestore() {
  if (pending_event_select_handle_ && pending_event_select_flags_ &&
      kernel_state()) {
    auto ev = kernel_state()->object_table()->LookupObject<XEvent>(
        pending_event_select_handle_);
    if (ev && ev->wait_handle()) {
      WSAEventSelect(pending_event_select_handle_,
                     reinterpret_cast<uint64_t>(ev->wait_handle()),
                     pending_event_select_flags_);
    }
  }
  pending_event_select_handle_ = 0;
  pending_event_select_flags_ = 0;
  return true;
}

}  // namespace kernel
}  // namespace xe
