/**
 ******************************************************************************
 * Xenia : Xbox 360 Emulator Research Project                                 *
 ******************************************************************************
 * Copyright 2025 Xenia Canary. All rights reserved.                          *
 * Released under the BSD license - see LICENSE in the root for more details. *
 ******************************************************************************
 */

#include "xenia/kernel/util/friends_util.h"

#include <algorithm>

#include "third_party/fmt/include/fmt/format.h"
#include "xenia/base/cvar.h"
#include "xenia/base/logging.h"
#include "xenia/base/string_util.h"
#include "xenia/kernel/XLiveAPI.h"
#include "xenia/kernel/util/shim_utils.h"
#include "xenia/kernel/xnet.h"

DEFINE_string(friends_xuids, "", "Comma delimited list of XUIDs. (Max 100)",
              "Live");

namespace xe {
namespace kernel {

std::vector<std::string> ParseDelimitedList(std::string_view csv,
                                            uint32_t count) {
  std::vector<std::string> parsed_list;
  if (csv.empty()) {
    return parsed_list;
  }

  size_t pos = 0;
  while (pos < csv.size()) {
    size_t line_end = csv.find_first_of("\r\n", pos);
    if (line_end == std::string_view::npos) {
      line_end = csv.size();
    }
    const std::string line =
        xe::string_util::trim(std::string(csv.substr(pos, line_end - pos)));
    pos = line_end;
    while (pos < csv.size() && (csv[pos] == '\r' || csv[pos] == '\n')) {
      ++pos;
    }
    if (line.empty() || line.front() == '#') {
      continue;
    }

    size_t tok_start = 0;
    while (tok_start <= line.size()) {
      size_t comma = line.find(',', tok_start);
      if (comma == std::string::npos) {
        comma = line.size();
      }
      std::string token =
          xe::string_util::trim(line.substr(tok_start, comma - tok_start));
      if (!token.empty()) {
        parsed_list.push_back(std::move(token));
        if (count != 0 && parsed_list.size() >= count) {
          return parsed_list;
        }
      }
      tok_start = comma + 1;
    }
  }

  return parsed_list;
}

std::string BuildCSVFromVector(std::vector<std::string>& data, uint32_t count) {
  if (count != 0 && data.size() > count) {
    data.resize(count);
  }

  std::string out;
  for (size_t i = 0; i < data.size(); ++i) {
    const std::string item = xe::string_util::trim(data[i]);
    if (item.empty()) {
      continue;
    }
    if (!out.empty()) {
      out.push_back(',');
    }
    out.append(item);
  }
  return out;
}

std::set<uint64_t> ParseFriendsXUIDs() {
  const auto& xuids = cvars::friends_xuids;

  const std::vector<std::string> friends_xuids =
      ParseDelimitedList(xuids, X_ONLINE_MAX_FRIENDS);

  std::set<uint64_t> xuids_parsed;

  uint32_t index = 0;
  for (const auto& friend_xuid : friends_xuids) {
    const uint64_t xuid = string_util::from_string<uint64_t>(
        xe::string_util::trim(friend_xuid), true);

    if (xuid == 0) {
      XELOGI("{}: Skip adding invalid friend XUID!", __func__);
      continue;
    }

    if (index == 0 && xuid <= X_ONLINE_MAX_FRIENDS) {
      kernel_state()->GetXboxLiveAPI()->SetDummyFriendsCount(
          static_cast<uint32_t>(xuid));

      index++;
      continue;
    }

    xuids_parsed.insert(xuid);

    index++;
  }

  return xuids_parsed;
}

void AddFriendToConfig(uint64_t xuid) {
  const auto delimiter = cvars::friends_xuids.empty() ? "" : ",";
  const std::string xuids =
      cvars::friends_xuids + fmt::format("{}{:016X}", delimiter, xuid);

  std::vector<std::string> friend_xuids =
      ParseDelimitedList(xuids, X_ONLINE_MAX_FRIENDS);

  std::sort(friend_xuids.begin(), friend_xuids.end());
  friend_xuids.erase(std::unique(friend_xuids.begin(), friend_xuids.end()),
                     friend_xuids.end());

  const std::string friends_list =
      BuildCSVFromVector(friend_xuids, X_ONLINE_MAX_FRIENDS);

  OVERRIDE_string(friends_xuids, friends_list);
}

void RemoveFriendFromConfig(uint64_t xuid) {
  const std::string xuid_str = fmt::format("{:016X}", xuid);

  std::vector<std::string> friend_xuids =
      ParseDelimitedList(cvars::friends_xuids, X_ONLINE_MAX_FRIENDS);

  friend_xuids.erase(
      std::remove(friend_xuids.begin(), friend_xuids.end(), xuid_str),
      friend_xuids.end());

  const std::string friends_list =
      BuildCSVFromVector(friend_xuids, X_ONLINE_MAX_FRIENDS);

  OVERRIDE_string(friends_xuids, friends_list);
}

}  // namespace kernel
}  // namespace xe
