// Unit tests for NativeWorkerPool (xenia/kernel/util/jni_worker_pool.h):
// - Executes tasks off the caller thread on persistent worker threads
// - Balances on_thread_start / on_thread_exit hooks across worker lifetimes
// - Avoids deadlock when RunOrFallback / RunVoid is invoked reentrantly
// - Handles concurrent callers without dropping work or corrupting state
// - Makes Shutdown() idempotent and routes post-shutdown calls to fallback

#include <atomic>
#include <cstdio>
#include <thread>
#include <vector>

#include "xenia/kernel/util/jni_worker_pool.h"

namespace {

int failures = 0;

void expect(bool ok, const char* what) {
  if (!ok) {
    std::fprintf(stderr, "FAILED: %s\n", what);
    ++failures;
  }
}

}  // namespace

int main() {
  using xe::kernel::util::NativeWorkerPool;

  // 1. Worker identity differs from caller, reentrancy executes inline, and
  // start/exit lifecycle hooks are balanced cleanly on Shutdown().
  {
    std::atomic<int> started{0};
    std::atomic<int> exited{0};
    NativeWorkerPool pool(
        2,
        [&]() { started.fetch_add(1, std::memory_order_relaxed); },
        [&]() { exited.fetch_add(1, std::memory_order_relaxed); });

    const std::thread::id caller_tid = std::this_thread::get_id();
    const bool off_caller = pool.RunOrFallback(
        [&]() {
          const std::thread::id worker_tid = std::this_thread::get_id();
          expect(pool.IsCurrentThreadWorker(),
                 "IsCurrentThreadWorker is true inside worker task");
          const int nested = pool.RunOrFallback(
              [&]() {
                expect(std::this_thread::get_id() == worker_tid,
                       "reentrant RunOrFallback stays on same worker thread");
                return 42;
              },
              []() { return -1; });
          expect(nested == 42, "reentrant RunOrFallback returns value");
          bool nested_void_ran = false;
          const bool void_ok = pool.RunVoid([&]() { nested_void_ran = true; });
          expect(void_ok && nested_void_ran,
                 "reentrant RunVoid runs inline without deadlock");
          return worker_tid != caller_tid;
        },
        []() { return false; });
    expect(off_caller, "task ran off caller thread");
    expect(!pool.IsCurrentThreadWorker(),
           "caller thread is not marked as pool worker");

    // 2. Concurrent callers complete all work cleanly.
    constexpr int kWorkers = 8;
    constexpr int kIterations = 25;
    std::atomic<int> sum{0};
    std::vector<std::thread> threads;
    threads.reserve(kWorkers);
    for (int t = 0; t < kWorkers; ++t) {
      threads.emplace_back([&]() {
        for (int i = 0; i < kIterations; ++i) {
          const int val = pool.RunOrFallback([]() { return 1; }, []() { return 0; });
          sum.fetch_add(val, std::memory_order_relaxed);
        }
      });
    }
    for (auto& th : threads) {
      th.join();
    }
    expect(sum.load() == kWorkers * kIterations,
           "all concurrent tasks executed cleanly");

    // 3. Shutdown is idempotent and balances start/exit hooks.
    pool.Shutdown();
    pool.Shutdown();
    expect(started.load() == 2 && exited.load() == 2,
           "all worker threads ran start and exit hooks symmetrically");

    // 4. Post-shutdown calls hit fallback / return false without spawning.
    bool fn_ran = false;
    const int post_val = pool.RunOrFallback(
        [&]() {
          fn_ran = true;
          return 100;
        },
        []() { return -7; });
    expect(!fn_ran && post_val == -7,
           "post-shutdown RunOrFallback invokes fallback without running task");
    bool post_void_ran = false;
    const bool post_void_ok = pool.RunVoid([&]() { post_void_ran = true; });
    expect(!post_void_ok && !post_void_ran,
           "post-shutdown RunVoid returns false without running task");
    expect(started.load() == 2 && exited.load() == 2,
           "post-shutdown calls do not spawn new threads");
  }

  // 5. Pool destroyed without any submitted work joins nothing & leaks nothing.
  {
    std::atomic<int> started{0};
    {
      NativeWorkerPool unused_pool(3, [&]() { ++started; });
    }
    expect(started.load() == 0, "lazy pool spawns no threads if unused");
  }

  // 6. Cross-pool dispatch isolates worker identity per pool (pool_a -> pool_b).
  {
    NativeWorkerPool pool_a(1);
    NativeWorkerPool pool_b(1);
    const bool cross_ok = pool_a.RunOrFallback(
        [&]() {
          const std::thread::id tid_a = std::this_thread::get_id();
          expect(pool_a.IsCurrentThreadWorker() &&
                     !pool_b.IsCurrentThreadWorker(),
                 "pool_a worker is not treated as pool_b worker");
          return pool_b.RunOrFallback(
              [&]() {
                expect(pool_b.IsCurrentThreadWorker() &&
                           !pool_a.IsCurrentThreadWorker(),
                       "pool_b task switches onto distinct pool_b worker");
                return std::this_thread::get_id() != tid_a;
              },
              []() { return false; });
        },
        []() { return false; });
    expect(cross_ok, "pool_a successfully offloads work onto pool_b");
  }

  // 7. Concurrent RunOrFallback calls racing Shutdown() always either run cleanly
  // or fall back cleanly without hanging or crashing.
  {
    NativeWorkerPool race_pool(2);
    std::atomic<bool> go{false};
    std::atomic<int> executed{0};
    std::atomic<int> fell_back{0};
    std::vector<std::thread> racers;
    for (int i = 0; i < 6; ++i) {
      racers.emplace_back([&]() {
        while (!go.load(std::memory_order_acquire)) {
          std::this_thread::yield();
        }
        for (int j = 0; j < 20; ++j) {
          const int rc = race_pool.RunOrFallback(
              [&]() {
                executed.fetch_add(1, std::memory_order_relaxed);
                return 1;
              },
              [&]() {
                fell_back.fetch_add(1, std::memory_order_relaxed);
                return 2;
              });
          expect(rc == 1 || rc == 2,
                 "concurrent RunOrFallback vs Shutdown returns valid result");
        }
      });
    }
    go.store(true, std::memory_order_release);
    std::this_thread::yield();
    race_pool.Shutdown();
    for (auto& th : racers) {
      th.join();
    }
    expect(executed.load() + fell_back.load() == 120,
           "all 120 racing calls completed either via worker or fallback");
  }

  if (failures > 0) {
    std::fprintf(stderr, "jni_worker_pool_test: %d failure(s)\n", failures);
    return 1;
  }
  std::printf("jni_worker_pool_test: PASS\n");
  return 0;
}
