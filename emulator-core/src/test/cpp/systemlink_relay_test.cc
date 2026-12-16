#include <cassert>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include "xenia/kernel/systemlink_relay_codec.h"

namespace relay = xe::kernel::systemlink::relay;

static void TestNormalizeRoom() {
  assert(relay::NormalizeRoom("halo3") == "HALO3");
  assert(relay::NormalizeRoom("  ab-cd 12  ") == "ABCD12");
  assert(relay::NormalizeRoom("A") == "A");
  assert(relay::NormalizeRoom("12345678") == "12345678");
  assert(relay::NormalizeRoom("").empty());
  assert(relay::NormalizeRoom("   ---  ").empty());
  assert(relay::NormalizeRoom("123456789").empty());
  assert(relay::NormalizeRoom("AB$CD").empty());
  assert(relay::NormalizeRoom("AB_CD").empty());
}

static void TestParseRelayAddress() {
  std::string host;
  uint16_t port = 0;

  assert(relay::ParseRelayAddress("relay.example.com:30741", &host, &port));
  assert(host == "relay.example.com");
  assert(port == 30741);

  assert(relay::ParseRelayAddress("192.168.1.50", &host, &port));
  assert(host == "192.168.1.50");
  assert(port == relay::kDefaultPort);

  assert(relay::ParseRelayAddress("  \"udp://play.test:1234\"  ", &host, &port));
  assert(host == "play.test");
  assert(port == 1234);

  assert(!relay::ParseRelayAddress("", &host, &port));
  assert(!relay::ParseRelayAddress(":30740", &host, &port));
  assert(!relay::ParseRelayAddress("host:0", &host, &port));
  assert(!relay::ParseRelayAddress("host:65536", &host, &port));
  assert(!relay::ParseRelayAddress("host:abc", &host, &port));
  assert(!relay::ParseRelayAddress("bad host:30740", &host, &port));
}

static void TestIsRelaySubnet() {
  assert(relay::IsRelaySubnet(0x0AFA0002u));
  assert(relay::IsRelaySubnet(0x0AFA00FEu));
  assert(relay::IsRelaySubnet(0x0AFA00FFu));
  assert(!relay::IsRelaySubnet(0x0AFA0102u));
  assert(!relay::IsRelaySubnet(0xC0A80101u));
  assert(!relay::IsRelaySubnet(0xFFFFFFFFu));
}

static void TestJoinAndAck() {
  const uint8_t mac[6] = {0x02, 0x22, 0x48, 0xAA, 0xBB, 0xCC};
  const auto pkt = relay::EncodeJoin("room-1", mac, 3074);
  assert(pkt.size() == relay::kJoinWithPortSize);
  assert(std::memcmp(pkt.data(), "XDR1", 4) == 0);
  assert(pkt[4] == relay::kMsgJoin);
  assert(std::memcmp(&pkt[5], "ROOM1\0\0\0", 8) == 0);
  assert(std::memcmp(&pkt[13], mac, 6) == 0);
  assert(pkt[19] == 0x0C && pkt[20] == 0x02);  // 3074 BE

  assert(relay::EncodeJoin("bad!room", mac, 0).empty());

  // Construct valid JOIN_ACK
  uint8_t ack_raw[18] = {'X', 'D', 'R', '1', relay::kMsgJoinAck,
                         'R', 'O', 'O', 'M', '1', 0, 0, 0,
                         10,  250, 0,   7,   3};
  relay::JoinAck ack;
  assert(relay::DecodeJoinAck(ack_raw, sizeof(ack_raw), &ack));
  assert(ack.room == "ROOM1");
  assert(ack.virtual_ip == 0x0AFA0007u);
  assert(ack.peer_count == 3);

  // Truncated / wrong magic / wrong type / embedded non-zero after NUL
  assert(!relay::DecodeJoinAck(ack_raw, 17, &ack));
  ack_raw[0] = 'Y';
  assert(!relay::DecodeJoinAck(ack_raw, sizeof(ack_raw), &ack));
  ack_raw[0] = 'X';
  ack_raw[4] = relay::kMsgData;
  assert(!relay::DecodeJoinAck(ack_raw, sizeof(ack_raw), &ack));
  ack_raw[4] = relay::kMsgJoinAck;
  ack_raw[11] = 'Z';
  assert(!relay::DecodeJoinAck(ack_raw, sizeof(ack_raw), &ack));
}

