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
    q: "Это не сломает Potvornik или Passion NG?",
    a: (
      <>
        Нет. Установщик ставит только свои файлы и не трогает Potvornik, Passion NG или уже
        установленные сторонние модули.
      </>
    ),
  },
  {
    q: "Почему после установки браузер может отключиться от машины?",
    a: (
      <>
        После завершения установщик возвращает USB-отладку в обычный безопасный режим. Это
        нормально и означает, что всё прошло успешно.
      </>
    ),
  },
  {
    q: "Браузер пишет «Unable to claim interface»",
    a: (
      <>
        Порт занят другой программой. Закройте Android Studio или соседние вкладки с установщиком
        (в терминале можно выполнить <code>adb kill-server</code>) и подключите машину снова.
      </>
    ),
  },
  {
    q: "Если авто полностью стоковое и нет root?",
    a: (
      <>
        Установщик не перезаписывает политику загрузки сам — сначала нужен настроенный root-доступ
        с поддержкой <code>boot-hooks.d</code>.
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
        <h1 className="install-title">Установка на машину</h1>

        <div className="card prereq-strip">
          <p className="prereq-main">
            1. Откройте сайт в Chrome или Edge · 2. Подключите машину по USB · 3. Нажмите кнопку ниже
          </p>
          <p className="prereq-sub">
            Для установки на машине уже должен быть root-доступ.
          </p>
        </div>

        {!envCheck.supported && (
          <div className="env-warning-banner" role="alert">
            <strong>
              {envCheck.isSecureContext
                ? "Этот браузер не поддерживает подключение по USB"
                : "Для подключения по USB нужен защищённый адрес (HTTPS)"}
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
