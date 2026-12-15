# ==============================================================================
# VOYAH H53 — One-Shot Apple Music 7.0.3 Login Helper (Windows PowerShell)
#
# Runs apple_music_login_fix.js in tethered mode using the bundled frida-inject-15
# binary on the head unit (no Git Bash, Python, or host Frida required).
#
# Usage:
#   Double-click run_apple_music_login_fix.bat
#   or in PowerShell:
#     powershell -ExecutionPolicy Bypass -File .\run_apple_music_login_fix.ps1
# ==============================================================================

$ErrorActionPreference = "Stop"

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$RepoRoot = (Resolve-Path (Join-Path $ScriptDir "..\..")).Path
$HookJs = Join-Path $ScriptDir "apple_music_login_fix.js"
$TargetPkg = "com.apple.android.music"
$MainActivity = "com.apple.android.music/.common.MainActivity"
$RemoteJs = "/data/local/tmp/apple_music_login_fix.js"
$TmpToggle = "/data/local/tmp/am_toggle_adb_root.sh"

$EnabledAdbRoot = $false
$StagedTmpBin = $false
$ToggleScript = ""
$AdbSerial = $env:ADB_SERIAL

if (-not (Get-Command adb -ErrorAction SilentlyContinue)) {
    Write-Host "[-] 'adb' not found in PATH. Install Android Platform Tools and add adb.exe to PATH." -ForegroundColor Red
    exit 1
}

if ([string]::IsNullOrWhiteSpace($AdbSerial)) {
    $devLines = & adb devices 2>$null | Select-Object -Skip 1
    foreach ($line in $devLines) {
        if ($line -match '^(\S+)\s+device(\s|$)') {
            $AdbSerial = $Matches[1]
            break
        }
    }
}

if ([string]::IsNullOrWhiteSpace($AdbSerial)) {
    Write-Host "[-] No ADB device detected. Connect the USB cable and verify 'adb devices'." -ForegroundColor Red
    exit 1
}

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$ArgsList)
    & adb -s $AdbSerial @ArgsList
}

function Get-AdbOutput {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$ArgsList)
    $out = & adb -s $AdbSerial @ArgsList 2>$null
    return (($out -join "`n").Replace("`r", "")).Trim()
}

Write-Host "=================================================================="
Write-Host "  VOYAH H53 - Apple Music 7.0.3 One-Shot Login Fix (Windows)"
Write-Host "  Target Device: $AdbSerial"
Write-Host "=================================================================="

# 1. Verify / temporarily enable true ADB root (uid=0, gid=0)
$currentUid = Get-AdbOutput shell "id -u"
if ($currentUid -ne "0") {
    Write-Host "[*] ADB is in safe shell mode (uid=$currentUid). Checking persistent root..."

    $hasVoyahToggle = Get-AdbOutput shell "[ -f /data/local/voyahmods/toggle_adb_root.sh ] && echo YES || echo NO"
    if ($hasVoyahToggle -eq "YES") {
        $ToggleScript = "/data/local/voyahmods/toggle_adb_root.sh"
    } else {
        $localToggle = Join-Path $RepoRoot "device\toggle_adb_root.sh"
        Invoke-Adb push $localToggle $TmpToggle | Out-Null
        Invoke-Adb shell "chmod 755 $TmpToggle" 2>$null | Out-Null
        $ToggleScript = $TmpToggle
    }

    $suCheck = Get-AdbOutput shell "su 0,shell id -u"
    if ($suCheck -notmatch "0") {
        Invoke-Adb shell "rm -f $TmpToggle" 2>$null | Out-Null
        Write-Host ""
        Write-Host "[-] Persistent root is not installed on this vehicle yet." -ForegroundColor Red
        Write-Host "    Run the one-time root setup in root-prerequisites\ first, then re-run this script."
        exit 1
    }

    Write-Host "[*] Temporarily enabling ADB root over USB..."
    Invoke-Adb shell "su 0,shell sh $ToggleScript on" 2>$null | Out-Null
    Start-Sleep -Seconds 2
    Invoke-Adb wait-for-device | Out-Null

    $newUid = Get-AdbOutput shell "id -u"
    if ($newUid -ne "0") {
        Invoke-Adb shell "rm -f $TmpToggle" 2>$null | Out-Null
        Write-Host "[-] Failed to obtain root ADB session (uid=$newUid)." -ForegroundColor Red
        exit 1
    }
    $EnabledAdbRoot = $true
}
Write-Host "[+] Root ADB session active (uid=0)." -ForegroundColor Green

