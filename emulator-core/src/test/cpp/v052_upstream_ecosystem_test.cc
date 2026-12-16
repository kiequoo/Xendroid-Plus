// SPDX-License-Identifier: BSD-3-Clause
// Unit & source-contract tests for v0.5.2 Stage 4A upstream ecosystem ports &
// AAudio persistent backlog drain.
#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <sstream>
#include <string>

#include "xe_wave5_perf_logic.h"

namespace {

namespace fs = std::filesystem;

#define V052_CHECK(cond)                                                       \
  do {                                                                         \
    if (!(cond)) {                                                             \
      std::fprintf(stderr,                                                     \
                   "v052_upstream_ecosystem_test failed (%s:%d): %s\n",        \
                   __FILE__, __LINE__, #cond);                                 \
      std::abort();                                                            \
    }                                                                          \
  } while (false)

std::string ReadFile(const fs::path& path) {
  std::ifstream in(path, std::ios::binary);
  V052_CHECK(in.is_open());
  std::ostringstream ss;
  ss << in.rdbuf();
  std::string out = ss.str();
  out.erase(std::remove(out.begin(), out.end(), '\r'), out.end());
  return out;
}

void TestAAudioPersistentBacklogDrainRuntime() {
  const uint32_t sample_rate = 48000;
  const uint32_t cb_frames = 256;
  const uint32_t min_kept = 3;
  const uint32_t target = 4;
  const uint32_t high_drain = xendroid::ComputeAAudioHighDrainDepth(6, target);
  V052_CHECK(high_drain == 6);  // threshold = high_drain + 2 = 8

  xendroid::AAudioBacklogDrainState state;

  // 1. Transient spike (< 1 s) followed by normal fill resets accumulator.
  for (int i = 0; i < 150; ++i) {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/12, high_drain, target, min_kept, cb_frames,
        sample_rate);
    V052_CHECK(d.drop_blocks == 0);
  }
  V052_CHECK(state.consecutive_high_frames == 150 * cb_frames);
  {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/8, high_drain, target, min_kept, cb_frames,
        sample_rate);
    V052_CHECK(d.drop_blocks == 0);
    V052_CHECK(state.consecutive_high_frames == 0);
  }

  // 2. Persistent backlog > high_drain + 2 for >= 48000 frames (~1 s) drains
  //    excess blocks down to target (4 blocks).
  //    187 * 256 = 47872 < 48000; 188 * 256 = 48128 >= 48000.
  for (int i = 0; i < 187; ++i) {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/14, high_drain, target, min_kept, cb_frames,
        sample_rate);
    V052_CHECK(d.drop_blocks == 0);
  }
  {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/14, high_drain, target, min_kept, cb_frames,
        sample_rate);
    V052_CHECK(d.kept_blocks == 4);
    V052_CHECK(d.drop_blocks == 10);
    V052_CHECK(state.consecutive_high_frames == 0);
  }

  // 3. Adaptive target (10) -> high_drain = 12, threshold = 14, kept = 10.
  const uint32_t adaptive_target = 10;
  const uint32_t adaptive_high_drain =
      xendroid::ComputeAAudioHighDrainDepth(6, adaptive_target);
  V052_CHECK(adaptive_high_drain == 12);
  for (int i = 0; i < 187; ++i) {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/20, adaptive_high_drain, adaptive_target, min_kept,
        cb_frames, sample_rate);
    V052_CHECK(d.drop_blocks == 0);
  }
  {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/20, adaptive_high_drain, adaptive_target, min_kept,
        cb_frames, sample_rate);
    V052_CHECK(d.kept_blocks == 10);
    V052_CHECK(d.drop_blocks == 10);
  }

  // 4. Zero target clamps kept_blocks to min_kept_blocks (3).
  const uint32_t zero_high_drain = xendroid::ComputeAAudioHighDrainDepth(6, 0);
  for (int i = 0; i < 187; ++i) {
    xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/11, zero_high_drain, 0, min_kept, cb_frames,
        sample_rate);
  }
  {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/11, zero_high_drain, 0, min_kept, cb_frames,
        sample_rate);
    V052_CHECK(d.kept_blocks == 3);
    V052_CHECK(d.drop_blocks == 8);
  }

  // 5. Invalid callback_frames / window_frames do not trigger or divide by 0.
  {
    auto d = xendroid::StepAAudioPersistentBacklogDrain(
        state, /*depth_now=*/20, high_drain, target, min_kept, 0, sample_rate);
    V052_CHECK(d.drop_blocks == 0);
    V052_CHECK(state.consecutive_high_frames == 0);
  }
}

