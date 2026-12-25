import { useEffect, useState, type MouseEvent } from "react";
import { ShieldIcon } from "../components/Icons.tsx";
import {
  fetchManifest,
  formatBytes,
  GITHUB_RELEASES_URL,
  resolveAssetUrl,
  type OtaManifest,
} from "../lib/manifest.ts";
import { navigateTo, routeToHref } from "../lib/router.ts";

const FEATURES = [
  {
    title: "Изолированный супервизор и демон",
    desc: "Собственный fridamgrd (LocalServerSocket voyah_fridamgrd), supervisor.sh и boot-хук 60-voyahmods.sh. Полное разделение с другими модами.",
  },
  {
    title: "Защита от crash-loop и killswitch",
    desc: "Счётчик падений на каждый хук, автоматический trip, безопасный reload без роста crashes и отдельные файлы выключения.",
  },
  {
    title: "Конфиги и логи в реальном времени",
    desc: "Декларативные параметры из .meta.json, валидация типов/диапазонов в демоне и ротируемые логи (256 КБ → 64 КБ).",
  },
  {
    title: "Дифф-установка и OTA по SHA-256",
    desc: "Streaming-загрузка с прогрессом и сверкой контрольных сумм: неизменённый frida-inject-15 (~45 МБ) не перезаливается.",
  },
];

const COMPAT_ROWS = [
  { resource: "Android-пакет", ours: "dev.anomalyy.fridahookmanager", other: "com.voyahmods.potvornik / NG" },
  { resource: "Boot-хук", ours: "60-voyahmods.sh", other: "55-potvornikd.sh / 50-passionngd.sh" },
  { resource: "Сокет IPC", ours: "voyah_fridamgrd", other: "Не пересекаются" },
  { resource: "Безопасный режим", ours: "voyahmods.disable (только свой)", other: "voyah_safe_mode (только чтение)" },
];

export function LandingPage() {
  const [manifest, setManifest] = useState<OtaManifest | null>(null);

  useEffect(() => {
    const ctrl = new AbortController();
    fetchManifest(ctrl.signal)
      .then((m) => setManifest(m))
      .catch(() => {
        // Manifest may not be generated yet in fresh dev workspace
      });
    return () => ctrl.abort();
  }, []);

  const goInstall = (e: MouseEvent<HTMLAnchorElement>) => {
    e.preventDefault();
    navigateTo(routeToHref("/install"));
  };

  const versionLabel = manifest ? `v${manifest.apk.versionName}` : "v1.0.0";

  return (
    <>
      <section className="hero-section">
        <div className="container">
          <div className="hero-inner">
            <div className="hero-eyebrow">
              <span className="dot" />
              <span>VOYAH H53 · AAOS 11 · {versionLabel}</span>
            </div>
            <h1 className="hero-title">
              Менеджер <span className="accent">Frida-хуков</span> без конфликтов и ручной консоли
            </h1>
            <p className="hero-subtitle">
              Модульная платформа для установки, настройки и OTA-обновления Frida-хуков на ГУ
              VOYAH H53. Работает рядом с Potvornik и Passion NG, не трогает{" "}
              <code>/system</code> и ставится в 1 клик через Chrome/Edge WebUSB.
            </p>
            <div className="hero-actions">
              <a
                href={routeToHref("/install")}
                className="btn btn-primary"
                onClick={goInstall}
              >
                Установить через WebUSB
              </a>
              <a
                href={GITHUB_RELEASES_URL}
                className="btn btn-secondary"
                target="_blank"
                rel="noreferrer"
              >
                GitHub Releases
              </a>
              {manifest && (
                <a
                  href={resolveAssetUrl(manifest.apk.url)}
                  className="quiet-link"
                >
                  Скачать APK ({formatBytes(manifest.apk.size)}) ↓
                </a>
              )}
            </div>

            <div className="hero-meta-strip">
              <span className="badge badge-green">Core {manifest?.core.version ?? "1.0.0"}</span>
              <span className="badge">WebUSB / WebADB</span>
              <span className="badge">SHA-256 + Ed25519 (опц.)</span>
              <span className="badge">/data/local/voyahmods</span>
            </div>
          </div>
        </div>
      </section>

      <section className="landing-block">
        <div className="container">
          <div className="block-header">
            <h2 className="block-title">Ключевые преимущества</h2>
          </div>
          <div className="features-grid">
            {FEATURES.map((item) => (
              <article key={item.title} className="card feature-card">
                <h3>
                  <ShieldIcon size={16} style={{ color: "var(--accent-matrix)", flexShrink: 0 }} />
                  {item.title}
                </h3>
                <p>{item.desc}</p>
              </article>
            ))}
          </div>
        </div>
      </section>

      <section id="hooks" className="landing-block">
        <div className="container">
          <div className="block-header">
            <div>
              <h2 className="block-title">Каталог хуков</h2>
              <p className="block-subtitle">
                Список загружается напрямую из <code>ota/manifest.json</code>
              </p>
            </div>
            {manifest && (
              <span className="badge badge-green">
                Канал: {manifest.channel} · {manifest.hooks.length} шт.
              </span>
            )}
          </div>

          {manifest && manifest.hooks.length > 0 ? (
            <div className="hooks-grid">
              {manifest.hooks.map((hook) => (
                <article key={hook.id} className="card card-accent hook-card">
                  <div className="hook-card-top">
                    <h3>{hook.name}</h3>
                    <span className="badge badge-green">v{hook.version}</span>
                  </div>
                  <p>
                    {hook.description ?? "Модульный Frida-хук для головного устройства VOYAH H53."}
                  </p>
                  <div className="hook-meta">
                    <span className="badge">{hook.id}</span>
                    <span className="badge">{hook.target}</span>
                    <span className="badge">{formatBytes(hook.size)}</span>
                    {hook.compatibleFirmware && (
                      <span className="badge">FW {hook.compatibleFirmware}</span>
                    )}
                  </div>
                </article>
              ))}
            </div>
          ) : (
            <div className="card" style={{ padding: 20, color: "var(--text-secondary)" }}>
              Каталог хуков появится автоматически после генерации{" "}
              <code>ota/manifest.json</code> скриптом <code>scripts/build_manifest.sh</code>.
            </div>
          )}
        </div>
      </section>

      <section id="compat" className="landing-block">
        <div className="container">
          <div className="block-header">
            <h2 className="block-title">Неконфликтность с Potvornik и NG</h2>
          </div>
          <div className="card compat-card">
            <table className="compat-table">
              <thead>
                <tr>
                  <th>Ресурс</th>
                  <th>Frida Hook Manager</th>
                  <th>Potvornik / Passion NG</th>
                </tr>
              </thead>
              <tbody>
                {COMPAT_ROWS.map((row) => (
                  <tr key={row.resource}>
                    <td>{row.resource}</td>
                    <td>
                      <code>{row.ours}</code>
                    </td>
                    <td style={{ color: "var(--text-secondary)" }}>{row.other}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </>
  );
}
