#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

VERSION_FILE="${REPO_ROOT}/VERSION"
VERSION="${VERSION_OVERRIDE:-$(tr -d '[:space:]' < "${VERSION_FILE}")}"
VERSION_CODE="${VERSION_CODE:-${GITHUB_RUN_NUMBER:-1}}"
CHANNEL="${OTA_CHANNEL:-stable}"
CHANGELOG="${OTA_CHANGELOG:-Release v${VERSION}}"

OTA_DIST="${REPO_ROOT}/ota/dist"
mkdir -p "${OTA_DIST}/apk" "${OTA_DIST}/core" "${OTA_DIST}/hooks"

# Stage available artifacts into ota/dist/
if [[ -f "${REPO_ROOT}/build/FridaHookManager.apk" ]]; then
  cp -f "${REPO_ROOT}/build/FridaHookManager.apk" "${OTA_DIST}/apk/FridaHookManager.apk"
fi

copy_core() {
  local src="$1"
  local name="$2"
  if [[ -f "${src}" ]]; then
    cp -f "${src}" "${OTA_DIST}/core/${name}"
  fi
}

copy_core "${REPO_ROOT}/build/fridamgrd.jar" "fridamgrd.jar"
copy_core "${REPO_ROOT}/device/supervisor.sh" "supervisor.sh"
copy_core "${REPO_ROOT}/device/ota_apply_core.sh" "ota_apply_core.sh"
copy_core "${REPO_ROOT}/bin/libnoselinux.so" "libnoselinux.so"
if [[ -f "${REPO_ROOT}/device/60-voyahmods.sh" ]]; then
  copy_core "${REPO_ROOT}/device/60-voyahmods.sh" "60-voyahmods.sh"
elif [[ -f "${REPO_ROOT}/device/boot_hook.sh" ]]; then
  copy_core "${REPO_ROOT}/device/boot_hook.sh" "60-voyahmods.sh"
fi
copy_core "${REPO_ROOT}/bin/frida-inject-15" "frida-inject-15"

# Build manifest.json strictly per docs/CONTRACTS.md using python3 (zero external deps)
REPO_ROOT="${REPO_ROOT}" \
OTA_DIST="${OTA_DIST}" \
VERSION="${VERSION}" \
VERSION_CODE="${VERSION_CODE}" \
CHANNEL="${CHANNEL}" \
CHANGELOG="${CHANGELOG}" \
python3 - <<'PY'
import datetime
import hashlib
import json
import os
import pathlib
import shutil

repo_root = pathlib.Path(os.environ["REPO_ROOT"])
ota_dist = pathlib.Path(os.environ["OTA_DIST"])
version = os.environ["VERSION"]
version_code = int(os.environ.get("VERSION_CODE", "1") or "1")
channel = os.environ.get("CHANNEL", "stable")
changelog = os.environ.get("CHANGELOG", f"Release v{version}")

def sha256_and_size(path: pathlib.Path):
    if not path.is_file():
        return "", 0
    h = hashlib.sha256()
    size = 0
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
            size += len(chunk)
    return h.hexdigest(), size

apk_path = ota_dist / "apk" / "FridaHookManager.apk"
apk_sha, apk_size = sha256_and_size(apk_path)

core_spec = [
    ("fridamgrd.jar", "/data/local/voyahmods/fridamgrd.jar", "0644"),
    ("supervisor.sh", "/data/local/voyahmods/supervisor.sh", "0755"),
    ("ota_apply_core.sh", "/data/local/voyahmods/ota_apply_core.sh", "0755"),
    ("libnoselinux.so", "/data/local/voyahmods/libnoselinux.so", "0755"),
    ("60-voyahmods.sh", "/data/local/tmp/boot-hooks.d/60-voyahmods.sh", "0755"),
    ("frida-inject-15", "/data/local/voyahmods/frida-inject-15", "0755"),
]

core_files = {}
for name, dest, mode in core_spec:
    p = ota_dist / "core" / name
    if p.is_file():
        sha, size = sha256_and_size(p)
        core_files[name] = {
            "url": f"core/{name}",
            "sha256": sha,
            "size": size,
            "dest": dest,
            "mode": mode,
        }