try {
    # 2. Ensure frida-inject-15 and libnoselinux.so are available on device
    $injectBin = "/data/local/voyahmods/frida-inject-15"
    $shimLib = "/data/local/voyahmods/libnoselinux.so"

    $hasInject = Get-AdbOutput shell "[ -x $injectBin ] && echo YES || echo NO"
    if ($hasInject -ne "YES") {
        Write-Host "[*] Staging bundled frida-inject-15 to /data/local/tmp..."
        $injectBin = "/data/local/tmp/frida-inject-15"
        $shimLib = "/data/local/tmp/libnoselinux.so"
        Invoke-Adb push (Join-Path $RepoRoot "bin\frida-inject-15") $injectBin | Out-Null
        Invoke-Adb push (Join-Path $RepoRoot "bin\libnoselinux.so") $shimLib | Out-Null
        Invoke-Adb shell "chmod 755 $injectBin && chmod 644 $shimLib" | Out-Null
        $StagedTmpBin = $true
    }

    # 3. Verify Apple Music is installed
    $pkgCheck = Get-AdbOutput shell "pm list packages $TargetPkg"
    if ($pkgCheck -notmatch $TargetPkg) {
        Write-Host "[-] Apple Music ($TargetPkg) is not installed on the head unit." -ForegroundColor Red
        Write-Host "    Install Apple Music 7.0.3 APK first, then re-run this script."
        exit 1
    }

    # 4. Gentle Wi-Fi check (non-blocking)
    $wifiDisabled = Get-AdbOutput shell "dumpsys wifi | grep -q 'Wi-Fi is disabled' && echo YES || echo NO"
    if ($wifiDisabled -eq "YES") {
        Write-Host "[!] Note: Wi-Fi is currently disabled on the head unit. Make sure the car has internet access." -ForegroundColor Yellow
    }

    # 5. Set SELinux Permissive only if currently Enforcing
    $enforceState = Get-AdbOutput shell "getenforce"
    if ($enforceState -eq "Enforcing") {
        Write-Host "[*] Switching SELinux to Permissive for injection..."
        Invoke-Adb shell "setenforce 0" | Out-Null
    }

    # 6. Push one-shot JS hook
    Invoke-Adb push $HookJs $RemoteJs | Out-Null
    Invoke-Adb shell "chmod 644 $RemoteJs" | Out-Null

    # 7. Clear Apple Music HTTP/WebView caches and launch on Display 0
    Write-Host "[*] Clearing Apple Music caches and launching on Display 0..."
    Invoke-Adb shell "am force-stop $TargetPkg && rm -rf /data/user/0/$TargetPkg/cache/WebView /data/user/0/$TargetPkg/cache/OkHttpCache" | Out-Null
    Invoke-Adb shell "am start -n $MainActivity --display 0" | Out-Null
    Start-Sleep -Seconds 4

    $pidOut = Get-AdbOutput shell "pidof $TargetPkg"
    $amPid = ($pidOut -split '\s+')[0]
    if ([string]::IsNullOrWhiteSpace($amPid)) {
        Write-Host "[-] Failed to detect running PID for $TargetPkg." -ForegroundColor Red
        exit 1
    }
    Write-Host "[+] Apple Music running (PID: $amPid)" -ForegroundColor Green

    # 8. Guard: detect FootHill decoy linker64 mapping (present if already signed in)
    $linkerCountStr = Get-AdbOutput shell "grep -c 'r--p 00000000.*/linker64' /proc/$amPid/maps || echo 0"
    $linkerCount = 0
    [void][int]::TryParse($linkerCountStr, [ref]$linkerCount)
    if ($linkerCount -ge 2) {
        Write-Host ""
        Write-Host "[!] Apple Music appears to already be signed in (FootHill anti-tamper active)." -ForegroundColor Yellow
        Write-Host "    Attaching Frida to a signed-in Apple Music process will crash it."
        Write-Host "    If you need to sign in again from scratch, clear app data first:"
        Write-Host "      adb -s $AdbSerial shell pm clear $TargetPkg"
        exit 1
    }

    Write-Host ""
    Write-Host "=================================================================="
    Write-Host "  Hook attaching to PID $amPid..."
    Write-Host "  1. On the car screen, open Menu -> Sign In to Apple Account."
    Write-Host "  2. Enter your Apple ID, password, and 6-digit 2FA code."
    Write-Host "  3. Wait for your library to load and confirm a track plays."
    Write-Host "  4. Press Ctrl+C here to finish cleanly."
    Write-Host "=================================================================="
    Write-Host ""

    $hasShim = Get-AdbOutput shell "[ -f $shimLib ] && echo YES || echo NO"
    $cmd = if ($hasShim -eq "YES") {
        "LD_PRELOAD=$shimLib $injectBin -p $amPid -s $RemoteJs"
    } else {
        "$injectBin -p $amPid -s $RemoteJs"
    }

    Invoke-Adb shell $cmd
}
finally {
    Write-Host ""
    Write-Host "[*] Cleaning up temporary one-shot hook..."
    & adb -s $AdbSerial shell "pkill -f '$RemoteJs' 2>/dev/null || true; rm -f '$RemoteJs'" 2>$null | Out-Null
    if ($StagedTmpBin) {
        & adb -s $AdbSerial shell "rm -f /data/local/tmp/frida-inject-15 /data/local/tmp/libnoselinux.so" 2>$null | Out-Null
    }
    Write-Host "[*] Restarting Apple Music cleanly on stock code (no Frida)..."
    & adb -s $AdbSerial shell "am force-stop $TargetPkg" 2>$null | Out-Null
    Start-Sleep -Seconds 1
    & adb -s $AdbSerial shell "am start -n $MainActivity --display 0" 2>$null | Out-Null
    if ($EnabledAdbRoot -and -not [string]::IsNullOrWhiteSpace($ToggleScript)) {
        Write-Host "[*] Restoring USB ADB back to safe mode (adb root off)..."
        & adb -s $AdbSerial shell "sh $ToggleScript off" 2>$null | Out-Null
        Start-Sleep -Seconds 1
        & adb -s $AdbSerial wait-for-device 2>$null | Out-Null
        & adb -s $AdbSerial shell "rm -f $TmpToggle" 2>$null | Out-Null
    }
    Write-Host "[+] Done! Apple Music is now running cleanly on stock without any hooks." -ForegroundColor Green
}
