/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/util/http_client_android.h"

#include <atomic>
#include <cstring>
#include <mutex>

#include "xenia/base/logging.h"
#include "xenia/base/string.h"
#include "xenia/kernel/util/jni_worker_pool.h"

#if defined(__ANDROID__)
extern JavaVM* g_jvm;
#endif

namespace xe {
namespace kernel {

response_data ToResponseData(const HttpResponse& res) {
  response_data out = {};
  out.http_code = static_cast<uint64_t>(res.status_code > 0 ? res.status_code : 0);
  if (!res.body.empty()) {
    out.backing = std::make_shared<std::vector<uint8_t>>(res.body.size() + 1);
    std::memcpy(out.backing->data(), res.body.data(), res.body.size());
    (*out.backing)[res.body.size()] = '\0';
    out.response = reinterpret_cast<char*>(out.backing->data());
    out.size = res.body.size();
  }
  return out;
}

#if defined(__ANDROID__)

namespace {

class ScopedJniEnv {
 public:
  ScopedJniEnv() {
    if (!g_jvm) {
      return;
    }
    const jint rc =
        g_jvm->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_1_6);
    if (rc == JNI_EDETACHED) {
      if (g_jvm->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
        attached_ = true;
      } else {
        env_ = nullptr;
      }
    } else if (rc != JNI_OK) {
      env_ = nullptr;
    }
  }

  ~ScopedJniEnv() {
    if (attached_ && g_jvm) {
      g_jvm->DetachCurrentThread();
    }
  }

  JNIEnv* get() const { return env_; }
  explicit operator bool() const { return env_ != nullptr; }

