#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  elif [[ -d "/opt/homebrew/opt/openjdk" ]]; then
    export JAVA_HOME="/opt/homebrew/opt/openjdk"
  fi
fi
if [[ -n "${JAVA_HOME:-}" && -d "${JAVA_HOME}/bin" ]]; then
  export PATH="${JAVA_HOME}/bin:${PATH}"
fi

OUT_DIR="${REPO_ROOT}/build/daemon_tests"
rm -rf "${OUT_DIR}"
mkdir -p "${OUT_DIR}"

javac -source 8 -target 8 -encoding UTF-8 -d "${OUT_DIR}" \
  "${REPO_ROOT}/daemon/src/dev/anomalyy/fridamgrd/JsonUtil.java" \
  "${REPO_ROOT}/daemon/src/dev/anomalyy/fridamgrd/Validators.java" \
  "${REPO_ROOT}/daemon/tests/FridaMgrDaemonTests.java"

java -cp "${OUT_DIR}" FridaMgrDaemonTests
