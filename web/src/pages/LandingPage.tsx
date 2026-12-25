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
    title: "Поставил один раз — и готово",
    desc: "Установка занимает пару минут прямо из браузера. После этого ноутбук и консоль больше не нужны.",
  },
  {
    title: "Дружит с Potvornik и Passion NG",
    desc: "Работает отдельно от других модов и не изменяет системный раздел автомобиля.",
  },
  {
    title: "Защита от сбоев",
    desc: "Если какой-то модуль начнёт вести себя нестабильно, менеджер сам его отключит.",
  },
  {
    title: "Обновления по воздуху",
    desc: "Приложение, модули и ядро обновляются раздельно и проверяются перед установкой.",
  },
];

const COMPAT_ROWS = [
  { resource: "Приложение", ours: "dev.anomalyy.fridahookmanager", other: "Potvornik / Passion NG" },
  { resource: "Автозапуск", ours: "60-voyahmods.sh", other: "55-potvornikd.sh / 50-passionngd.sh" },
  { resource: "Локальный сокет", ours: "voyah_fridamgrd (SO_PEERCRED)", other: "Не пересекаются" },
  { resource: "Выключение", ours: "voyahmods.disable", other: "voyah_safe_mode (только чтение)" },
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
              <span>VOYAH H53 · {versionLabel}</span>
            </div>
            <h1 className="hero-title">
              Доработки машины — <span className="accent">в одном приложении</span>
            </h1>
            <p className="hero-subtitle">
              Установите один раз с ноутбука через браузер. Дальше включайте, выключайте и
              обновляйте нужные функции прямо на экране автомобиля.
            </p>
            <div className="hero-actions">
              <a
                href={routeToHref("/install")}
                className="btn btn-primary"
                onClick={goInstall}
              >
                Установить на машину
              </a>
              <a
                href={GITHUB_RELEASES_URL}
                className="btn btn-secondary"
                target="_blank"
                rel="noreferrer"
              >
                Версии на GitHub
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
              <span className="badge badge-green">Установка по USB</span>
              <span className="badge">Обновления по воздуху</span>
              <span className="badge">Совместимо с Potvornik и NG</span>
            </div>
          </div>
        </div>
      </section>

      <section className="landing-block">
        <div className="container">
          <div className="block-header">
            <h2 className="block-title">Почему это удобно</h2>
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
              <h2 className="block-title">Доступные функции</h2>
              <p className="block-subtitle">
                Каждую можно включить, выключить и настроить прямо в приложении.
              </p>
            </div>
            {manifest && (
              <span className="badge badge-green">
                {manifest.hooks.length} шт. · {manifest.channel}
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
                    {hook.description ?? "Модуль расширения для мультимедиа VOYAH H53."}
                  </p>
                  <div className="hook-meta">
                    {hook.compatibleFirmware && (
                      <span className="badge">Прошивка {hook.compatibleFirmware}</span>
                    )}
                    <span className="badge">{formatBytes(hook.size)}</span>
                  </div>
                </article>
              ))}
            </div>
          ) : (
            <div className="card" style={{ padding: 20, color: "var(--text-secondary)" }}>
              Список функций загружается…
            </div>
          )}
        </div>
      </section>

      <section id="compat" className="landing-block">
        <div className="container">
          <div className="block-header">
            <div>
              <h2 className="block-title">Совместимость</h2>
              <p className="block-subtitle">
                Не мешает Potvornik и Passion NG — можно спокойно использовать всё вместе.
              </p>
            </div>
          </div>

          <details className="card" style={{ padding: "14px 18px" }}>
            <summary
              style={{
                cursor: "pointer",
                fontWeight: 600,
                fontSize: "0.95rem",
                color: "var(--text-primary)",
                listStyle: "none",
              }}
            >
              Подробности для разработчиков ▾
            </summary>
            <div style={{ marginTop: 14, overflowX: "auto" }}>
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
              <p style={{ marginTop: 12, fontSize: "0.84rem", color: "var(--text-secondary)" }}>
                Обновления проверяются по <code>SHA-256</code> (с поддержкой подписи{" "}
                <code>Ed25519</code>). Логи модулей автоматически ограничиваются до 256 КБ.
                Внутренний мастер входа в Apple Music 7.0.3 встроен прямо в приложение.
              </p>
            </div>
          </details>
        </div>
      </section>
    </>
  );
}
