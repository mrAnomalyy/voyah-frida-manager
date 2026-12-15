# Voyah Frida Manager (Русская документация)

Промышленный менеджер автозапуска, мониторинга и перезапуска Frida-скриптов для мультимедийного головного устройства **VOYAH H53 (monza)** на базе Android Automotive 11 (Qualcomm msmnile).

---

## 🌟 Ключевые возможности

* **Каталог Drop-In**: Любой `.js` скрипт, помещённый в `/data/local/voyahmods/hooks.d/` вместе с файлом цели `.target`, автоматически подхватывается и внедряется в процесс.
* **Автозапуск при старте автомобиля**: Интегрируется в каталог загрузочных хуков рут-эксплойта (`/data/local/tmp/boot-hooks.d/60-voyahmods.sh`). Переживает холодную перезагрузку и режим глубокого сна (STR).
* **Самовосстановление при падении приложений**: Если целевой процесс (`com.voyah.car`, `com.voyah.os.carlauncher` и др.) перезапускается, вылетает или смахивается пользователем, супервизор определяет новый PID и повторно инжектит хук в течение 5 секунд.
* **Защита от бутлупа (Automotive-Grade Safety)**:
  * **Boot Gate**: Ожидает завершения старта Android (`sys.boot_completed == 1`) плюс задержку стабилизации 20 секунд.
  * **Контроль здоровья процесса (Process Health Guard)**: Проверяет статус целевого процесса (должен быть `S` или `R`) и время его жизни ($\ge$ 8 с) перед инъекцией.
  * **Защита от OOM-клинера (Clean Alarm Avoidance)**: Отслеживает расписание заводского сервиса очистки (`com.voyah.cleanoptimization`) и откладывает инъекцию, если до принудительного `forceStop` осталось $<15$ секунд.
  * **Защита от перезагрузки SELinux (`libnoselinux.so`)**: Использует компактный `LD_PRELOAD`-шим (сам бинарник `frida-inject-15` остаётся полностью немодифицированным), условный `setenforce 0` и `auditctl -r 1`. Это блокирует избыточные перезагрузки политики SELinux ядром при каждом ре-инжекте в режиме `Permissive` (исключая гонку пересборки `selinuxfs` → `Unknown class` в `servicemanager` → `DeadSystemException` в `system_server`). В конструкторе сразу выполняется `unsetenv("LD_PRELOAD")`, чтобы переменная не передавалась дочерним процессам.
  * **Circuit Breaker**: Если хук приводит к вылету приложения 3 раза подряд быстрее 15 секунд, супервизор отключает автоинъекцию **только для этого проблемного хука** и ставит флаг `.tripped`.
  * **Безопасность памяти**: Не назначает OOM-иммунитет `-1000` инжекторам, позволяя системе при нехватке памяти мягко остановить скрипт, а не убивать критически важные сервисы автомобиля (камеры кругового обзора, климат, приборку).
  * **Аварийный выключатель**: Создание файла `/data/local/tmp/voyahmods.disable` мгновенно останавливает всю работу менеджера.
* **100% Автономность**: В репозиторий включён скомпилированный бинарник `frida-inject-15` (arm64-v8a) и инструменты первичной настройки root. Любой пользователь может клонировать репозиторий и развернуть систему на автомобиле с нуля.

---

## 📁 Структура проекта

```
frida-manager/
├── install.sh                  # Установка супервизора и бинарников на ГУ автомобиля
├── uninstall.sh                # Полное удаление супервизора и хуков
├── deploy_hook.sh              # Развертывание нового хука (.js + .target)
├── status.sh                   # Проверка статуса демона и активных инжекторов
├── bin/
│   ├── frida-inject-15         # Оригинальный скомпилированный бинарник Frida под aarch64 Android 11
│   └── libnoselinux.so         # Компактный arm64 LD_PRELOAD-шим против повторной загрузки SELinux-политики
├── src/
│   └── noselinux.c             # Исходный код libnoselinux.so (NDK API 30)
├── device/
│   ├── supervisor.sh           # Основной демон, работающий на ГУ
│   ├── boot_hook.sh            # Загрузочный скрипт для boot-hooks.d
│   └── toggle_adb_root.sh      # Утилита безопасного включения/отключения root по USB
├── examples/
│   ├── example_hook.js         # Безопасный шаблон Frida с try/catch
│   └── example_hook.target     # Файл конфигурации целевого пакета
├── hooks/
│   ├── unlock_booking.js       # Проверенный хук разблокировки бронирования зарядки и к выезду
│   └── unlock_booking.target   # Целевой пакет (com.voyah.car)
├── tools/
│   └── apple-music-login/      # Разовый фикс входа в Apple Music 7.0.3 (WebView 83 + 2FA + FPDI)
│       ├── apple_music_login_fix.js
│       ├── run_apple_music_login_fix.sh
│       ├── run_apple_music_login_fix.bat
│       ├── run_apple_music_login_fix.ps1
│       ├── README.md
│       └── README.ru.md
└── root-prerequisites/         # Пакет первичной настройки для чистых авто
    ├── README.md               # Документация на английском
    ├── README.ru.md            # Документация на русском
    ├── setup_root.sh           # Скрипт настройки рута в 1 клик
    ├── toggle_adb_root.sh      # Скрипт переключения root/shell
    └── VoyahBootPolicy_ROOT.tar.gz  # Политика безопасности XDJA
```

