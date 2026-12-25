# Voyah Frida Manager

Production-grade, self-healing Frida hook persistence and supervision framework for the **VOYAH H53 (monza)** Android Automotive (AAOS 11) infotainment head unit.

---

## 🌟 Key Features

* **Multi-Hook Drop-In Directory**: Put any `.js` script into `/data/local/voyahmods/hooks.d/` along with a `.target` file, and it is automatically managed and injected.
* **Auto-Start on Boot**: Uses persistent root boot hook directory (`/data/local/tmp/boot-hooks.d/60-voyahmods.sh`). Survives car cold reboots, deep sleep, and STR cycles.
* **Self-Healing on App Restarts**: If the target system app (`com.voyah.car`, `com.voyah.os.carlauncher`, etc.) crashes, is killed, or restarts, the supervisor detects the new PID and re-injects within 5 seconds.
* **Automotive Bootloop Safety**:
  * **Boot Gate**: Waits for `sys.boot_completed == 1` + 20s settle delay to prevent early-boot race conditions.
  * **Process Health Guard**: Verifies target process state is `S` (sleep) or `R` (running) and uptime $\ge$ 8s before injecting, avoiding half-initialized states.
  * **OOM-Cleaner Avoidance**: Detects Voyah's background cleaner (`com.voyah.cleanoptimization`) alarm schedule via `dumpsys alarm` and postpones injection if a cleanup cycle is due in $<15$s.
  * **SELinux Reload Guard (`libnoselinux.so`)**: Uses a tiny `LD_PRELOAD` shim (leaving the official `frida-inject-15` binary unmodified) plus conditional `setenforce 0` and `auditctl -r 1` so re-injections under `Permissive` mode do not trigger kernel SELinux policy reloads (`selinuxfs` rebuild race → `servicemanager` `Unknown class` → `system_server` `DeadSystemException`). Inside its constructor it immediately runs `unsetenv("LD_PRELOAD")` so child helpers stay unaffected.
  * **Circuit Breaker**: Detects rapid target app deaths ($<15$s). If a hook causes 3 consecutive crashes, it trips and halts auto-injection for that specific hook only (`.tripped`).
  * **Safe Memory Management**: Avoids pinning `-1000` OOM immunity on injectors, allowing the Linux LowMemoryKiller (LMK) to drop Frida scripts gracefully rather than killing critical car safety systems.
  * **Emergency Killswitch**: Touch `/data/local/tmp/voyahmods.disable` to immediately halt all persistent injection.
* **100% Self-Contained**: Bundles the precompiled `frida-inject-15` aarch64 binary and initial root setup scripts. Any individual can clone this repository and deploy it on a clean vehicle from scratch.

---

## 📁 Repository Structure

```
frida-manager/
├── install.sh                  # Host CLI to install supervisor & binaries onto car
├── uninstall.sh                # Host CLI to remove supervisor and all hooks
├── deploy_hook.sh              # Host CLI to deploy a new hook (.js + .target)
├── status.sh                   # Host CLI to check live daemon and hook states
├── bin/
│   ├── frida-inject-15         # Precompiled arm64-v8a Frida injection binary (unmodified)
│   └── libnoselinux.so         # Tiny arm64 LD_PRELOAD shim blocking redundant SELinux policy reloads
├── src/
│   └── noselinux.c             # C source for libnoselinux.so (NDK API 30)
├── device/
│   ├── supervisor.sh           # Master supervisor running on head unit
│   ├── boot_hook.sh            # Boot trigger placed in boot-hooks.d
│   └── toggle_adb_root.sh      # Safe ADB root on/off toggle utility
├── examples/
│   ├── example_hook.js         # Safe Frida JS template with try/catch boundaries
│   └── example_hook.target     # Target process configuration
├── hooks/
│   ├── unlock_booking.js       # Production-verified Scheduled Charging & Trip Reservation unlock
│   └── unlock_booking.target   # Target package (com.voyah.car)
├── tools/
│   └── apple-music-login/      # One-shot Apple Music 7.0.3 login fix (WebView 83 + 2FA + FPDI fallback)
│       ├── apple_music_login_fix.js
│       ├── run_apple_music_login_fix.sh
│       ├── run_apple_music_login_fix.bat
│       ├── run_apple_music_login_fix.ps1
│       ├── README.md
│       └── README.ru.md
└── root-prerequisites/         # One-time setup package for clean/stock cars
    ├── README.md               # Explanation of root mechanism
    ├── README.ru.md            # Russian guide
    ├── setup_root.sh           # 1-click root exploit deployment
    ├── toggle_adb_root.sh      # Root toggle helper
    └── VoyahBootPolicy_ROOT.tar.gz  # Persistent XDJA IDPS policy
```

