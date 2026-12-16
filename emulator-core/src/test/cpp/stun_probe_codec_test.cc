#include <array>
#include <atomic>
#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <string>
#include <thread>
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

#include "xenia/kernel/net/stun_probe.h"

namespace stun = xe::kernel::net::stun;

namespace {

void WriteBe16(uint8_t* p, uint16_t v) {
  p[0] = static_cast<uint8_t>(v >> 8);
  p[1] = static_cast<uint8_t>(v & 0xFF);
}

void WriteBe32(uint8_t* p, uint32_t v) {
  p[0] = static_cast<uint8_t>(v >> 24);
  p[1] = static_cast<uint8_t>((v >> 16) & 0xFF);
  p[2] = static_cast<uint8_t>((v >> 8) & 0xFF);
  p[3] = static_cast<uint8_t>(v & 0xFF);
}

std::vector<uint8_t> MakeXorMappedV4Response(const uint8_t tx_id[12],
                                             uint32_t ipv4_host_order,
                                             uint16_t port) {
  // 20-byte header + 12-byte XOR-MAPPED-ADDRESS attribute (4 attr hdr + 8 val)
  std::vector<uint8_t> pkt(32, 0);
  WriteBe16(&pkt[0], stun::kBindingSuccess);
  WriteBe16(&pkt[2], 12);
  WriteBe32(&pkt[4], stun::kMagicCookie);
  std::memcpy(&pkt[8], tx_id, 12);
  WriteBe16(&pkt[20], stun::kAttrXorMappedAddress);
  WriteBe16(&pkt[22], 8);
  pkt[24] = 0x00;
  pkt[25] = 0x01;  // IPv4
  WriteBe16(&pkt[26],
            static_cast<uint16_t>(port ^ (stun::kMagicCookie >> 16)));
  WriteBe32(&pkt[28], ipv4_host_order ^ stun::kMagicCookie);
  return pkt;
}

std::vector<uint8_t> MakeXorMappedV6Response(const uint8_t tx_id[12],
                                             const uint8_t ipv6[16],
                                             uint16_t port) {
  // 20-byte header + 24-byte XOR-MAPPED-ADDRESS attribute (4 attr hdr + 20 val)
  std::vector<uint8_t> pkt(44, 0);
  WriteBe16(&pkt[0], stun::kBindingSuccess);
  WriteBe16(&pkt[2], 24);
  WriteBe32(&pkt[4], stun::kMagicCookie);
  std::memcpy(&pkt[8], tx_id, 12);
  WriteBe16(&pkt[20], stun::kAttrXorMappedAddress);
  WriteBe16(&pkt[22], 20);
  pkt[24] = 0x00;
  pkt[25] = 0x02;  // IPv6
  WriteBe16(&pkt[26],
            static_cast<uint16_t>(port ^ (stun::kMagicCookie >> 16)));
  uint8_t mask[16];
  WriteBe32(mask, stun::kMagicCookie);
  std::memcpy(mask + 4, tx_id, 12);
  for (int i = 0; i < 16; ++i) {
    pkt[28 + i] = ipv6[i] ^ mask[i];
  }
  return pkt;
}

void TestBuildAndParseV4() {
  const uint8_t tx[12] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
  const auto req = stun::BuildBindingRequest(tx);
  assert(req.size() == 20);
  assert(req[0] == 0x00 && req[1] == 0x01);
  assert(req[2] == 0x00 && req[3] == 0x00);
  assert(req[4] == 0x21 && req[5] == 0x12 && req[6] == 0xA4 && req[7] == 0x42);
  assert(std::memcmp(&req[8], tx, 12) == 0);

  // 203.0.113.45:51234
  const auto resp = MakeXorMappedV4Response(tx, 0xCB00712Du, 51234);
  stun::MappedAddress addr;
  assert(stun::ParseBindingResponse(resp.data(), resp.size(), tx, &addr));
  assert(addr.valid);
  assert(!addr.is_ipv6);
  assert(addr.ip == "203.0.113.45");
  assert(addr.port == 51234);
  assert(addr.ipv4_host_order == 0xCB00712Du);

  // Reject wrong txid
  uint8_t bad_tx[12] = {9};
  assert(!stun::ParseBindingResponse(resp.data(), resp.size(), bad_tx, &addr));

  // Reject bad magic cookie
  auto bad_cookie = resp;
  bad_cookie[4] ^= 0x01;
  assert(!stun::ParseBindingResponse(bad_cookie.data(), bad_cookie.size(), tx,
                                     &addr));

  // Reject non-STUN top 2 bits
  auto bad_bits = resp;
  bad_bits[0] |= 0x80;
  assert(
      !stun::ParseBindingResponse(bad_bits.data(), bad_bits.size(), tx, &addr));

  // Reject truncated
  assert(!stun::ParseBindingResponse(resp.data(), resp.size() - 1, tx, &addr));
}

void TestParseV6AndErrorAndFallback() {
  const uint8_t tx[12] = {0xAA, 0xBB, 0xCC, 0xDD, 1, 2, 3, 4, 5, 6, 7, 8};
  // 2001:db8::1
  const uint8_t v6[16] = {0x20, 0x01, 0x0d, 0xb8, 0, 0, 0, 0,
                          0,    0,    0,    0,    0, 0, 0, 1};
  const auto resp6 = MakeXorMappedV6Response(tx, v6, 40740);
  stun::MappedAddress addr;
  assert(stun::ParseBindingResponse(resp6.data(), resp6.size(), tx, &addr));
  assert(addr.valid);
  assert(addr.is_ipv6);
  assert(addr.ip == "2001:db8::1");
  assert(addr.port == 40740);

  // MAPPED-ADDRESS (0x0001) fallback
  std::vector<uint8_t> mapped_only(32, 0);
  WriteBe16(&mapped_only[0], stun::kBindingSuccess);
  WriteBe16(&mapped_only[2], 12);
  WriteBe32(&mapped_only[4], stun::kMagicCookie);
  std::memcpy(&mapped_only[8], tx, 12);
  WriteBe16(&mapped_only[20], stun::kAttrMappedAddress);
  WriteBe16(&mapped_only[22], 8);
  mapped_only[24] = 0;
  mapped_only[25] = 1;
  WriteBe16(&mapped_only[26], 3074);
  WriteBe32(&mapped_only[28], 0xC6336405u);  // 198.51.100.5
  assert(stun::ParseBindingResponse(mapped_only.data(), mapped_only.size(), tx,
                                    &addr));
  assert(!addr.is_ipv6);
  assert(addr.ip == "198.51.100.5");
  assert(addr.port == 3074);

  // Binding Error (0x0111) with ERROR-CODE 420
  std::vector<uint8_t> err_pkt(28, 0);
  WriteBe16(&err_pkt[0], stun::kBindingError);
  WriteBe16(&err_pkt[2], 8);
  WriteBe32(&err_pkt[4], stun::kMagicCookie);
  std::memcpy(&err_pkt[8], tx, 12);
  WriteBe16(&err_pkt[20], stun::kAttrErrorCode);
  WriteBe16(&err_pkt[22], 4);
  err_pkt[26] = 4;   // class 4
  err_pkt[27] = 20;  // number 20 -> 420
  uint16_t err_code = 0;
  assert(!stun::ParseBindingResponse(err_pkt.data(), err_pkt.size(), tx, &addr,
                                     &err_code));
  assert(err_code == 420);
}

void TestParseHostPortAndClassify() {
  std::string host;
  uint16_t port = 0;

  assert(stun::ParseHostPort("stun.l.google.com:19302", &host, &port));
  assert(host == "stun.l.google.com" && port == 19302);

  assert(stun::ParseHostPort("stun.cloudflare.com", &host, &port, 3478));
  assert(host == "stun.cloudflare.com" && port == 3478);

  assert(stun::ParseHostPort("[2001:4860:4860::8888]:19302", &host, &port));
  assert(host == "2001:4860:4860::8888" && port == 19302);

  assert(stun::ParseHostPort("stun:127.0.0.1:4567", &host, &port));
  assert(host == "127.0.0.1" && port == 4567);

  assert(!stun::ParseHostPort("", &host, &port));
  assert(!stun::ParseHostPort("bad host:19302", &host, &port));
  assert(!stun::ParseHostPort("host:0", &host, &port));
  assert(!stun::ParseHostPort("host:70000", &host, &port));

  stun::MappedAddress m1{true, false, "203.0.113.10", 40000, 0xCB00710Au};
  stun::MappedAddress m2{true, false, "203.0.113.10", 40000, 0xCB00710Au};
  stun::MappedAddress m3{true, false, "203.0.113.10", 40001, 0xCB00710Au};
  assert(stun::ClassifyNatType(false, m1, false, m2, "192.168.1.5") ==
         stun::NatType::Blocked);
  assert(stun::ClassifyNatType(true, m1, true, m2, "203.0.113.10") ==
         stun::NatType::Open);
  assert(stun::ClassifyNatType(true, m1, true, m2, "192.168.1.5") ==
         stun::NatType::Cone);
  assert(stun::ClassifyNatType(true, m1, true, m3, "192.168.1.5") ==
         stun::NatType::Symmetric);

  stun::ProbeResult pr;
  pr.nat_type = stun::NatType::Cone;
  pr.primary_v4 = m1;
  pr.ipv4_reachable = true;
  pr.rtt_ms = 23;
  pr.error = "quote\"slash\\nl\n";
  const std::string json = pr.ToJson();
  assert(json.find("\"nat_type\":\"cone\"") != std::string::npos);
  assert(json.find("\"xbox_nat\":2") != std::string::npos);
  assert(json.find("\"mapped_v4\":\"203.0.113.10\"") != std::string::npos);
  assert(json.find("quote\\\"slash\\\\nl\\n") != std::string::npos);
}

test_sock_t BindLoopbackUdp(uint16_t* port_out) {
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

void RunMockStunServer(test_sock_t s, std::atomic<bool>* stop,
                       uint32_t mapped_ip_override, uint16_t port_delta) {
  uint8_t buf[512];
  while (!stop->load()) {
    pollfd pfd = {};
    pfd.fd = s;
    pfd.events = POLLIN;
    if (test_poll(&pfd, 1, 20) <= 0) {
      continue;
    }
    sockaddr_in from = {};
    socklen_t from_len = sizeof(from);
    const auto n = recvfrom(s, reinterpret_cast<char*>(buf), sizeof(buf), 0,
                            reinterpret_cast<sockaddr*>(&from), &from_len);
    if (n >= 20 && buf[0] == 0x00 && buf[1] == 0x01) {
      const uint16_t src_port = ntohs(from.sin_port);
      const auto resp = MakeXorMappedV4Response(
          buf + 8, mapped_ip_override,
          static_cast<uint16_t>(src_port + port_delta));
      sendto(s, reinterpret_cast<const char*>(resp.data()),
             static_cast<int>(resp.size()), 0,
             reinterpret_cast<const sockaddr*>(&from), from_len);
    }
  }
}

void TestLoopbackDualServerNatProbe() {
  uint16_t port1 = 0;
  uint16_t port2 = 0;
  test_sock_t s1 = BindLoopbackUdp(&port1);
  test_sock_t s2 = BindLoopbackUdp(&port2);
  std::atomic<bool> stop{false};

  // Cone: both servers report same external IP (198.51.100.77) and same port.
  std::thread t1(RunMockStunServer, s1, &stop, 0xC633644Du, 0);
  std::thread t2(RunMockStunServer, s2, &stop, 0xC633644Du, 0);

  const std::string srv1 = "127.0.0.1:" + std::to_string(port1);
  const std::string srv2 = "127.0.0.1:" + std::to_string(port2);
  const stun::ProbeResult cone = stun::Probe(srv1, srv2, srv1, 1000);
  assert(cone.ipv4_reachable);
  assert(cone.nat_type == stun::NatType::Cone);
  assert(cone.primary_v4.ip == "198.51.100.77");
  assert(cone.primary_v4.port == cone.secondary_v4.port);

  stop.store(true);
  t1.join();
  t2.join();

  // Symmetric: server 2 reports port_delta = +17.
  stop.store(false);
  std::thread t3(RunMockStunServer, s1, &stop, 0xC633644Du, 0);
  std::thread t4(RunMockStunServer, s2, &stop, 0xC633644Du, 17);

  const stun::ProbeResult sym = stun::Probe(srv1, srv2, srv1, 1000);
  assert(sym.ipv4_reachable);
  assert(sym.nat_type == stun::NatType::Symmetric);
  assert(sym.secondary_v4.port == sym.primary_v4.port + 17);

  stop.store(true);
  t3.join();
  t4.join();
  test_close(s1);
  test_close(s2);
}

}  // namespace

int main() {
#ifdef _WIN32
  WSADATA wsa = {};
  assert(WSAStartup(MAKEWORD(2, 2), &wsa) == 0);
#endif
  TestBuildAndParseV4();
  TestParseV6AndErrorAndFallback();
  TestParseHostPortAndClassify();
  TestLoopbackDualServerNatProbe();
#ifdef _WIN32
  WSACleanup();
#endif
  std::puts("stun_probe_codec_test: PASS");
  return 0;
}
