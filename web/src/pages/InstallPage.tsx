import { useMemo, useState, type ReactNode } from "react";
import { ChevronDownIcon } from "../components/Icons.tsx";
import { WebInstallerWidget } from "../components/WebInstallerWidget.tsx";
import { FridaManagerWebInstaller } from "../lib/webadb.ts";

interface FaqItem {
  q: string;
  a: ReactNode;
}

const FAQ_ITEMS: FaqItem[] = [
  {
    q: "Затронет ли установка Potvornik или Passion NG?",
    a: (
      <>
        Нет. Установщик никогда не изменяет <code>potvornikd*</code>,{" "}
        <code>55-potvornikd.sh</code>, <code>50-passionngd.sh</code>, чужие хуки или{" "}
        <code>voyah_safe_mode</code>. Все компоненты работают в собственном пространстве имён.
      </>
    ),
  },
  {
    q: "Что если в автомобиле нет цикла boot-hooks.d?",
    a: (
      <>
        Установщик <strong>никогда</strong> не перезаписывает <code>VoyahBootPolicy_ROOT</code>.
        Если в <code>post_update_policy.sh</code> отсутствует цикл <code>boot-hooks.d</code>, вы
        увидите честное предупреждение перед установкой.
      </>
    ),
  },
  {
    q: "Почему после установки WebUSB может отключиться?",
    a: (
      <>
        Если установщик сам включал <code>toggle_adb_root.sh on</code>, в конце он автоматически
        выполнит <code>toggle_adb_root.sh off</code>. Перезапуск <code>adbd</code> в обычном
        режиме штатно завершает USB-сессию — это ожидаемое завершение установки.
      </>
    ),
  },
  {
    q: "Ошибка «Unable to claim interface»",
    a: (
      <>
        USB-интерфейс занят другим клиентом. Выполните <code>adb kill-server</code> в терминале,
        закройте Android Studio и другие вкладки с WebUSB, затем нажмите «Подключить автомобиль».
      </>
    ),
  },
];

export function InstallPage() {
  const envCheck = useMemo(() => FridaManagerWebInstaller.checkEnvironment(), []);
  const [openFaq, setOpenFaq] = useState<number | null>(null);

  return (
    <div className="install-page">
      <div className="install-container">
        <h1 className="install-title">WebUSB-установщик</h1>

        <div className="card prereq-strip">
          <p className="prereq-main">
            1. Chrome или Edge · 2. USB-кабель (Data) · 3. Root ADB или <code>su 0,shell</code> на ГУ
          </p>
          <p className="prereq-sub">
            Перед подключением остановите локальный ADB командой <code>adb kill-server</code>.
          </p>
        </div>

        {!envCheck.supported && (
          <div className="env-warning-banner" role="alert">
            <strong>
              {envCheck.isSecureContext
                ? "WebUSB не поддерживается в этом браузере"
                : "Требуется HTTPS или localhost для работы WebUSB"}
            </strong>
            <span>{envCheck.browserHint}</span>
          </div>
        )}

        <WebInstallerWidget envCheck={envCheck} />

        <section className="faq-section" aria-label="Частые вопросы">
          <h2 className="block-title" style={{ marginBottom: 14 }}>
            Частые вопросы
          </h2>
          <div className="faq-list">
            {FAQ_ITEMS.map((item, idx) => {
              const isOpen = openFaq === idx;
              return (
                <div key={item.q} className="card">
                  <button
                    type="button"
                    className="faq-question"
                    aria-expanded={isOpen}
                    onClick={() => setOpenFaq(isOpen ? null : idx)}
                  >
                    <span>{item.q}</span>
                    <ChevronDownIcon
                      style={{
                        flexShrink: 0,
                        transform: isOpen ? "rotate(180deg)" : "rotate(0deg)",
                        transition: "transform 0.16s ease",
                        color: "var(--text-secondary)",
                      }}
                    />
                  </button>
                  {isOpen && <div className="faq-answer">{item.a}</div>}
                </div>
              );
            })}
          </div>
        </section>
      </div>
    </div>
  );
}
