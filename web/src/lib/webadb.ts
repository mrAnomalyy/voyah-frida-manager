import { Adb, AdbDaemonTransport, LinuxFileType } from "@yume-chan/adb";
import AdbWebCredentialStore from "@yume-chan/adb-credential-web";
import {
  AdbDaemonWebUsbDevice,
  AdbDaemonWebUsbDeviceManager,
  type AdbDaemonWebUsbConnection,
} from "@yume-chan/adb-daemon-webusb";
import { ReadableStream } from "@yume-chan/stream-extra";
import {
  formatBytes,
  isValidSha256,
  resolveAssetUrl,
  sha256Hex,
  type OtaHookInfo,
  type OtaManifest,
} from "./manifest.ts";

export const FRIDA_MANAGER_PACKAGE = "dev.anomalyy.fridahookmanager";
export const VOYAHMODS_DIR = "/data/local/voyahmods";
export const HOOKS_DIR = `${VOYAHMODS_DIR}/hooks.d`;
export const CONFIG_DIR = `${VOYAHMODS_DIR}/config.d`;
export const RUN_DIR = `${VOYAHMODS_DIR}/run.d`;
export const OTA_DIR = `${VOYAHMODS_DIR}/ota`;
export const STATE_DIR = "/data/local/tmp/voyahmods_state";
export const BOOT_HOOKS_DIR = "/data/local/tmp/boot-hooks.d";
export const BOOT_HOOK_PATH = `${BOOT_HOOKS_DIR}/60-voyahmods.sh`;
export const CORE_VERSION_PATH = `${VOYAHMODS_DIR}/core.version`;
export const TMP_APK_PATH = "/data/local/tmp/FridaHookManager.apk";
export const POST_UPDATE_POLICY_PATHS = [
  "/data/local/tmp/post_update_policy.sh",
  "/data/local/voyahmods/post_update_policy.sh",
  "/vendor/bin/post_update_policy.sh",
];
export const TOGGLE_ADB_ROOT_PATH = `${VOYAHMODS_DIR}/toggle_adb_root.sh`;
export const ENABLE_ADB_ROOT_FLAG = `${VOYAHMODS_DIR}/enable_adb_root`;
export const FRIDA_INJECT_DEST = `${VOYAHMODS_DIR}/frida-inject-15`;
export const MIN_FREE_BYTES_SAFETY = 32 * 1024 * 1024; // 32 MB headroom

export type RootMode = "direct" | "su" | "none";

export type InstallerConnectionStatus =
  | "idle"
  | "requesting-device"
  | "connecting-usb"
  | "awaiting-auth"
  | "connected"
  | "installing"
  | "error";

export type LogLevel = "info" | "success" | "warn" | "error" | "cmd";

export interface LogEntry {
  id: number;
  time: string;
  level: LogLevel;
  message: string;
}

export interface EnvironmentCheck {
  supported: boolean;
  hasWebUsb: boolean;
  isSecureContext: boolean;
  browserHint: string;
}

export interface BootHooksCheck {
  supported: boolean;
  policyPath: string | null;
  detail: string;
}

export interface DeviceInfo {
  serial: string;
  usbName: string;
  model: string;
  androidVersion: string;
  rootMode: RootMode;
  adbUid: number;
  dataFreeBytes: number;
  bootHooks: BootHooksCheck;
  coreVersion: string | null;
  appInstalled: boolean;
  appVersion: string | null;
  supervisorRunning: boolean;
  fridamgrdRunning: boolean;
  installedHooks: string[];
  potvornikDetected: boolean;
  passionNgDetected: boolean;
  fridaInjectSha256: string | null;
}

export interface InstallProgress {
  stepIndex: number;
  totalSteps: number;
  stepTitle: string;
  percent: number;
  detail?: string;
}

export interface InstallOptions {
  manifest: OtaManifest;
  selectedHookIds: string[];
  installApk: boolean;
  skipUnchanged: boolean;
}

export interface InstallerCallbacks {
  onStatus?: (status: InstallerConnectionStatus) => void;
  onLog?: (entry: LogEntry) => void;
  onDeviceInfo?: (info: DeviceInfo | null) => void;
  onDisconnect?: (reason?: string, expected?: boolean) => void;
}

function nowTime(): string {
  return new Date().toTimeString().slice(0, 8);
}

