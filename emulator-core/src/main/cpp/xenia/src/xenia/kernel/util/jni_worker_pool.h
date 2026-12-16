/**
 * Persistent native POSIX worker pool for JNI calls that may originate from
 * cooperative Xenia guest fibers. Running ART JNI attachment on guest fibers
 * triggers SIGABRT in ArtThread/FindStackTop due to custom fiber stacks.
 */

#ifndef XENIA_KERNEL_UTIL_JNI_WORKER_POOL_H_
#define XENIA_KERNEL_UTIL_JNI_WORKER_POOL_H_

#include <algorithm>
#include <condition_variable>
#include <cstddef>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>
#include <type_traits>
#include <utility>
#include <vector>

namespace xe {
namespace kernel {
namespace util {

class NativeWorkerPool {
 public:
  explicit NativeWorkerPool(size_t thread_count = 1,
                            std::function<void()> on_thread_start = {},
                            std::function<void()> on_thread_exit = {})
      : thread_count_(std::max<size_t>(1, thread_count)),
        on_thread_start_(std::move(on_thread_start)),
        on_thread_exit_(std::move(on_thread_exit)) {}

  ~NativeWorkerPool() { Shutdown(); }

  NativeWorkerPool(const NativeWorkerPool&) = delete;
  NativeWorkerPool& operator=(const NativeWorkerPool&) = delete;

  bool IsCurrentThreadWorker() const {
    const auto& active = ActivePoolsForThisThread();
    return std::find(active.begin(), active.end(), this) != active.end();
  }

  template <typename Fn, typename FallbackFn>
  auto RunOrFallback(Fn&& fn, FallbackFn&& fallback)
      -> std::invoke_result_t<Fn> {
    using Result = std::invoke_result_t<Fn>;
    if (IsCurrentThreadWorker()) {
      return fn();
    }

    struct WaitState {
      std::mutex mutex;
      std::condition_variable cv;
      bool done = false;
      std::optional<Result> result;
    };

    auto state = std::make_shared<WaitState>();
    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (stopping_) {
        return fallback();
      }
      EnsureStartedLocked();
      queue_.push_back([state, fn = std::forward<Fn>(fn)]() mutable {
        state->result.emplace(fn());
        {
          std::lock_guard<std::mutex> state_lock(state->mutex);
          state->done = true;
        }
        state->cv.notify_one();
      });
    }
    cv_.notify_one();

    std::unique_lock<std::mutex> state_lock(state->mutex);
    state->cv.wait(state_lock, [&state]() { return state->done; });
    return std::move(*state->result);
  }

  template <typename Fn>
  bool RunVoid(Fn&& fn) {
    if (IsCurrentThreadWorker()) {
      fn();
      return true;
    }

    struct VoidWaitState {
      std::mutex mutex;
      std::condition_variable cv;
      bool done = false;
    };

    auto state = std::make_shared<VoidWaitState>();
    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (stopping_) {
        return false;
      }
      EnsureStartedLocked();
      queue_.push_back([state, fn = std::forward<Fn>(fn)]() mutable {
        fn();
        {
          std::lock_guard<std::mutex> state_lock(state->mutex);
          state->done = true;
        }
        state->cv.notify_one();
      });
    }
    cv_.notify_one();

    std::unique_lock<std::mutex> state_lock(state->mutex);
    state->cv.wait(state_lock, [&state]() { return state->done; });
    return true;
  }

  void Shutdown() {
    std::lock_guard<std::mutex> shutdown_lock(shutdown_mutex_);
    std::vector<std::thread> to_join;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      stopping_ = true;
      to_join.swap(workers_);
    }
    cv_.notify_all();
    for (auto& worker : to_join) {
      if (worker.joinable() && worker.get_id() != std::this_thread::get_id()) {
        worker.join();
      }
    }
  }

 private:
  static std::vector<const NativeWorkerPool*>& ActivePoolsForThisThread() {
    thread_local std::vector<const NativeWorkerPool*> active_pools;
    return active_pools;
  }

  void EnsureStartedLocked() {
    if (!workers_.empty()) {
      return;
    }
    workers_.reserve(thread_count_);
    for (size_t i = 0; i < thread_count_; ++i) {
      workers_.emplace_back([this]() { WorkerLoop(); });
    }
  }

  void WorkerLoop() {
    auto& active = ActivePoolsForThisThread();
    active.push_back(this);
    if (on_thread_start_) {
      on_thread_start_();
    }

    for (;;) {
      std::function<void()> task;
      {
        std::unique_lock<std::mutex> lock(mutex_);
        cv_.wait(lock, [this]() { return stopping_ || !queue_.empty(); });
        if (stopping_ && queue_.empty()) {
          break;
        }
        task = std::move(queue_.front());
        queue_.pop_front();
      }
      if (task) {
        task();
      }
    }

    if (on_thread_exit_) {
      on_thread_exit_();
    }
    auto it = std::find(active.begin(), active.end(), this);
    if (it != active.end()) {
      active.erase(it);
    }
  }

  const size_t thread_count_;
  std::function<void()> on_thread_start_;
  std::function<void()> on_thread_exit_;

  std::mutex shutdown_mutex_;
  std::mutex mutex_;
  std::condition_variable cv_;
  std::deque<std::function<void()>> queue_;
  std::vector<std::thread> workers_;
  bool stopping_ = false;
};

}  // namespace util
}  // namespace kernel
}  // namespace xe

#endif  // XENIA_KERNEL_UTIL_JNI_WORKER_POOL_H_
