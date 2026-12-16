#include <cassert>
#include <cstdint>
#include <cstdio>
#include "xenia/gpu/smart_frame_pacer.h"

using xe::gpu::SmartFramePacer;

namespace {

constexpr uint64_t kMs = 1000000ULL;

void DisabledAlwaysPresents() {
  SmartFramePacer pacer;
  for (int i = 0; i < 10; ++i) {
    auto d = pacer.Evaluate(uint64_t(i) * 8 * kMs, false);
    assert(d.present);
    assert(d.presented_total == uint64_t(i + 1));
    assert(d.skipped_total == 0);
  }
}

void SixtyHzGuestPresentsAtThirtyHzWithoutDrift() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t step_ns = 16666667ULL;  // 60 Hz
  uint64_t presented = 0;
  uint64_t skipped = 0;
  for (int i = 0; i < 600; ++i) {
    auto d = pacer.Evaluate(now, true);
    if (d.present) {
      ++presented;
    } else {
      ++skipped;
    }
    now += step_ns;
  }
  assert(presented == 300);
  assert(skipped == 300);
}

void NativeThirtyHzWithJitterNeverSkips() {
  SmartFramePacer pacer;
  uint64_t now = 500 * kMs;
  const uint64_t deltas[] = {33 * kMs, 32 * kMs, 34 * kMs, 33 * kMs, 32500000ULL, 34500000ULL};
  for (int i = 0; i < 120; ++i) {
    auto d = pacer.Evaluate(now, true);
    assert(d.present);
    assert(d.skipped_total == 0);
    now += deltas[i % 6];
  }
}

void SlowGpuNeverSkipsAndRebasesCleanly() {
  SmartFramePacer pacer;
  uint64_t now = 100 * kMs;
  const uint64_t deltas[] = {45 * kMs, 80 * kMs, 70 * kMs, 55 * kMs};
  for (int i = 0; i < 40; ++i) {
    now += deltas[i % 4];
    auto d = pacer.Evaluate(now, true);
    assert(d.present);
    assert(d.skipped_total == 0);
  }
  // Subsequent 16.6 ms frames should still pace to 30 Hz cleanly after rebase.
  auto first_fast = pacer.Evaluate(now + 16666667ULL, true);
  assert(!first_fast.present);
  auto second_fast = pacer.Evaluate(now + 33333334ULL, true);
  assert(second_fast.present);
}

void BackwardClockAndToggleRecoverCleanly() {
  SmartFramePacer pacer;
  assert(pacer.Evaluate(1000 * kMs, true).present);
  assert(!pacer.Evaluate(1016 * kMs, true).present);
  // Toggle off resets anchor.
  assert(pacer.Evaluate(1020 * kMs, false).present);
  // Toggle back on presents immediately on next swap.
  assert(pacer.Evaluate(1025 * kMs, true).present);
  // Backward timestamp resets anchor cleanly without stalling.
  assert(pacer.Evaluate(500 * kMs, true).present);
  assert(!pacer.Evaluate(510 * kMs, true).present);
  assert(pacer.Evaluate(534 * kMs, true).present);
}

void FortySevenHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t step_ns = 21276596ULL;  // ~47 Hz
  uint64_t presented = 0;
  for (int i = 0; i < 470; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += step_ns;
  }
  assert(presented >= 298 && presented <= 302);
}

void FortyHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t step_ns = 25000000ULL;  // 40 Hz
  uint64_t presented = 0;
  for (int i = 0; i < 400; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += step_ns;
  }
  assert(presented >= 299 && presented <= 301);
}

void ThirtyFiveHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t step_ns = 28571429ULL;  // ~35 Hz
  uint64_t presented = 0;
  for (int i = 0; i < 350; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += step_ns;
  }
  assert(presented >= 298 && presented <= 302);
}

void OneTwentyHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t step_ns = 8333333ULL;  // ~120 Hz
  uint64_t presented = 0;
  for (int i = 0; i < 600; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += step_ns;
  }
  assert(presented == 150);
}

void BurstyFortyHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t deltas[] = {16666667ULL, 33333333ULL};
  uint64_t presented = 0;
  for (int i = 0; i < 400; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += deltas[i % 2];
  }
  assert(presented >= 298 && presented <= 302);
}

void BurstyThirtySixHzGuestPresentsAtThirtyHz() {
  SmartFramePacer pacer;
  uint64_t now = 1000 * kMs;
  const uint64_t deltas[] = {16666667ULL, 33333333ULL, 33333333ULL};
  uint64_t presented = 0;
  for (int i = 0; i < 360; ++i) {
    if (pacer.Evaluate(now, true).present) {
      ++presented;
    }
    now += deltas[i % 3];
  }
  assert(presented >= 298 && presented <= 302);
}

}  // namespace

int main() {
  DisabledAlwaysPresents();
  SixtyHzGuestPresentsAtThirtyHzWithoutDrift();
  NativeThirtyHzWithJitterNeverSkips();
  SlowGpuNeverSkipsAndRebasesCleanly();
  BackwardClockAndToggleRecoverCleanly();
  FortySevenHzGuestPresentsAtThirtyHz();
  FortyHzGuestPresentsAtThirtyHz();
  ThirtyFiveHzGuestPresentsAtThirtyHz();
  OneTwentyHzGuestPresentsAtThirtyHz();
  BurstyFortyHzGuestPresentsAtThirtyHz();
  BurstyThirtySixHzGuestPresentsAtThirtyHz();
  std::puts("smart_frame_pacer_test: passed");
  return 0;
}
