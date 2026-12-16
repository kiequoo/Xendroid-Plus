/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2026 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#ifndef XENIA_KERNEL_NET_XLIVE_INIT_CONTROLLER_H_
#define XENIA_KERNEL_NET_XLIVE_INIT_CONTROLLER_H_

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <string_view>
#include <thread>
#include <utility>

namespace xe {
namespace kernel {
namespace net {

/**
 * Normalizes a raw `api_address` / `api_list` configuration string by selecting
 * the first comma-separated segment, trimming ASCII whitespace, falling back to
 * `fallback` when empty, and ensuring a trailing `'/'`. Never mutates caller storage.
 */
inline std::string NormalizeApiAddress(std::string_view raw,
                                       std::string_view fallback) {
  const size_t comma = raw.find(',');
  std::string_view first =
      (comma == std::string_view::npos) ? raw : raw.substr(0, comma);

  auto is_space = [](unsigned char c) {
    return c == ' ' || c == '\t' || c == '\r' || c == '\n';
  };
  while (!first.empty() && is_space(static_cast<unsigned char>(first.front()))) {
    first.remove_prefix(1);
  }
  while (!first.empty() && is_space(static_cast<unsigned char>(first.back()))) {
    first.remove_suffix(1);
  }

  std::string out = first.empty() ? std::string(fallback) : std::string(first);
  if (!out.empty() && out.back() != '/') {
    out.push_back('/');
  }
  return out;
}

/**
 * Thread-safe coordinator for asynchronous XLiveAPI initialization,
 * transient cancellation (e.g. Offline mode / title switch), and permanent
 * shutdown teardown.
 */
class XLiveInitController {
 public:
  XLiveInitController() = default;
  XLiveInitController(const XLiveInitController&) = delete;
  XLiveInitController& operator=(const XLiveInitController&) = delete;

  ~XLiveInitController() {
    Stop(true, []() {});
  }

  bool IsShutdownRequested() const {
    return shutdown_requested_.load(std::memory_order_acquire);
  }

  bool IsCancelled() const {
    return shutdown_requested_.load(std::memory_order_acquire) ||
           init_cancel_requested_.load(std::memory_order_acquire);
  }

  bool IsInitInProgress() const {
    return init_in_progress_.load(std::memory_order_acquire);
  }

  template <typename Fn>
  bool StartAsync(Fn&& fn) {
    if (shutdown_requested_.load(std::memory_order_acquire) ||
        init_in_progress_.load(std::memory_order_acquire)) {
      return false;
    }

    std::lock_guard<std::mutex> lock(thread_mutex_);
    if (shutdown_requested_.load(std::memory_order_acquire) ||
        init_in_progress_.load(std::memory_order_acquire)) {
      return false;
    }
    if (init_thread_.joinable() &&
        init_thread_.get_id() != std::this_thread::get_id()) {
      init_thread_.join();
    }

    init_cancel_requested_.store(false, std::memory_order_release);
    init_in_progress_.store(true, std::memory_order_release);
    try {
      init_thread_ = std::thread([this, task = std::forward<Fn>(fn)]() mutable {
        struct ScopeReset {
          std::atomic<bool>& flag;
          ~ScopeReset() { flag.store(false, std::memory_order_release); }
        } reset{init_in_progress_};
        task();
      });
    } catch (...) {
      init_in_progress_.store(false, std::memory_order_release);
      throw;
    }
    return true;
  }

  template <typename CancelFn>
  void Stop(bool permanent_shutdown, CancelFn&& on_cancel) {
    bool should_cancel = false;
    if (permanent_shutdown) {
      should_cancel =
          !shutdown_requested_.exchange(true, std::memory_order_acq_rel);
    } else {
      init_cancel_requested_.store(true, std::memory_order_release);
    }

    if (should_cancel || init_in_progress_.load(std::memory_order_acquire)) {
      on_cancel();
    }

    std::lock_guard<std::mutex> lock(thread_mutex_);
    if (init_thread_.joinable() &&
        init_thread_.get_id() != std::this_thread::get_id()) {
      if (!permanent_shutdown) {
        init_cancel_requested_.store(true, std::memory_order_release);
      }
      if (init_in_progress_.load(std::memory_order_acquire)) {
        on_cancel();
      }
      init_thread_.join();
    }

    if (!permanent_shutdown) {
      init_cancel_requested_.store(false, std::memory_order_release);
    }
  }