function shQuote(value: string): string {
  return `'${value.replace(/'/g, `'\\''`)}'`;
}

function isDisconnectError(error: unknown): boolean {
  const errObj = error instanceof Error ? error : null;
  const name = errObj?.name ?? "";
  const msg = (errObj?.message ?? String(error ?? "")).toLowerCase();
  return (
    name === "InvalidStateError" ||
    name === "NetworkError" ||
    msg.includes("disconnected") ||
    msg.includes("transfer error") ||
    msg.includes("no device") ||
    msg.includes("pipe") ||
    msg.includes("closed")
  );
}

export function mapWebUsbError(error: unknown): string {
  if (error instanceof AdbDaemonWebUsbDevice.DeviceBusyError) {
    return "Интерфейс USB занят другим процессом. Выполните `adb kill-server` в терминале и закройте другие вкладки с WebADB.";
  }

  const errObj = error instanceof Error ? error : null;
  const name = errObj?.name ?? "";
  const message = errObj?.message ?? String(error ?? "Неизвестная ошибка");
  const lower = message.toLowerCase();

  if (
    name === "NotFoundError" ||
    lower.includes("no device selected") ||
    lower.includes("no device")
  ) {
    return "Окно выбора USB-устройства закрыто или устройство не выбрано. Подключите ГУ по кабелю и выберите его в списке Chrome.";
  }

  if (
    name === "SecurityError" ||
    lower.includes("secure context") ||
    lower.includes("access denied")
  ) {
    return "Доступ к WebUSB запрещён. Убедитесь, что страница открыта по HTTPS (или localhost) и браузер разрешает доступ к USB.";
  }

  if (
    name === "NetworkError" ||
    lower.includes("unable to claim interface") ||
    lower.includes("device is already in use") ||
    lower.includes("claiminterface")
  ) {
    return "Интерфейс USB занят другим процессом. Выполните `adb kill-server` в терминале и закройте другие вкладки с WebADB.";
  }

  if (
    lower.includes("auth") &&
    (lower.includes("reject") || lower.includes("timeout") || lower.includes("cancel"))
  ) {
    return "Подтверждение отладки по USB (RSA-ключ) отклонено или прервано на экране ГУ. Переподключитесь и нажмите «Разрешить» на экране автомобиля.";
  }

  if (name === "InvalidStateError" || lower.includes("disconnected")) {
    return "USB-соединение с головным устройством было прервано. Проверьте кабель и переподключитесь.";
  }

  return message;
}

/**
 * Fetches an artifact via streaming ReadableStream (`getReader()`) so large
 * binaries like `frida-inject-15` (~45 MB) show smooth live progress without
 * blocking the UI or relying on `response.arrayBuffer()`.
 */
async function fetchWithProgress(
  url: string,
  expectedSize: number,
  onProgress?: (loaded: number, total: number) => void
): Promise<Uint8Array> {
  const res = await fetch(url, { cache: "no-cache" });
  if (!res.ok) {
    throw new Error(`Ошибка загрузки ${url}: HTTP ${res.status} ${res.statusText}`);
  }

  const contentLengthHeader = res.headers.get("Content-Length");
  const parsedHeader = contentLengthHeader ? Number.parseInt(contentLengthHeader, 10) : 0;
  const total = parsedHeader > 0 ? parsedHeader : expectedSize;

  if (!res.body) {
    const fallbackBuf = new Uint8Array(await res.arrayBuffer());
    onProgress?.(fallbackBuf.byteLength, fallbackBuf.byteLength);
    return fallbackBuf;
  }

  const reader = res.body.getReader();
  const chunks: Uint8Array[] = [];
  let loaded = 0;

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value && value.byteLength > 0) {
      chunks.push(value);
      loaded += value.byteLength;
      onProgress?.(loaded, total);
    }
  }

  const out = new Uint8Array(loaded);
  let offset = 0;
  for (const chunk of chunks) {
    out.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return out;
}

function uint8ToStream(
  data: Uint8Array,
  onProgress?: (written: number, total: number) => void
): ReadableStream<Uint8Array> {
  const total = data.byteLength;
  const chunkSize = 64 * 1024;
  let offset = 0;

  return new ReadableStream<Uint8Array>({
    pull(controller) {
      if (offset >= total) {
        controller.close();
        return;
      }
      const end = Math.min(offset + chunkSize, total);
      controller.enqueue(data.subarray(offset, end));
      offset = end;
      onProgress?.(offset, total);
    },
  });
}

export class FridaManagerWebInstaller {
  private adb: Adb | null = null;
  private connection: AdbDaemonWebUsbConnection | null = null;
  private device: AdbDaemonWebUsbDevice | null = null;
  private callbacks: InstallerCallbacks = {};
  private logSeq = 0;
  private connectEpoch = 0;
  private isDisconnecting = false;
  private expectingDisconnect = false;
  private rootMode: RootMode = "none";
  private adbRootTurnedOnByUs = false;

  static checkEnvironment(): EnvironmentCheck {
    const isBrowser = typeof window !== "undefined" && typeof navigator !== "undefined";
    const isSecureContext = isBrowser ? Boolean(window.isSecureContext) : false;
    const hasWebUsb = isBrowser
      ? "usb" in navigator && Boolean(AdbDaemonWebUsbDeviceManager.BROWSER)
      : false;
    const supported = isSecureContext && hasWebUsb;

    let browserHint = "";
    if (!isSecureContext) {
      browserHint =
        "Страница открыта не в защищённом контексте. WebUSB работает только по HTTPS или на http://localhost.";
    } else if (!hasWebUsb) {
      browserHint =
        "Ваш браузер не поддерживает WebUSB. Откройте установщик в Google Chrome, Microsoft Edge или Яндекс Браузере на компьютере.";
    } else {
      browserHint =
        "Браузер готов к прямому подключению по WebUSB. Перед подключением остановите локальный adb-сервер (`adb kill-server`).";
    }

    return {
      supported,
      hasWebUsb,
      isSecureContext,
      browserHint,
    };
  }

  get isConnected(): boolean {
    return this.adb !== null;
  }

  setCallbacks(callbacks: InstallerCallbacks): void {
    this.callbacks = callbacks;
  }

  private emitLog(level: LogLevel, message: string): void {
    this.logSeq += 1;
    this.callbacks.onLog?.({
      id: this.logSeq,
      time: nowTime(),
      level,
      message,
    });
  }

  private emitStatus(status: InstallerConnectionStatus): void {
    this.callbacks.onStatus?.(status);
  }

  private ensureAdb(): Adb {
    if (!this.adb) {
      throw new Error("Устройство не подключено.");
    }
    return this.adb;
  }

  private async closeRawConnection(connection: AdbDaemonWebUsbConnection): Promise<void> {
    try {
      await connection.writable.close();
    } catch {
      // Ignore cleanup errors
    }
    try {
      await connection.readable.cancel();
    } catch {
      // Ignore cleanup errors
    }
  }

  private async cleanupFailedConnection(): Promise<void> {
    if (this.adb) {
      try {
        await this.adb.close();
      } catch {
        // Ignore cleanup errors
      }
      this.adb = null;
    } else if (this.connection) {
      await this.closeRawConnection(this.connection);
    }
    this.connection = null;
    this.device = null;
    this.rootMode = "none";
    this.expectingDisconnect = false;
  }

  async connect(callbacks?: InstallerCallbacks): Promise<DeviceInfo | null> {
    if (callbacks) {
      this.callbacks = callbacks;
    }

    const env = FridaManagerWebInstaller.checkEnvironment();
    if (!env.supported || !AdbDaemonWebUsbDeviceManager.BROWSER) {
      this.emitStatus("error");
      throw new Error(env.browserHint);
    }

    if (this.adb) {
      await this.disconnect();
    }

    const epoch = ++this.connectEpoch;
    this.expectingDisconnect = false;
    this.adbRootTurnedOnByUs = false;

    try {
      this.emitStatus("requesting-device");
      this.emitLog("info", "Запрос USB-устройства через WebUSB...");

      const selectedDevice = await AdbDaemonWebUsbDeviceManager.BROWSER.requestDevice();
      if (epoch !== this.connectEpoch) {
        return null;
      }
      if (!selectedDevice) {
        const cancelErr = new Error(
          "Окно выбора USB-устройства закрыто. Выберите головное устройство VOYAH в списке Chrome."
        );
        cancelErr.name = "NotFoundError";
        throw cancelErr;
      }

      this.device = selectedDevice;
      this.emitStatus("connecting-usb");
      this.emitLog(
        "info",
        `Устройство выбрано: ${selectedDevice.name || "Android ADB"} (serial: ${selectedDevice.serial})`
      );

      const connection = await selectedDevice.connect();
      if (epoch !== this.connectEpoch) {
        await this.closeRawConnection(connection);
        return null;
      }
      this.connection = connection;

      this.emitStatus("awaiting-auth");
      this.emitLog(
        "warn",
        "Ожидание RSA-подтверждения на экране ГУ. Нажмите «Разрешить отладку по USB» в автомобиле..."
      );

      const credentialStore = new AdbWebCredentialStore("Frida Hook Manager");
      const transport = await AdbDaemonTransport.authenticate({
        serial: selectedDevice.serial,
        connection,
        credentialStore,
      });
      if (epoch !== this.connectEpoch) {
        try {
          await transport.close();
        } catch {
          await this.closeRawConnection(connection);
        }
        return null;
      }

      const adb = new Adb(transport);
      this.adb = adb;

      void adb.disconnected.then(() => {
        if (!this.isDisconnecting && this.adb === adb) {
          const expected = this.expectingDisconnect;
          this.expectingDisconnect = false;
          this.adb = null;
          this.connection = null;
          this.device = null;
          this.rootMode = "none";
          this.emitStatus("idle");
          this.callbacks.onDeviceInfo?.(null);
          if (expected) {
            this.emitLog(
              "success",
              "adbd перезапущен в обычном режиме (uid=2000). Разрыв WebUSB ожидаем — установка завершена."
            );
            this.callbacks.onDisconnect?.("adbd переключён в безопасный режим.", true);
          } else {
            this.emitLog("warn", "USB-соединение с автомобилем разорвано.");
            this.callbacks.onDisconnect?.("USB-устройство отключено.", false);
          }
        }
      });

      this.emitLog("success", `ADB-сессия установлена (serial: ${adb.serial}).`);

      const info = await this.readDeviceInfo();
      if (epoch !== this.connectEpoch) {
        try {
          await adb.close();
        } catch {
          // Ignore cleanup errors
        }
        return null;
      }
      this.emitStatus("connected");
      return info;
    } catch (error) {
      if (epoch !== this.connectEpoch) {
        return null;
      }
      await this.cleanupFailedConnection();
      const friendly = mapWebUsbError(error);
      const isCancelled =
        error instanceof Error &&
        (error.name === "NotFoundError" ||
          error.message.includes("Окно выбора USB-устройства закрыто"));
      this.emitStatus(isCancelled ? "idle" : "error");
      this.emitLog(isCancelled ? "warn" : "error", friendly);
      throw new Error(friendly);
    }
  }

  async disconnect(): Promise<void> {
    this.isDisconnecting = true;
    this.connectEpoch += 1;
    try {
      await this.cleanupFailedConnection();
    } finally {
      this.isDisconnecting = false;
    }
    this.emitStatus("idle");
    this.callbacks.onDeviceInfo?.(null);
    this.emitLog("info", "Отключено от устройства.");
  }

  private async shell(command: string): Promise<string> {
    const adb = this.ensureAdb();
    const res = await adb.subprocess.noneProtocol.spawnWaitText(command);
    return res.trim();
  }

  private async rootShell(command: string): Promise<string> {
    if (this.rootMode === "direct") {
      return this.shell(command);
    }
    if (this.rootMode === "su") {
      return this.shell(`su 0,shell sh -p -c ${shQuote(command)}`);
    }
    throw new Error("Недостаточно прав: root-доступ не обнаружен (нужен uid=0 или su 0,shell).");
  }

  private async remoteSha256(path: string): Promise<string | null> {
    try {
      const q = shQuote(path);
      const cmd = `if [ -f ${q} ]; then (sha256sum ${q} 2>/dev/null || toybox sha256sum ${q} 2>/dev/null) | awk '{print $1}'; fi`;
      const out = await this.rootShell(cmd);
      const hash = out.split(/\s+/)[0]?.trim().toLowerCase() ?? "";
      return isValidSha256(hash) ? hash : null;
    } catch {
      return null;
    }
  }

  private async pushFile(remotePath: string, data: Uint8Array, mode: number): Promise<void> {
    const adb = this.ensureAdb();
    const sync = await adb.sync();
    try {
      await sync.write({
        filename: remotePath,
        file: uint8ToStream(data),
        type: LinuxFileType.File,
        permission: mode,
      });
    } finally {
      await sync.dispose();
    }
  }

  async readDeviceInfo(): Promise<DeviceInfo> {
    const adb = this.ensureAdb();
    const model = (await this.shell("getprop ro.product.model")).trim() || "VOYAH H53";
    const androidVersion = (await this.shell("getprop ro.build.version.release")).trim() || "11";

    const uidStr = await this.shell("id -u");
    const adbUid = Number.parseInt(uidStr, 10) || 2000;

    let rootMode: RootMode = "none";
    if (adbUid === 0) {
      rootMode = "direct";
    } else {
      const suTest = await this.shell(
        "su 0,shell sh -p -c 'id -u' 2>/dev/null || true"
      );
      if (suTest.split(/\s+/).includes("0")) {
        rootMode = "su";
      }
    }
    this.rootMode = rootMode;

    // Free space on /data (df -k outputs KiB in column 4)
    const dfOut = await this.shell("df -k /data | tail -n 1 | awk '{print $4}'");
    const freeKb = Number.parseInt(dfOut, 10);
    const dataFreeBytes = Number.isFinite(freeKb) && freeKb > 0 ? freeKb * 1024 : 0;

    // Check boot-hooks.d support in post_update_policy.sh (READ-ONLY — never overwrite!)
    const bootHooks = await this.checkBootHooksSupport();

    // Check existing installation & non-conflicting companions
    const coreVersionRaw = await this.shell(`cat ${shQuote(CORE_VERSION_PATH)} 2>/dev/null || true`);
    const coreVersion = coreVersionRaw.trim() || null;

    const pmPath = await this.shell(`pm path ${FRIDA_MANAGER_PACKAGE} 2>/dev/null || true`);
    const appInstalled = pmPath.includes("package:");
    let appVersion: string | null = null;
    if (appInstalled) {
      const dumpsys = await this.shell(
        `dumpsys package ${FRIDA_MANAGER_PACKAGE} 2>/dev/null | grep -m1 versionName= || true`
      );
      const match = dumpsys.match(/versionName=([^\s]+)/);
      appVersion = match ? match[1] : null;
    }

    const supOut = await this.shell(
      "pgrep -f '/data/local/voyahmods/supervisor.sh' 2>/dev/null || true"
    );
    const supervisorRunning = Boolean(supOut.trim());

    const daemonOut = await this.shell("pgrep -f 'fridamgrd' 2>/dev/null || true");
    const fridamgrdRunning = Boolean(daemonOut.trim());

    const hooksLs = await this.shell(
      `ls -1 ${shQuote(HOOKS_DIR)}/*.js 2>/dev/null || true`
    );
    const installedHooks = hooksLs
      .split("\n")
      .map((line) => line.trim())
      .filter(Boolean)
      .map((p) => p.split("/").pop()?.replace(/\.js$/, "") ?? "")
      .filter(Boolean);

    const potvornikOut = await this.shell(
      "if [ -f /data/local/tmp/boot-hooks.d/55-potvornikd.sh ] || [ -f /data/local/voyahmods/potvornikd.jar ]; then echo yes; fi"
    );
    const passionOut = await this.shell(
      "if [ -f /data/local/tmp/boot-hooks.d/50-passionngd.sh ]; then echo yes; fi"
    );

    const fridaInjectSha256 =
      rootMode !== "none" ? await this.remoteSha256(FRIDA_INJECT_DEST) : null;

    const info: DeviceInfo = {
      serial: adb.serial,
      usbName: this.device?.name || "Android ADB",
      model,
      androidVersion,
      rootMode,
      adbUid,
      dataFreeBytes,
      bootHooks,
      coreVersion,
      appInstalled,
      appVersion,
      supervisorRunning,
      fridamgrdRunning,
      installedHooks,
      potvornikDetected: potvornikOut.includes("yes"),
      passionNgDetected: passionOut.includes("yes"),
      fridaInjectSha256,
    };

    this.callbacks.onDeviceInfo?.(info);
    return info;
  }

  private async checkBootHooksSupport(): Promise<BootHooksCheck> {
    const checkPaths = POST_UPDATE_POLICY_PATHS.map((p) => shQuote(p)).join(" ");
    const out = await this.shell(
      `for p in ${checkPaths}; do if [ -f "$p" ]; then if grep -q 'boot-hooks.d' "$p" 2>/dev/null; then echo "OK:$p"; else echo "NO_LOOP:$p"; fi; fi; done`
    );
    const lines = out
      .split("\n")
      .map((l) => l.trim())
      .filter(Boolean);

    const okLine = lines.find((l) => l.startsWith("OK:"));
    if (okLine) {
      const path = okLine.slice(3);
      return {
        supported: true,
        policyPath: path,
        detail: `Цикл boot-hooks.d обнаружен в ${path}. Автозапуск 60-voyahmods.sh поддерживается.`,
      };
    }

    const noLoopLine = lines.find((l) => l.startsWith("NO_LOOP:"));
    if (noLoopLine) {
      const path = noLoopLine.slice(8);
      return {
        supported: false,
        policyPath: path,
        detail: `Найден ${path}, но в нём нет цикла boot-hooks.d. Установщик НЕ перезаписывает VoyahBootPolicy_ROOT — добавьте цикл вручную для автозапуска после перезагрузки.`,
      };
    }

    return {
      supported: false,
      policyPath: null,
      detail:
        "Стоковая прошивка или post_update_policy.sh не найден. Установщик НЕ модифицирует VoyahBootPolicy_ROOT — ручной запуск будет работать, но автозапуск при загрузке требует boot-hooks.d.",
    };
  }

  private async verifyFreeSpace(requiredBytes: number): Promise<void> {
    const dfOut = await this.shell("df -k /data | tail -n 1 | awk '{print $4}'");
    const freeKb = Number.parseInt(dfOut, 10);
    if (!Number.isFinite(freeKb) || freeKb <= 0) {
      this.emitLog("warn", "Не удалось определить свободное место на /data — продолжаем осторожно.");
      return;
    }
    const freeBytes = freeKb * 1024;
    const needed = requiredBytes + MIN_FREE_BYTES_SAFETY;
    if (freeBytes < needed) {
      throw new Error(
        `Недостаточно места на /data: свободно ${formatBytes(freeBytes)}, требуется минимум ${formatBytes(needed)}.`
      );
    }
    this.emitLog("info", `Свободно на /data: ${formatBytes(freeBytes)} (достаточно).`);
  }

  /**
   * Optional ADB root escalation if the device has toggle_adb_root.sh and we're
   * only shell (uid=2000) without su. Tracks ownership so we ONLY call `off`
   * if we ourselves called `on`.
   */
  async enableAdbRootIfNeeded(): Promise<boolean> {
    if (this.rootMode !== "none") {
      return false;
    }
    const exists = await this.shell(
      `[ -f ${shQuote(TOGGLE_ADB_ROOT_PATH)} ] && echo yes || echo no`
    );
    if (exists !== "yes") {
      return false;
    }
    this.emitLog("warn", "Включаем ADB root через toggle_adb_root.sh on (требуется для установки)...");
    this.expectingDisconnect = true;
    this.adbRootTurnedOnByUs = true;
    try {
      await this.shell(`sh ${shQuote(TOGGLE_ADB_ROOT_PATH)} on`);
    } catch {
      // adbd restart may immediately close the pipe
    }
    return true;
  }

  async install(
    options: InstallOptions,
    onProgress?: (progress: InstallProgress) => void
  ): Promise<void> {
    this.ensureAdb();
    this.emitStatus("installing");

    const { manifest, selectedHookIds, installApk, skipUnchanged } = options;
    const coreEntries = Object.entries(manifest.core.files);
    const selectedHooks: OtaHookInfo[] = manifest.hooks.filter((h) =>
      selectedHookIds.includes(h.id)
    );

    const totalSteps =
      2 + // 1: preflight & dirs, 2: core files
      selectedHooks.length +
      (installApk ? 1 : 0) +
      1; // final: start daemons & optional root off

    let currentStep = 0;
    const report = (title: string, percent: number, detail?: string) => {
      onProgress?.({
        stepIndex: currentStep,
        totalSteps,
        stepTitle: title,
        percent: Math.min(100, Math.max(0, Math.round(percent))),
        detail,
      });
    };

    try {
      // Step 1: Preflight checks (root, boot-hooks.d warning, /data space, directories)
      currentStep = 1;
      report("Проверка устройства и создание директорий", 5);
      this.emitLog("info", "Проверка прав доступа и пространства на /data...");

      if (this.rootMode === "none") {
        throw new Error(
          "Root-доступ не обнаружен (нужен root ADB или `su 0,shell`). Включите root-доступ на ГУ и переподключитесь."
        );
      }

      const bootCheck = await this.checkBootHooksSupport();
      if (bootCheck.supported) {
        this.emitLog("success", bootCheck.detail);
      } else {
        this.emitLog("warn", bootCheck.detail);
      }

      const estimatedCoreBytes = coreEntries.reduce((sum, [, f]) => sum + f.size, 0);
      const estimatedHooksBytes = selectedHooks.reduce(
        (sum, h) => sum + h.size + (h.metaSize ?? 4096),
        0
      );
      const estimatedApkBytes = installApk ? manifest.apk.size : 0;
      await this.verifyFreeSpace(estimatedCoreBytes + estimatedHooksBytes + estimatedApkBytes);

      // Prepare directories with contract permissions (NEVER touch foreign hooks or potvornikd*)
      this.emitLog("cmd", "mkdir -p /data/local/voyahmods/{hooks.d,config.d,run.d,ota} ...");
      await this.rootShell(
        [
          `mkdir -p ${shQuote(VOYAHMODS_DIR)} ${shQuote(HOOKS_DIR)} ${shQuote(CONFIG_DIR)} ${shQuote(RUN_DIR)} ${shQuote(OTA_DIR)} ${shQuote(STATE_DIR)} ${shQuote(BOOT_HOOKS_DIR)}`,
          `chmod 0700 ${shQuote(RUN_DIR)} ${shQuote(OTA_DIR)}`,
          `chown root:root ${shQuote(RUN_DIR)} ${shQuote(OTA_DIR)}`,
          `chmod 0755 ${shQuote(VOYAHMODS_DIR)} ${shQuote(HOOKS_DIR)} ${shQuote(CONFIG_DIR)} ${shQuote(STATE_DIR)}`,
        ].join(" && ")
      );

      // Step 2: Core files with sha256 diff & streaming progress
      currentStep = 2;
      for (let i = 0; i < coreEntries.length; i += 1) {
        const [name, file] = coreEntries[i];
        const basePct = 10 + (i / Math.max(1, coreEntries.length)) * 45;

        // Safety guard: never write outside /data/local/ or overwrite foreign boot hooks
        if (
          !file.dest.startsWith("/data/local/") ||
          file.dest.includes("potvornik") ||
          file.dest.includes("passionng") ||
          file.dest.includes("post_update_policy")
        ) {
          throw new Error(`Заблокирован небезопасный путь назначения: ${file.dest}`);
        }

        if (skipUnchanged && isValidSha256(file.sha256)) {
          report(`Проверка SHA-256: ${name}`, basePct, "сравнение с устройством");
          const existingHash = await this.remoteSha256(file.dest);
          if (existingHash === file.sha256.toLowerCase()) {
            this.emitLog(
              "success",
              `Пропущено (без изменений, SHA-256 совпал): ${name} (${formatBytes(file.size)})`
            );
            continue;
          }
        }

        const assetUrl = resolveAssetUrl(file.url);
        this.emitLog(
          "info",
          `Загрузка ${name} (${formatBytes(file.size)})...`
        );

        const data = await fetchWithProgress(assetUrl, file.size, (loaded, total) => {
          const frac = total > 0 ? loaded / total : 1;
          report(
            `Загрузка ${name}`,
            basePct + frac * (45 / Math.max(1, coreEntries.length)) * 0.6,
            `${formatBytes(loaded)} / ${formatBytes(total || loaded)}`
          );
        });

        if (isValidSha256(file.sha256)) {
          const actualHash = await sha256Hex(data);
          if (actualHash !== file.sha256.toLowerCase()) {
            throw new Error(
              `Ошибка целостности SHA-256 для ${name}: ожидалось ${file.sha256.slice(0, 12)}…, получено ${actualHash.slice(0, 12)}….`
            );
          }
        }

        const stagePath = `/data/local/tmp/.vfm_stage_${name.replace(/[^a-zA-Z0-9._-]/g, "_")}`;

        report(`Передача на ГУ: ${name}`, basePct + 2, formatBytes(data.byteLength));
        await this.pushFile(stagePath, data, 0o644);
        await this.rootShell(
          `mv -f ${shQuote(stagePath)} ${shQuote(file.dest)} && chmod ${file.mode} ${shQuote(file.dest)} && chown root:root ${shQuote(file.dest)}`
        );
        this.emitLog("success", `Установлено: ${file.dest} (${file.mode})`);
      }

      // Write core.version
      await this.rootShell(
        `printf '%s\n' ${shQuote(manifest.core.version)} > ${shQuote(CORE_VERSION_PATH)} && chmod 0644 ${shQuote(CORE_VERSION_PATH)}`
      );

      // Step 3..N: Selected hooks (.js, .target, .meta.json)
      for (const hook of selectedHooks) {
        currentStep += 1;
        const pct = 55 + ((currentStep - 2) / Math.max(1, totalSteps - 2)) * 20;
        report(`Установка хука: ${hook.name}`, pct, hook.id);

        const jsUrl = resolveAssetUrl(hook.url);
        const jsData = await fetchWithProgress(jsUrl, hook.size);
        if (isValidSha256(hook.sha256)) {
          const jsHash = await sha256Hex(jsData);
          if (jsHash !== hook.sha256.toLowerCase()) {
            throw new Error(`Ошибка SHA-256 для хука ${hook.id}.js`);
          }
        }

        const jsStage = `/data/local/tmp/.vfm_hook_${hook.id}.js`;
        const jsDest = `${HOOKS_DIR}/${hook.id}.js`;
        await this.pushFile(jsStage, jsData, 0o644);
        await this.rootShell(
          `mv -f ${shQuote(jsStage)} ${shQuote(jsDest)} && chmod 0644 ${shQuote(jsDest)}`
        );

        // Write .target
        const targetDest = `${HOOKS_DIR}/${hook.id}.target`;
        await this.rootShell(
          `printf '%s\n' ${shQuote(hook.target)} > ${shQuote(targetDest)} && chmod 0644 ${shQuote(targetDest)}`
        );

        // Write .meta.json if available
        if (hook.metaUrl) {
          const metaUrl = resolveAssetUrl(hook.metaUrl);
          const metaData = await fetchWithProgress(metaUrl, hook.metaSize ?? 4096);
          if (isValidSha256(hook.metaSha256)) {
            const metaHash = await sha256Hex(metaData);
            if (metaHash !== hook.metaSha256.toLowerCase()) {
              throw new Error(`Ошибка SHA-256 для ${hook.id}.meta.json`);
            }
          }
          const metaStage = `/data/local/tmp/.vfm_hook_${hook.id}.meta.json`;
          const metaDest = `${HOOKS_DIR}/${hook.id}.meta.json`;
          await this.pushFile(metaStage, metaData, 0o644);
          await this.rootShell(
            `mv -f ${shQuote(metaStage)} ${shQuote(metaDest)} && chmod 0644 ${shQuote(metaDest)}`
          );
        }

        this.emitLog("success", `Хук установлен: ${hook.id} → ${hook.target}`);
      }

      // Optional APK install
      if (installApk) {
        currentStep += 1;
        report("Загрузка и установка FridaHookManager.apk", 78);
        const apkUrl = resolveAssetUrl(manifest.apk.url);
        this.emitLog("info", `Загрузка APK (${formatBytes(manifest.apk.size)})...`);
        const apkData = await fetchWithProgress(apkUrl, manifest.apk.size, (loaded, total) => {
          report(
            "Загрузка FridaHookManager.apk",
            78 + (total > 0 ? (loaded / total) * 10 : 5),
            `${formatBytes(loaded)} / ${formatBytes(total || loaded)}`
          );
        });

        if (isValidSha256(manifest.apk.sha256)) {
          const apkHash = await sha256Hex(apkData);
          if (apkHash !== manifest.apk.sha256.toLowerCase()) {
            throw new Error("Ошибка целостности SHA-256 для FridaHookManager.apk");
          }
        }

        report("Установка APK через pm install -r", 89);
        await this.pushFile(TMP_APK_PATH, apkData, 0o644);
        const installOut = await this.shell(`pm install -r ${shQuote(TMP_APK_PATH)}`);
        await this.shell(`rm -f ${shQuote(TMP_APK_PATH)}`);
        if (!installOut.includes("Success")) {
          throw new Error(`pm install не удался: ${installOut}`);
        }
        this.emitLog("success", `APK установлен: ${FRIDA_MANAGER_PACKAGE} v${manifest.apk.versionName}`);
      }

      // Final step: Launch supervisor & fridamgrd under setsid (cgroup escape)
      currentStep = totalSteps;
      report("Запуск супервизора и fridamgrd под setsid", 94);
      this.emitLog("info", "Перезапуск supervisor.sh и fridamgrd (cgroup escape via setsid)...");

      await this.rootShell(
        [
          `pkill -f '/data/local/voyahmods/supervisor.sh' 2>/dev/null || true`,
          `pkill -f 'fridamgrd' 2>/dev/null || true`,
          `sleep 1`,
          `if [ -x ${shQuote(`${VOYAHMODS_DIR}/supervisor.sh`)} ]; then setsid sh -p ${shQuote(`${VOYAHMODS_DIR}/supervisor.sh`)} </dev/null >/dev/null 2>&1 & fi`,
          `if [ -f ${shQuote(`${VOYAHMODS_DIR}/fridamgrd.jar`)} ]; then setsid env CLASSPATH=${shQuote(`${VOYAHMODS_DIR}/fridamgrd.jar`)} /system/bin/app_process / --nice-name=fridamgrd dev.anomalyy.fridahookmanager.daemon.FridaMgrDaemon </dev/null >>${shQuote(`${STATE_DIR}/fridamgrd.log`)} 2>&1 & fi`,
          `sleep 2`,
        ].join("; ")
      );

      // Refresh status before potentially turning off ADB root
      await this.readDeviceInfo();

      // Return toggle_adb_root.sh off ONLY if this installer turned it on
      if (this.adbRootTurnedOnByUs) {
        this.emitLog(
          "info",
          "Возврат ADB в безопасный режим (toggle_adb_root.sh off — включался этим установщиком)..."
        );
        this.expectingDisconnect = true;
        this.adbRootTurnedOnByUs = false;
        try {
          await this.rootShell(`sh ${shQuote(TOGGLE_ADB_ROOT_PATH)} off`);
        } catch (err) {
          if (!isDisconnectError(err)) {
            this.expectingDisconnect = false;
            this.emitLog("warn", `Не удалось выполнить toggle_adb_root.sh off: ${String(err)}`);
          }
        }
      }

      report("Установка завершена", 100);
      this.emitLog("success", "Установка Frida Hook Manager успешно завершена.");
      if (this.adb) {
        this.emitStatus("connected");
      }
    } catch (error) {
      const msg = error instanceof Error ? error.message : String(error);
      this.emitLog("error", msg);
      if (this.adb) {
        this.emitStatus("connected");
      } else {
        this.emitStatus("error");
      }
      throw error;
    }
  }

  /**
   * Uninstalls ONLY Frida Hook Manager components.
   * NEVER touches potvornikd*, 55-potvornikd.sh, 50-passionngd.sh, foreign hooks,
   * or /data/local/tmp/voyah_safe_mode.
   */
  async uninstall(): Promise<void> {
    this.ensureAdb();
    this.emitStatus("installing");
    try {
      if (this.rootMode === "none") {
        throw new Error("Root-доступ не обнаружен — удаление системных файлов невозможно.");
      }
      this.emitLog("warn", "Остановка supervisor.sh и fridamgrd...");
      await this.rootShell(
        [
          `pkill -f '/data/local/voyahmods/supervisor.sh' 2>/dev/null || true`,
          `pkill -f 'fridamgrd' 2>/dev/null || true`,
          `rm -f ${shQuote(BOOT_HOOK_PATH)}`,
          `rm -f ${shQuote(`${VOYAHMODS_DIR}/supervisor.sh`)} ${shQuote(`${VOYAHMODS_DIR}/fridamgrd.jar`)} ${shQuote(`${VOYAHMODS_DIR}/ota_apply_core.sh`)} ${shQuote(`${VOYAHMODS_DIR}/libnoselinux.so`)} ${shQuote(FRIDA_INJECT_DEST)} ${shQuote(CORE_VERSION_PATH)}`,
          `rm -rf ${shQuote(RUN_DIR)} ${shQuote(OTA_DIR)} ${shQuote(STATE_DIR)}`,
          `rm -f /data/local/tmp/voyahmods.disable /data/local/tmp/fridamgrd.disable ${shQuote(`${VOYAHMODS_DIR}/disable`)}`,
        ].join("; ")
      );

      this.emitLog("info", `Удаление приложения ${FRIDA_MANAGER_PACKAGE}...`);
      await this.shell(`pm uninstall ${FRIDA_MANAGER_PACKAGE} 2>/dev/null || true`);

      this.emitLog(
        "success",
        "Frida Hook Manager удалён. Сторонние демоны (Potvornik, NG) и их хуки не затронуты."
      );
      await this.readDeviceInfo();
      this.emitStatus("connected");
    } catch (error) {
      const msg = error instanceof Error ? error.message : String(error);
      this.emitLog("error", msg);
      if (this.adb) {
        this.emitStatus("connected");
      }
      throw error;
    }
  }
}