 private:
  JNIEnv* env_ = nullptr;
  bool attached_ = false;
};

struct BridgeJniCache {
  std::mutex init_mutex;
  std::atomic<bool> initialized{false};
  jclass bridge_cls = nullptr;
  jclass response_cls = nullptr;
  jclass string_cls = nullptr;
  jmethodID mid_get = nullptr;
  jmethodID mid_post_json = nullptr;
  jmethodID mid_post_binary = nullptr;
  jmethodID mid_delete = nullptr;
  jmethodID mid_heartbeat = nullptr;
  jmethodID mid_get_multi = nullptr;
  jmethodID mid_cancel_all = nullptr;
  jfieldID fid_status_code = nullptr;
  jfieldID fid_body = nullptr;
  jfieldID fid_error = nullptr;
};

BridgeJniCache& GetBridgeCache() {
  static BridgeJniCache cache;
  return cache;
}

std::atomic<util::NativeWorkerPool*> g_http_pool{nullptr};
std::atomic<util::NativeWorkerPool*> g_cancel_pool{nullptr};
std::mutex g_pool_init_mutex;
bool g_shutdown_started = false;

bool ClearException(JNIEnv* env);
bool EnsureBridgeInit(JNIEnv* env);

void AttachWorkerThread(const char* thread_name) {
  if (!g_jvm) {
    return;
  }
  JNIEnv* env = nullptr;
  if (g_jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) ==
      JNI_EDETACHED) {
    JavaVMAttachArgs args{JNI_VERSION_1_6, thread_name, nullptr};
    g_jvm->AttachCurrentThread(&env, &args);
  }
}

void DetachWorkerThread() {
  if (!g_jvm) {
    return;
  }
  JNIEnv* env = nullptr;
  if (g_jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) {
    g_jvm->DetachCurrentThread();
  }
}

util::NativeWorkerPool* GetOrCreatePool(
    std::atomic<util::NativeWorkerPool*>& slot, size_t thread_count,
    const char* thread_name) {
  std::lock_guard<std::mutex> lock(g_pool_init_mutex);
  if (g_shutdown_started) {
    return nullptr;
  }
  if (auto* existing = slot.load(std::memory_order_relaxed)) {
    return existing;
  }
  auto* created = new util::NativeWorkerPool(
      thread_count, [thread_name]() { AttachWorkerThread(thread_name); },
      []() { DetachWorkerThread(); });
  slot.store(created, std::memory_order_release);
  return created;
}

template <typename Fn, typename FallbackFn>
auto RunOnHttpPool(Fn&& fn, FallbackFn&& fallback) {
  auto* pool = GetOrCreatePool(g_http_pool, 4, "XeniaHttpWorker");
  if (!pool) {
    return fallback();
  }
  return pool->RunOrFallback(
      [fn = std::forward<Fn>(fn), fallback]() mutable {
        ScopedJniEnv jni;
        if (!jni || !EnsureBridgeInit(jni.get())) {
          return fallback();
        }
        JNIEnv* env = jni.get();
        const bool pushed = (env->PushLocalFrame(32) == JNI_OK);
        if (!pushed) {
          ClearException(env);
        }
        auto result = fn(env);
        if (pushed) {
          env->PopLocalFrame(nullptr);
        }
        return result;
      },
      fallback);
}

bool ClearException(JNIEnv* env) {
  if (env->ExceptionCheck()) {
    env->ExceptionClear();
    return true;
  }
  return false;
}

jstring StdStringToJString(JNIEnv* env, const std::string& str) {
  std::u16string u16 = xe::to_utf16(str);
  return env->NewString(reinterpret_cast<const jchar*>(u16.data()),
                        static_cast<jsize>(u16.size()));
}

std::string JStringToStdString(JNIEnv* env, jstring jstr) {
  if (!jstr) {
    return {};
  }
  const jchar* chars = env->GetStringChars(jstr, nullptr);
  const jsize len = env->GetStringLength(jstr);
  if (!chars) {
    ClearException(env);
    return {};
  }
  std::string out = xe::to_utf8(
      std::u16string_view(reinterpret_cast<const char16_t*>(chars),
                          static_cast<size_t>(len)));
  env->ReleaseStringChars(jstr, chars);
  return out;
}

bool EnsureBridgeInit(JNIEnv* env) {
  auto& cache = GetBridgeCache();
  if (cache.initialized.load(std::memory_order_acquire)) {
    return true;
  }
  if (!env) {
    return false;
  }
  HttpClient::InitJni(env);
  return cache.initialized.load(std::memory_order_acquire);
}

HttpResponse ParseJavaHttpResponse(JNIEnv* env, jobject jresp) {
  HttpResponse res;
  auto& cache = GetBridgeCache();
  if (!jresp) {
    res.error = "Null HttpResponse from XLiveHttpBridge";
    return res;
  }

  res.status_code = env->GetIntField(jresp, cache.fid_status_code);
  auto jbody =
      static_cast<jbyteArray>(env->GetObjectField(jresp, cache.fid_body));
  if (jbody) {
    const jsize len = env->GetArrayLength(jbody);
    if (len > 0) {
      res.body.resize(static_cast<size_t>(len));
      env->GetByteArrayRegion(jbody, 0, len,
                              reinterpret_cast<jbyte*>(res.body.data()));
    }
    env->DeleteLocalRef(jbody);
  }

  auto jerr = static_cast<jstring>(env->GetObjectField(jresp, cache.fid_error));
  if (jerr) {
    res.error = JStringToStdString(env, jerr);
    env->DeleteLocalRef(jerr);
  }

  ClearException(env);
  return res;
}

}  // namespace