hooks_dir = repo_root / "hooks"
catalog_file = hooks_dir / "hooks.json"
hook_entries = []

if catalog_file.is_file():
    catalog = json.loads(catalog_file.read_text(encoding="utf-8"))
    raw_hooks = catalog.get("hooks", [])
else:
    raw_hooks = []
    for js_path in sorted(hooks_dir.glob("*.js")):
        hid = js_path.stem
        raw_hooks.append({
            "id": hid,
            "script": f"hooks/{hid}.js",
            "target": f"hooks/{hid}.target",
            "meta": f"hooks/{hid}.meta.json",
        })

for item in raw_hooks:
    hid = item["id"]
    script_src = repo_root / item["script"]
    if not script_src.is_file():
        continue

    js_dst = ota_dist / "hooks" / f"{hid}.js"
    shutil.copy2(script_src, js_dst)
    js_sha, js_size = sha256_and_size(js_dst)

    target_val = ""
    target_src = repo_root / item.get("target", f"hooks/{hid}.target")
    if target_src.is_file():
        target_val = target_src.read_text(encoding="utf-8").strip()
        shutil.copy2(target_src, ota_dist / "hooks" / f"{hid}.target")

    meta_src = repo_root / item.get("meta", f"hooks/{hid}.meta.json")
    meta = {}
    meta_url = None
    meta_sha = None
    meta_size = None
    if meta_src.is_file():
        meta = json.loads(meta_src.read_text(encoding="utf-8"))
        meta_dst = ota_dist / "hooks" / f"{hid}.meta.json"
        shutil.copy2(meta_src, meta_dst)
        meta_url = f"hooks/{hid}.meta.json"
        meta_sha, meta_size = sha256_and_size(meta_dst)

    entry = {
        "id": hid,
        "name": meta.get("name", hid),
        "description": meta.get("description", ""),
        "version": meta.get("version", version),
        "target": meta.get("target", target_val or "unknown"),
        "url": f"hooks/{hid}.js",
        "sha256": js_sha,
        "size": js_size,
    }
    if meta_url:
        entry["metaUrl"] = meta_url
        entry["metaSha256"] = meta_sha
        entry["metaSize"] = meta_size
    if meta.get("compatibleFirmware"):
        entry["compatibleFirmware"] = meta["compatibleFirmware"]

    hook_entries.append(entry)

manifest = {
    "schemaVersion": 1,
    "channel": channel,
    "generatedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "apk": {
        "package": "dev.anomalyy.fridahookmanager",
        "versionCode": version_code,
        "versionName": version,
        "url": "apk/FridaHookManager.apk",
        "sha256": apk_sha,
        "size": apk_size,
        "changelog": changelog,
    },
    "core": {
        "version": version,
        "files": core_files,
    },
    "hooks": hook_entries,
}

out_path = ota_dist / "manifest.json"
out_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Generated {out_path} (version={version}, core_files={len(core_files)}, hooks={len(hook_entries)}, apk_size={apk_size})")
PY

# Optional Ed25519 signature over exact bytes of manifest.json
if [[ -n "${OTA_SIGNING_PRIVATE_KEY_FILE:-}" ]]; then
  if [[ ! -f "${OTA_SIGNING_PRIVATE_KEY_FILE}" ]]; then
    echo "Error: OTA_SIGNING_PRIVATE_KEY_FILE not found: ${OTA_SIGNING_PRIVATE_KEY_FILE}" >&2
    exit 1
  fi
  openssl pkeyutl -sign -rawin \
    -inkey "${OTA_SIGNING_PRIVATE_KEY_FILE}" \
    -in "${OTA_DIST}/manifest.json" \
    | base64 | tr -d '\n' > "${OTA_DIST}/manifest.json.sig"
  printf '\n' >> "${OTA_DIST}/manifest.json.sig"
  echo "Signed ${OTA_DIST}/manifest.json -> ${OTA_DIST}/manifest.json.sig (Ed25519)"
else
  rm -f "${OTA_DIST}/manifest.json.sig"
  echo "Note: OTA_SIGNING_PRIVATE_KEY_FILE not set — skipping Ed25519 signature."
fi
