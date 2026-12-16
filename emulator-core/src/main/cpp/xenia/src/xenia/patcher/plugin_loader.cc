/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2023 Ben Vanik. All rights reserved.                             *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */
#include <algorithm>
#include <cctype>

#include "xenia/patcher/plugin_loader.h"
#include "xenia/base/logging.h"
#include "xenia/config.h"
#include "xenia/kernel/user_module.h"
#include "xenia/kernel/xthread.h"
#include "xenia/vfs/devices/host_path_device.h"

DEFINE_bool(
    allow_plugins, false,
    "Allows loading of plugins/trainers from plugins\\title_id\\plugin.xex. "
    "Plugin are homebrew xex modules which can be used for making mods. "
    "This feature is experimental.",
    "General");

namespace xe {
namespace patcher {

PluginLoader::PluginLoader(kernel::KernelState* kernel_state,
                           const std::filesystem::path plugins_root) {
  kernel_state_ = kernel_state;
  plugins_root_ = plugins_root;
  is_any_plugin_loaded_ = false;

  if (!cvars::allow_plugins) {
    return;
  }

  plugin_configs_.clear();
  LoadConfigs();
}

void PluginLoader::LoadConfigs() {
  // Iterate through directory and check if .toml file exists
  std::vector<xe::filesystem::FileInfo> dir_files =
      xe::filesystem::ListDirectories(plugins_root_);

  dir_files =
      xe::filesystem::FilterByName(dir_files, std::regex("[A-Fa-f0-9]{8}"));

  for (const auto& entry : dir_files) {
    const uint32_t title_id = string_util::from_string<uint32_t>(
        entry.name.filename().string(), true);

    LoadTitleConfig(title_id);
  }

  XELOGI("Plugins: Loaded plugins for {} titles", dir_files.size());
}

std::filesystem::path PluginLoader::ResolveTitleDir(
    const uint32_t title_id) const {
  const std::string expected_name = fmt::format("{:08X}", title_id);
  const std::filesystem::path exact_path = plugins_root_ / expected_name;

  std::error_code ec;
  if (std::filesystem::exists(exact_path, ec)) {
    return exact_path;
  }

  for (const auto& dir_entry :
       std::filesystem::directory_iterator(plugins_root_, ec)) {
    if (ec) {
      break;
    }
    std::error_code entry_ec;
    if (!dir_entry.is_directory(entry_ec)) {
      continue;
    }
    const std::string entry_name = dir_entry.path().filename().string();
    if (entry_name.size() == expected_name.size() &&
        std::equal(entry_name.begin(), entry_name.end(), expected_name.begin(),
                   [](unsigned char a, unsigned char b) {
                     return std::tolower(a) == std::tolower(b);
                   })) {
      return dir_entry.path();
    }
  }

  return exact_path;
}

void PluginLoader::LoadTitleConfig(const uint32_t title_id) {
  const std::filesystem::path title_dir = ResolveTitleDir(title_id);
  const std::filesystem::path title_plugins_config = title_dir / "plugins.toml";

  std::error_code ec;
  if (!std::filesystem::exists(title_plugins_config, ec)) {
    return;
  }

  toml::parse_result plugins_config;

  try {
    plugins_config = ParseFile(title_plugins_config);
  } catch (...) {
    XELOGE("Plugins: Cannot load plugin file {}", title_plugins_config);
    return;
  }

  const auto title_name_node = plugins_config.get_as<std::string>("title_name");
  const std::string title_name = title_name_node ? title_name_node->get() : "";

  const auto plugin_title_id_node =
      plugins_config.get_as<std::string>("title_id");
  const std::string plugin_title_id =
      plugin_title_id_node ? plugin_title_id_node->get() : "";

  if (!plugins_config.contains("plugin")) {
    XELOGE("Plugins: Cannot find [[plugin]] table in {}", title_plugins_config);
    return;
  }

  const auto plugin_array = plugins_config.get_as<toml::array>("plugin");
  if (!plugin_array) {
    return;
  }

  auto has_path_traversal = [](const std::string& path) {
    size_t start = 0;
    while (start <= path.size()) {
      size_t end = path.find('/', start);
      if (end == std::string::npos) {
        end = path.size();
      }
      if (path.substr(start, end - start) == "..") {
        return true;
      }
      start = end + 1;
    }
    return false;
  };

  for (const auto& plugin_entry : *plugin_array) {
    PluginInfoEntry entry;

    if (!plugin_entry.is_table()) {
      continue;
    }
    const auto* table = plugin_entry.as_table();
    entry.title_id =
        plugin_title_id.empty()
            ? title_id
            : xe::string_util::from_string<uint32_t>(plugin_title_id, true);
    entry.is_enabled = false;

    if (const auto* name_node = table->get_as<std::string>("name")) {
      entry.name = name_node->get();
    }
    if (const auto* file_node = table->get_as<std::string>("file")) {
      entry.file = xe::string_util::trim(file_node->get());
      std::replace(entry.file.begin(), entry.file.end(), '\\', '/');
    }
    if (const auto* desc_node = table->get_as<std::string>("desc")) {
      entry.desc = desc_node->get();
    }
    if (const auto* enabled_node = table->get_as<bool>("is_enabled")) {
      entry.is_enabled = enabled_node->get();
    }

    if (entry.file.empty() || has_path_traversal(entry.file)) {
      XELOGW("Plugins: Skipping plugin '{}' with invalid file path '{}'",
             entry.name, entry.file);
      continue;
    }

    entry.hashes.clear();
    entry.any_hash = false;
    if (const auto* hash_node = table->get("hash")) {
      if (const auto* s = hash_node->as_string();
          s && xe::string_util::trim(s->get()) == "*") {
        entry.any_hash = true;
      } else {
        entry.hashes = GetHashes(hash_node);
      }
    } else {
      // UI-imported .xex plugins may omit hash when the module hash is unknown.
      entry.any_hash = true;
    }

    if (!entry.any_hash && entry.hashes.empty()) {
      const std::string file =
          fmt::format("plugins/{:08X}/plugins.toml", title_id);

      XELOGE("Hash error! skipping plugin {} in: {}", entry.name, file);
      continue;
    }

    plugin_configs_.push_back(entry);
  }
}

std::vector<uint64_t> PluginLoader::GetHashes(
    const toml::node* toml_entry) const {
  std::vector<uint64_t> hashes;

  if (!toml_entry) {
    return hashes;
  }

  if (toml_entry->is_value()) {
    const auto* str = toml_entry->as_string();
    if (!str) {
      return hashes;
    }
    const std::string hash = str->get();

    if (hash.empty()) {
      return hashes;
    }

    hashes.push_back(xe::string_util::from_string<uint64_t>(hash, true));
  }

  if (toml_entry->is_array()) {
    for (const auto& hash_entry : *toml_entry->as_array()) {
      const auto* str = hash_entry.as_string();
      if (!str || str->get().empty()) {
        continue;
      }

      hashes.push_back(
          xe::string_util::from_string<uint64_t>(str->get(), true));
    }
  }
  return hashes;
}

bool PluginLoader::IsAnyPluginForTitleAvailable(
    const uint32_t title_id, const uint64_t module_hash) const {
  const auto result = std::find_if(
      plugin_configs_.cbegin(), plugin_configs_.cend(),
      [title_id, module_hash](const PluginInfoEntry& entry) {
        const bool hash_exists =
            entry.any_hash ||
            std::find(entry.hashes.cbegin(), entry.hashes.cend(),
                      module_hash) != entry.hashes.cend();

        return entry.is_enabled && entry.title_id == title_id && hash_exists;
      });

  return result != plugin_configs_.cend();
}

void PluginLoader::LoadTitlePlugins(const uint32_t title_id,
                                    const uint64_t module_hash) {
  std::vector<PluginInfoEntry> title_plugins;

  std::copy_if(plugin_configs_.cbegin(), plugin_configs_.cend(),
               std::back_inserter(title_plugins),
               [title_id, module_hash](const PluginInfoEntry& entry) {
                 const bool hash_exists =
                     entry.any_hash ||
                     std::find(entry.hashes.cbegin(), entry.hashes.cend(),
                               module_hash) != entry.hashes.cend();
                 return entry.is_enabled && entry.title_id == title_id &&
                        hash_exists;
               });

  if (title_plugins.empty()) {
    return;
  }

  if (!CreatePluginDevice(title_id)) {
    XELOGE("Plugins: Failed to create plugin device for title {:08X}",
           title_id);
    return;
  }

  for (const auto& entry : title_plugins) {
    kernel::object_ref<kernel::XHostThread> plugin_thread =
        kernel::object_ref<kernel::XHostThread>(new xe::kernel::XHostThread(
            kernel_state_, 128 * 1024, 0, [this, entry]() {
              LoadTitlePlugin(entry);
              return 0;
            }));

    plugin_thread->set_name(
        fmt::format("Plugin Loader: {} Thread", entry.name));
    plugin_thread->Create();

    xe::threading::Wait(plugin_thread->thread(), false);

    is_any_plugin_loaded_ = true;
  }
}

void PluginLoader::LoadTitlePlugin(const PluginInfoEntry& entry) {
  auto user_module =
      kernel_state_->LoadUserModule(fmt::format("plugins:\\{}", entry.file));

  if (!user_module) {
    return;
  }

  kernel_state_->FinishLoadingUserModule(user_module);
  const uint32_t hmodule = user_module->hmodule_ptr();

  if (hmodule == 0) {
    return;
  }

  kernel_state_->memory()
      ->TranslateVirtual<xe::kernel::X_LDR_DATA_TABLE_ENTRY*>(hmodule)
      ->load_count++;

  XELOGI("Plugin Loader: {} Plugin successfully loaded!", entry.name);
}

bool PluginLoader::CreatePluginDevice(const uint32_t title_id) {
  constexpr std::string_view mount_plugins = "\\Device\\Plugins";

  const std::filesystem::path plugins_host_path = ResolveTitleDir(title_id);

  kernel_state_->file_system()->RegisterSymbolicLink("plugins:", mount_plugins);
  auto device_plugins = std::make_unique<xe::vfs::HostPathDevice>(
      mount_plugins, plugins_host_path, false);

  if (!device_plugins->Initialize()) {
    XELOGE("Plugins: Unable to mount {}; file not found or corrupt.",
           plugins_host_path);
    return false;
  }

  if (!kernel_state_->file_system()->RegisterDevice(
          std::move(device_plugins))) {
    XELOGE("Plugins: Unable to register {}.", mount_plugins);
    return false;
  }

  return true;
}

}  // namespace patcher
}  // namespace xe