void HttpClient::InitJni(JNIEnv* env) {
  if (!env) {
    return;
  }
  auto& cache = GetBridgeCache();
  std::lock_guard<std::mutex> lock(cache.init_mutex);
  if (cache.initialized.load(std::memory_order_relaxed)) {
    return;
  }

  jclass local_bridge = env->FindClass("xendroid/emulator/XLiveHttpBridge");
  jclass local_resp = env->FindClass("xendroid/emulator/HttpResponse");
  jclass local_str = env->FindClass("java/lang/String");
  if (!local_bridge || !local_resp || !local_str || ClearException(env)) {
    if (local_bridge) env->DeleteLocalRef(local_bridge);
    if (local_resp) env->DeleteLocalRef(local_resp);
    if (local_str) env->DeleteLocalRef(local_str);
    XELOGE("HttpClient::InitJni: failed to resolve XLiveHttpBridge classes");
    return;
  }

  cache.bridge_cls = static_cast<jclass>(env->NewGlobalRef(local_bridge));
  cache.response_cls = static_cast<jclass>(env->NewGlobalRef(local_resp));
  cache.string_cls = static_cast<jclass>(env->NewGlobalRef(local_str));
  env->DeleteLocalRef(local_bridge);
  env->DeleteLocalRef(local_resp);
  env->DeleteLocalRef(local_str);

  if (!cache.bridge_cls || !cache.response_cls || !cache.string_cls) {
    if (cache.bridge_cls) {
      env->DeleteGlobalRef(cache.bridge_cls);
      cache.bridge_cls = nullptr;
    }
    if (cache.response_cls) {
      env->DeleteGlobalRef(cache.response_cls);
      cache.response_cls = nullptr;
    }
    if (cache.string_cls) {
      env->DeleteGlobalRef(cache.string_cls);
      cache.string_cls = nullptr;
    }
    XELOGE("HttpClient::InitJni: failed to create GlobalRefs");
    return;
  }

  cache.mid_get = env->GetStaticMethodID(
      cache.bridge_cls, "get",
      "(Ljava/lang/String;I)Lxendroid/emulator/HttpResponse;");
  cache.mid_post_json = env->GetStaticMethodID(
      cache.bridge_cls, "postJson",
      "(Ljava/lang/String;Ljava/lang/String;)Lxendroid/emulator/HttpResponse;");
  cache.mid_post_binary = env->GetStaticMethodID(
      cache.bridge_cls, "postBinary",
      "(Ljava/lang/String;[B)Lxendroid/emulator/HttpResponse;");
  cache.mid_delete = env->GetStaticMethodID(
      cache.bridge_cls, "delete",
      "(Ljava/lang/String;)Lxendroid/emulator/HttpResponse;");
  cache.mid_heartbeat = env->GetStaticMethodID(cache.bridge_cls, "heartbeat",
                                               "(Ljava/lang/String;)Z");
  cache.mid_get_multi = env->GetStaticMethodID(
      cache.bridge_cls, "getMulti",
      "([Ljava/lang/String;I)[Lxendroid/emulator/HttpResponse;");
  cache.mid_cancel_all =
      env->GetStaticMethodID(cache.bridge_cls, "cancelAll", "()V");

  cache.fid_status_code = env->GetFieldID(cache.response_cls, "statusCode", "I");
  cache.fid_body = env->GetFieldID(cache.response_cls, "body", "[B");
  cache.fid_error =
      env->GetFieldID(cache.response_cls, "error", "Ljava/lang/String;");

  if (ClearException(env) || !cache.mid_get || !cache.mid_post_json ||
      !cache.mid_post_binary || !cache.mid_delete || !cache.mid_heartbeat ||
      !cache.mid_get_multi || !cache.mid_cancel_all || !cache.fid_status_code ||
      !cache.fid_body || !cache.fid_error) {
    env->DeleteGlobalRef(cache.bridge_cls);
    env->DeleteGlobalRef(cache.response_cls);
    env->DeleteGlobalRef(cache.string_cls);
    cache.bridge_cls = nullptr;
    cache.response_cls = nullptr;
    cache.string_cls = nullptr;
    XELOGE("HttpClient::InitJni: failed to resolve XLiveHttpBridge members");
    return;
  }

  cache.initialized.store(true, std::memory_order_release);
}

HttpResponse HttpClient::Get(const std::string& url, uint32_t timeout_sec) {
  auto unavailable = []() {
    HttpResponse res;
    res.error = "JNI environment unavailable";
    return res;
  };
  return RunOnHttpPool(
      [&url, timeout_sec](JNIEnv* env) {
        HttpResponse res;
        auto& cache = GetBridgeCache();

        jstring jurl = StdStringToJString(env, url);
        if (!jurl) {
          ClearException(env);
          res.error = "Failed to allocate URL string";
          return res;
        }

        jobject jresp = env->CallStaticObjectMethod(
            cache.bridge_cls, cache.mid_get, jurl,
            static_cast<jint>(timeout_sec));
        env->DeleteLocalRef(jurl);
        if (ClearException(env)) {
          if (jresp) env->DeleteLocalRef(jresp);
          res.error = "Java exception in XLiveHttpBridge.get";
          return res;
        }

        res = ParseJavaHttpResponse(env, jresp);
        if (jresp) {
          env->DeleteLocalRef(jresp);
        }
        return res;
      },
      unavailable);
}