static void TestDataRoundTrip() {
  const uint8_t payload[] = {0xDE, 0xAD, 0xBE, 0xEF, 0x42};
  const auto pkt =
      relay::EncodeData("HALO3", 0x0AFA00FFu, 3074, 13074, payload,
                        sizeof(payload));
  assert(pkt.size() == relay::kDataHeaderSize + sizeof(payload));
  assert(relay::HasMagic(pkt.data(), pkt.size()));

  relay::DataPacket decoded;
  assert(relay::DecodeData(pkt.data(), pkt.size(), &decoded));
  assert(decoded.room == "HALO3");
  assert(decoded.src_ipv4 == 0x0AFA00FFu);
  assert(decoded.src_port == 3074);
  assert(decoded.dst_port == 13074);
  assert(decoded.payload_len == sizeof(payload));
  assert(std::memcmp(decoded.payload, payload, sizeof(payload)) == 0);

  // Empty payload is valid
  const auto empty_pkt =
      relay::EncodeData("A1", 0x0AFA0002u, 1000, 2000, nullptr, 0);
  assert(empty_pkt.size() == relay::kDataHeaderSize);
  assert(relay::DecodeData(empty_pkt.data(), empty_pkt.size(), &decoded));
  assert(decoded.payload_len == 0);

  // Max payload (1460B) succeeds; 1461B rejected
  std::vector<uint8_t> max_buf(relay::kMaxPayload, 0x5A);
  const auto max_pkt = relay::EncodeData("MAX1", 0x0AFA0003u, 3074, 3074,
                                         max_buf.data(), max_buf.size());
  assert(max_pkt.size() == relay::kDataHeaderSize + relay::kMaxPayload);
  assert(relay::DecodeData(max_pkt.data(), max_pkt.size(), &decoded));
  assert(decoded.payload_len == relay::kMaxPayload);

  std::vector<uint8_t> over_buf(relay::kMaxPayload + 1, 0x5A);
  assert(relay::EncodeData("MAX1", 0x0AFA0003u, 3074, 3074, over_buf.data(),
                           over_buf.size())
             .empty());
}

static void TestLeave() {
  const uint8_t mac[6] = {0x02, 0x22, 0x48, 0x11, 0x22, 0x33};
  const auto pkt = relay::EncodeLeave("bye99", mac);
  assert(pkt.size() == relay::kLeaveSize);
  assert(std::memcmp(pkt.data(), "XDR1", 4) == 0);
  assert(pkt[4] == relay::kMsgLeave);
  assert(std::memcmp(&pkt[5], "BYE99\0\0\0", 8) == 0);
  assert(std::memcmp(&pkt[13], mac, 6) == 0);
}

static std::string ReadFile(const std::string& path) {
  std::ifstream in(path, std::ios::binary);
  assert(in.is_open());
  std::ostringstream ss;
  ss << in.rdbuf();
  return ss.str();
}

static void TestSourceWiring(const std::string& cpp_root) {
  const std::string sl =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/systemlink.cc");
  assert(sl.find("DEFINE_string(systemlink_relay") != std::string::npos);
  assert(sl.find("DEFINE_string(systemlink_room") != std::string::npos);
  assert(sl.find("InitRelay(s)") != std::string::npos);
  assert(sl.find("relay::EncodeLeave") != std::string::npos);

  const std::string xs =
      ReadFile(cpp_root + "/xenia/src/xenia/kernel/xsocket.cc");
  assert(xs.find("RelayRegisterSocket") != std::string::npos);
  assert(xs.find("RelayUnregisterSocket") != std::string::npos);
  assert(xs.find("RelayShouldWrap") != std::string::npos);
  assert(xs.find("systemlink::relay::DecodeData") != std::string::npos);
}

int main(int argc, char** argv) {
  TestNormalizeRoom();
  TestParseRelayAddress();
  TestIsRelaySubnet();
  TestJoinAndAck();
  TestDataRoundTrip();
  TestLeave();
  if (argc > 1 && argv[1] && argv[1][0] != '\0') {
    TestSourceWiring(argv[1]);
  }
  std::puts("systemlink_relay_test: PASS");
  return 0;
}
