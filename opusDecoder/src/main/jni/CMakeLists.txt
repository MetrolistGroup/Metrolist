cmake_minimum_required(VERSION 3.21.0 FATAL_ERROR)

project(opusV2JNI C CXX)

set(CMAKE_CXX_STANDARD 11)

# Decoder-only use: keep libopus static and let the linker drop the encoder and everything else
# opus_jni.cc never reaches.
set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
set(OPUS_CUSTOM_MODES OFF CACHE BOOL "" FORCE)
set(OPUS_DRED OFF CACHE BOOL "" FORCE)
set(OPUS_OSCE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "armeabi-v7a")
  # Float builds convert PCM16 output through bionic's 32-bit lrintf, which saves and restores the FP environment
  # per sample. Fixed-point decoding produces PCM16 directly; the float API stays for float sinks.
  set(OPUS_FIXED_POINT ON CACHE BOOL "" FORCE)
  # The NDK already builds armeabi-v7a with NEON; presuming it calls the NEON kernels directly instead of
  # through libopus' runtime dispatch tables (arm64 presumes it on its own).
  set(OPUS_MAY_HAVE_NEON OFF CACHE BOOL "" FORCE)
  set(OPUS_PRESUME_NEON ON CACHE BOOL "" FORCE)
endif()
# libopus embeds `git describe` output as its version, which depends on clone depth and tags; skip it so
# every checkout builds the same library.
set(CMAKE_DISABLE_FIND_PACKAGE_Git ON)
# The version of the pinned libopus revision, independent of the checkout's Git metadata.
set(OPUS_PACKAGE_VERSION "1.6.1-85-ga8b2545e")

# libopus' hardening asserts embed __FILE__; map the checkout path away so builds are reproducible.
set(opus_common_flags "-ffunction-sections -fdata-sections -ffile-prefix-map=${CMAKE_CURRENT_SOURCE_DIR}=.")
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} ${opus_common_flags}")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} ${opus_common_flags}")

add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/libopus" EXCLUDE_FROM_ALL)
if(OPUS_FIXED_POINT)
  # libopus' CMake enables the fixed-point NEON assembly paths when OPUS_PRESUME_NEON is set, but never assembles them;
  # undefine the assembly macro and keep OPUS_ARM_MAY_HAVE_NEON_INTR so libopus headers expose the NEON intrinsics.
  target_compile_definitions(opus PRIVATE OPUS_ARM_MAY_HAVE_NEON_INTR)
  target_compile_options(opus PRIVATE -UOPUS_ARM_PRESUME_NEON)
endif()

add_library(opusV2JNI SHARED opus_jni.cc)

set_target_properties(opusV2JNI PROPERTIES
                      CXX_VISIBILITY_PRESET hidden
                      VISIBILITY_INLINES_HIDDEN ON)

target_include_directories(opusV2JNI PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/libopus/include")

target_link_options(opusV2JNI PRIVATE
                    -Wl,--gc-sections
                    -Wl,--icf=all
                    -Wl,--exclude-libs,ALL
                    -Wl,-z,max-page-size=16384
                    -Wl,--build-id=sha1
                    -s)

target_link_libraries(opusV2JNI PRIVATE opus log)
