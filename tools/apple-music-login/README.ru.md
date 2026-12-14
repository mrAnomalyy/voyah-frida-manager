# Apple Music 7.0.3 — Разовый фикс входа для VOYAH H53

Исправляет авторизацию Apple ID, отображение окна 2FA-кода и завершение Commerce-входа (`auth.itunes.apple.com`) в **Apple Music 7.0.3 (`com.apple.android.music`)** на головном устройстве **VOYAH H53 (monza, AAOS 11)**.

> **Важно: это разовый (one-shot) инструмент — НЕ добавляйте его в `hooks.d/`!**
> * Скрипт нужно запустить **ровно один раз** при первичном входе в аккаунт.
> * После успешного входа Apple Music сохраняет сессию и воспроизводит музыку **на 100% чистом стоке, без Frida**.
> * **Нельзя** класть `apple_music_login_fix.js` в `/data/local/voyahmods/hooks.d/`: после входа в аккаунт DRM-модуль Apple Music (`FootHill`) начинает маппить в память неисполняемую (`r--p`) приманку `linker64` по более низкому адресу, из-за чего повторный `frida-inject-15` attach роняет приложение с `SIGSEGV (SEGV_ACCERR)`.

---

## Почему вход в Apple Music не работает на стоковом VOYAH H53

На ГУ VOYAH H53 (Android 11, системный WebView `83.0.4103.120`, без Widevine DRM HAL) вход блокируют сразу три причины:

1. **Устаревший системный WebView (Chrome 83) vs. JS-виджет 2FA от Apple:**
   * Модуль 2FA (`appleid.cdn-apple.com/.../home-*.js`) использует ES2021 nullish assignment (`??=`, Chrome 85+) и `crypto.randomUUID()` (Chrome 92+).
   * В WebView 83 это вызывает `Uncaught SyntaxError: Unexpected token '='`, и вместо окна ввода 2FA-кода открывается пустой чёрный экран.
   * Строгий заголовок `Content-Security-Policy` (без `'unsafe-inline'`) блокирует inline-полифиллы в HTML.
2. **Зависание перехода к 2FA (`canRoute2sv`):**
   * После успешной проверки пароля (`GET /auth` возвращает `200 OK` с данными `twoSV`) виджет `app-cb.js` может зависнуть на «Проверка…», если флаг `O.a.canRoute2sv` не синхронизирован из `window.idms.app_config.bootData`.
3. **Отсутствие Widevine DRM HAL (`commerceAuthenticationFailed`):**
   * Сразу после принятия 6-значного 2FA-кода (`HTTP 204`) приложение обращается к `https://auth.itunes.apple.com` и пытается подписать запрос через `FPDIProvider.sign(..., Full)` → `MediaDrm(WIDEVINE_UUID)`.
   * На VOYAH H53 установлен только `android.hardware.drm@1.3-service.clearkey` (Widevine отсутствует), поэтому `Full`-подпись падает, и приложение возвращает пользователя на форму ввода e-mail.

---

## Что делает `apple_music_login_fix.js`

1. **CSP-безопасные полифиллы для WebView 83 и патч `??=` (`AMSKit HTTPResponse.getBody()`):**
   * Внедряет `crypto.randomUUID`, `String.prototype.replaceAll`, `Array.prototype.at`, `String.prototype.at` и `Object.hasOwn` напрямую в доверенные CSP-скрипты с `appleid.cdn-apple.com` (`common-header.js`, `home-*.js`).
   * Переписывает оператор `??=` в `appleid.cdn-apple.com/*.js`.
   * Удаляет заголовок `Content-Length` у JavaScript-ответов в `WebResourceResponse.$init`, чтобы Chromium не обрезал пропатченные бандлы.
2. **Синхронизация перехода на 2FA (`app-cb.js`):**
   * При наличии `bootData.twoSV` принудительно вызывает `loadAppConfig` и выставляет `O.a.canRoute2sv = true`.
3. **Фоллбек `FPDI Full → Basic` (`e7.h.sign`):**
   * Перенаправляет `FairPlayDeviceIdentityType.Full` (Widevine) на `FairPlayDeviceIdentityType.Basic` (встроенный программный FootHill без Widevine).

---

## Требования

* Наличие root-доступа на VOYAH H53 (см. `../../root-prerequisites/README.ru.md`).
* Установленный `adb` на компьютере (Python и host-версия `frida` **не требуются** — раннер использует комплектный бинарник `bin/frida-inject-15` + `bin/libnoselinux.so` прямо на ГУ).
* Рабочий интернет на ГУ (например, Wi-Fi).
* Установленный **Apple Music 7.0.3** (`com.apple.android.music`), **до входа в аккаунт**.

---

## Инструкция по запуску

Подключите ноутбук к отладочному USB-порту автомобиля и выполните:

```bash
cd tools/apple-music-login
./run_apple_music_login_fix.sh
```

*(Если подключено несколько ADB-устройств: `ADB_SERIAL=<serial> ./run_apple_music_login_fix.sh`.)*

Дальше по шагам:
1. Скрипт очистит кэш `WebView` / `OkHttpCache` приложения, запустит Apple Music на `Display 0` и подключит `apple_music_login_fix.js` в разовом режиме.
2. На экране автомобиля откройте **Меню → Войдите в свой Аккаунт Apple**.
3. Введите **Apple ID**, **пароль** и **6-значный 2FA-код**.
4. Дождитесь загрузки «Главной» / «Медиатеки» и убедитесь, что треки воспроизводятся.
5. Нажмите **`Ctrl+C`** в терминале — скрипт удалит временный `/data/local/tmp/apple_music_login_fix.js` и перезапустит Apple Music полностью на чистом стоке, без Frida.

---

## Частые вопросы и диагностика

* **Предупреждение о FootHill / уже выполненном входе:** раннер автоматически проверяет `/proc/<PID>/maps` на наличие приманки `linker64` и безопасно завершается до инъекции. Если нужен повторный вход с нуля, сначала выполните `adb shell pm clear com.apple.android.music`.
* **Другая версия Apple Music:** имя класса `e7.h` соответствует R8-обфускации в **Apple Music 7.0.3**. Если на другой версии в логе появится `[AM-LOGIN] Failed to hook FPDIProvider.sign (e7.h)`, найдите класс, реализующий `com.apple.mediaservices.amskit.fairplay.IFairPlayDeviceIdentityProvider`, и замените `e7.h` в скрипте.
* **Safe Mode Killswitch:** скрипт проверяет `/data/local/tmp/voyah_safe_mode` и немедленно завершает работу, если файл существует.
