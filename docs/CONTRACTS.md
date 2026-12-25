# Architectural & Protocol Contracts (`dev.anomalyy.fridahookmanager`)

This document is the **single source of truth** shared by `daemon/` (`fridamgrd`), `device/` (`supervisor.sh`, `boot_hook.sh`, `ota_apply_core.sh`), `app/` (Android APK), `hooks/`, `web/` (WebUSB installer), and CI/CD.

---

## 1. Non-Conflict Paths & Identifiers

| Resource | Value | Notes |
|---|---|---|
| Android Package | `dev.anomalyy.fridahookmanager` | Separate from `com.voyahmods.potvornik` & NG |
| Daemon nice-name | `fridamgrd` | Launched via `app_process` |
| UNIX Socket (abstract) | `voyah_fridamgrd` | `LocalServerSocket("voyah_fridamgrd")` |
| Boot hook | `/data/local/tmp/boot-hooks.d/60-voyahmods.sh` | Separate from `55-potvornikd.sh` & `50-passionngd.sh` |
| Base dir | `/data/local/voyahmods/` | Never touch `potvornikd.jar` or foreign hooks |
| Hooks drop-in dir | `/data/local/voyahmods/hooks.d/` | `<id>.js`, `<id>.target`, `<id>.meta.json`, `<id>.disabled` |
| Hook configs dir | `/data/local/voyahmods/config.d/` | `<id>.json` (`0644` / `0600`) |
| Secure wrapper dir | `/data/local/voyahmods/run.d/` | **`0700 root:root`**, files `0600` (NEVER inside `/data/local/tmp/`) |
| State & logs dir | `/data/local/tmp/voyahmods_state/` | `<id>.log`, `supervisor.log`, `fridamgrd.log`, `.inj_pid`, `.injected_pid`, `.inj_time`, `.crashes`, `.tripped`, `.reload` |
| Own killswitches | `/data/local/tmp/voyahmods.disable`, `/data/local/voyahmods/disable`, `/data/local/tmp/fridamgrd.disable` | Never create `/data/local/tmp/voyah_safe_mode` (read-only check only!) |
| Core versions file | `/data/local/voyahmods/core.version` | Single-line semver string (e.g. `1.0.0`) |
| OTA staging dir | `/data/local/voyahmods/ota/` | `0700 root:root`, cleaned after apply |
| Trusted OTA origin | `https://mr.anomalyy.hlab.kz:3443/frida-manager/` | Hardcoded in `fridamgrd` and `app/` — never accept arbitrary URLs over IPC |

---

## 2. IPC Protocol (`LocalServerSocket("voyah_fridamgrd")`)

### Security
- Authenticate **every** accepted connection via `socket.getPeerCredentials().getUid()`:
  - Allow `uid == 0` OR `uid == packageManager.getPackageUid("dev.anomalyy.fridahookmanager", 0)` (resolved via `ActivityThread`/shell `pm list packages -U` / `ServiceManager` or cached with periodic refresh).
  - Reject all other UIDs immediately (close socket).
- Wire format: **one JSON object per line** (`\n`-terminated UTF-8). Request timeout 10s (except `AM_START` / `OTA_*` which may run async or stream status).
- Validation:
  - Hook IDs: `^[a-z0-9_-]{1,64}$`
  - Package names: `^[a-zA-Z0-9._]{3,128}$`
  - Log names: `supervisor` or valid hook ID or `fridamgrd`
  - No arbitrary shell commands, no arbitrary file paths, no arbitrary URLs.

### Commands (Request → Response)

Every response has `{"ok": true, ...}` or `{"ok": false, "error": "<code>", "message": "<text>"}`.

1. `{"cmd":"PING"}`
   → `{"ok":true,"version":"1.0.0","pid":1234,"uptimeSec":42,"capDacOverride":false}`
2. `{"cmd":"STATUS"}`
   → `{"ok":true,"coreVersion":"1.0.0","supervisorRunning":true,"supervisorPid":123,"killswitch":false,"safeMode":false,"selinux":"Permissive","bootHooksSupported":true,"hooks":[HookStatus...],"amSession":{"active":false,"pid":0,"remainingSec":0,"message":""}}`
   where `HookStatus`:
   ```json
   {
     "id": "unlock_booking",
     "name": "Бронирование зарядки",
     "description": "...",
     "version": "1.2.0",
     "target": "com.voyah.car",
     "hasMeta": true,
     "enabled": true,
     "state": "active|disabled|waiting_target|tripped|legacy|error",
     "targetPid": 1234,
     "injectorPid": 5678,
     "crashes": 0,
     "tripped": false,
     "meta": { },
     "config": { }
   }
   ```