---

## ⚡ Quick Start

### 0. First-Time Setup on a Stock Vehicle (If Root is not yet installed)

If your vehicle is completely stock and does not have root access yet, run:

```bash
cd root-prerequisites
./setup_root.sh
cd ..
```

### 1. Installation

Connect your computer via USB to the vehicle's debugging port and run:

```bash
./install.sh
```

`install.sh` will automatically:
1. Verify root capability.
2. Push `bin/frida-inject-15` to `/data/local/voyahmods/frida-inject-15`.
3. Push `supervisor.sh` and register `/data/local/tmp/boot-hooks.d/60-voyahmods.sh`.
4. Start the supervisor in the background.
5. Return USB ADB to the unprivileged safe state (`toggle_adb_root.sh off`).

---

### 2. Deploying a Hook

To deploy any Frida script:
```bash
./deploy_hook.sh path/to/my_hook.js com.voyah.car
```
The supervisor detects it within 5 seconds and begins auto-injection.

#### Included Production Hooks

* **`hooks/unlock_booking.js`** (`com.voyah.car`): Production-verified hook for VOYAH H53 (`2.1.4.80`) that restores OEM **Scheduled Charging & Trip Reservation** («Энергия» -> «Зарядка») while preserving Russian language and TimeZone settings, polishes Russian UI labels and typos, includes OEM `clearAnimation()` NPE crash guards (`LightingFragmentN`, `DrivingModeFragmentN`, `ElectricFragmentN`), respects the `/data/local/tmp/voyah_safe_mode` killswitch, and **automatically re-arms active scheduled booking charging** in the background when AC charging starts before the planned window (no need to open «Машина» UI):
  ```bash
  ./deploy_hook.sh hooks/unlock_booking.js com.voyah.car
  ```

  > **Note on H53 ECU scheduling behavior ("Trip" / Departure mode + Off-Peak window):**
  > - Only **Departure / Trip** mode (`USE_CAR_BOOK`, `83886150`) is supported on H53. The "Timed" tab (`1677721929` / `BOOK_CHARGING`) is hidden because that VHAL property does not exist in `CarService`.
  > - If the estimated charging duration fits entirely inside the **remaining** off-peak window (`OffPeak`), the ECU schedules charging inside that window (finishing by the end of `OffPeak`).
  > - If the estimated charging duration exceeds the remaining `OffPeak` window, the ECU does **not** split charging into two sessions: it drops the `OffPeak` constraint and schedules one continuous session counting backward from the departure time (`UseCarBookTime`). If the computed start time is already in the past, charging begins immediately.

#### Included One-Shot Tools (Do NOT Deploy to `hooks.d/`)

* **`tools/apple-music-login/`** (`com.apple.android.music`): One-shot tethered login helper for **Apple Music 7.0.3** on VOYAH H53 (fixes WebView 83 `??=` / `crypto.randomUUID()` blank 2FA screen, 2FA `canRoute2sv` transition stall, and missing Widevine DRM `FPDI Full → Basic` fallback during Commerce auth). Run once during initial sign-in; after login, Apple Music plays on 100% stock code without Frida. See [`tools/apple-music-login/README.md`](tools/apple-music-login/README.md):
  ```bash
  # macOS / Linux:
  cd tools/apple-music-login && ./run_apple_music_login_fix.sh

  # Windows (or double-click in Explorer):
  cd tools\apple-music-login && run_apple_music_login_fix.bat
  ```

### 3. Monitoring Status & Logs

```bash
./status.sh
```
Or directly on device:
```bash
# Supervisor master log:
adb shell "cat /data/local/tmp/voyahmods_state/supervisor.log"

# Individual hook output:
adb shell "cat /data/local/tmp/voyahmods_state/<hook_name>.log"
```

### 4. Muting or Removing a Hook

* **Temporary Mute**:
  ```bash
  adb shell "touch /data/local/voyahmods/hooks.d/<hook_name>.disabled"
  ```
  The supervisor automatically stops the injector within 5 seconds.
* **Permanent Removal**:
  ```bash
  adb shell "rm -f /data/local/voyahmods/hooks.d/<hook_name>.js /data/local/voyahmods/hooks.d/<hook_name>.target"
  ```

### 5. Full Uninstallation

To completely remove the supervisor and all boot persistence:
```bash
./uninstall.sh
```
