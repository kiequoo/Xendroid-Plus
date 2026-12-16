#ifndef XENIA_GPU_SMART_FRAME_PACER_H_
#define XENIA_GPU_SMART_FRAME_PACER_H_

#include <cstdint>

namespace xe::gpu {

// Pure-logic presentation pacer for "Smart 30 FPS lock without slowdown":
// keeps the guest clock, vblank cadence, and XMA audio at 100% speed while
// capping host swapchain presentation to 30 Hz via presentation skip.
class SmartFramePacer {
 public:
  static constexpr uint64_t kTargetPeriodNs = 33333333ULL;
  // 2 ms jitter tolerance (~31.33 ms threshold) so native 30 FPS games never
  // accidentally skip a frame due to normal scheduling jitter.
  static constexpr uint64_t kJitterToleranceNs = 2000000ULL;

  struct Decision {
    bool present;
    uint64_t presented_total;
    uint64_t skipped_total;
  };

  Decision Evaluate(uint64_t now_ns, bool enabled) {
    if (!enabled) {
      last_swap_ns_ = 0;
      next_present_ns_ = 0;
      smoothed_interval_ns_ = 0;
      return {true, ++presented_count_, skipped_count_};
    }
    if (last_swap_ns_ == 0 || now_ns < last_swap_ns_) {
      last_swap_ns_ = now_ns;
      next_present_ns_ = now_ns + kTargetPeriodNs;
      smoothed_interval_ns_ = 0;
      return {true, ++presented_count_, skipped_count_};
    }
    const uint64_t swap_dt = now_ns - last_swap_ns_;
    last_swap_ns_ = now_ns;

    uint64_t clamped_dt = swap_dt;
    if (clamped_dt < 2000000ULL) {
      clamped_dt = 2000000ULL;
    }
    if (clamped_dt > kTargetPeriodNs) {
      clamped_dt = kTargetPeriodNs;
    }
    if (smoothed_interval_ns_ == 0) {
      smoothed_interval_ns_ = clamped_dt;
    } else {
      smoothed_interval_ns_ =
          (smoothed_interval_ns_ * 3ULL + clamped_dt) / 4ULL;
    }

    // Native <= 30 Hz and slow GPU frames must never skip or accumulate phase
    // debt across normal jitter.
    if (swap_dt >= (kTargetPeriodNs - kJitterToleranceNs) &&
        smoothed_interval_ns_ >= (kTargetPeriodNs - kJitterToleranceNs)) {
      next_present_ns_ = now_ns + kTargetPeriodNs;
      return {true, ++presented_count_, skipped_count_};
    }

    if (now_ns >= next_present_ns_) {
      if ((now_ns - next_present_ns_) >= kTargetPeriodNs) {
        // Rebase only after missing a full 30 Hz slot (genuine slow GPU stall)
        // so bursty 60 Hz games dropping to ~35-45 Hz (alternating 16.7/33.3 ms
        // swaps, e.g. Forza Motorsport 4 on RP5) preserve phase instead of
        // collapsing to ~20-23 FPS.
        next_present_ns_ = now_ns + kTargetPeriodNs;
      } else {
        // Preserve fractional 30 Hz grid phase for 35-59 Hz sources.
        next_present_ns_ += kTargetPeriodNs;
      }
      return {true, ++presented_count_, skipped_count_};
    }

    const uint64_t early = next_present_ns_ - now_ns;
    const uint64_t min_dt =
        swap_dt < smoothed_interval_ns_ ? swap_dt : smoothed_interval_ns_;
    const uint64_t half_dt = min_dt / 2ULL;
    const uint64_t early_window =
        half_dt > kJitterToleranceNs ? half_dt : kJitterToleranceNs;
    if (early <= early_window) {
      next_present_ns_ += kTargetPeriodNs;
      return {true, ++presented_count_, skipped_count_};
    }
    return {false, presented_count_, ++skipped_count_};
  }

  void Reset() {
    last_swap_ns_ = 0;
    next_present_ns_ = 0;
    smoothed_interval_ns_ = 0;
    presented_count_ = 0;
    skipped_count_ = 0;
  }

 private:
  uint64_t last_swap_ns_ = 0;
  uint64_t next_present_ns_ = 0;
  uint64_t smoothed_interval_ns_ = 0;
  uint64_t presented_count_ = 0;
  uint64_t skipped_count_ = 0;
};

}  // namespace xe::gpu

#endif  // XENIA_GPU_SMART_FRAME_PACER_H_
