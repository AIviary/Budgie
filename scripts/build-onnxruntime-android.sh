#!/usr/bin/env bash
# build-onnxruntime-android.sh
#
# Build ONNX Runtime 1.28.2 for Android arm64-v8a from source.
# Output: build/onnxruntime-android-install/{lib,include}/
#
# Required environment variables (or defaults from common CI paths):
#   ANDROID_SDK   – path to the Android SDK root
#   ANDROID_NDK   – path to NDK 27.2.12479018 (r27c) inside the SDK
#   ORT_SRC       – path to the onnxruntime source checkout
#                   (default: third_party/onnxruntime)
#   ORT_BUILD     – build output directory
#                   (default: build/onnxruntime-android-build)
#   ORT_INSTALL   – install output directory
#                   (default: build/onnxruntime-android-install)
#
# Usage:
#   # Clone ORT first (not a submodule because the repo is 2.7 GB):
#   git clone --depth 1 --branch v1.28.2 \
#       https://github.com/microsoft/onnxruntime third_party/onnxruntime
#   ./scripts/build-onnxruntime-android.sh

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

# ---- Paths ----------------------------------------------------------------

ANDROID_SDK="${ANDROID_SDK:-${ANDROID_HOME:-}}"
NDK_VERSION="27.2.12479018"

if [[ -z "${ANDROID_SDK}" ]]; then
    # Common CI / GitHub Actions default
    ANDROID_SDK="${HOME}/android-sdk"
fi

ANDROID_NDK="${ANDROID_NDK:-${ANDROID_SDK}/ndk/${NDK_VERSION}}"
ORT_SRC="${ORT_SRC:-${PROJECT_ROOT}/third_party/onnxruntime}"
ORT_BUILD="${ORT_BUILD:-${PROJECT_ROOT}/build/onnxruntime-android-build}"
ORT_INSTALL="${ORT_INSTALL:-${PROJECT_ROOT}/build/onnxruntime-android-install}"

echo "--- ONNX Runtime Android build ---"
echo "ORT source : ${ORT_SRC}"
echo "ORT build  : ${ORT_BUILD}"
echo "ORT install: ${ORT_INSTALL}"
echo "Android SDK: ${ANDROID_SDK}"
echo "Android NDK: ${ANDROID_NDK}"

# ---- Validate -------------------------------------------------------------

if [[ ! -f "${ORT_SRC}/tools/ci_build/build.py" ]]; then
    echo "ERROR: ${ORT_SRC}/tools/ci_build/build.py not found."
    echo "Clone ORT first:"
    echo "  git clone --depth 1 --branch v1.28.2 \\"
    echo "      https://github.com/microsoft/onnxruntime third_party/onnxruntime"
    exit 1
fi

if [[ ! -d "${ANDROID_NDK}" ]]; then
    echo "ERROR: NDK r27c not found at ${ANDROID_NDK}"
    echo "Install it with:"
    echo "  sdkmanager 'ndk;${NDK_VERSION}'"
    exit 1
fi

# ---- Build ----------------------------------------------------------------

mkdir -p "${ORT_BUILD}" "${ORT_INSTALL}/lib" "${ORT_INSTALL}/include"

python3 "${ORT_SRC}/tools/ci_build/build.py" \
    --android \
    --android_sdk_path "${ANDROID_SDK}" \
    --android_ndk_path "${ANDROID_NDK}" \
    --android_abi arm64-v8a \
    --android_api 24 \
    --build_dir "${ORT_BUILD}" \
    --build_shared_lib \
    --cmake_generator Ninja \
    --config Release \
    --parallel \
    --skip_tests \
    --use_nnapi \
    --use_xnnpack \
    --cmake_extra_defines \
        ANDROID_STL=c++_shared

# ---- Install --------------------------------------------------------------
# build.py outputs the .so to {build_dir}/arm64-v8a/Release/

SO_PATH="${ORT_BUILD}/arm64-v8a/Release/libonnxruntime.so"
if [[ ! -f "${SO_PATH}" ]]; then
    echo "ERROR: Expected ${SO_PATH} after build — check build output above."
    exit 1
fi

cp "${SO_PATH}" "${ORT_INSTALL}/lib/libonnxruntime.so"

# Copy the public C/C++ API headers flat into include/.
# sherpa-onnx includes them as: #include "onnxruntime_cxx_api.h"
HEADER_SRC="${ORT_SRC}/include/onnxruntime/core/session"
cp "${HEADER_SRC}"/onnxruntime_c_api.h    "${ORT_INSTALL}/include/"
cp "${HEADER_SRC}"/onnxruntime_cxx_api.h  "${ORT_INSTALL}/include/"
cp "${HEADER_SRC}"/onnxruntime_cxx_inline.h "${ORT_INSTALL}/include/" 2>/dev/null || true
cp "${HEADER_SRC}"/onnxruntime_session_options_config_keys.h \
   "${ORT_INSTALL}/include/" 2>/dev/null || true
cp "${HEADER_SRC}"/onnxruntime_run_options_config_keys.h \
   "${ORT_INSTALL}/include/" 2>/dev/null || true

# Some ORT versions also need provider headers.
for f in "${ORT_SRC}"/include/onnxruntime/core/providers/*/provider_api.h; do
    [[ -f "$f" ]] && cp "$f" "${ORT_INSTALL}/include/" || true
done

echo ""
echo "Done. Installed to ${ORT_INSTALL}"
echo "  lib : $(ls "${ORT_INSTALL}/lib/")"
echo "  headers: $(ls "${ORT_INSTALL}/include/")"
