# Вход в Apple Music 7.0.3 на VOYAH H53 (за 3 минуты)

Этот инструмент позволяет **один раз войти в аккаунт Apple Music 7.0.3** на ГУ VOYAH H53 (обходит чёрный экран 2FA и ошибку входа). После входа скрипт больше не нужен — Apple Music работает и играет **полностью на чистом стоке, без Frida и автозапуска**.

---

## Что нужно перед запуском

1. **Ноутбук подключён к машине по USB и виден в `adb devices`** (Windows — обычный двойной клик по `.bat` или PowerShell; macOS / Linux — стандартный Терминал).
   * Устанавливать Git Bash, Python или Frida на компьютер **не нужно** — всё уже в комплекте.
   * Устанавливать `voyah-frida-manager` (`./install.sh`) тоже **не обязательно**.
2. **На ГУ включён Wi-Fi** с рабочим интернетом.
3. **На ГУ установлен Apple Music 7.0.3** (`com.apple.android.music`), вход в аккаунт ещё не выполнен.
4. **На ГУ есть root-доступ.**
   * Если на машине уже настроен root (например, через `voyah-frida-manager` / root-политику) — ничего дополнительно делать не нужно, скрипт сам временно включит `adb root` и вернёт его обратно при выходе.
   * Если машина полностью стоковая и root ещё ни разу не ставился — сначала один раз выполните:
     ```bash
     cd root-prerequisites
     ./setup_root.sh
     cd ..
     ```

---

## Пошаговая инструкция

1. Подключите ноутбук к отладочному USB-порту машины и убедитесь, что она видна:
   ```bash
   adb devices
   ```
   В ответе должна появиться строка вида `aaeb4f94   device`.

2. Запустите скрипт:

   **Windows:**
   * Просто откройте папку `tools\apple-music-login\` и дважды кликните по **`run_apple_music_login_fix.bat`** (или запустите его из `cmd` / PowerShell):
     ```bat
     cd tools\apple-music-login
     run_apple_music_login_fix.bat
     ```
     *(Если подключено несколько устройств по ADB: `set ADB_SERIAL=<serial> && run_apple_music_login_fix.bat`.)*

   **macOS / Linux:**
   ```bash
   cd tools/apple-music-login
   ./run_apple_music_login_fix.sh
   ```
   *(Если подключено несколько устройств по ADB: `ADB_SERIAL=<serial> ./run_apple_music_login_fix.sh`.)*

3. Скрипт сам очистит кэш Apple Music, откроет приложение на главном экране автомобиля и напишет:
   ```text
   [AM-LOGIN] Ready! Open Sign In inside Apple Music and complete login + 2FA.
   ```

4. **На экране автомобиля:**
   * Откройте меню (три полоски вверху) → **Войдите в свой Аккаунт Apple**.
   * Введите **Apple ID**, **пароль** и **6-значный 2FA-код** (окно кода теперь откроется нормально).
   * Дождитесь загрузки «Главной» / «Медиатеки» и включите любой трек для проверки.

5. **На ноутбуке нажмите `Ctrl+C`.**
   * Скрипт сам удалит временные файлы, перезапустит Apple Music полностью на чистом стоке (без Frida) и вернёт `adb root` в исходное состояние.
   * Готово! Можно отключать USB-кабель — аккаунт и воспроизведение сохранятся.

---

## Важное предупреждение

> **Не добавляйте `apple_music_login_fix.js` в `/data/local/voyahmods/hooks.d/`!**
> После входа в аккаунт DRM-защита Apple Music (`FootHill`) начинает защищать процесс от повторного подключения Frida — постоянный хук будет просто ронять приложение. Этот скрипт нужен **только один раз** на момент входа.

---

## Если что-то пошло не так

* **«Apple Music appears to already be signed in»** — вы уже вошли в аккаунт, либо осталась старая сессия. Если нужно войти заново с нуля, очистите данные приложения и запустите скрипт снова:
  ```bash
  adb shell pm clear com.apple.android.music
  ```
* **«Persistent root is not installed»** — выполните один раз `cd root-prerequisites && ./setup_root.sh`, затем запустите `./run_apple_music_login_fix.sh` повторно.
* **Бесконечный спиннер при нажатии «Войти»** — проверьте, что на ГУ включён Wi-Fi с интернетом (на штатной китайской eSIM в РФ серверы Apple не открываются).

---

<details>
<summary><b>Технические подробности (как это работает под капотом)</b></summary>

На стоковом VOYAH H53 (Android 11, системный WebView `83.0.4103.120`, без Widevine DRM HAL) вход в Apple Music 7.0.3 блокируют три независимые проблемы:

1. **Устаревший WebView 83 vs. JS-виджет 2FA:** модуль `appleid.cdn-apple.com/.../home-*.js` использует `??=` (Chrome 85+) и `crypto.randomUUID()` (Chrome 92+), вызывая `Uncaught SyntaxError` и чёрный экран вместо 2FA. Строгий `Content-Security-Policy` блокирует inline `<script>` в HTML.
   * **Фикс:** через `AMSKit HTTPResponse.getBody()` полифиллы (`crypto.randomUUID`, `replaceAll`, `Array/String.at`, `Object.hasOwn`) внедряются напрямую в доверенные CSP-скрипты (`common-header.js`, `home-*.js`), `??=` переписывается, а в `WebResourceResponse.$init` удаляется заголовок `Content-Length` для JS-ответов.
2. **Зависание перехода на 2FA (`canRoute2sv`):** в `app-cb.js` после `GET /auth` принудительно синхронизируются `loadAppConfig` и `O.a.canRoute2sv = true`, если `window.idms.app_config.bootData.twoSV` уже загружен.
3. **Отсутствие Widevine DRM HAL (`commerceAuthenticationFailed`):** после 2FA (`HTTP 204`) запрос к `https://auth.itunes.apple.com` пытается подписаться через `FPDIProvider.sign(..., Full)` (`MediaDrm(WIDEVINE_UUID)`), но на VOYAH H53 есть только `clearkey`.
   * **Фикс:** `e7.h.sign` перенаправляет `FairPlayDeviceIdentityType.Full` на `Basic` (встроенный программный FootHill без Widevine).
   * *Примечание по версиям:* имя класса `e7.h` соответствует R8-обфускации в **Apple Music 7.0.3**. Для другой версии нужно найти класс, реализующий `com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider`.

</details>