3. `{"cmd":"ENABLE_HOOK","id":"unlock_booking"}`
   → removes `<id>.disabled`, clears `<id>.tripped` and `<id>.crashes`, regenerates `run.d/<id>.js`.
4. `{"cmd":"DISABLE_HOOK","id":"unlock_booking"}`
   → touches `<id>.disabled` (supervisor stops injector by PID file within 5s).
5. `{"cmd":"RELOAD_HOOK","id":"unlock_booking"}`
   → regenerates `run.d/<id>.js`, touches `<id>.reload` (supervisor restarts injector **without incrementing `crashes`**).
6. `{"cmd":"RESET_TRIP","id":"unlock_booking"}`
   → removes `<id>.tripped` and `<id>.crashes`.
7. `{"cmd":"SET_CONFIG","id":"unlock_booking","config":{"logLevel":"info","params":{"autoRearm":true}}}`
   → validates against `hooks.d/<id>.meta.json` (`type`, `min`, `max`, `step`, `options`, `maxLength`), writes `/data/local/voyahmods/config.d/<id>.json` atomically, regenerates `run.d/<id>.js`, touches `<id>.reload`.
8. `{"cmd":"GET_LOG","name":"supervisor|fridamgrd|<id>","lines":120,"level":"all|error|info|debug"}`
   → `{"ok":true,"name":"...","lines":["..."],"sizeBytes":1234}`
9. `{"cmd":"CLEAR_LOG","name":"supervisor|fridamgrd|<id>"}`
   → truncates file in place (`copytruncate` safe).
10. `{"cmd":"SET_KILLSWITCH","enabled":true}`
    → touches/removes `/data/local/tmp/voyahmods.disable` (never creates `voyah_safe_mode`).
11. `{"cmd":"REMOVE_HOOK","id":"unlock_booking"}`
    → removes `hooks.d/<id>.{js,target,meta.json,disabled}`, `run.d/<id>.js`, state files (keeps `config.d/<id>.json` optional or removes).
12. `{"cmd":"AM_START"}` (Apple Music 7.0.3 one-shot session)
    → checks `com.apple.android.music` version == `7.0.3`, checks `CapEff` for clearing cache (warns cleanly if lacking `CAP_DAC_OVERRIDE`), runs FootHill guard (`linker64` maps >= 2), injects `apple_music_login_fix.js` via `libnoselinux.so` into temporary PID tracked ONLY by `fridamgrd` (**never in `hooks.d/`**), starts 15-min safety timer in `fridamgrd`.
    → `{"ok":true,"pid":9999,"remainingSec":900,"cacheCleared":true,"warning":""}`
13. `{"cmd":"AM_STOP"}`
    → kills tracked AM injector PID, removes temporary script in `run.d/`, force-stops and relaunches `com.apple.android.music` on clean stock.
14. `{"cmd":"AM_STATUS"}`
    → `{"ok":true,"active":true,"pid":9999,"remainingSec":845,"amVersion":"7.0.3","capDacOverride":false}`
15. `{"cmd":"OTA_CHECK"}`
    → fetches `https://mr.anomalyy.hlab.kz:3443/frida-manager/ota/manifest.json` + verifies optional Ed25519 signature (`manifest.json.sig`), returns available updates per layer (`apk`, `core`, `hooks`).
16. `{"cmd":"OTA_INSTALL_HOOK","id":"unlock_booking"}`
    → fetches hook `.js` + `.meta.json` from trusted origin using verified manifest, verifies SHA-256, writes atomically to `hooks.d/`, regenerates `run.d/<id>.js`, touches `<id>.reload`.
17. `{"cmd":"OTA_UPDATE_CORE"}`
    → fetches ONLY changed files in `core.files` (SHA-256 diff vs local), checks free space on `/data`, stages in `/data/local/voyahmods/ota/core/`, invokes detached `/data/local/voyahmods/ota_apply_core.sh` which swaps atomically (`mv` new inode, keeps `.bak`), restarts daemons, checks health, and rolls back automatically on failure.
18. `{"cmd":"OTA_UPDATE_APK"}`
    → fetches APK from trusted origin, verifies SHA-256, runs `pm install -r <path>`, on `Success` schedules relaunch of `dev.anomalyy.fridahookmanager/.ui.MainActivity`.

---

## 3. Hook Schema (`hooks.d/<id>.meta.json` & `config.d/<id>.json`)

### `hooks/hooks.json` (catalog for CI & OTA)
```json
{
  "schemaVersion": 1,
  "hooks": [
    {
      "id": "unlock_booking",
      "script": "hooks/unlock_booking.js",
      "target": "hooks/unlock_booking.target",
      "meta": "hooks/unlock_booking.meta.json"
    }
  ]
}
```

