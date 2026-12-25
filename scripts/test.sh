#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
FAIL=0

echo "=== [1/4] Shell scripts check ==="
if command -v shellcheck >/dev/null 2>&1; then
  SH_FILES=()
  for f in "${REPO_ROOT}/device/"*.sh "${REPO_ROOT}/scripts/"*.sh; do
    [[ -f "${f}" ]] && SH_FILES+=("${f}")
  done
  if [[ ${#SH_FILES[@]} -gt 0 ]]; then
    shellcheck -S warning "${SH_FILES[@]}" || FAIL=1
  fi
else
  echo "WARNING: shellcheck is not installed — skipping shell lint."
fi

echo "=== [2/4] JSON validation ==="
JSON_FILES=()
[[ -f "${REPO_ROOT}/hooks/hooks.json" ]] && JSON_FILES+=("${REPO_ROOT}/hooks/hooks.json")
for f in "${REPO_ROOT}/hooks/"*.meta.json; do
  [[ -f "${f}" ]] && JSON_FILES+=("${f}")
done
[[ -f "${REPO_ROOT}/ota/dist/manifest.json" ]] && JSON_FILES+=("${REPO_ROOT}/ota/dist/manifest.json")

if [[ ${#JSON_FILES[@]} -gt 0 ]]; then
  for jf in "${JSON_FILES[@]}"; do
    python3 -m json.tool "${jf}" >/dev/null || { echo "INVALID JSON: ${jf}" >&2; FAIL=1; }
    echo "  OK: ${jf#"${REPO_ROOT}/"}"
  done
else
  echo "  (no JSON files found to validate)"
fi

echo "=== [3/4] JVM unit tests (fridamgrd) ==="
if [[ -d "${REPO_ROOT}/daemon/tests" ]]; then
  if [[ -f "${REPO_ROOT}/scripts/test_daemon.sh" ]]; then
    bash "${REPO_ROOT}/scripts/test_daemon.sh" || FAIL=1
  else
    echo "  INFO: daemon/tests/ present; add scripts/test_daemon.sh to execute JVM tests."
  fi
else
  echo "  (daemon/tests/ not present — skipping)"
fi

echo "=== [4/4] Web unit tests (bun test) ==="
if [[ -d "${REPO_ROOT}/web" ]]; then
  (cd "${REPO_ROOT}/web" && bun test) || FAIL=1
fi

if [[ "${FAIL}" -ne 0 ]]; then
  echo "TESTS FAILED" >&2
  exit 1
fi
echo "ALL CHECKS PASSED"