HttpResponse HttpClient::PostJson(const std::string& url,
                                  const std::string& json_body) {
  auto unavailable = []() {
    HttpResponse res;
    res.error = "JNI environment unavailable";
    return res;
  };
  return RunOnHttpPool(
      [&url, &json_body](JNIEnv* env) {
        HttpResponse res;
        auto& cache = GetBridgeCache();

        jstring jurl = StdStringToJString(env, url);
        jstring jbody = StdStringToJString(env, json_body);
        if (!jurl || !jbody) {
          if (jurl) env->DeleteLocalRef(jurl);
          if (jbody) env->DeleteLocalRef(jbody);
          ClearException(env);
          res.error = "Failed to allocate JNI strings";
          return res;
        }

        jobject jresp = env->CallStaticObjectMethod(
            cache.bridge_cls, cache.mid_post_json, jurl, jbody);
        env->DeleteLocalRef(jurl);
        env->DeleteLocalRef(jbody);
        if (ClearException(env)) {
          if (jresp) env->DeleteLocalRef(jresp);
          res.error = "Java exception in XLiveHttpBridge.postJson";
          return res;
        }

        res = ParseJavaHttpResponse(env, jresp);
        if (jresp) {
          env->DeleteLocalRef(jresp);
        }
        return res;
      },
      unavailable);
}

HttpResponse HttpClient::PostBinary(const std::string& url, const uint8_t* data,
                                    size_t size) {
  auto unavailable = []() {
    HttpResponse res;
    res.error = "JNI environment unavailable";
    return res;
  };
  return RunOnHttpPool(
      [&url, data, size](JNIEnv* env) {
        HttpResponse res;
        auto& cache = GetBridgeCache();

        jstring jurl = StdStringToJString(env, url);
        jbyteArray jdata = env->NewByteArray(static_cast<jsize>(size));
        if (!jurl || !jdata) {
          if (jurl) env->DeleteLocalRef(jurl);
          if (jdata) env->DeleteLocalRef(jdata);
          ClearException(env);
          res.error = "Failed to allocate JNI binary buffer";
          return res;
        }
        if (size > 0 && data) {
          env->SetByteArrayRegion(jdata, 0, static_cast<jsize>(size),
                                  reinterpret_cast<const jbyte*>(data));
        }

        jobject jresp = env->CallStaticObjectMethod(
            cache.bridge_cls, cache.mid_post_binary, jurl, jdata);
        env->DeleteLocalRef(jurl);
        env->DeleteLocalRef(jdata);
        if (ClearException(env)) {
          if (jresp) env->DeleteLocalRef(jresp);
          res.error = "Java exception in XLiveHttpBridge.postBinary";
          return res;
        }

        res = ParseJavaHttpResponse(env, jresp);
        if (jresp) {
          env->DeleteLocalRef(jresp);
        }
        return res;
      },
      unavailable);
}

HttpResponse HttpClient::Delete(const std::string& url) {
  auto unavailable = []() {
    HttpResponse res;
    res.error = "JNI environment unavailable";
    return res;
  };
  return RunOnHttpPool(
      [&url](JNIEnv* env) {
        HttpResponse res;
        auto& cache = GetBridgeCache();

        jstring jurl = StdStringToJString(env, url);
        if (!jurl) {
          ClearException(env);
          res.error = "Failed to allocate URL string";
          return res;
        }

        jobject jresp = env->CallStaticObjectMethod(cache.bridge_cls,
                                                    cache.mid_delete, jurl);
        env->DeleteLocalRef(jurl);
        if (ClearException(env)) {
          if (jresp) env->DeleteLocalRef(jresp);
          res.error = "Java exception in XLiveHttpBridge.delete";
          return res;
        }

        res = ParseJavaHttpResponse(env, jresp);
        if (jresp) {
          env->DeleteLocalRef(jresp);
        }
        return res;
      },
      unavailable);
}

bool HttpClient::Heartbeat(const std::string& url) {
  return RunOnHttpPool(
      [&url](JNIEnv* env) {
        auto& cache = GetBridgeCache();

        jstring jurl = StdStringToJString(env, url);
        if (!jurl) {
          ClearException(env);
          return false;
        }

        jboolean ok = env->CallStaticBooleanMethod(cache.bridge_cls,
                                                   cache.mid_heartbeat, jurl);
        env->DeleteLocalRef(jurl);
        if (ClearException(env)) {
          return false;
        }
        return ok == JNI_TRUE;
      },
      []() { return false; });
}

