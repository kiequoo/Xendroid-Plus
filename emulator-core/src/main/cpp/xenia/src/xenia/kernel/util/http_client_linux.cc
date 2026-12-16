/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

// The HTTP client behind Xbox Live netplay, for the desktop Linux build. It
// uses libcurl and follows what XLiveHttpBridge.kt does with OkHttp on Android.

#include "xenia/kernel/util/http_client_android.h"

#include <curl/curl.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstring>
#include <initializer_list>
#include <memory>
#include <mutex>

#include "xenia/base/logging.h"

namespace xe {
namespace kernel {

namespace {

constexpr long kConnectTimeoutSec = 10;
constexpr long kCallTimeoutSec = 15;
constexpr long kShortConnectTimeoutSec = 5;
constexpr long kShortCallTimeoutSec = 8;

// CancelAll() bumps this; transfers started before that abort themselves.
std::atomic<uint64_t> g_cancel_generation{0};

// The AppImage carries the build distro's libcurl, whose built-in CA path is
// not where every distro keeps its certificates.
const char* CaBundlePath() {
  static const char* path = []() -> const char* {
    for (const char* variable : {"SSL_CERT_FILE", "CURL_CA_BUNDLE"}) {
      const char* value = std::getenv(variable);
      if (value && access(value, R_OK) == 0) {
        return value;
      }
    }
    for (const char* candidate : {"/etc/ssl/certs/ca-certificates.crt",
                                  "/etc/pki/tls/certs/ca-bundle.crt",
                                  "/etc/ssl/certs/ca-bundle.crt",
                                  "/etc/ssl/cert.pem"}) {
      if (access(candidate, R_OK) == 0) {
        return candidate;
      }
    }
    XELOGW("HttpClient: no CA certificate bundle found, HTTPS may fail");
    return nullptr;
  }();
  return path;
}

void EnsureGlobalInit() {
  static std::once_flag once;
  std::call_once(once, []() { curl_global_init(CURL_GLOBAL_DEFAULT); });
}

std::string NormalizeUrl(const std::string& url) {
  const size_t first = url.find_first_not_of(" \t\r\n");
  if (first == std::string::npos) {
    return "http://";
  }
  const size_t last = url.find_last_not_of(" \t\r\n");
  std::string trimmed = url.substr(first, last - first + 1);
  if (curl_strnequal(trimmed.c_str(), "http://", 7) ||
      curl_strnequal(trimmed.c_str(), "https://", 8)) {
    return trimmed;
  }
  return "http://" + trimmed;
}

// One request: the easy handle, everything it points at, and its response.
class Transfer {
 public:
  Transfer(const std::string& url, long connect_timeout_sec,
           long call_timeout_sec)
      : generation_(g_cancel_generation.load()) {
    EnsureGlobalInit();
    easy_ = curl_easy_init();
    if (!easy_) {
      response_.error = "Failed to create a libcurl handle";
      return;
    }
    curl_easy_setopt(easy_, CURLOPT_URL, NormalizeUrl(url).c_str());
    curl_easy_setopt(easy_, CURLOPT_USERAGENT, "xenia");
    curl_easy_setopt(easy_, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(easy_, CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(easy_, CURLOPT_MAXREDIRS, 20L);
    curl_easy_setopt(easy_, CURLOPT_ACCEPT_ENCODING, "");
    curl_easy_setopt(easy_, CURLOPT_HTTP_VERSION,
                     static_cast<long>(CURL_HTTP_VERSION_2TLS));
    curl_easy_setopt(easy_, CURLOPT_CONNECTTIMEOUT, connect_timeout_sec);
    curl_easy_setopt(easy_, CURLOPT_TIMEOUT, call_timeout_sec);
    if (const char* ca_bundle = CaBundlePath()) {
      curl_easy_setopt(easy_, CURLOPT_CAINFO, ca_bundle);
    }
    curl_easy_setopt(easy_, CURLOPT_ERRORBUFFER, error_buffer_);
    curl_easy_setopt(easy_, CURLOPT_WRITEFUNCTION, &Transfer::OnBody);
    curl_easy_setopt(easy_, CURLOPT_WRITEDATA, this);
    curl_easy_setopt(easy_, CURLOPT_NOPROGRESS, 0L);
    curl_easy_setopt(easy_, CURLOPT_XFERINFOFUNCTION, &Transfer::OnProgress);
    curl_easy_setopt(easy_, CURLOPT_XFERINFODATA, this);
  }

  ~Transfer() {
    if (easy_) {
      curl_easy_cleanup(easy_);
    }
    curl_slist_free_all(headers_);
  }

  Transfer(const Transfer&) = delete;
  Transfer& operator=(const Transfer&) = delete;

  CURL* easy() const { return easy_; }

  void AddHeader(const char* header) {
    headers_ = curl_slist_append(headers_, header);
    if (easy_) {
      curl_easy_setopt(easy_, CURLOPT_HTTPHEADER, headers_);
    }
  }

  // The data must stay alive until the transfer is done.
  void SetBody(const void* data, size_t size) {
    if (!easy_) {
      return;
    }
    // Send the body at once instead of waiting for "100 Continue".
    AddHeader("Expect:");
    curl_easy_setopt(easy_, CURLOPT_POSTFIELDSIZE_LARGE,
                     static_cast<curl_off_t>(size));
    curl_easy_setopt(easy_, CURLOPT_POSTFIELDS,
                     size ? static_cast<const char*>(data) : "");
  }

  HttpResponse Perform() {
    if (easy_) {
      Finish(curl_easy_perform(easy_));
    }
    return TakeResponse();
  }

  void Finish(CURLcode code) {
    if (code != CURLE_OK) {
      response_.body.clear();
      response_.error = Cancelled() ? "Canceled"
                        : error_buffer_[0] ? error_buffer_
                                           : curl_easy_strerror(code);
      return;
    }
    long status = 0;
    curl_easy_getinfo(easy_, CURLINFO_RESPONSE_CODE, &status);
    response_.status_code = static_cast<int32_t>(status);
  }

  HttpResponse TakeResponse() { return std::move(response_); }

 private:
  bool Cancelled() const { return g_cancel_generation.load() != generation_; }

  static size_t OnBody(char* data, size_t size, size_t count, void* self) {
    auto& body = static_cast<Transfer*>(self)->response_.body;
    body.insert(body.end(), data, data + size * count);
    return size * count;
  }

  static int OnProgress(void* self, curl_off_t, curl_off_t, curl_off_t,
                        curl_off_t) {
    return static_cast<Transfer*>(self)->Cancelled() ? 1 : 0;
  }

  const uint64_t generation_;
  CURL* easy_ = nullptr;
  curl_slist* headers_ = nullptr;
  char error_buffer_[CURL_ERROR_SIZE] = {};
  HttpResponse response_;
};

std::unique_ptr<Transfer> MakeGet(const std::string& url, uint32_t timeout_sec,
                                  const char* accept) {
  const long call = timeout_sec ? static_cast<long>(timeout_sec)
                                : kCallTimeoutSec;
  auto transfer = std::make_unique<Transfer>(
      url, std::min(call, kConnectTimeoutSec), call);
  transfer->AddHeader(accept);
  return transfer;
}

}  // namespace

response_data ToResponseData(const HttpResponse& res) {
  response_data out = {};
  out.http_code =
      static_cast<uint64_t>(res.status_code > 0 ? res.status_code : 0);
  if (!res.body.empty()) {
    out.backing = std::make_shared<std::vector<uint8_t>>(res.body.size() + 1);
    std::memcpy(out.backing->data(), res.body.data(), res.body.size());
    (*out.backing)[res.body.size()] = '\0';
    out.response = reinterpret_cast<char*>(out.backing->data());
    out.size = res.body.size();
  }
  return out;
}

HttpResponse HttpClient::Get(const std::string& url, uint32_t timeout_sec) {
  return MakeGet(url, timeout_sec,
                 "Accept: application/json, application/octet-stream, */*")
      ->Perform();
}

HttpResponse HttpClient::PostJson(const std::string& url,
                                  const std::string& json_body) {
  Transfer transfer(url, kConnectTimeoutSec, kCallTimeoutSec);
  transfer.AddHeader("Content-Type: application/json; charset=utf-8");
  transfer.AddHeader("Accept: application/json");
  transfer.SetBody(json_body.data(), json_body.size());
  return transfer.Perform();
}

HttpResponse HttpClient::PostBinary(const std::string& url,
                                    const uint8_t* data, size_t size) {
  Transfer transfer(url, kConnectTimeoutSec, kCallTimeoutSec);
  transfer.AddHeader("Content-Type: application/x-www-form-urlencoded");
  transfer.SetBody(data, size);
  return transfer.Perform();
}

HttpResponse HttpClient::Delete(const std::string& url) {
  Transfer transfer(url, kShortConnectTimeoutSec, kShortCallTimeoutSec);
  transfer.AddHeader("Content-Type: application/json");
  transfer.AddHeader("Accept: application/json");
  if (transfer.easy()) {
    curl_easy_setopt(transfer.easy(), CURLOPT_CUSTOMREQUEST, "DELETE");
  }
  return transfer.Perform();
}

bool HttpClient::Heartbeat(const std::string& url) {
  Transfer transfer(url, kShortConnectTimeoutSec, kShortCallTimeoutSec);
  if (transfer.easy()) {
    curl_easy_setopt(transfer.easy(), CURLOPT_NOBODY, 1L);
  }
  const HttpResponse res = transfer.Perform();
  return !res.has_error() && res.status_code >= 200 && res.status_code <= 399;
}

void HttpClient::CancelAll() { ++g_cancel_generation; }

// No curl_global_cleanup(): other threads may still be inside libcurl.
void HttpClient::Shutdown() { CancelAll(); }

std::vector<HttpResponse> HttpClient::GetMulti(
    const std::vector<std::string>& urls, uint32_t per_request_timeout_sec) {
  if (urls.empty()) {
    return {};
  }
  EnsureGlobalInit();

  std::vector<std::unique_ptr<Transfer>> transfers;
  transfers.reserve(urls.size());
  for (const auto& url : urls) {
    transfers.push_back(MakeGet(url, per_request_timeout_sec,
                                "Accept: application/octet-stream, */*"));
  }

  CURLM* multi = curl_multi_init();
  std::vector<bool> finished(urls.size(), false);
  if (multi) {
    for (const auto& transfer : transfers) {
      if (transfer->easy()) {
        curl_multi_add_handle(multi, transfer->easy());
      }
    }
    int running = 0;
    do {
      if (curl_multi_perform(multi, &running) != CURLM_OK) {
        break;
      }
      if (running &&
          curl_multi_poll(multi, nullptr, 0, 100, nullptr) != CURLM_OK) {
        break;
      }
    } while (running);

    int remaining = 0;
    while (const CURLMsg* message = curl_multi_info_read(multi, &remaining)) {
      if (message->msg != CURLMSG_DONE) {
        continue;
      }
      for (size_t i = 0; i < transfers.size(); ++i) {
        if (transfers[i]->easy() == message->easy_handle) {
          transfers[i]->Finish(message->data.result);
          finished[i] = true;
          break;
        }
      }
    }
  }

  std::vector<HttpResponse> out;
  out.reserve(urls.size());
  for (size_t i = 0; i < transfers.size(); ++i) {
    if (multi && transfers[i]->easy()) {
      curl_multi_remove_handle(multi, transfers[i]->easy());
    }
    HttpResponse res = transfers[i]->TakeResponse();
    if (!finished[i] && !res.has_error()) {
      res.body.clear();
      res.error = "Request did not complete";
    }
    out.push_back(std::move(res));
  }
  if (multi) {
    curl_multi_cleanup(multi);
  }
  return out;
}

}  // namespace kernel
}  // namespace xe
