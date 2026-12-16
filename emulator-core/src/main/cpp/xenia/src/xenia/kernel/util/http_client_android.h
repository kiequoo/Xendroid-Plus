/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_UTIL_HTTP_CLIENT_ANDROID_H_
#define XENIA_KERNEL_UTIL_HTTP_CLIENT_ANDROID_H_

#include <cstdint>
#include <string>
#include <vector>

#if defined(__ANDROID__)
#include <jni.h>
#endif

#include "xenia/kernel/util/net_utils.h"

namespace xe {
namespace kernel {

struct HttpResponse {
  int32_t status_code = 0;
  std::vector<uint8_t> body;
  std::string error;

  bool has_error() const { return !error.empty(); }
};

class HttpClient {
 public:
#if defined(__ANDROID__)
  // Must be called from a thread with the app ClassLoader (e.g. JNI_OnLoad)
  // so background threads can call XLiveHttpBridge without FindClass failing.
  static void InitJni(JNIEnv* env);
#endif

  static HttpResponse Get(const std::string& url, uint32_t timeout_sec = 0);
  static HttpResponse PostJson(const std::string& url,
                               const std::string& json_body);
  static HttpResponse PostBinary(const std::string& url, const uint8_t* data,
                                 size_t size);
  static HttpResponse Delete(const std::string& url);
  static bool Heartbeat(const std::string& url);
  static void CancelAll();
  static void Shutdown();
  static std::vector<HttpResponse> GetMulti(
      const std::vector<std::string>& urls,
      uint32_t per_request_timeout_sec = 0);
};

// Converts an HttpResponse into a null-terminated, ref-counted response_data.
response_data ToResponseData(const HttpResponse& res);

}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_UTIL_HTTP_CLIENT_ANDROID_H_
