@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0run_apple_music_login_fix.ps1" %*
echo.
pause
