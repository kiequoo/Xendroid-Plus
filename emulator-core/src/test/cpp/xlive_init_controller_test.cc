#include "xenia/kernel/net/xlive_init_controller.h"

#include <atomic>
#include <cassert>
#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

using xe::kernel::net::NormalizeApiAddress;
using xe::kernel::net::XLiveInitController;

void TestAsyncStartAndIdempotency() {
  XLiveInitController controller;
  assert(!controller.IsShutdownRequested());
  assert(!controller.IsCancelled());
  assert(!controller.IsInitInProgress());

  // Stop(false) while idle (before any StartAsync) must not fire on_cancel.
  std::atomic<int> idle_cancels{0};
  controller.Stop(false, [&]() {
    idle_cancels.fetch_add(1, std::memory_order_relaxed);
  });
  assert(idle_cancels.load(std::memory_order_relaxed) == 0);
  assert(!controller.IsCancelled());

  std::mutex mu;
  std::condition_variable cv;
  bool worker_started = false;
  bool allow_finish = false;
  std::atomic<int> run_count{0};

  const auto t0 = std::chrono::steady_clock::now();
  const bool started = controller.StartAsync([&]() {
    run_count.fetch_add(1, std::memory_order_relaxed);
    {
      std::lock_guard<std::mutex> lk(mu);
      worker_started = true;
    }
    cv.notify_all();

    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return allow_finish; });
  });
  assert(started);

  {
    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return worker_started; });
  }
  assert(controller.IsInitInProgress());

  // Duplicate StartAsync while init is running must return false immediately
  // without blocking on the in-flight worker.
  const auto dup_t0 = std::chrono::steady_clock::now();
  const bool duplicate = controller.StartAsync([&]() {
    run_count.fetch_add(1, std::memory_order_relaxed);
  });
  const auto dup_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                          std::chrono::steady_clock::now() - dup_t0)
                          .count();
  assert(!duplicate);
  assert(dup_ms < 50);

  {
    std::lock_guard<std::mutex> lk(mu);
    allow_finish = true;
  }
  cv.notify_all();

  const auto wait_t0 = std::chrono::steady_clock::now();
  while (controller.IsInitInProgress()) {
    const auto waited_ms =
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - wait_t0)
            .count();
    assert(waited_ms < 500);
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
  }

  // Stop(false) after the worker finished cleanly (idle again) must also not
  // invoke on_cancel.
  controller.Stop(false, [&]() {
    idle_cancels.fetch_add(1, std::memory_order_relaxed);
  });
  assert(idle_cancels.load(std::memory_order_relaxed) == 0);
  assert(!controller.IsInitInProgress());
  assert(!controller.IsCancelled());
  assert(!controller.IsShutdownRequested());
  assert(run_count.load(std::memory_order_relaxed) == 1);
  (void)t0;
}

void TestIdlePermanentStopCancelsOnceForInFlightMaintenance() {
  XLiveInitController controller;
  std::atomic<int> cancel_callbacks{0};
  controller.Stop(true, [&]() {
    cancel_callbacks.fetch_add(1, std::memory_order_relaxed);
  });
  assert(cancel_callbacks.load(std::memory_order_relaxed) == 1);
  assert(controller.IsShutdownRequested());
  assert(!controller.StartAsync([]() {}));

  // Repeat permanent Stop(true) (e.g. from destructor) is idempotent.
  controller.Stop(true, [&]() {
    cancel_callbacks.fetch_add(1, std::memory_order_relaxed);
  });
  assert(cancel_callbacks.load(std::memory_order_relaxed) == 1);
}