### `<id>.meta.json`
```json
{
  "schemaVersion": 1,
  "id": "unlock_booking",
  "name": "Бронирование зарядки",
  "description": "Разблокировка планирования зарядки и подготовки к выезду для VOYAH H53.",
  "version": "1.2.0",
  "target": "com.voyah.car",
  "type": "persistent",
  "minCoreVersion": "1.0.0",
  "minApkVersion": "1.0.0",
  "compatibleFirmware": "2.1.4.80",
  "rebootRequired": false,
  "logging": {
    "supported": true,
    "defaultLevel": "info"
  },
  "params": [
    {
      "key": "autoRearm",
      "type": "boolean",
      "label": "Авто-перезапуск брони зарядки",
      "description": "Автоматически восстанавливать расписание, если зарядка началась раньше окна.",
      "default": true,
      "restartRequired": true
    }
  ]
}
```

### `config.d/<id>.json`
```json
{
  "schemaVersion": 1,
  "logLevel": "info",
  "params": {
    "autoRearm": true
  }
}
```

### Runtime JS Preamble (generated by `fridamgrd` into `/data/local/voyahmods/run.d/<id>.js`)
```js
globalThis.__VOYAH_META__ = { ... };
globalThis.__VOYAH_CONFIG__ = { logLevel: "info", params: { autoRearm: true } };
globalThis.__VOYAH_LOG = function (level, tag, msg) {
  var levels = { off: 0, error: 1, info: 2, debug: 3 };
  var cur = levels[(globalThis.__VOYAH_CONFIG__ && globalThis.__VOYAH_CONFIG__.logLevel) || "info"] || 2;
  var lvl = levels[level] || 2;
  if (cur === 0 || lvl > cur) return;
  console.log(Math.floor(Date.now() / 1000) + "|" + level.toUpperCase() + "|" + (tag || "hook") + "|" + String(msg));
};
```
Log line format: `<epoch>|<LEVEL>|<tag>|<msg>`.
Written via `console.log()` (stdout of root `frida-inject-15`), redirected to `/data/local/tmp/voyahmods_state/<id>.log` (rotated via `copytruncate` at `256 KB` → last `64 KB`).

---

## 4. OTA Manifest (`ota/manifest.json`)

Served at `https://mr.anomalyy.hlab.kz:3443/frida-manager/ota/manifest.json` (`Cache-Control: no-cache, must-revalidate`).
Optional signature served at `ota/manifest.json.sig` (raw base64 Ed25519 signature over exact bytes of `manifest.json`).

```json
{
  "schemaVersion": 1,
  "channel": "stable",
  "generatedAt": "2026-12-26T00:00:00Z",
  "apk": {
    "package": "dev.anomalyy.fridahookmanager",
    "versionCode": 1,
    "versionName": "1.0.0",
    "url": "apk/FridaHookManager.apk",
    "sha256": "...",
    "size": 0,
    "changelog": "..."
  },
  "core": {
    "version": "1.0.0",
    "files": {
      "fridamgrd.jar": { "url": "core/fridamgrd.jar", "sha256": "...", "size": 0, "dest": "/data/local/voyahmods/fridamgrd.jar", "mode": "0644" },
      "supervisor.sh": { "url": "core/supervisor.sh", "sha256": "...", "size": 0, "dest": "/data/local/voyahmods/supervisor.sh", "mode": "0755" },
      "ota_apply_core.sh": { "url": "core/ota_apply_core.sh", "sha256": "...", "size": 0, "dest": "/data/local/voyahmods/ota_apply_core.sh", "mode": "0755" },
      "libnoselinux.so": { "url": "core/libnoselinux.so", "sha256": "...", "size": 0, "dest": "/data/local/voyahmods/libnoselinux.so", "mode": "0755" },
      "60-voyahmods.sh": { "url": "core/60-voyahmods.sh", "sha256": "...", "size": 0, "dest": "/data/local/tmp/boot-hooks.d/60-voyahmods.sh", "mode": "0755" },
      "frida-inject-15": { "url": "core/frida-inject-15", "sha256": "...", "size": 0, "dest": "/data/local/voyahmods/frida-inject-15", "mode": "0755" }
    }
  },
  "hooks": [
    {
      "id": "unlock_booking",
      "name": "Бронирование зарядки",
      "description": "...",
      "version": "1.2.0",
      "target": "com.voyah.car",
      "url": "hooks/unlock_booking.js",
      "sha256": "...",
      "size": 0,
      "metaUrl": "hooks/unlock_booking.meta.json",
      "metaSha256": "...",
      "compatibleFirmware": "2.1.4.80"
    }
  ]
}
```
Notice `url` values are **relative** to `https://mr.anomalyy.hlab.kz:3443/frida-manager/` so they work cleanly under subpath deployment.
