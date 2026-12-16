#ifndef XENIA_TEST_STUBS_NET_ADAPTER_CVAR_H_
#define XENIA_TEST_STUBS_NET_ADAPTER_CVAR_H_

#include <map>
#include <string>

namespace cvar {

class IConfigVar {
 public:
  virtual ~IConfigVar() = default;
};

template <typename T>
class ConfigVar : public IConfigVar {
 public:
  explicit ConfigVar(T* ptr) : ptr_(ptr) {}
  const T* current_value() const { return ptr_; }
  void set_value(const T& val) {
    if (ptr_) {
      *ptr_ = val;
    }
  }

 private:
  T* ptr_ = nullptr;
};

inline std::map<std::string, IConfigVar*>* ConfigVars = nullptr;

}  // namespace cvar

#define DEFINE_string(name, value, description, category) \
  namespace cvars {                                       \
  std::string name = (value);                             \
  }

#define DECLARE_string(name) \
  namespace cvars {          \
  extern std::string name;   \
  }

#define OVERRIDE_string(name, value) \
  do {                               \
    cvars::name = (value);           \
  } while (0)

#endif  // XENIA_TEST_STUBS_NET_ADAPTER_CVAR_H_
