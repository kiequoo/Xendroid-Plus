add_library(xenia-kernel STATIC)
xe_platform_sources(xenia-kernel ${CMAKE_CURRENT_SOURCE_DIR} RECURSIVE)
if(ANDROID)
  target_sources(xenia-kernel PRIVATE
    util/http_client_android.h
    util/http_client_android.cc
  )
endif()
# Plain POSIX despite its name, and the desktop Linux build needs it too.
if(NOT WIN32)
  target_sources(xenia-kernel PRIVATE
    util/network_adapter_manager_android.h
    util/network_adapter_manager_android.cc
  )
endif()
target_compile_definitions(xenia-kernel PRIVATE WITH_GZFILEOP)
if(XE_TARGET_X86_64)
  target_compile_definitions(xenia-kernel PRIVATE
    X86_FEATURES
    X86_HAVE_XSAVE_INTRIN
    X86_SSE2
    X86_SSSE3
    X86_SSE42
    X86_AVX2
    X86_AVX512
    X86_AVX512VNNI
    X86_PCLMULQDQ_CRC
    X86_VPCLMULQDQ_CRC
    _WINSOCK_DEPRECATED_NO_WARNINGS
  )
endif()
target_link_libraries(xenia-kernel PUBLIC
  asio fmt mbedtls mspack zlib-ng pugixml
  LibJuice::LibJuiceStatic libminiupnpc-static
  xenia-apu xenia-base xenia-cpu xenia-hid xenia-vfs
)
# The netplay HTTP client on desktop Linux (util/http_client_linux.cc).
if(NOT ANDROID AND NOT WIN32)
  find_package(CURL REQUIRED)
  target_link_libraries(xenia-kernel PUBLIC CURL::libcurl)
endif()
xe_target_defaults(xenia-kernel)

if(XENIA_BUILD_TESTS)
  set(CMAKE_FOLDER "tests")
  add_subdirectory(testing)
endif()
