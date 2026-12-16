#ifndef STUBS_HOST_TRANSPORT_XENIA_KERNEL_XOBJECT_H_
#define STUBS_HOST_TRANSPORT_XENIA_KERNEL_XOBJECT_H_

#include <cstdint>
#include <cstring>

#include "xenia/base/byte_order.h"

namespace xe {

template <typename T>
inline T load_and_swap(const void* mem) {
  T val;
  std::memcpy(&val, mem, sizeof(T));
  return xe::byte_swap(val);
}

template <typename T>
inline void store_and_swap(void* mem, T value) {
  const T swapped = xe::byte_swap(value);
  std::memcpy(mem, &swapped, sizeof(T));
}

class ByteStream;
namespace threading {
class Event {
 public:
  virtual ~Event() = default;
};
}  // namespace threading
namespace kernel {

class KernelState;

template <typename T>
class object_ref {
 public:
  object_ref() = default;
  explicit object_ref(T* obj) : obj_(obj) {}
  T* get() const { return obj_; }
  T* operator->() const { return obj_; }
  explicit operator bool() const { return obj_ != nullptr; }
 private:
  T* obj_ = nullptr;
};

class XObject {
 public:
  enum class Type {
    Undefined = 0,
    Socket = 11,
  };
  XObject() = default;
  XObject(KernelState*, Type) {}
  virtual ~XObject() = default;
  virtual bool Save(ByteStream*) { return false; }
  virtual bool PostRestore() { return true; }
};

}  // namespace kernel
}  // namespace xe

#endif  // STUBS_HOST_TRANSPORT_XENIA_KERNEL_XOBJECT_H_
