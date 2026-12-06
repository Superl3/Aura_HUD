#!/usr/bin/env bash
set -euo pipefail
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../../.." && pwd)"
out="${1:-$root/build/native-host-tests}"
mkdir -p "$out"
if [[ -z "${RX_NATIVE_HEADERS:-}" ]]; then
    if [[ "${RX_REQUIRE_NATIVE_HEADERS:-0}" == 1 ]]; then
        echo "ERROR: pinned OpenXR/NDK headers are required" >&2
        exit 2
    fi
    echo "SKIP: actual TrackingSampler fault injection (RX_NATIVE_HEADERS not set)"
fi
for mode in debug release; do
    flags=()
    if [[ "$mode" == release ]]; then flags=(-O2 -DNDEBUG); fi
    "${CXX:-g++}" -std=c++17 -Wall -Wextra -Werror -pthread "${flags[@]}" \
        -I"$root/src/main/cpp" "$root/src/test/cpp/mailbox_test.cpp" -o "$out/mailbox_test-$mode"
    "$out/mailbox_test-$mode"
    if [[ -n "${RX_NATIVE_HEADERS:-}" ]]; then
        test -f "$RX_NATIVE_HEADERS/jni.h"
        test -f "$RX_NATIVE_HEADERS/openxr/openxr.h"
        "${CXX:-g++}" -std=c++17 -Wall -Wextra -Werror -Wno-missing-field-initializers \
            "${flags[@]}" -I"$root/src/main/cpp" -I"$RX_NATIVE_HEADERS" \
            "$root/src/test/cpp/tracking_sampler_test.cpp" -o "$out/tracking_sampler_test-$mode"
        "$out/tracking_sampler_test-$mode"
    fi
done
