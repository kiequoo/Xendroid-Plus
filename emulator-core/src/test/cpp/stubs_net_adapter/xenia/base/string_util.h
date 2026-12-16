#ifndef XENIA_TEST_STUBS_NET_ADAPTER_STRING_UTIL_H_
#define XENIA_TEST_STUBS_NET_ADAPTER_STRING_UTIL_H_

#include <cctype>
#include <string>

namespace xe {
namespace string_util {

inline std::string trim(const std::string& input) {
  size_t start = 0;
  while (start < input.size() &&
         std::isspace(static_cast<unsigned char>(input[start]))) {
    ++start;
  }
  size_t end = input.size();
  while (end > start &&
         std::isspace(static_cast<unsigned char>(input[end - 1]))) {
    --end;
  }
  return input.substr(start, end - start);
}

}  // namespace string_util
}  // namespace xe

#endif  // XENIA_TEST_STUBS_NET_ADAPTER_STRING_UTIL_H_