 private:
  std::atomic<bool> shutdown_requested_{false};
  std::atomic<bool> init_cancel_requested_{false};
  std::atomic<bool> init_in_progress_{false};
  std::mutex thread_mutex_;
  std::thread init_thread_;
};

struct XLiveMaintenanceStepInput {
  bool network_enabled = false;
  bool init_pending = false;
  int32_t desired_mode = 0;
  int32_t current_mode = 0;
  bool connected_to_server = false;
  bool heartbeat_tick = false;
};

enum class XLiveMaintenanceAction {
  kNone,
  kAttemptReconnect,
  kDowngradeToLan,
};

/**
 * Tracks backend reachability and exponential reconnect backoff for
 * UserTracker::PeriodicMaintenance() without relying on iteration_count == 0.
 */
class XLiveMaintenanceController {
 public:
  static constexpr uint32_t kMaxReconnectBackoffTicks = 16;

  static uint32_t BackoffTicksForFailures(uint32_t failures) {
    if (failures == 0) {
      return 0;
    }
    const uint32_t shift = std::min(failures - 1, uint32_t{4});
    return std::min(uint32_t{1} << shift, kMaxReconnectBackoffTicks);
  }

  template <typename HeartbeatFn>
  XLiveMaintenanceAction Step(const XLiveMaintenanceStepInput& in,
                              HeartbeatFn&& probe_heartbeat) {
    if (!in.network_enabled || in.desired_mode == 0 || in.init_pending) {
      return XLiveMaintenanceAction::kNone;
    }

    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (in.connected_to_server) {
        backend_available_ = true;
      }
    }

    if (!in.heartbeat_tick) {
      return XLiveMaintenanceAction::kNone;
    }

    const bool heartbeat_ok = probe_heartbeat();

    std::lock_guard<std::mutex> lock(mutex_);
    if (heartbeat_ok) {
      const bool needs_reconnect =
          !in.connected_to_server || in.current_mode != in.desired_mode;
      if (!needs_reconnect) {
        backend_available_ = in.connected_to_server;
        consecutive_reconnect_failures_ = 0;
        skipped_reconnect_ticks_ = 0;
        return XLiveMaintenanceAction::kNone;
      }

      const uint32_t required_skips =
          BackoffTicksForFailures(consecutive_reconnect_failures_);
      if (skipped_reconnect_ticks_ < required_skips) {
        ++skipped_reconnect_ticks_;
        return XLiveMaintenanceAction::kNone;
      }
      skipped_reconnect_ticks_ = 0;
      return XLiveMaintenanceAction::kAttemptReconnect;
    }

    consecutive_reconnect_failures_ = 0;
    skipped_reconnect_ticks_ = 0;
    if (in.connected_to_server && backend_available_) {
      return XLiveMaintenanceAction::kDowngradeToLan;
    }
    return XLiveMaintenanceAction::kNone;
  }

  void RecordReconnectResult(bool switched_to_desired,
                             bool now_connected_to_server) {
    std::lock_guard<std::mutex> lock(mutex_);
    backend_available_ = now_connected_to_server;
    if (switched_to_desired && now_connected_to_server) {
      consecutive_reconnect_failures_ = 0;
      skipped_reconnect_ticks_ = 0;
    } else {
      if (consecutive_reconnect_failures_ < 32) {
        ++consecutive_reconnect_failures_;
      }
      skipped_reconnect_ticks_ = 0;
    }
  }

  void RecordDowngradeResult(bool now_connected_to_server) {
    std::lock_guard<std::mutex> lock(mutex_);
    backend_available_ = now_connected_to_server;
  }

  void Reset() {
    std::lock_guard<std::mutex> lock(mutex_);
    backend_available_ = false;
    consecutive_reconnect_failures_ = 0;
    skipped_reconnect_ticks_ = 0;
  }

  bool IsBackendAvailable() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return backend_available_;
  }

  uint32_t ConsecutiveReconnectFailures() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return consecutive_reconnect_failures_;
  }

 private:
  mutable std::mutex mutex_;
  bool backend_available_ = false;
  uint32_t consecutive_reconnect_failures_ = 0;
  uint32_t skipped_reconnect_ticks_ = 0;
};

}  // namespace net
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_NET_XLIVE_INIT_CONTROLLER_H_
