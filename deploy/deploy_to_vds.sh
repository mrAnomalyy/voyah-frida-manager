#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
WEB_DIR="${REPO_ROOT}/web"
OTA_DIST_DIR="${REPO_ROOT}/ota/dist"

VDS_HOST="${VDS_HOST:-anomalyko.fvds.ru}"
VDS_USER="${VDS_USER:-anomalyy}"
VDS_PORT="${VDS_PORT:-22}"
REMOTE_DIR="${REMOTE_DIR:-/home/${VDS_USER}/frida-manager}"
HTTP_PORT="${FRIDA_MANAGER_HTTP_PORT:-8089}"
HTTPS_PORT="${FRIDA_MANAGER_HTTPS_PORT:-3443}"
PUBLIC_URL="${PUBLIC_URL:-https://mr.anomalyy.hlab.kz:3443/frida-manager/}"

SSH_OPTS=(-p "${VDS_PORT}" -o ConnectTimeout=10)
SCP_OPTS=(-P "${VDS_PORT}" -o ConnectTimeout=10)
if [[ -n "${VDS_SSH_KEY:-}" ]]; then
  SSH_OPTS+=(-i "${VDS_SSH_KEY}")
  SCP_OPTS+=(-i "${VDS_SSH_KEY}")
fi

REMOTE="${VDS_USER}@${VDS_HOST}"

echo "[1/5] Generating manifest, syncing web assets, and building frontend..."
bash "${REPO_ROOT}/scripts/build_manifest.sh"
bash "${REPO_ROOT}/scripts/sync_assets.sh"

cd "${WEB_DIR}"
if [[ ! -d node_modules || bun.lock -nt node_modules ]]; then
  bun install --frozen-lockfile || bun install
fi
bun run build

echo "[2/5] Preparing remote directory ${REMOTE_DIR} on ${VDS_HOST}..."
REMOTE_RESOLVED="$(ssh "${SSH_OPTS[@]}" "${REMOTE}" "bash -c 'dir=\"\$1\"; case \"\$dir\" in \"~/\"*) dir=\"\$HOME/\${dir#~/}\" ;; \"~\") dir=\"\$HOME\" ;; esac; mkdir -p \"\${dir}/dist\" \"\${dir}/apk\" \"\${dir}/core\" \"\${dir}/hooks\" \"\${dir}/ota\"; printf \"%s\" \"\$dir\"' -- '${REMOTE_DIR}'")"

echo "[3/5] Uploading dist, apk, core, hooks (manifest.json uploaded last for atomicity)..."
COPYFILE_DISABLE=1 tar -C "${WEB_DIR}/dist" \
  --exclude='apk' \
  --exclude='core' \
  --exclude='hooks' \
  --exclude='ota' \
  -cf - . | ssh "${SSH_OPTS[@]}" "${REMOTE}" \
  "rm -rf '${REMOTE_RESOLVED}/dist.new' && mkdir -p '${REMOTE_RESOLVED}/dist.new' && tar -C '${REMOTE_RESOLVED}/dist.new' -xf - && rm -rf '${REMOTE_RESOLVED}/dist.old' && mv '${REMOTE_RESOLVED}/dist' '${REMOTE_RESOLVED}/dist.old' && mv '${REMOTE_RESOLVED}/dist.new' '${REMOTE_RESOLVED}/dist' && rm -rf '${REMOTE_RESOLVED}/dist.old'"

scp "${SCP_OPTS[@]}" \
  "${WEB_DIR}/nginx.conf" \
  "${REPO_ROOT}/deploy/docker-compose.yml" \
  "${REMOTE}:${REMOTE_RESOLVED}/"

# Upload APK if present
if [[ -f "${REPO_ROOT}/build/FridaHookManager.apk" ]]; then
  scp "${SCP_OPTS[@]}" "${REPO_ROOT}/build/FridaHookManager.apk" "${REMOTE}:${REMOTE_RESOLVED}/apk/FridaHookManager.apk.tmp"
  ssh "${SSH_OPTS[@]}" "${REMOTE}" "mv -f '${REMOTE_RESOLVED}/apk/FridaHookManager.apk.tmp' '${REMOTE_RESOLVED}/apk/FridaHookManager.apk'"
fi

# Upload core files atomically
if [[ -d "${OTA_DIST_DIR}/core" ]]; then
  COPYFILE_DISABLE=1 tar -C "${OTA_DIST_DIR}/core" -cf - . | ssh "${SSH_OPTS[@]}" "${REMOTE}" \
    "tar -C '${REMOTE_RESOLVED}/core' -xf -"
fi

# Upload hooks atomically
if [[ -d "${OTA_DIST_DIR}/hooks" ]]; then
  COPYFILE_DISABLE=1 tar -C "${OTA_DIST_DIR}/hooks" -cf - . | ssh "${SSH_OPTS[@]}" "${REMOTE}" \
    "tar -C '${REMOTE_RESOLVED}/hooks' -xf -"
fi

# Atomic manifest switch (MUST be last!)
echo "[4/5] Atomically publishing ota/manifest.json..."
if [[ -f "${OTA_DIST_DIR}/manifest.json.sig" ]]; then
  scp "${SCP_OPTS[@]}" "${OTA_DIST_DIR}/manifest.json.sig" "${REMOTE}:${REMOTE_RESOLVED}/ota/manifest.json.sig.tmp"
  ssh "${SSH_OPTS[@]}" "${REMOTE}" "mv -f '${REMOTE_RESOLVED}/ota/manifest.json.sig.tmp' '${REMOTE_RESOLVED}/ota/manifest.json.sig'"
fi
scp "${SCP_OPTS[@]}" "${OTA_DIST_DIR}/manifest.json" "${REMOTE}:${REMOTE_RESOLVED}/ota/manifest.json.tmp"
ssh "${SSH_OPTS[@]}" "${REMOTE}" "mv -f '${REMOTE_RESOLVED}/ota/manifest.json.tmp' '${REMOTE_RESOLVED}/ota/manifest.json'"

echo "[5/5] Starting nginx container and checking healthz..."
ssh "${SSH_OPTS[@]}" "${REMOTE}" bash -s -- "${REMOTE_RESOLVED}" "${HTTP_PORT}" "${HTTPS_PORT}" "${PUBLIC_URL}" <<'EOF'
set -euo pipefail
REMOTE_DIR="$1"
HTTP_PORT="$2"
HTTPS_PORT="$3"
PUBLIC_URL="$4"

cd "${REMOTE_DIR}"
FRIDA_MANAGER_HTTP_PORT="${HTTP_PORT}" FRIDA_MANAGER_HTTPS_PORT="${HTTPS_PORT}" docker compose up -d --remove-orphans

ok=0
for _ in $(seq 1 15); do
  if curl -sf "http://127.0.0.1:${HTTP_PORT}/healthz" >/dev/null && \
     curl -skf "https://127.0.0.1:${HTTPS_PORT}/frida-manager/healthz" >/dev/null; then
    ok=1
    break
  fi
  sleep 2
done

if [[ "${ok}" -ne 1 ]]; then
  echo "Healthcheck failed! Recent container logs:" >&2
  docker compose logs --tail=30 frida-manager-web >&2 || true
  exit 1
fi

echo "Deploy complete: ${PUBLIC_URL}"
EOF
