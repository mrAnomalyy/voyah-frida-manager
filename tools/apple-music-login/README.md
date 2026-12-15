# Apple Music 7.0.3 Sign-In Fix for VOYAH H53 (3-Minute Guide)

Lets you sign in to **Apple Music 7.0.3** on the VOYAH H53 head unit (fixes the blank 2FA screen and sign-in rejection). You only run it **once** — after signing in, Apple Music stays logged in and plays music on **100% stock code with no Frida or auto-start hooks**.

---

## Prerequisites

1. **Car connected over USB and visible in `adb devices`** (Windows — double-click `.bat` or PowerShell; macOS / Linux — Terminal).
   * No Git Bash, Python, or host Frida installation required — everything is bundled.
   * Installing `voyah-frida-manager` (`./install.sh`) is **not** required.
2. **Working Wi-Fi internet** on the head unit.
3. **Apple Music 7.0.3** (`com.apple.android.music`) installed and not yet signed in.
4. **Root access on the head unit.**
   * If persistent root is already installed, nothing else is needed — the script automatically enables `adb root` temporarily and restores it back to safe mode on exit.
   * On a completely stock car without root, run the one-time root setup first:
     ```bash
     cd root-prerequisites
     ./setup_root.sh
     cd ..
     ```

---

## Step-by-Step Usage

1. Connect your laptop to the car's USB debugging port and verify ADB sees the device:
   ```bash
   adb devices
   ```
   You should see a line like `aaeb4f94   device`.

2. Run the helper script:

   **Windows:**
   * Open `tools\apple-music-login\` and double-click **`run_apple_music_login_fix.bat`** (or run from `cmd` / PowerShell):
     ```bat
     cd tools\apple-music-login
     run_apple_music_login_fix.bat
     ```
     *(If multiple ADB devices are attached: `set ADB_SERIAL=<serial> && run_apple_music_login_fix.bat`.)*

   **macOS / Linux:**
   ```bash
   cd tools/apple-music-login
   ./run_apple_music_login_fix.sh
   ```
   *(If multiple ADB devices are attached: `ADB_SERIAL=<serial> ./run_apple_music_login_fix.sh`.)*

3. The script clears Apple Music caches, launches Apple Music on `Display 0`, and prints:
   ```text
   [AM-LOGIN] Ready! Open Sign In inside Apple Music and complete login + 2FA.
   ```

4. **On the car screen:**
   * Open the menu (top-left icon) → **Sign In to Apple Account**.
   * Enter your **Apple ID**, **password**, and **6-digit 2FA code**.
   * Wait for your Home / Library to load and play a track to verify audio.

5. **Press `Ctrl+C` in your terminal.**
   * The script cleans up temporary files, restarts Apple Music cleanly on stock code (no Frida), and restores `adb root` to its previous state.
   * Done — unplug USB and enjoy!

---

## Important Warning

> **Do NOT deploy `apple_music_login_fix.js` to `/data/local/voyahmods/hooks.d/`!**
> After sign-in, Apple Music's FootHill DRM maps a non-executable (`r--p`) decoy `linker64` at a lower address, which causes `frida-inject-15` to crash a signed-in process (`SIGSEGV / SEGV_ACCERR`). This tool is strictly **one-shot**.

---

## Troubleshooting

* **"Apple Music appears to already be signed in"** — clear app data if you want to sign in from scratch:
  ```bash
  adb shell pm clear com.apple.android.music
  ```
* **"Persistent root is not installed"** — run `cd root-prerequisites && ./setup_root.sh` once, then re-run `./run_apple_music_login_fix.sh`.
* **Infinite spinner on Sign In** — check that Wi-Fi is connected on the head unit.

---

<details>
<summary><b>Technical Details (Under the Hood)</b></summary>

Three incompatibilities block Apple Music 7.0.3 sign-in on stock VOYAH H53 (Android 11, WebView `83.0.4103.120`, no Widevine DRM HAL):

1. **WebView 83 vs. Apple 2FA JS:** `appleid.cdn-apple.com/.../home-*.js` uses ES2021 `??=` (Chrome 85+) and `crypto.randomUUID()` (Chrome 92+), causing `Uncaught SyntaxError` and a blank black screen. Strict `Content-Security-Policy` blocks inline `<script>` polyfills in HTML.
   * **Fix:** hooks `AMSKit HTTPResponse.getBody()` to prepend polyfills (`crypto.randomUUID`, `replaceAll`, `Array/String.at`, `Object.hasOwn`) into CSP-allowed `appleid.cdn-apple.com` scripts (`common-header.js`, `home-*.js`), rewrites `??=`, and strips `Content-Length` on JavaScript `WebResourceResponse` headers.
2. **2FA Transition Stall (`canRoute2sv`):** patches `app-cb.js` to sync `loadAppConfig` and `O.a.canRoute2sv = true` when `window.idms.app_config.bootData.twoSV` is populated.
3. **Missing Widevine DRM HAL (`commerceAuthenticationFailed`):** after 2FA (`HTTP 204`), `https://auth.itunes.apple.com` attempts `FPDIProvider.sign(..., Full)` via `MediaDrm(WIDEVINE_UUID)`, which fails on VOYAH H53 (`clearkey` only).
   * **Fix:** redirects `e7.h.sign` from `FairPlayDeviceIdentityType.Full` → `Basic` (software FootHill).
   * *Version note:* `e7.h` matches R8 obfuscation in **Apple Music 7.0.3**. On newer builds, locate the class implementing `com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider`.

</details>
