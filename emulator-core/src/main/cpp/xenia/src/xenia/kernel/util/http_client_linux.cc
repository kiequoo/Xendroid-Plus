/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

// The HTTP client behind Xbox Live netplay is Android's OkHttp. The desktop
// Linux build has no transport yet, so every request fails and netplay stays
// offline.

#include "xenia/kernel/util/http_client_android.h"

namespace xe {
namespace kernel {

namespace {
HttpResponse Unavailable() {
  HttpResponse res;
  res.error = "HTTP is not available in the Linux build";
  return res;
}
}  // namespace

response_data ToResponseData(const HttpResponse& res) { return {}; }

HttpResponse HttpClient::Get(const std::string& url, uint32_t timeout_sec) {
  return Unavailable();
}

HttpResponse HttpClient::PostJson(const std::string& url,
                                  const std::string& json_body) {
  return Unavailable();
}

HttpResponse HttpClient::PostBinary(const std::string& url,
                                    const uint8_t* data, size_t size) {
  return Unavailable();
}

HttpResponse HttpClient::Delete(const std::string& url) {
  return Unavailable();
}

bool HttpClient::Heartbeat(const std::string& url) { return false; }

void HttpClient::CancelAll() {}

void HttpClient::Shutdown() {}

std::vector<HttpResponse> HttpClient::GetMulti(
    const std::vector<std::string>& urls, uint32_t per_request_timeout_sec) {
  return std::vector<HttpResponse>(urls.size(), Unavailable());
}

}  // namespace kernel
}  // namespace xe