void TestTransientStopAllowsReconnectAndPermanentStopBlocksRestart() {
  XLiveInitController controller;

  std::mutex mu;
  std::condition_variable cv;
  bool worker_entered = false;
  std::atomic<int> cancel_callbacks{0};
  std::atomic<int> runs{0};

  // Start worker waiting on controller.IsCancelled() + cv.
  assert(controller.StartAsync([&]() {
    runs.fetch_add(1, std::memory_order_relaxed);
    {
      std::lock_guard<std::mutex> lk(mu);
      worker_entered = true;
    }
    cv.notify_all();

    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return controller.IsCancelled(); });
  }));

  {
    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return worker_entered; });
  }

  // Transient stop (e.g., SelectNetworkMode(OFFLINE) or ResetTitleState):
  // cancels, joins, and resets transient cancel flag so reconnect succeeds.
  const auto stop_t0 = std::chrono::steady_clock::now();
  controller.Stop(false, [&]() {
    cancel_callbacks.fetch_add(1, std::memory_order_relaxed);
    {
      std::lock_guard<std::mutex> lk(mu);
    }
    cv.notify_all();
  });
  const auto stop_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                           std::chrono::steady_clock::now() - stop_t0)
                           .count();
  assert(stop_ms < 500);
  const int cancels_after_transient =
      cancel_callbacks.load(std::memory_order_relaxed);
  assert(cancels_after_transient >= 1);
  assert(!controller.IsCancelled());
  assert(!controller.IsShutdownRequested());

  // Reconnect must now succeed!
  worker_entered = false;
  assert(controller.StartAsync([&]() {
    runs.fetch_add(1, std::memory_order_relaxed);
    {
      std::lock_guard<std::mutex> lk(mu);
      worker_entered = true;
    }
    cv.notify_all();

    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return controller.IsCancelled(); });
  }));

  {
    std::unique_lock<std::mutex> lk(mu);
    cv.wait(lk, [&]() { return worker_entered; });
  }

  // Permanent shutdown: cancels, joins, and forbids further StartAsync calls.
  const auto shut_t0 = std::chrono::steady_clock::now();
  controller.Stop(true, [&]() {
    cancel_callbacks.fetch_add(1, std::memory_order_relaxed);
    {
      std::lock_guard<std::mutex> lk(mu);
    }
    cv.notify_all();
  });
  const auto shut_ms = std::chrono::duration_cast<std::chrono::milliseconds>(
                           std::chrono::steady_clock::now() - shut_t0)
                           .count();
  assert(shut_ms < 500);
  assert(cancel_callbacks.load(std::memory_order_relaxed) >
         cancels_after_transient);
  assert(controller.IsShutdownRequested());
  assert(controller.IsCancelled());
  assert(!controller.StartAsync(
      [&]() { runs.fetch_add(1, std::memory_order_relaxed); }));
  assert(runs.load(std::memory_order_relaxed) == 2);
}

void TestNormalizeApiAddressThreadSafety() {
  constexpr std::string_view kFallback = "192.168.0.1:36000/";
  assert(NormalizeApiAddress("https://xenia-netplay-2a0298c0e3f4.herokuapp.com",
                             kFallback) ==
         "https://xenia-netplay-2a0298c0e3f4.herokuapp.com/");
  assert(NormalizeApiAddress("  https://example.org/api/ , https://other/ ",
                             kFallback) == "https://example.org/api/");
  assert(NormalizeApiAddress("  , https://second/ ", kFallback) == kFallback);
  assert(NormalizeApiAddress("", "http://127.0.0.1:8080") ==
         "http://127.0.0.1:8080/");

  std::vector<std::thread> threads;
  threads.reserve(16);
  for (int t = 0; t < 16; ++t) {
    threads.emplace_back([t, kFallback]() {
      const std::string raw =
          (t % 2 == 0)
              ? " https://host-a.example/sub , https://host-b.example/ "
              : "10.0.0.5:36000";
      const std::string expected =
          (t % 2 == 0) ? "https://host-a.example/sub/" : "10.0.0.5:36000/";
      for (int i = 0; i < 1000; ++i) {
        assert(NormalizeApiAddress(raw, kFallback) == expected);
      }
    });
  }
  for (auto& th : threads) {
    th.join();
  }
}

void TestConcurrentStartAsyncAndStopRace() {
  for (int i = 0; i < 150; ++i) {
    XLiveInitController controller;
    std::mutex mu;
    std::condition_variable cv;
    auto cancel_waiter = [&]() {
      {
        std::lock_guard<std::mutex> lk(mu);
      }
      cv.notify_all();
    };

    std::thread t_start([&]() {
      controller.StartAsync([&]() {
        std::unique_lock<std::mutex> lk(mu);
        cv.wait(lk, [&]() { return controller.IsCancelled(); });
      });
    });
    std::thread t_stop([&]() { controller.Stop(false, cancel_waiter); });
    t_start.join();
    t_stop.join();

    // If t_start won the mutex after t_stop(false) exited idle, stop cleanly.
    controller.Stop(false, cancel_waiter);
    assert(!controller.IsInitInProgress());
    assert(!controller.IsCancelled());
  }

  // Concurrent StartAsync vs permanent Stop(true).
  {
    XLiveInitController controller;
    std::mutex mu;
    std::condition_variable cv;
    auto cancel_waiter = [&]() {
      {
        std::lock_guard<std::mutex> lk(mu);
      }
      cv.notify_all();
    };

    std::thread t_start([&]() {
      controller.StartAsync([&]() {
        std::unique_lock<std::mutex> lk(mu);
        cv.wait(lk, [&]() { return controller.IsCancelled(); });
      });
    });
    std::thread t_stop([&]() { controller.Stop(true, cancel_waiter); });
    t_start.join();
    t_stop.join();
    assert(controller.IsShutdownRequested());
    assert(!controller.IsInitInProgress());
  }
}