void TestSourceContracts(const fs::path& cpp_root) {
  const fs::path xenia = cpp_root / "xenia" / "src" / "xenia";

  // 1. turnip_a8xx_preempt_guard (Xenolith beceeca6f)
  {
    const std::string s =
        ReadFile(xenia / "ui" / "vulkan" / "vulkan_device.cc");
    V052_CHECK(s.find("const bool turnip_a8xx_preempt_guard =") !=
               std::string::npos);
    V052_CHECK(s.find("properties.vendorID == 0x5143") != std::string::npos);
    V052_CHECK(s.find("(properties.deviceID & 0xFF000000u) == 0x44000000u") !=
               std::string::npos);
    V052_CHECK(s.find("VK_DRIVER_ID_MESA_TURNIP") != std::string::npos);
    V052_CHECK(s.find("presenter_device && !turnip_a8xx_preempt_guard &&\n"
                      "      (global_priority_khr || global_priority_ext)") !=
               std::string::npos ||
               s.find("presenter_device && !turnip_a8xx_preempt_guard") !=
                   std::string::npos);
    V052_CHECK(s.find("(presenter_device && !turnip_a8xx_preempt_guard)\n"
                      "          ? kZeroFGKgslContextPriority\n"
                      "          : 0") != std::string::npos);
    V052_CHECK(s.find("if (kgsl_priority_requested)") != std::string::npos);
  }

  // 2. VdSwap physical address (Xenolith eb2d138cd)
  {
    const std::string s =
        ReadFile(xenia / "kernel" / "xboxkrnl" / "xboxkrnl_video.cc");
    V052_CHECK(s.find("kernel_memory()->LookupHeap(syscmd_id_address)") !=
               std::string::npos);
    V052_CHECK(s.find("HeapType::kGuestPhysical") != std::string::npos);
    V052_CHECK(s.find("kernel_memory()->GetPhysicalAddress(syscmd_id_address)") !=
               std::string::npos);
    V052_CHECK(s.find("syscmd_id_physical_address | uint32_t(xenos::Endian::k8in32)") !=
               std::string::npos);
    V052_CHECK(s.find("syscmd_id_address & 0x1FFFFFFF") == std::string::npos);
  }

  // 3 & 6. VulkanCommandProcessor copy-mode rect check + PS vertex fetch
  {
    const std::string s =
        ReadFile(xenia / "gpu" / "vulkan" / "vulkan_command_processor.cc");
    V052_CHECK(s.find("if (prim_type == xenos::PrimitiveType::kRectangleList) {\n"
                      "      return IssueCopy();") != std::string::npos);
    V052_CHECK(s.find("VertexFetchInMemexportRange(regs, *vertex_shader, pixel_shader)") !=
               std::string::npos);
    V052_CHECK(s.find("SharedMemory::kBufferSize - vfetch_start") !=
               std::string::npos);
  }
  {
    const std::string inc =
        ReadFile(xenia / "gpu" / "command_processor_memexport.inc");
    V052_CHECK(inc.find("bool VertexFetchInMemexportRange(const RegisterFile& regs,\n"
                        "                                 const Shader& vertex_shader,\n"
                        "                                 const Shader* pixel_shader)") !=
               std::string::npos);
    V052_CHECK(inc.find("AnyVertexFetchInMemexportRange(regs, *pixel_shader)") !=
               std::string::npos);
    const std::string d3d =
        ReadFile(xenia / "gpu" / "d3d12" / "d3d12_command_processor.cc");
    V052_CHECK(d3d.find("VertexFetchInMemexportRange(regs, *vertex_shader, pixel_shader)") !=
               std::string::npos);
  }

  // 4. InitializeRingBuffer write_ptr_index_ reset (xenia-edge bc33e74f3)
  {
    const std::string s =
        ReadFile(xenia / "gpu" / "command_processor.cc");
    const size_t fn = s.find("void CommandProcessor::InitializeRingBuffer(");
    V052_CHECK(fn != std::string::npos);
    const size_t baad = s.find("write_ptr_index_ = 0xBAADF00D;", fn);
    const size_t memset_pos = s.find("std::memset(", fn);
    const size_t zero = s.find("write_ptr_index_ = 0;", fn);
    V052_CHECK(baad != std::string::npos);
    V052_CHECK(memset_pos != std::string::npos);
    V052_CHECK(zero != std::string::npos);
    V052_CHECK(baad < memset_pos && memset_pos < zero);
  }

  // 5. worker_running_ guards (xenia-edge 4bc9e1f93 + 811732525)
  {
    const std::string s =
        ReadFile(xenia / "gpu" / "pm4_command_processor_implement.h");
    V052_CHECK(s.find("while (reader_.read_count() && worker_running_);") !=
               std::string::npos);
    V052_CHECK(s.find("while (remaining && worker_running_);") !=
               std::string::npos);
    const size_t rfw = s.find("ReturnFromWait();");
    V052_CHECK(rfw != std::string::npos);
    const size_t close_wait_if = s.find("      }\n      if (!worker_running_)", rfw);
    V052_CHECK(close_wait_if != std::string::npos && close_wait_if - rfw < 80);
  }

  // 7. SPIR-V unreachable OpPhi predecessor pruning (xenia-edge 97f2e93ae)
  {
    const std::string s =
        ReadFile(xenia / "gpu" / "spirv_shader_translator.cc");
    V052_CHECK(s.find("#include <unordered_set>") != std::string::npos);
    V052_CHECK(s.find("spv::inReadableOrder(") != std::string::npos);
    V052_CHECK(s.find("spv::ReachViaControlFlow") != std::string::npos);
    V052_CHECK(s.find("main_switch_next_pc_phi_operands_.resize(reachable_operand_count);") !=
               std::string::npos);
  }

  // 8. xboxkrnl_io volatile registers & completion_signal_lock (c6918a280 + b5d0e98bb)
  {
    const std::string s =
        ReadFile(xenia / "kernel" / "xboxkrnl" / "xboxkrnl_io.cc");
    V052_CHECK(s.find("#include <mutex>") != std::string::npos);
    V052_CHECK(s.find("static std::mutex completion_signal_lock;") !=
               std::string::npos);
    V052_CHECK(s.find("static void SetRequestRegisters(cpu::ppc::PPCContext* context)") !=
               std::string::npos);
    V052_CHECK(s.find("context->r[6] = ++request_count;") != std::string::npos);
    V052_CHECK(s.find("disable_read_apc_inline") != std::string::npos);
    V052_CHECK(s.find("scheduler->NoteFileRequest") != std::string::npos);

    // Ensure Queue/EnqueueApc happens outside completion_signal_lock.
    const size_t complete_pos = s.find("auto complete = [");
    V052_CHECK(complete_pos != std::string::npos);
    const size_t lock_pos = s.find("std::lock_guard<std::mutex> lock(completion_signal_lock);", complete_pos);
    const size_t set_pos = s.find("ev->Set(KernelState::kIoDiskIncrement, false);", lock_pos);
    const size_t apc_pos = s.find("if (QueuesApc(apc_routine))", set_pos);
    V052_CHECK(lock_pos != std::string::npos && set_pos != std::string::npos &&
               apc_pos != std::string::npos);
    V052_CHECK(s.find("Outside the lock", set_pos) < apc_pos);

    // Both NtReadFile_entry and NtWriteFile_entry call SetRequestRegisters(context).
    const size_t nt_read = s.find("dword_result_t NtReadFile_entry(");
    const size_t nt_write = s.find("dword_result_t NtWriteFile_entry(");
    V052_CHECK(nt_read != std::string::npos && nt_write != std::string::npos);
    V052_CHECK(s.find("SetRequestRegisters(context);", nt_read) < nt_write);
    V052_CHECK(s.find("SetRequestRegisters(context);", nt_write) !=
               std::string::npos);
  }

  // 9. XamAllocImpl E_OUTOFMEMORY (xenia-edge 057c0b54e)
  {
    const std::string s = ReadFile(xenia / "kernel" / "xam" / "xam_info.cc");
    V052_CHECK(s.find("return ptr ? X_ERROR_SUCCESS : 0x8007000E;") !=
               std::string::npos);
  }

  // 10. PPC or r1,r1,r1 DelayExecution (Xenolith 8a4b48dbf)
  {
    const std::string s =
        ReadFile(xenia / "cpu" / "ppc" / "ppc_emit_alu.cc");
    V052_CHECK(s.find("if (i.code == 0x7FFFFB78 || i.code == 0x7C210B78)") !=
               std::string::npos);
  }

  // 11. StringBuffer AppendFormat stack memory_buffer (xenia-canary 2098fc12b)
  {
    const std::string s = ReadFile(xenia / "base" / "string_buffer.h");
    V052_CHECK(s.find("fmt::memory_buffer buffer;") != std::string::npos);
    V052_CHECK(s.find("fmt::format_to(fmt::appender(buffer), fmt::runtime(format), args...);") !=
               std::string::npos);
    V052_CHECK(s.find("AppendBytes(reinterpret_cast<const uint8_t*>(buffer.data()), buffer.size());") !=
               std::string::npos);
  }

  // 12. game_quirks.cc FIFA 14/17/18/19 + PES 2017/2018 (Xenolith a1209481d adapted)
  {
    const std::string s = ReadFile(xenia / "game_quirks.cc");
    const char* titles[] = {
        "0x454109D4", "0x454109F4", "0x454109F8", "0x454109F9",
        "0x4A3007D1", "0x4B4E0861", "0x4A3007D3",
    };
    for (const char* tid : titles) {
      const std::string expected =
          std::string("{") + tid + ", \"readback_resolve_uma_read_watch\", false,";
      V052_CHECK(s.find(expected) != std::string::npos);
    }
    V052_CHECK(s.find("vulkan_shared_memory_host_visible_uncached") ==
               std::string::npos);
    // Crysis 1 & 2 CryENGINE 3 integer HDR & preserve GPU writes (#212).
    const char* crysis_titles[] = {"0x45410968", "0x454108E3"};
    const char* crysis_quirks[] = {
        "accurate_resolve_number_formats",
        "resolve_copy_dest_number_packing",
        "texture_integer_num_format",
        "shared_memory_preserve_gpu_writes",
    };
    for (const char* tid : crysis_titles) {
      for (const char* q : crysis_quirks) {
        const std::string expected =
            std::string("{") + tid + ", \"" + q + "\", true,";
        V052_CHECK(s.find(expected) != std::string::npos);
      }
    }
  }

  // 14. Android/Turnip GPL LTO disabled, library map capped, ZeroFG/Win-FG guards (#203, #211).
  {
    const std::string pcache_h =
        ReadFile(xenia / "gpu/vulkan/vulkan_pipeline_cache.h");
    const std::string pcache_cc =
        ReadFile(xenia / "gpu/vulkan/vulkan_pipeline_cache.cc");
    V052_CHECK(pcache_h.find("bool gpl_enable_lto_ = false;") !=
               std::string::npos);
    V052_CHECK(pcache_cc.find("gpl_enable_lto_ = false;") !=
               std::string::npos);
    V052_CHECK(pcache_cc.find("gpl_enable_lto_ && !creation_threads_.empty()") !=
               std::string::npos);
    V052_CHECK(pcache_cc.find("gpl_enable_lto_ && gpl_fast_linked") !=
               std::string::npos);
    V052_CHECK(pcache_cc.find("kMaxGplLibEntries = 2048") !=
               std::string::npos);

    const std::string vp_cc =
        ReadFile(xenia / "ui/vulkan/vulkan_presenter.cc");
    V052_CHECK(vp_cc.find("if (!zerofg_independent_presenter_)") !=
               std::string::npos);
    V052_CHECK(vp_cc.find("RequestZeroFGMode(0)") != std::string::npos);

    const std::string fg_inc =
        ReadFile(xenia / "ui/vulkan/vulkan_framegen.inc");
    V052_CHECK(fg_inc.find("VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT") !=
               std::string::npos);
  }

  // 13. AAudio persistent backlog drain RT-safety (azahar 18c7ff1)
  {
    const std::string s = ReadFile(cpp_root / "xe_aaudio_audio_driver.cpp");
    const size_t cb_begin = s.find("AAudioAudioDriver::AudioCallback(");
    const size_t cb_end = s.find("const float* AAudioAudioDriver::NextGuestBlock()", cb_begin);
    V052_CHECK(cb_begin != std::string::npos && cb_end != std::string::npos);
    const std::string cb_body = s.substr(cb_begin, cb_end - cb_begin);
    V052_CHECK(cb_body.find("StepAAudioPersistentBacklogDrain(") !=
               std::string::npos);
    V052_CHECK(cb_body.find("driver->fade_request_.store(true") !=
               std::string::npos);
    V052_CHECK(cb_body.find("result.blocks + backlog_drop.drop_blocks") !=
               std::string::npos);
    // RT-safety: no mutex/lock or heap allocation in AudioCallback.
    V052_CHECK(cb_body.find("std::mutex") == std::string::npos);
    V052_CHECK(cb_body.find(".lock(") == std::string::npos);
    V052_CHECK(cb_body.find("unique_lock") == std::string::npos);
    V052_CHECK(cb_body.find("lock_guard") == std::string::npos);
    V052_CHECK(cb_body.find("std::string") == std::string::npos);
    V052_CHECK(cb_body.find("fmt::format") == std::string::npos);
    V052_CHECK(cb_body.find("malloc(") == std::string::npos);
  }
}

}  // namespace

int main(int argc, char** argv) {
  if (argc < 2) {
    std::fprintf(stderr, "Usage: %s <emulator-core/src/main/cpp>\n", argv[0]);
    return 2;
  }
  TestAAudioPersistentBacklogDrainRuntime();
  TestSourceContracts(fs::path(argv[1]));
  std::printf("v052_upstream_ecosystem_test: PASS\n");
  return 0;
}
