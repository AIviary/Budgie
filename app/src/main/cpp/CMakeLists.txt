# CMakeLists.txt — builds libsherpa-onnx-jni.so from source for arm64-v8a.
#
# Gradle extracts the Maven AAR before CMake runs and passes:
#   SHERPA_ONNXRUNTIME_INCLUDE_DIR  (headers/, with onnxruntime_cxx_api.h)
#   SHERPA_ONNXRUNTIME_LIB_DIR      (jni/arm64-v8a/, with libonnxruntime.so)
#
# All FetchContent deps are pre-vendored as git submodules in third_party/.
# FETCHCONTENT_FULLY_DISCONNECTED prevents any network access at build time.

# kaldifst links with $<LINK_LIBRARY:...>, which CMake 3.24 added.
cmake_minimum_required(VERSION 3.24)
project(budgie-jni LANGUAGES CXX C)

# ---------------------------------------------------------------------------
# Paths
# ---------------------------------------------------------------------------

if(NOT DEFINED PROJECT_ROOT)
    get_filename_component(PROJECT_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
endif()

set(THIRD_PARTY "${PROJECT_ROOT}/third_party")

if(NOT DEFINED SHERPA_ONNXRUNTIME_INCLUDE_DIR)
    set(SHERPA_ONNXRUNTIME_INCLUDE_DIR
        "${PROJECT_ROOT}/app/build/onnxruntime/headers")
endif()
if(NOT DEFINED SHERPA_ONNXRUNTIME_LIB_DIR)
    set(SHERPA_ONNXRUNTIME_LIB_DIR
        "${PROJECT_ROOT}/app/build/onnxruntime/jni/arm64-v8a")
endif()

if(NOT EXISTS "${SHERPA_ONNXRUNTIME_LIB_DIR}/libonnxruntime.so")
    message(FATAL_ERROR
        "libonnxruntime.so is missing at ${SHERPA_ONNXRUNTIME_LIB_DIR}. "
        "Run the Gradle task extractOnnxRuntime first.")
endif()
if(NOT EXISTS "${SHERPA_ONNXRUNTIME_INCLUDE_DIR}/onnxruntime_cxx_api.h" OR
   NOT EXISTS "${SHERPA_ONNXRUNTIME_INCLUDE_DIR}/onnxruntime_float16.h")
    message(FATAL_ERROR
        "ONNX Runtime headers are missing at ${SHERPA_ONNXRUNTIME_INCLUDE_DIR}. "
        "Run the Gradle task extractOnnxRuntime first.")
endif()

# ---------------------------------------------------------------------------
# ONNX Runtime: sherpa-onnx reads these environment variables.
# ---------------------------------------------------------------------------

set(ENV{SHERPA_ONNXRUNTIME_INCLUDE_DIR} "${SHERPA_ONNXRUNTIME_INCLUDE_DIR}")
set(ENV{SHERPA_ONNXRUNTIME_LIB_DIR} "${SHERPA_ONNXRUNTIME_LIB_DIR}")

# ---------------------------------------------------------------------------
# Reproducible build: strip checkout-specific paths and remove build-id.
#
# sherpa-onnx uses SHERPA_ONNX_LOGE which embeds __FILE__ into .rodata string
# literals. Without -ffile-prefix-map, two builds from different checkout paths
# produce different bytes in libsherpa-onnx-jni.so.
# --build-id=none removes the GNU build-id ELF note (a SHA1 of the binary).
# ---------------------------------------------------------------------------
add_compile_options(-ffile-prefix-map=${PROJECT_ROOT}/=)
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,--build-id=none")

# ---------------------------------------------------------------------------
# FetchContent overrides: use submodules, do not download anything.
# ---------------------------------------------------------------------------

set(FETCHCONTENT_FULLY_DISCONNECTED ON CACHE BOOL "" FORCE)
# Eigen adds tests and docs by default. The Android build does not need them.
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(EIGEN_BUILD_DOC OFF CACHE BOOL "" FORCE)

set(FETCHCONTENT_SOURCE_DIR_KALDI_NATIVE_FBANK
    "${THIRD_PARTY}/kaldi-native-fbank" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KISSFFT
    "${THIRD_PARTY}/kissfft" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KALDI_DECODER
    "${THIRD_PARTY}/kaldi-decoder" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KALDIFST
    "${THIRD_PARTY}/kaldifst" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_OPENFST
    "${THIRD_PARTY}/openfst" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_EIGEN
    "${THIRD_PARTY}/eigen" CACHE PATH "" FORCE)
# CMake uppercases the name passed to FetchContent_Declare.
# simple-sentencepiece uses a hyphen; the variable name keeps the hyphen.
set("FETCHCONTENT_SOURCE_DIR_SIMPLE-SENTENCEPIECE"
    "${THIRD_PARTY}/simple-sentencepiece" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_JSON
    "${THIRD_PARTY}/json" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_UTF8PROC
    "${THIRD_PARTY}/utf8proc" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KALDI_NATIVE_IO
    "${THIRD_PARTY}/kaldi_native_io" CACHE PATH "" FORCE)
set(FETCHCONTENT_SOURCE_DIR_KALDI_HMM_GMM
    "${THIRD_PARTY}/kaldi-hmm-gmm" CACHE PATH "" FORCE)

# ---------------------------------------------------------------------------
# Sherpa-ONNX build options (JNI only, no TTS, no binaries, no tests).
# ---------------------------------------------------------------------------

set(SHERPA_ONNX_ENABLE_JNI                           ON  CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_C_API                         OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_TTS                           OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_SPEAKER_DIARIZATION           OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_BINARY                        OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_TESTS                         OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_PORTAUDIO                     OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_WEBSOCKET                     OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_ENABLE_PYTHON                        OFF CACHE BOOL "" FORCE)
set(SHERPA_ONNX_USE_PRE_INSTALLED_ONNXRUNTIME_IF_AVAILABLE ON CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS                                ON  CACHE BOOL "" FORCE)

# ---------------------------------------------------------------------------
# Include sherpa-onnx as a CMake subdirectory.
# ---------------------------------------------------------------------------

add_subdirectory("${THIRD_PARTY}/sherpa-onnx"
                 "${CMAKE_BINARY_DIR}/sherpa-onnx-build"
                 EXCLUDE_FROM_ALL)

# ---------------------------------------------------------------------------
# Copy libonnxruntime.so next to libsherpa-onnx-jni.so so Gradle packages both.
# ---------------------------------------------------------------------------

# sherpa-onnx-jni is created in a subdirectory, so the copy cannot use
# add_custom_command(TARGET ...). A custom target can depend on it.
add_custom_target(copy-onnxruntime ALL
    COMMAND "${CMAKE_COMMAND}" -E copy_if_different
        "${SHERPA_ONNXRUNTIME_LIB_DIR}/libonnxruntime.so"
        "$<TARGET_FILE_DIR:sherpa-onnx-jni>/libonnxruntime.so"
    DEPENDS sherpa-onnx-jni
    COMMENT "Copy libonnxruntime.so into the native output directory"
)

# Tiny JNI helper: sched_setaffinity for local transcription threads.
add_library(budgie-cpu SHARED cpu_affinity.c)
# liblog only, for the errno of a failed sched_setaffinity.
target_link_libraries(budgie-cpu log)
# 16 KB segment alignment, so the library loads on devices with 16 KB pages. sherpa-onnx sets
# this flag for its own targets only, and NDK r27c still aligns to 4 KB by default. Without
# it System.loadLibrary fails there and CpuAffinity.available is false without any notice.
target_link_options(budgie-cpu PRIVATE -Wl,-z,max-page-size=16384)