void TestMaintenanceLateBootSuccessDetectsSubsequentDrop() {
  using xe::kernel::net::XLiveMaintenanceAction;
  using xe::kernel::net::XLiveMaintenanceController;
  using xe::kernel::net::XLiveMaintenanceStepInput;

  XLiveMaintenanceController ctrl;
  int heartbeat_calls = 0;
  auto probe_true = [&]() {
    ++heartbeat_calls;
    return true;
  };
  auto probe_false = [&]() {
    ++heartbeat_calls;
    return false;
  };

  // iteration_count == 0 while Init() is still Pending (> 5s boot): must skip.
  XLiveMaintenanceStepInput s0{};
  s0.network_enabled = true;
  s0.init_pending = true;
  s0.desired_mode = 2;
  s0.current_mode = 2;
  s0.connected_to_server = false;
  s0.heartbeat_tick = true;
  assert(ctrl.Step(s0, probe_true) == XLiveMaintenanceAction::kNone);
  assert(!ctrl.IsBackendAvailable());
  assert(heartbeat_calls == 0);

  // Init finishes before t=10s; even on a steady tick (no reconnect needed),
  // backend_available_ must be promoted to true.
  XLiveMaintenanceStepInput s1{};
  s1.network_enabled = true;
  s1.init_pending = false;
  s1.desired_mode = 2;
  s1.current_mode = 2;
  s1.connected_to_server = true;
  s1.heartbeat_tick = false;
  assert(ctrl.Step(s1, probe_true) == XLiveMaintenanceAction::kNone);
  assert(ctrl.IsBackendAvailable());

  // Healthy heartbeat tick keeps backend available with zero transitions.
  s1.heartbeat_tick = true;
  assert(ctrl.Step(s1, probe_true) == XLiveMaintenanceAction::kNone);
  assert(ctrl.IsBackendAvailable());
  assert(heartbeat_calls == 1);

  // Subsequent drop on heartbeat tick must detect outage and downgrade to LAN.
  assert(ctrl.Step(s1, probe_false) == XLiveMaintenanceAction::kDowngradeToLan);
  ctrl.RecordDowngradeResult(false);
  assert(!ctrl.IsBackendAvailable());

  // Heartbeat recovers -> reconnects back to XBOXLIVE (mode 2).
  XLiveMaintenanceStepInput s2{};
  s2.network_enabled = true;
  s2.init_pending = false;
  s2.desired_mode = 2;
  s2.current_mode = 1;
  s2.connected_to_server = false;
  s2.heartbeat_tick = true;
  assert(ctrl.Step(s2, probe_true) ==
         XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(true, true);
  assert(ctrl.IsBackendAvailable());
  assert(ctrl.ConsecutiveReconnectFailures() == 0);
}

void TestMaintenanceImmediateDropAfterSlowInitWithoutNonHeartbeatTick() {
  using xe::kernel::net::XLiveMaintenanceAction;
  using xe::kernel::net::XLiveMaintenanceController;
  using xe::kernel::net::XLiveMaintenanceStepInput;

  XLiveMaintenanceController ctrl;
  // At t=5s, Init is still Pending.
  XLiveMaintenanceStepInput pending{};
  pending.network_enabled = true;
  pending.init_pending = true;
  pending.desired_mode = 2;
  pending.current_mode = 2;
  pending.connected_to_server = false;
  pending.heartbeat_tick = true;
  assert(ctrl.Step(pending, []() { return false; }) ==
         XLiveMaintenanceAction::kNone);
  assert(!ctrl.IsBackendAvailable());

  // Init completes right before t=10s (no intermediate non-heartbeat tick), and
  // the very first post-init tick is already a failing heartbeat_tick.
  // Because connected_to_server is true, Step() must promote backend_available_
  // and immediately emit kDowngradeToLan.
  XLiveMaintenanceStepInput drop{};
  drop.network_enabled = true;
  drop.init_pending = false;
  drop.desired_mode = 2;
  drop.current_mode = 2;
  drop.connected_to_server = true;
  drop.heartbeat_tick = true;
  assert(ctrl.Step(drop, []() { return false; }) ==
         XLiveMaintenanceAction::kDowngradeToLan);
}

void TestMaintenanceReconnectExponentialBackoffAndReset() {
  using xe::kernel::net::XLiveMaintenanceAction;
  using xe::kernel::net::XLiveMaintenanceController;
  using xe::kernel::net::XLiveMaintenanceStepInput;

  assert(XLiveMaintenanceController::BackoffTicksForFailures(0) == 0);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(1) == 1);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(2) == 2);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(3) == 4);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(4) == 8);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(5) == 16);
  assert(XLiveMaintenanceController::BackoffTicksForFailures(10) == 16);

  XLiveMaintenanceController ctrl;
  XLiveMaintenanceStepInput in{};
  in.network_enabled = true;
  in.init_pending = false;
  in.desired_mode = 2;
  in.current_mode = 1;
  in.connected_to_server = false;
  in.heartbeat_tick = true;

  auto hb_ok = []() { return true; };

  // Failure 0: immediate attempt.
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(false, false);
  assert(ctrl.ConsecutiveReconnectFailures() == 1);

  // Backoff = 1 skip, then attempt.
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kNone);
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(false, false);
  assert(ctrl.ConsecutiveReconnectFailures() == 2);

  // Backoff = 2 skips, then attempt.
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kNone);
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kNone);
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(true, true);
  assert(ctrl.ConsecutiveReconnectFailures() == 0);
  assert(ctrl.IsBackendAvailable());

  // Heartbeat() == false resets accumulated backoff so immediate recovery fires
  // on the next healthy heartbeat tick without waiting on stale skips.
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(false, false);
  assert(ctrl.ConsecutiveReconnectFailures() == 1);
  assert(ctrl.Step(in, []() { return false; }) ==
         XLiveMaintenanceAction::kNone);
  assert(ctrl.ConsecutiveReconnectFailures() == 0);
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
  ctrl.RecordReconnectResult(false, false);
  assert(ctrl.ConsecutiveReconnectFailures() == 1);

  // Explicit Reset() (called on StopPeriodicMaintenance) clears availability
  // and reconnect backoff cleanly for a subsequent sign-in session.
  XLiveMaintenanceStepInput synced = in;
  synced.current_mode = 2;
  synced.connected_to_server = true;
  synced.heartbeat_tick = false;
  assert(ctrl.Step(synced, hb_ok) == XLiveMaintenanceAction::kNone);
  assert(ctrl.IsBackendAvailable());
  ctrl.Reset();
  assert(!ctrl.IsBackendAvailable());
  assert(ctrl.ConsecutiveReconnectFailures() == 0);
  assert(ctrl.Step(in, hb_ok) == XLiveMaintenanceAction::kAttemptReconnect);
}