---

## ⚡ Быстрый старт

### 0. Первичная настройка (только если на автомобиле ещё нет Root)

Если автомобиль находится в чистом заводском состоянии:

```bash
cd root-prerequisites
./setup_root.sh
cd ..
```

### 1. Установка менеджера

Подключите ноутбук к машине по USB кабелю:

```bash
./install.sh
```

Скрипт `install.sh` автоматически:
1. Проверит наличие root-прав.
2. Загрузит `bin/frida-inject-15` в `/data/local/voyahmods/frida-inject-15`.
3. Установит супервизор и зарегистрирует автозапуск `/data/local/tmp/boot-hooks.d/60-voyahmods.sh`.
4. Запустит фоновый процесс супервизора.
5. Вернёт ADB на USB в безопасный пользовательский режим (`toggle_adb_root.sh off`).

---

### 2. Добавление хука

```bash
./deploy_hook.sh path/to/my_hook.js com.voyah.car
```
Супервизор подхватит его в течение 5 секунд.

#### Готовые проверенные хуки

* **`hooks/unlock_booking.js`** (`com.voyah.car`): Проверенный на реальном авто хук для VOYAH H53 (`2.1.4.80`), который возвращает штатное **планирование зарядки и подготовку к выезду** («Энергия» -> «Зарядка») с сохранением русского языка и выбора часового пояса, исправляет опечатки и надписи в интерфейсе, включает 3 защиты от штатных NPE-крашей `clearAnimation()` (`LightingFragmentN`, `DrivingModeFragmentN`, `ElectricFragmentN`), аварийный выключатель `/data/local/tmp/voyah_safe_mode` и **фоновый авто-перезапуск брони зарядки (auto-rearm)** при начале зарядки до расчётного окна (чтобы не требовалось вручную открывать приложение «Машина»):
  ```bash
  ./deploy_hook.sh hooks/unlock_booking.js com.voyah.car
  ```

#### Разовые (One-Shot) утилиты (НЕ добавлять в `hooks.d/`)

* **`tools/apple-music-login/`** (`com.apple.android.music`): Разовый tethered-инструмент для первичного входа в **Apple Music 7.0.3** на VOYAH H53 (чинит чёрный экран 2FA на WebView 83 через CSP-безопасные полифиллы и патч `??=`, устраняет зависание `canRoute2sv` и обходит отсутствие Widevine DRM через `FPDI Full → Basic`). Запускается один раз на момент входа; далее Apple Music работает и играет на чистом стоке без Frida. Подробная инструкция: [`tools/apple-music-login/README.ru.md`](tools/apple-music-login/README.ru.md):
  ```bash
  # macOS / Linux:
  cd tools/apple-music-login && ./run_apple_music_login_fix.sh

  # Windows (или двойной клик по файлу в проводнике):
  cd tools\apple-music-login && run_apple_music_login_fix.bat
  ```

### 3. Проверка статуса и логов

```bash
./status.sh
```

Или напрямую через ADB:
```bash
# Главный лог супервизора:
adb shell "cat /data/local/tmp/voyahmods_state/supervisor.log"

# Лог конкретного хука:
adb shell "cat /data/local/tmp/voyahmods_state/<hook_name>.log"
```

### 4. Отключение или удаление хука

* **Временная деактивация**:
  ```bash
  adb shell "touch /data/local/voyahmods/hooks.d/<hook_name>.disabled"
  ```
  Супервизор корректно завершит процесс инжектора за 5 секунд.
* **Полное удаление хука**:
  ```bash
  adb shell "rm -f /data/local/voyahmods/hooks.d/<hook_name>.js /data/local/voyahmods/hooks.d/<hook_name>.target"
  ```

### 5. Полное удаление системы

```bash
./uninstall.sh
```
