import type { MouseEvent } from "react";
import { GITHUB_RELEASES_URL } from "../lib/manifest.ts";
import { navigateTo, routeToHref, type AppRoute } from "../lib/router.ts";
import { BrandGlyph } from "./Icons.tsx";

interface HeaderProps {
  route: AppRoute;
}

export function Header({ route }: HeaderProps) {
  const go = (e: MouseEvent<HTMLAnchorElement>, target: AppRoute, hash?: string) => {
    e.preventDefault();
    navigateTo(routeToHref(target, hash));
  };

  return (
    <header className="site-header">
      <div className="container header-inner">
        <a
          href={routeToHref("/")}
          className="brand"
          onClick={(e) => go(e, "/")}
        >
          <span className="brand-mark">
            <BrandGlyph size={16} />
          </span>
          <span>Frida Hook Manager</span>
        </a>

        <nav className="header-nav" aria-label="Навигация">
          <a
            href={routeToHref("/", "hooks")}
            className={`nav-link${route === "/" ? " active" : ""}`}
            onClick={(e) => go(e, "/", "hooks")}
          >
            Хуки
          </a>
          <a
            href={GITHUB_RELEASES_URL}
            className="nav-link"
            target="_blank"
            rel="noreferrer"
          >
            Релизы
          </a>
          <a
            href={routeToHref("/install")}
            className="btn btn-primary btn-sm"
            onClick={(e) => go(e, "/install")}
          >
            Установить
          </a>
        </nav>
      </div>
    </header>
  );
}
