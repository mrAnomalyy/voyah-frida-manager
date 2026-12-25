import type { MouseEvent } from "react";
import { GITHUB_RELEASES_URL, GITHUB_REPO_URL } from "../lib/manifest.ts";
import { navigateTo, routeToHref, type AppRoute } from "../lib/router.ts";

interface FooterProps {
  route: AppRoute;
}

export function Footer({ route }: FooterProps) {
  const go = (e: MouseEvent<HTMLAnchorElement>, target: AppRoute, hash?: string) => {
    e.preventDefault();
    navigateTo(routeToHref(target, hash));
  };

  return (
    <footer className="site-footer">
      <div className="container footer-inner">
        <span>Frida Hook Manager · VOYAH H53 (AAOS 11)</span>
        <div className="footer-links">
          {route === "/install" ? (
            <a href={routeToHref("/")} onClick={(e) => go(e, "/")}>
              Главная
            </a>
          ) : (
            <a href={routeToHref("/install")} onClick={(e) => go(e, "/install")}>
              WebUSB-установщик
            </a>
          )}
          <a href={GITHUB_REPO_URL} target="_blank" rel="noreferrer">
            GitHub
          </a>
          <a href={GITHUB_RELEASES_URL} target="_blank" rel="noreferrer">
            Releases
          </a>
        </div>
      </div>
    </footer>
  );
}
