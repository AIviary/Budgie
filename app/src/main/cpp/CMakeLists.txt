# CMakeLists.txt — builds libsherpa-onnx-jni.so from source for arm64-v8a.
#
# Gradle sets PROJECT_ROOT and ORT_INSTALL_DIR via cmake arguments.
# ORT_INSTALL_DIR must contain:
#   lib/libonnxruntime.so
#   include/onnxruntime_cxx_api.h  (and other flat ORT public headers)
#
# All FetchContent deps are pre-vendored as git submodules in third_party/.
# FETCHCONTENT_FULLY_DISCONNECTED prevents any network access at build time.

cmake_minimum_required(VERSION 3.22)
project(budgie-jni LANGUAGES CXX C)

# ---------------------------------------------------------------------------
# Paths
# ---------------------------------------------------------------------------

if(NOT DEFINED PROJECT_ROOT)
    get_filename_component(PROJECT_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
endif()

set(THIRD_PARTY "${PROJECT_ROOT}/third_party")

if(NOT DEFINED ORT_INSTALL_DIR)
    set(ORT_INSTALL_DIR "${PROJECT_ROOT}/build/onnxruntime-android-install")
endif()

# ---------------------------------------------------------------------------
# ONNX Runtime: point sherpa-onnx to the pre-built library and headers.
# ---------------------------------------------------------------------------

set(ENV{SHERPA_ONNXRUNTIME_INCLUDE_DIR} "${ORT_INSTALL_DIR}/include")
set(ENV{SHERPA_ONNXRUNTIME_LIB_DIR} "${ORT_INSTALL_DIR}/lib")

# ---------------------------------------------------------------------------
# FetchContent overrides: use submodules, do not download anything.
# ---------------------------------------------------------------------------

set(FETCHCONTENT_FULLY_DISCONNECTED ON CACHE BOOL "" FORCE)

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
# Ensure libonnxruntime.so is in the same output directory as
# libsherpa-onnx-jni.so so that Gradle packages both into the APK.
# ---------------------------------------------------------------------------

add_custom_command(
    TARGET sherpa-onnx-jni POST_BUILD
    COMMAND "${CMAKE_COMMAND}" -E copy_if_different
        "${ORT_INSTALL_DIR}/lib/libonnxruntime.so"
        "$<TARGET_FILE_DIR:sherpa-onnx-jni>/libonnxruntime.so"
    COMMENT "Copy libonnxruntime.so → APK jniLibs"
)
