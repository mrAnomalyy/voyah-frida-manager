# Apple Music 7.0.3 — One-Shot Login Fix for VOYAH H53

Fixes Apple ID sign-in, 2FA code display, and iTunes/Commerce authentication for **Apple Music 7.0.3 (`com.apple.android.music`)** on the **VOYAH H53 (monza)** AAOS 11 head unit.

> **Important: One-Shot Tool (Do NOT deploy to `hooks.d/`)**
> * You only need to run this script **once** during initial sign-in.
> * Once signed in, Apple Music stays authenticated and plays music on **100% stock code without Frida**.
> * **Never** put `apple_music_login_fix.js` into `/data/local/voyahmods/hooks.d/`: after sign-in, Apple Music's FootHill DRM maps a non-executable decoy `linker64` at a lower address, which causes `frida-inject-15` to crash a signed-in process with `SIGSEGV (SEGV_ACCERR)`.

---

## Why Apple Music Sign-In Fails on Stock VOYAH H53

Three separate incompatibilities block sign-in on VOYAH H53 (Android 11, stock WebView `83.0.4103.120`, no Widevine DRM HAL):

1. **Outdated System WebView (Chrome 83) vs. Apple ID 2FA JS:**
   * Apple's 2FA bundle (`appleid.cdn-apple.com/.../home-*.js`) uses ES2021 nullish assignment (`??=`, Chrome 85+) and `crypto.randomUUID()` (Chrome 92+).
   * On WebView 83 this throws `Uncaught SyntaxError: Unexpected token '='`, leaving the 2FA screen completely blank black.
   * Inline `<script>` polyfills in HTML are blocked by Apple's strict `Content-Security-Policy` (`script-src` without `'unsafe-inline'`).
2. **2FA Transition Stall (`canRoute2sv`):**
   * After password authentication succeeds (`GET /auth` returns `200 OK` with `twoSV` data), `app-cb.js` can remain stuck on "Verifying…" if `O.a.canRoute2sv` is not synced from `window.idms.app_config.bootData`.
3. **Missing Widevine DRM HAL (`commerceAuthenticationFailed`):**
   * Immediately after the 6-digit 2FA code is accepted (`HTTP 204`), `AMSIDMSAuthenticationCompleteAction` calls `https://auth.itunes.apple.com` and attempts `FPDIProvider.sign(..., Full)` via `MediaDrm(WIDEVINE_UUID)`.
   * VOYAH H53 only ships `android.hardware.drm@1.3-service.clearkey` (no Widevine), so `Full` FPDI fails with an empty signature and throws the user back to the login screen.

---

## What `apple_music_login_fix.js` Does

1. **CSP-Safe WebView 83 Polyfills & `??=` Patch (`AMSKit HTTPResponse.getBody()`):**
   * Prepends `crypto.randomUUID`, `String.prototype.replaceAll`, `Array.prototype.at`, `String.prototype.at`, and `Object.hasOwn` directly into CSP-allowed scripts from `appleid.cdn-apple.com` (`common-header.js`, `home-*.js`).
   * Rewrites `??=` nullish assignment in `appleid.cdn-apple.com/*.js`.
   * Strips `Content-Length` headers on JavaScript `WebResourceResponse` objects so Chromium never truncates patched bundles.
2. **2FA `canRoute2sv` Sync (`app-cb.js`):**
   * Syncs `loadAppConfig` and `O.a.canRoute2sv = true` whenever `bootData.twoSV` is populated.
3. **FPDI `Full → Basic` Fallback (`e7.h.sign`):**
   * Redirects `FairPlayDeviceIdentityType.Full` (Widevine) to `FairPlayDeviceIdentityType.Basic` (Apple Music's built-in software FootHill engine, which works without Widevine).

---

## Prerequisites

* Root access on VOYAH H53 (see `../../root-prerequisites/README.md`).
* `adb` installed on your computer (no Python or host `frida` installation required — the runner uses the bundled `bin/frida-inject-15` + `bin/libnoselinux.so` directly on the head unit).
* Working internet connection on the head unit (e.g., Wi-Fi).
* **Apple Music 7.0.3** (`com.apple.android.music`) installed and **not yet signed in**.

---

## Usage

Connect your computer to the car's USB debugging port and run:

```bash
cd tools/apple-music-login
./run_apple_music_login_fix.sh
```

*(If multiple ADB devices are connected, specify `ADB_SERIAL=<serial> ./run_apple_music_login_fix.sh`.)*

Step by step:
1. The script clears Apple Music's `WebView` / `OkHttpCache` caches, launches Apple Music on `Display 0`, and attaches `apple_music_login_fix.js` in tethered foreground mode.
2. On the car screen, open **Menu → Sign In to Apple Account**.
3. Enter your **Apple ID**, **password**, and **6-digit 2FA code**.
4. Wait until your Apple Music Home / Library loads and confirm music plays.
5. Press **`Ctrl+C`** in the terminal — the script removes `/data/local/tmp/apple_music_login_fix.js` and restarts Apple Music cleanly on stock code with no Frida hooks attached.

---

## Troubleshooting

* **Already signed in / FootHill warning:** The runner checks `/proc/<PID>/maps` for FootHill's decoy `linker64` mapping and aborts safely before injecting. If you need to re-authenticate from scratch, run `adb shell pm clear com.apple.android.music` first.
* **Different Apple Music version:** The `FPDIProvider` class name (`e7.h`) is specific to R8 obfuscation in **Apple Music 7.0.3**. If Apple Music is updated to a newer version and `[AM-LOGIN] Failed to hook FPDIProvider.sign (e7.h)` appears, locate the class implementing `com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider` in the new APK and update the class name.
* **Safety Killswitch:** Respects `/data/local/tmp/voyah_safe_mode` — if present, the hook aborts immediately without modifying anything.