std::vector<HttpResponse> HttpClient::GetMulti(
    const std::vector<std::string>& urls, uint32_t per_request_timeout_sec) {
  if (urls.empty()) {
    return {};
  }
  auto unavailable = [&urls]() {
    std::vector<HttpResponse> out(urls.size());
    for (auto& r : out) {
      r.error = "JNI environment unavailable";
    }
    return out;
  };
  return RunOnHttpPool(
      [&urls, per_request_timeout_sec](JNIEnv* env) {
        std::vector<HttpResponse> out(urls.size());
        auto& cache = GetBridgeCache();

        jobjectArray jurls = env->NewObjectArray(
            static_cast<jsize>(urls.size()), cache.string_cls, nullptr);
        if (!jurls) {
          ClearException(env);
          return out;
        }
        for (size_t i = 0; i < urls.size(); ++i) {
          jstring jurl = StdStringToJString(env, urls[i]);
          if (!jurl) {
            ClearException(env);
            env->DeleteLocalRef(jurls);
            for (auto& r : out) {
              r.error = "Failed to allocate URL string";
            }
            return out;
          }
          env->SetObjectArrayElement(jurls, static_cast<jsize>(i), jurl);
          env->DeleteLocalRef(jurl);
          if (ClearException(env)) {
            env->DeleteLocalRef(jurls);
            for (auto& r : out) {
              r.error = "Java exception populating URL array";
            }
            return out;
          }
        }

        auto jresps = static_cast<jobjectArray>(env->CallStaticObjectMethod(
            cache.bridge_cls, cache.mid_get_multi, jurls,
            static_cast<jint>(per_request_timeout_sec)));
        env->DeleteLocalRef(jurls);
        if (ClearException(env) || !jresps) {
          if (jresps) env->DeleteLocalRef(jresps);
          return out;
        }

        const jsize len = env->GetArrayLength(jresps);
        const size_t count =
            std::min<size_t>(urls.size(), static_cast<size_t>(len));
        for (size_t i = 0; i < count; ++i) {
          const bool pushed = (env->PushLocalFrame(16) == JNI_OK);
          if (!pushed) {
            ClearException(env);
          }
          jobject jresp =
              env->GetObjectArrayElement(jresps, static_cast<jsize>(i));
          if (ClearException(env)) {
            if (jresp) env->DeleteLocalRef(jresp);
            if (pushed) env->PopLocalFrame(nullptr);
            continue;
          }
          out[i] = ParseJavaHttpResponse(env, jresp);
          if (pushed) {
            env->PopLocalFrame(nullptr);
          } else if (jresp) {
            env->DeleteLocalRef(jresp);
          }
        }
        env->DeleteLocalRef(jresps);
        return out;
      },
      unavailable);
}

void HttpClient::CancelAll() {
  auto* cancel_pool = GetOrCreatePool(g_cancel_pool, 1, "XeniaHttpCancel");
  if (!cancel_pool) {
    return;
  }
  cancel_pool->RunVoid([]() {
    ScopedJniEnv jni;
    if (!jni || !EnsureBridgeInit(jni.get())) {
      return;
    }
    JNIEnv* env = jni.get();
    const bool pushed = (env->PushLocalFrame(8) == JNI_OK);
    if (!pushed) {
      ClearException(env);
    }
    auto& cache = GetBridgeCache();
    env->CallStaticVoidMethod(cache.bridge_cls, cache.mid_cancel_all);
    ClearException(env);
    if (pushed) {
      env->PopLocalFrame(nullptr);
    }
  });
}

void HttpClient::Shutdown() {
  CancelAll();
  {
    std::lock_guard<std::mutex> lock(g_pool_init_mutex);
    g_shutdown_started = true;
  }
  if (auto* http_pool = g_http_pool.load(std::memory_order_acquire)) {
    http_pool->Shutdown();
  }
  if (auto* cancel_pool = g_cancel_pool.load(std::memory_order_acquire)) {
    cancel_pool->Shutdown();
  }
}

#else

HttpResponse HttpClient::Get(const std::string&, uint32_t) {
  return {0, {}, "HttpClient unavailable on non-Android host"};
}

HttpResponse HttpClient::PostJson(const std::string&, const std::string&) {
  return {0, {}, "HttpClient unavailable on non-Android host"};
}

HttpResponse HttpClient::PostBinary(const std::string&, const uint8_t*, size_t) {
  return {0, {}, "HttpClient unavailable on non-Android host"};
}

HttpResponse HttpClient::Delete(const std::string&) {
  return {0, {}, "HttpClient unavailable on non-Android host"};
}

bool HttpClient::Heartbeat(const std::string&) { return false; }

void HttpClient::CancelAll() {}

void HttpClient::Shutdown() {}

std::vector<HttpResponse> HttpClient::GetMulti(
    const std::vector<std::string>& urls, uint32_t) {
  return std::vector<HttpResponse>(urls.size());
}

#endif

}  // namespace kernel
}  // namespace xe