void TestMaintenanceIgnoresOfflineOrDisabledNetwork() {
  using xe::kernel::net::XLiveMaintenanceAction;
  using xe::kernel::net::XLiveMaintenanceController;
  using xe::kernel::net::XLiveMaintenanceStepInput;

  XLiveMaintenanceController ctrl;
  int calls = 0;
  auto probe = [&]() {
    ++calls;
    return true;
  };

  XLiveMaintenanceStepInput disabled{};
  disabled.network_enabled = false;
  disabled.desired_mode = 2;
  disabled.heartbeat_tick = true;
  assert(ctrl.Step(disabled, probe) == XLiveMaintenanceAction::kNone);

  XLiveMaintenanceStepInput offline{};
  offline.network_enabled = true;
  offline.desired_mode = 0;
  offline.heartbeat_tick = true;
  assert(ctrl.Step(offline, probe) == XLiveMaintenanceAction::kNone);
  assert(calls == 0);
}

}  // namespace

int main() {
  TestAsyncStartAndIdempotency();
  TestTransientStopAllowsReconnectAndPermanentStopBlocksRestart();
  TestIdlePermanentStopCancelsOnceForInFlightMaintenance();
  TestConcurrentStartAsyncAndStopRace();
  TestNormalizeApiAddressThreadSafety();
  TestMaintenanceLateBootSuccessDetectsSubsequentDrop();
  TestMaintenanceImmediateDropAfterSlowInitWithoutNonHeartbeatTick();
  TestMaintenanceReconnectExponentialBackoffAndReset();
  TestMaintenanceIgnoresOfflineOrDisabledNetwork();
  std::puts("xlive_init_controller_test: PASS");
  return 0;
}
