import { useEffect, useMemo, useRef, useState } from "react";
import {
  fetchManifest,
  formatBytes,
  totalCoreSize,
  type OtaManifest,
} from "../lib/manifest.ts";
import {
  FridaManagerWebInstaller,
  type DeviceInfo,
  type EnvironmentCheck,
  type InstallerConnectionStatus,
  type InstallProgress,
  type LogEntry,
} from "../lib/webadb.ts";
import { DownloadIcon, UsbIcon } from "./Icons.tsx";

interface WebInstallerWidgetProps {
  envCheck: EnvironmentCheck;
}

const STATUS_LABELS: Record<InstallerConnectionStatus, { text: string; tone: string }> = {
  idle: { text: "Не подключено", tone: "badge" },
  "requesting-device": { text: "Выбор устройства…", tone: "badge badge-warn" },
  "connecting-usb": { text: "Подключение USB…", tone: "badge badge-warn" },
  "awaiting-auth": { text: "Ожидание RSA на ГУ…", tone: "badge badge-warn" },
  connected: { text: "Подключено", tone: "badge badge-green" },
  installing: { text: "Установка…", tone: "badge badge-green" },
  error: { text: "Ошибка", tone: "badge badge-danger" },
};

export function WebInstallerWidget({ envCheck }: WebInstallerWidgetProps) {
  const installerRef = useRef<FridaManagerWebInstaller | null>(null);
  if (!installerRef.current) {
    installerRef.current = new FridaManagerWebInstaller();
  }
  const logEndRef = useRef<HTMLDivElement | null>(null);

  const [status, setStatus] = useState<InstallerConnectionStatus>("idle");
  const [device, setDevice] = useState<DeviceInfo | null>(null);
  const [logs, setLogs] = useState<LogEntry[]>([]);
  const [progress, setProgress] = useState<InstallProgress | null>(null);
  const [manifest, setManifest] = useState<OtaManifest | null>(null);
  const [manifestError, setManifestError] = useState<string | null>(null);
  const [selectedHooks, setSelectedHooks] = useState<string[]>([]);
  const [installApk, setInstallApk] = useState(true);
  const [skipUnchanged, setSkipUnchanged] = useState(true);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const ctrl = new AbortController();
    fetchManifest(ctrl.signal)
      .then((m) => {
        setManifest(m);
        setSelectedHooks(m.hooks.map((h) => h.id));
        setManifestError(null);
      })
      .catch((err) => {
        if (ctrl.signal.aborted) return;
        setManifestError(err instanceof Error ? err.message : String(err));
      });
    return () => ctrl.abort();
  }, []);

  useEffect(() => {
    const installer = installerRef.current;
    if (!installer) return;
    installer.setCallbacks({
      onStatus: setStatus,
      onDeviceInfo: setDevice,
      onLog: (entry) => setLogs((prev) => [...prev.slice(-199), entry]),
      onDisconnect: () => {
        setBusy(false);
      },
    });
    return () => {
      void installer.disconnect();
    };
  }, []);

  useEffect(() => {
    logEndRef.current?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }, [logs.length]);

  const fridaAlreadyMatched = useMemo(() => {
    if (!device?.fridaInjectSha256 || !manifest) return false;
    const remoteHash = manifest.core.files["frida-inject-15"]?.sha256?.toLowerCase();
    return Boolean(remoteHash && device.fridaInjectSha256 === remoteHash);
  }, [device, manifest]);

  const estimatedBytes = useMemo(() => {
    if (!manifest) return 0;
    const skip = new Set<string>();
    if (skipUnchanged && fridaAlreadyMatched) {
      skip.add("frida-inject-15");
    }
    const core = totalCoreSize(manifest, skip);
    const hooks = manifest.hooks
      .filter((h) => selectedHooks.includes(h.id))
      .reduce((sum, h) => sum + h.size, 0);
    const apk = installApk ? manifest.apk.size : 0;
    return core + hooks + apk;
  }, [manifest, selectedHooks, installApk, skipUnchanged, fridaAlreadyMatched]);

  const toggleHook = (id: string) => {
    setSelectedHooks((prev) =>
      prev.includes(id) ? prev.filter((item) => item !== id) : [...prev, id]
    );
  };

  const handleConnect = async () => {
    if (!installerRef.current) return;
    setBusy(true);
    try {
      await installerRef.current.connect();
    } catch {
      // Error already logged to terminal panel
    } finally {
      setBusy(false);
    }
  };

  const handleDisconnect = async () => {
    if (!installerRef.current) return;
    await installerRef.current.disconnect();
    setProgress(null);
  };

  const handleInstall = async () => {
    if (!installerRef.current || !manifest) return;
    setBusy(true);
    setProgress({
      stepIndex: 1,
      totalSteps: 4,
      stepTitle: "Подготовка…",
      percent: 2,
    });
    try {
      await installerRef.current.install(
        {
          manifest,
          selectedHookIds: selectedHooks,
          installApk,
          skipUnchanged,
        },
        setProgress
      );
    } catch {
      // Error already logged
    } finally {
      setBusy(false);
    }
  };

  const handleEnableRoot = async () => {
    if (!installerRef.current) return;
    setBusy(true);
    try {
      await installerRef.current.enableAdbRootIfNeeded();
    } catch {
      // Error already logged
    } finally {
      setBusy(false);
    }
  };

  const handleUninstall = async () => {
    if (!installerRef.current) return;
    const confirmed = window.confirm(
      "Удалить Frida Hook Manager (APK, supervisor.sh, fridamgrd.jar, 60-voyahmods.sh, frida-inject-15)?\n\nPotvornik и NG затронуты НЕ будут."
    );
    if (!confirmed) return;
    setBusy(true);
    try {
      await installerRef.current.uninstall();
    } catch {
      // Error already logged
    } finally {
      setBusy(false);
    }
  };

  const statusMeta = STATUS_LABELS[status];

  return (
    <div className="card card-accent installer-panel">
      <div className="installer-status-row">
        <span className={statusMeta.tone}>
          <span className="dot" />
          {statusMeta.text}
        </span>

        <div className="status-actions">
          {!device ? (
            <button
              type="button"
              className="btn btn-primary btn-sm"
              disabled={!envCheck.supported || busy}
              onClick={handleConnect}
            >
              <UsbIcon size={15} />
              Подключить автомобиль
            </button>
          ) : (
            <>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                disabled={busy}
                onClick={handleDisconnect}
              >
                Отключить
              </button>
              <button
                type="button"
                className="btn btn-danger btn-sm"
                disabled={busy || device.rootMode === "none"}
                onClick={handleUninstall}
              >
                Удалить
              </button>
            </>
          )}
        </div>
      </div>

      {manifestError && (
        <div className="callout callout-warn">
          <strong>Манифест OTA недоступен:</strong> {manifestError}
          <div style={{ marginTop: 4, opacity: 0.9 }}>
            Убедитесь, что <code>ota/manifest.json</code> опубликован после сборки.
          </div>
        </div>
      )}

      {device && (
        <>
          <div className="device-grid">
            <div className="metric-box">
              <div className="metric-label">Устройство</div>
              <div className="metric-value">
                {device.model} · Android {device.androidVersion}
              </div>
            </div>
            <div className="metric-box">
              <div className="metric-label">Права ADB</div>
              <div className="metric-value">
                {device.rootMode === "direct"
                  ? "root (uid=0)"
                  : device.rootMode === "su"
                    ? "su 0,shell"
                    : `shell (uid=${device.adbUid})`}
              </div>
            </div>
            <div className="metric-box">
              <div className="metric-label">Свободно на /data</div>
              <div className="metric-value">
                {device.dataFreeBytes > 0 ? formatBytes(device.dataFreeBytes) : "—"}
              </div>
            </div>
            <div className="metric-box">
              <div className="metric-label">Установлено</div>
              <div className="metric-value">
                {device.coreVersion ? `Core ${device.coreVersion}` : "Core не найден"}
                {" · "}
                {device.appInstalled ? `APK ${device.appVersion ?? "ok"}` : "APK не найден"}
              </div>
            </div>
          </div>

          <div className={`callout ${device.bootHooks.supported ? "callout-ok" : "callout-warn"}`}>
            <strong>{device.bootHooks.supported ? "boot-hooks.d найден:" : "Внимание (boot-hooks.d):"}</strong>{" "}
            {device.bootHooks.detail}
          </div>

          {(device.potvornikDetected || device.passionNgDetected) && (
            <div className="callout callout-ok">
              Обнаружены соседние моды:{" "}
              {[
                device.potvornikDetected ? "Potvornik (55-potvornikd.sh)" : null,
                device.passionNgDetected ? "Passion NG (50-passionngd.sh)" : null,
              ]
                .filter(Boolean)
                .join(", ")}
              . Они изолированы и не будут затронуты.
            </div>
          )}

          {device.rootMode === "none" && (
            <div className="callout callout-warn">
              Root-доступ не активен. Включите ADB root на ГУ (или нажмите кнопку ниже, если
              установлен <code>toggle_adb_root.sh</code>).
              <div style={{ marginTop: 10 }}>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  disabled={busy}
                  onClick={handleEnableRoot}
                >
                  Включить ADB root
                </button>
              </div>
            </div>
          )}
        </>
      )}

      {manifest && (
        <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
          <div style={{ display: "flex", justifyContent: "space-between", alignItems: "center", flexWrap: "wrap", gap: 8 }}>
            <span style={{ fontSize: "0.9rem", fontWeight: 600 }}>
              Компоненты для установки (v{manifest.core.version})
            </span>
            <span className="badge badge-green">
              Оценка трафика: ~{formatBytes(estimatedBytes)}
            </span>
          </div>

          <div className="hook-select-list">
            <label className="hook-select-item">
              <input
                type="checkbox"
                checked={installApk}
                disabled={busy}
                onChange={(e) => setInstallApk(e.target.checked)}
              />
              <div className="hook-select-info">
                <div className="hook-select-title">
                  FridaHookManager.apk (v{manifest.apk.versionName})
                </div>
                <div className="hook-select-desc">
                  Android-приложение для управления хуками, конфигами, логами и OTA ({formatBytes(manifest.apk.size)}).
                </div>
              </div>
            </label>

            <label className="hook-select-item">
              <input
                type="checkbox"
                checked={skipUnchanged}
                disabled={busy}
                onChange={(e) => setSkipUnchanged(e.target.checked)}
              />
              <div className="hook-select-info">
                <div className="hook-select-title">
                  Пропускать неизменённые файлы по SHA-256
                  {fridaAlreadyMatched && (
                    <span className="badge badge-green" style={{ marginLeft: 8 }}>
                      frida-inject-15 совпал
                    </span>
                  )}
                </div>
                <div className="hook-select-desc">
                  Не перезаливает <code>frida-inject-15</code> (~45 МБ), если контрольная сумма на ГУ совпадает с манифестом.
                </div>
              </div>
            </label>

            {manifest.hooks.map((hook) => (
              <label key={hook.id} className="hook-select-item">
                <input
                  type="checkbox"
                  checked={selectedHooks.includes(hook.id)}
                  disabled={busy}
                  onChange={() => toggleHook(hook.id)}
                />
                <div className="hook-select-info">
                  <div className="hook-select-title">
                    {hook.name} <code>{hook.id}</code> v{hook.version}
                  </div>
                  <div className="hook-select-desc">
                    Цель: <code>{hook.target}</code> · {formatBytes(hook.size)}
                    {hook.description ? ` — ${hook.description}` : ""}
                  </div>
                </div>
              </label>
            ))}
          </div>

          <button
            type="button"
            className="btn btn-primary"
            disabled={!device || device.rootMode === "none" || busy}
            onClick={handleInstall}
          >
            <DownloadIcon size={16} />
            {busy ? "Выполняется установка…" : "Установить / Обновить на автомобиле"}
          </button>
        </div>
      )}

      {progress && (
        <div className="progress-box">
          <div className="progress-header">
            <span>
              [{progress.stepIndex}/{progress.totalSteps}] {progress.stepTitle}
            </span>
            <span>
              {progress.detail ? `${progress.detail} · ` : ""}
              {progress.percent}%
            </span>
          </div>
          <div className="progress-track">
            <div className="progress-fill" style={{ width: `${progress.percent}%` }} />
          </div>
        </div>
      )}

      {logs.length > 0 && (
        <div className="terminal-log" role="log" aria-live="polite">
          {logs.map((entry) => (
            <div key={entry.id} className="log-line">
              <span className="log-time">{entry.time}</span>
              <span className={`log-${entry.level}`}>{entry.message}</span>
            </div>
          ))}
          <div ref={logEndRef} />
        </div>
      )}
    </div>
  );
}
