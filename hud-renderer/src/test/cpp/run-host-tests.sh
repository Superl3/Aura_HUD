#!/usr/bin/env bash
set -euo pipefail
out="${1:-build/native-host-tests}"
mkdir -p "$out"
"${CXX:-g++}" -std=c++17 -Wall -Wextra -Werror -pthread \
    -Isrc/main/cpp src/test/cpp/mailbox_test.cpp -o "$out/mailbox_test"
"$out/mailbox_test"
