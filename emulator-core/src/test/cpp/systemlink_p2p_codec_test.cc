#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
using test_sock_t = SOCKET;
constexpr test_sock_t kInvalidTestSock = INVALID_SOCKET;
#define test_close closesocket
#define test_poll WSAPoll
#else
#include <arpa/inet.h>
#include <netinet/in.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
using test_sock_t = int;
constexpr test_sock_t kInvalidTestSock = -1;
#define test_close close
#define test_poll poll
#endif

#include "xenia/kernel/net/p2p_codec.h"

namespace p2p = xe::kernel::systemlink::p2p;

namespace {

void TestWireCodec() {
  const uint8_t payload[] = {0x11, 0x22, 0x33, 0x44, 0x55};
  const auto pkt = p2p::EncodeWirePacket(p2p::kKindData, p2p::kFlagBroadcast,
                                         3074, 1000, payload, sizeof(payload));
  assert(pkt.size() == p2p::kWireHeaderSize + sizeof(payload));
  assert(p2p::HasWireMagic(pkt.data(), pkt.size()));
  assert(pkt[0] == 0xF1 && pkt[1] == 'X' && pkt[2] == 'P' && pkt[3] == '2');

  p2p::WirePacket dec;
  assert(p2p::DecodeWirePacket(pkt.data(), pkt.size(), &dec));
  assert(dec.kind == p2p::kKindData);
  assert(dec.flags == p2p::kFlagBroadcast);
  assert(dec.src_port == 3074);
  assert(dec.dst_port == 1000);
  assert(dec.payload_len == sizeof(payload));
  assert(std::memcmp(dec.payload, payload, sizeof(payload)) == 0);

  // QoS wire packet
  const auto qos_pkt =
      p2p::EncodeWirePacket(p2p::kKindQos, 0, 50000, 13074, payload, 4);
  assert(p2p::DecodeWirePacket(qos_pkt.data(), qos_pkt.size(), &dec));
  assert(dec.kind == p2p::kKindQos);
  assert(dec.dst_port == 13074);

  // Max payload 1450 succeeds; 1451 rejected
  std::vector<uint8_t> max_buf(p2p::kMaxPayload, 0xAB);
  const auto max_pkt = p2p::EncodeWirePacket(
      p2p::kKindData, 0, 3074, 3074, max_buf.data(), max_buf.size());
  assert(max_pkt.size() == p2p::kWireHeaderSize + p2p::kMaxPayload);
  assert(p2p::DecodeWirePacket(max_pkt.data(), max_pkt.size(), &dec));
  assert(dec.payload_len == p2p::kMaxPayload);

  std::vector<uint8_t> over_buf(p2p::kMaxPayload + 1, 0xAB);
  assert(p2p::EncodeWirePacket(p2p::kKindData, 0, 3074, 3074, over_buf.data(),
                               over_buf.size())
             .empty());

  // FWD_DATA carries 4-byte orig_src_ipv4
  const auto fwd = p2p::EncodeFwdWirePacket(p2p::kFlagBroadcast, 0x0AFB0002u,
                                            3074, 3074, payload, sizeof(payload));
  assert(fwd.size() ==
         p2p::kWireHeaderSize + p2p::kFwdExtraHeaderSize + sizeof(payload));
  assert(p2p::DecodeWirePacket(fwd.data(), fwd.size(), &dec));
  assert(dec.kind == p2p::kKindFwdData);
  assert(dec.orig_src_ipv4 == 0x0AFB0002u);
  assert(dec.payload_len == sizeof(payload));
  assert(std::memcmp(dec.payload, payload, sizeof(payload)) == 0);
}

void TestLoopbackCodecAndPortOffset() {
  const uint8_t payload[] = {'X', 'Q', 'O', 'S', 1, 0};
  const auto xdl = p2p::EncodeLoopbackPacket(
      p2p::kLoopbackFlagQos, 0x0AFB0003u, 3074, 13074, payload, sizeof(payload));
  assert(xdl.size() == p2p::kLoopbackHeaderSize + sizeof(payload));
  assert(p2p::HasLoopbackMagic(xdl.data(), xdl.size()));

  p2p::LoopbackPacket dec;
  assert(p2p::DecodeLoopbackPacket(xdl.data(), xdl.size(), &dec));
  assert(dec.flags == p2p::kLoopbackFlagQos);
  assert(dec.src_ipv4 == 0x0AFB0003u);
  assert(dec.src_port == 3074);
  assert(dec.dst_port == 13074);
  assert(dec.payload_len == sizeof(payload));
  assert(std::memcmp(dec.payload, payload, sizeof(payload)) == 0);

  // Truncated / bad magic rejected
  assert(!p2p::DecodeLoopbackPacket(xdl.data(), 12, &dec));
  auto bad = xdl;
  bad[2] = 'Z';
  assert(!p2p::DecodeLoopbackPacket(bad.data(), bad.size(), &dec));

  // PortOffset tests: 0 in pure LAN preserves exact Xenia Canary shifts
  assert(p2p::ClampPortOffset(-10) == 0);
  assert(p2p::ClampPortOffset(0) == 0);
  assert(p2p::ClampPortOffset(100) == 100);
  assert(p2p::ClampPortOffset(9999) == 2000);

  assert(p2p::ApplyPortOffset(0, 0) == 0);
  assert(p2p::ApplyPortOffset(0, 200) == 0);
  assert(p2p::ApplyPortOffset(88, 0) == 10088);
  assert(p2p::ReversePortOffset(10088, 0) == 88);
  assert(p2p::ApplyPortOffset(3074, 0) == 3074);
  assert(p2p::ReversePortOffset(3074, 0) == 3074);

  assert(p2p::ApplyPortOffset(88, 250) == 10338);
  assert(p2p::ReversePortOffset(10338, 250) == 88);
  assert(p2p::ApplyPortOffset(3074, 250) == 3324);
  assert(p2p::ReversePortOffset(3324, 250) == 3074);

  // Subnet check
  assert(p2p::IsP2pSubnet(0x0AFB0001u));
  assert(p2p::IsP2pSubnet(0x0AFB00FEu));
  assert(!p2p::IsP2pSubnet(0x0AFA0001u));  // 10.250.0.1 is Relay, not P2P
}

void TestSdpAndInviteRoundTrip() {
  const std::string raw_sdp =
      "a=ice-ufrag:AbCd1234\r\n"
      "a=ice-pwd:SecretPassPhrase01234567\r\n"
      "a=candidate:1 1 UDP 1694498815 203.0.113.99 45678 typ srflx raddr 0.0.0.0 rport 0\r\n"
      "a=candidate:2 1 UDP 2130706431 2001:db8:1::2 45678 typ host\r\n"
      "a=end-of-candidates\r\n";

  p2p::IceDescription desc;
  assert(p2p::ParseSdp(raw_sdp, &desc));
  assert(desc.ufrag == "AbCd1234");
  assert(desc.pwd == "SecretPassPhrase01234567");
  assert(desc.candidates.size() == 2);
  assert(desc.candidates[0].type == p2p::CandidateType::Srflx);
  assert(desc.candidates[0].ip == "203.0.113.99");
  assert(desc.candidates[0].port == 45678);
  assert(desc.candidates[1].is_ipv6);
  assert(desc.candidates[1].ip == "2001:db8:1::2");

  // Inject systemlink_local_addrs as typ host (filters loopback & fe80::)
  p2p::InjectHostCandidates(
      &desc,
      {"127.0.0.1", "fe80::1", "192.168.1.42/24", "2001:db8:1::2",
       "192.168.1.42"},
      45678);
  assert(desc.candidates.size() == 3);  // only 192.168.1.42 added once
  assert(desc.candidates[2].type == p2p::CandidateType::Host);
  assert(desc.candidates[2].ip == "192.168.1.42");
  assert(desc.candidates[2].port == 45678);

  // Offer invite encode/decode
  desc.is_answer = false;
  desc.virtual_ip = 0x0AFB0002u;
  const std::string offer = p2p::EncodeInvite(desc);
  assert(offer.rfind("XDP2O:", 0) == 0);

  p2p::IceDescription decoded_offer;
  assert(p2p::DecodeInvite("  \"" + offer + "\"\n", &decoded_offer));
  assert(!decoded_offer.is_answer);
  assert(decoded_offer.virtual_ip == 0x0AFB0002u);
  assert(decoded_offer.ufrag == desc.ufrag);
  assert(decoded_offer.pwd == desc.pwd);
  assert(decoded_offer.candidates.size() == 3);
  assert(decoded_offer.candidates[0].ip == "203.0.113.99");
  assert(decoded_offer.candidates[1].ip == "2001:db8:1::2");
  assert(decoded_offer.candidates[2].ip == "192.168.1.42");

  // Answer invite + SDP round-trip
  decoded_offer.is_answer = true;
  const std::string answer = p2p::EncodeInvite(decoded_offer);
  assert(answer.rfind("XDP2A:", 0) == 0);
  p2p::IceDescription decoded_answer;
  assert(p2p::DecodeInvite(answer, &decoded_answer));
  assert(decoded_answer.is_answer);

  const std::string rebuilt_sdp = p2p::BuildSdp(decoded_answer);
  p2p::IceDescription reparsed;
  assert(p2p::ParseSdp(rebuilt_sdp, &reparsed));
  assert(reparsed.candidates.size() == 3);

  // Reject malformed invites
  assert(!p2p::DecodeInvite("BAD:abc", &decoded_offer));
  assert(!p2p::DecodeInvite("XDP2O:!!!", &decoded_offer));
}

test_sock_t BindLoopback(uint16_t* port_out) {
  test_sock_t s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
  assert(s != kInvalidTestSock);
  sockaddr_in addr = {};
  addr.sin_family = AF_INET;
  addr.sin_addr.s_addr = htonl(0x7F000001u);
  addr.sin_port = 0;
  assert(bind(s, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) == 0);
  socklen_t len = sizeof(addr);
  assert(getsockname(s, reinterpret_cast<sockaddr*>(&addr), &len) == 0);
  *port_out = ntohs(addr.sin_port);
  return s;
}

void TestLoopbackInjectionAndAntiSpoof() {
  uint16_t rx_port = 0;
  uint16_t injector_port = 0;
  uint16_t rogue_port = 0;
  test_sock_t rx_sock = BindLoopback(&rx_port);
  test_sock_t inj_sock = BindLoopback(&injector_port);
  test_sock_t rogue_sock = BindLoopback(&rogue_port);

  const uint8_t game_data[] = {0xCA, 0xFE, 0xBA, 0xBE, 0x01, 0x02};
  const auto xdl = p2p::EncodeLoopbackPacket(
      0, 0x0AFB0002u, 3074, 3074, game_data, sizeof(game_data));

  sockaddr_in dst = {};
  dst.sin_family = AF_INET;
  dst.sin_addr.s_addr = htonl(0x7F000001u);
  dst.sin_port = htons(rx_port);

  // 1. Rogue socket sends spoofed XDL2 packet -> anti-spoof rejects it.
  assert(sendto(rogue_sock, reinterpret_cast<const char*>(xdl.data()),
                static_cast<int>(xdl.size()), 0,
                reinterpret_cast<const sockaddr*>(&dst),
                sizeof(dst)) == static_cast<int>(xdl.size()));

  pollfd pfd = {};
  pfd.fd = rx_sock;
  pfd.events = POLLIN;
  assert(test_poll(&pfd, 1, 500) == 1);

  uint8_t buf[256];
  sockaddr_in from = {};
  socklen_t from_len = sizeof(from);
  auto n = recvfrom(rx_sock, reinterpret_cast<char*>(buf), sizeof(buf), 0,
                    reinterpret_cast<sockaddr*>(&from), &from_len);
  assert(n >= 0 && static_cast<size_t>(n) == xdl.size());
  assert(ntohs(from.sin_port) != injector_port);  // anti-spoof check fails

  // 2. Real injector socket sends XDL2 packet -> wakes poll() and unwraps.
  assert(sendto(inj_sock, reinterpret_cast<const char*>(xdl.data()),
                static_cast<int>(xdl.size()), 0,
                reinterpret_cast<const sockaddr*>(&dst),
                sizeof(dst)) == static_cast<int>(xdl.size()));
  assert(test_poll(&pfd, 1, 500) == 1);
  from_len = sizeof(from);
  n = recvfrom(rx_sock, reinterpret_cast<char*>(buf), sizeof(buf), 0,
               reinterpret_cast<sockaddr*>(&from), &from_len);
  assert(n >= 0 && static_cast<size_t>(n) == xdl.size());
  assert(ntohl(from.sin_addr.s_addr) == 0x7F000001u);
  assert(ntohs(from.sin_port) == injector_port);
  p2p::LoopbackPacket unwrapped;
  assert(p2p::DecodeLoopbackPacket(buf, static_cast<size_t>(n), &unwrapped));
  assert(unwrapped.src_ipv4 == 0x0AFB0002u);
  assert(unwrapped.src_port == 3074);
  assert(unwrapped.payload_len == sizeof(game_data));
  assert(std::memcmp(unwrapped.payload, game_data, sizeof(game_data)) == 0);

  test_close(rx_sock);
  test_close(inj_sock);
  test_close(rogue_sock);
}

std::string ReadFile(const std::string& path) {
  std::ifstream in(path, std::ios::binary);
  assert(in.is_open());
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

void TestSourceWiring(const std::string& cpp_root) {
  const std::string sl =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/systemlink.cc");
  assert(sl.find("DEFINE_string(systemlink_mode") != std::string::npos);
  assert(sl.find("DEFINE_bool(systemlink_upnp") != std::string::npos);
  assert(sl.find("DEFINE_int32(systemlink_port_offset") != std::string::npos);
  assert(sl.find("DEFINE_string(systemlink_signaling_url") != std::string::npos);
  assert(sl.find("DEFINE_string(systemlink_stun_server") != std::string::npos);
  assert(sl.find("DEFINE_transient_string(systemlink_local_addrs") !=
         std::string::npos);
  assert(sl.find("DEFINE_transient_string(systemlink_p2p_invite") !=
         std::string::npos);
  assert(sl.find("P2pActive()") != std::string::npos);
  assert(sl.find("UnwrapP2pLoopbackPacket") != std::string::npos);
  assert(sl.find("UpnpEnabled()") != std::string::npos);

  const std::string upnp =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/net/upnp_manager.cc");
  assert(upnp.find("MINIUPNPC_API_VERSION >= 18") != std::string::npos);
  assert(upnp.find("UPNP_PRIVATEIP_IGD") != std::string::npos);
  assert(upnp.find("UPNP_AddPinhole") != std::string::npos);

  const std::string p2p_mgr =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/net/p2p_manager.cc");
  assert(p2p_mgr.find("JUICE_CONCURRENCY_MODE_POLL") != std::string::npos);
  assert(p2p_mgr.find("EnqueueDestroy") != std::string::npos);
  assert(p2p_mgr.find("LastGeneratedInvite") != std::string::npos);
  assert(p2p_mgr.find("\\\"last_invite\\\"") != std::string::npos);
  assert(p2p_mgr.find("EnsureUpnpMapping") != std::string::npos);

  const std::string nat_tr =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/net/nat_traversal.cc");
  assert(nat_tr.find("ProbeNatWithUpnpJson") != std::string::npos);
  assert(nat_tr.find("\\\"upnp_status\\\"") != std::string::npos);
  assert(nat_tr.find("\\\"upnp_available\\\"") != std::string::npos);
  assert(nat_tr.find("\\\"upnp_double_nat\\\"") != std::string::npos);
  assert(nat_tr.find("\\\"upnp_wan_ip\\\"") != std::string::npos);

  const std::string xsock =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xsocket.cc");
  assert(xsock.find("buf[0] == 'X' && buf[1] == 'D' && buf[2] == 'P'") !=
         std::string::npos);
  assert(xsock.find("UpnpEnabled()") != std::string::npos);
  assert(xsock.find("AsyncUpnpState") != std::string::npos);

  const std::string xlive_h =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/XLiveAPI.h");
  const std::string xlive_cc =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/XLiveAPI.cpp");
  const std::string emu_cc =
      ReadFile(cpp_root + "/xenia/src/xenia/emulator.cc");
  assert(xlive_h.find("void InitAsync();") != std::string::npos);
  assert(xlive_h.find("void Shutdown();") != std::string::npos);
  assert(xlive_h.find("init_controller_") != std::string::npos);
  assert(xlive_cc.find("void XLiveAPI::InitAsync()") != std::string::npos);
  assert(xlive_cc.find("void XLiveAPI::Shutdown()") != std::string::npos);
  assert(xlive_cc.find("StopInitThread(") != std::string::npos);
  assert(xlive_cc.find("HttpClient::CancelAll()") != std::string::npos);
  assert(xlive_cc.find("BroadcastNetworkStatus();") != std::string::npos);
  assert(xlive_cc.find("whoami_result_.wait_for") != std::string::npos);
  assert(emu_cc.find("GetXboxLiveAPI()->InitAsync()") != std::string::npos);
  assert(emu_cc.find("xbox_live_api_->Shutdown()") != std::string::npos);
}

}  // namespace

int main(int argc, char** argv) {
#ifdef _WIN32
  WSADATA wsa = {};
  assert(WSAStartup(MAKEWORD(2, 2), &wsa) == 0);
#endif
  TestWireCodec();
  TestLoopbackCodecAndPortOffset();
  TestSdpAndInviteRoundTrip();
  TestLoopbackInjectionAndAntiSpoof();
  if (argc > 1 && argv[1] && argv[1][0] != '\0') {
    TestSourceWiring(argv[1]);
  }
#ifdef _WIN32
  WSACleanup();
#endif
  std::puts("systemlink_p2p_codec_test: PASS");
  return 0;
}
