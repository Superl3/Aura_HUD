#!/usr/bin/env bash
set -euo pipefail
REPO_DIR="$(cd "$(dirname "$0")/../.." && pwd)"
JARS="${AURAHUD_REVIEW_JARS:?Set AURAHUD_REVIEW_JARS to the pinned Kotlin/JUnit compiler jar directory described in the M review}"
TEST_DIR="$(mktemp -d)"
trap 'rm -rf "$TEST_DIR"' EXIT
CP="$JARS/kotlin-stdlib-2.2.10.jar:$JARS/kotlinx-coroutines-core-jvm-1.10.2.jar:$JARS/junit-4.13.2.jar:$JARS/hamcrest-core-1.3.jar:$JARS/annotations-23.0.0.jar"
java -cp "$JARS/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 17 -classpath "$CP" -d "$TEST_DIR/regression.jar" \
  "$REPO_DIR/core-contract/src/main/kotlin/io/github/superl3/aurahud/contract/HudContract.kt" \
  "$REPO_DIR/core-contract/src/main/kotlin/io/github/superl3/aurahud/contract/HardwareContract.kt" \
  "$REPO_DIR/core-contract/src/main/kotlin/io/github/superl3/aurahud/contract/ServiceContract.kt" \
  "$REPO_DIR/companion-transport/src/main/kotlin/io/github/superl3/aurahud/transport/wire/Wire.kt" \
  "$REPO_DIR/tools/review/StaleNotificationReplayRegression.kt"
java -cp "$TEST_DIR/regression.jar:$CP" org.junit.runner.JUnitCore \
  io.github.superl3.aurahud.transport.wire.StaleNotificationReplayRegression
