#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
PUBLIC_DIR="${REPO_ROOT}/web/public"
OTA_DIST="${REPO_ROOT}/ota/dist"

mkdir -p "${PUBLIC_DIR}/apk" "${PUBLIC_DIR}/core" "${PUBLIC_DIR}/hooks" "${PUBLIC_DIR}/ota"

copy_if_exists() {
  local src="$1"
  local dst="$2"
  if [[ -f "${src}" ]]; then
    cp -f "${src}" "${dst}"
    echo "  + ${dst#"${REPO_ROOT}/"}"
  fi
}

echo "Syncing artifacts into web/public/ ..."

# APK
copy_if_exists "${REPO_ROOT}/build/FridaHookManager.apk" "${PUBLIC_DIR}/apk/FridaHookManager.apk"

# Core files
copy_if_exists "${REPO_ROOT}/build/fridamgrd.jar" "${PUBLIC_DIR}/core/fridamgrd.jar"
copy_if_exists "${REPO_ROOT}/device/supervisor.sh" "${PUBLIC_DIR}/core/supervisor.sh"
copy_if_exists "${REPO_ROOT}/device/ota_apply_core.sh" "${PUBLIC_DIR}/core/ota_apply_core.sh"
copy_if_exists "${REPO_ROOT}/bin/libnoselinux.so" "${PUBLIC_DIR}/core/libnoselinux.so"
copy_if_exists "${REPO_ROOT}/bin/frida-inject-15" "${PUBLIC_DIR}/core/frida-inject-15"

if [[ -f "${REPO_ROOT}/device/60-voyahmods.sh" ]]; then
  copy_if_exists "${REPO_ROOT}/device/60-voyahmods.sh" "${PUBLIC_DIR}/core/60-voyahmods.sh"
elif [[ -f "${REPO_ROOT}/device/boot_hook.sh" ]]; then
  copy_if_exists "${REPO_ROOT}/device/boot_hook.sh" "${PUBLIC_DIR}/core/60-voyahmods.sh"
fi

# Hooks
if [[ -d "${REPO_ROOT}/hooks" ]]; then
  for f in "${REPO_ROOT}/hooks/"*.js "${REPO_ROOT}/hooks/"*.target "${REPO_ROOT}/hooks/"*.meta.json; do
    [[ -f "${f}" ]] || continue
    copy_if_exists "${f}" "${PUBLIC_DIR}/hooks/$(basename "${f}")"
  done
fi

# OTA manifest (+ optional signature)
if [[ -f "${OTA_DIST}/manifest.json" ]]; then
  copy_if_exists "${OTA_DIST}/manifest.json" "${PUBLIC_DIR}/ota/manifest.json"
elif [[ -f "${REPO_ROOT}/ota/manifest.json" ]]; then
  copy_if_exists "${REPO_ROOT}/ota/manifest.json" "${PUBLIC_DIR}/ota/manifest.json"
fi

if [[ -f "${OTA_DIST}/manifest.json.sig" ]]; then
  copy_if_exists "${OTA_DIST}/manifest.json.sig" "${PUBLIC_DIR}/ota/manifest.json.sig"
fi

# Apple Music one-shot fix script into app assets (if present)
AM_SCRIPT="${REPO_ROOT}/tools/apple-music-login/apple_music_login_fix.js"
if [[ -f "${AM_SCRIPT}" ]]; then
  mkdir -p "${REPO_ROOT}/app/src/main/assets"
  copy_if_exists "${AM_SCRIPT}" "${REPO_ROOT}/app/src/main/assets/apple_music_login_fix.js"
fi

echo "Asset sync complete."
