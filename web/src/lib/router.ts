export type AppRoute = "/" | "/install";

/**
 * Normalizes a Vite BASE_URL (e.g. "/frida-manager/" or "/") to a canonical
 * prefix with both leading and trailing slashes.
 */
export function normalizeBase(base: string = import.meta.env.BASE_URL): string {
  const trimmed = base.trim();
  if (!trimmed || trimmed === "/") {
    return "/";
  }
  const withLeading = trimmed.startsWith("/") ? trimmed : `/${trimmed}`;
  return withLeading.endsWith("/") ? withLeading : `${withLeading}/`;
}

/**
 * Builds an absolute URL path under the configured Vite base.
 * Example: withBase("install", "/frida-manager/") -> "/frida-manager/install"
 * Example: withBase("ota/manifest.json", "/frida-manager/") -> "/frida-manager/ota/manifest.json"
 * Example: withBase("/", "/frida-manager/") -> "/frida-manager/"
 */
export function withBase(path: string, base: string = import.meta.env.BASE_URL): string {
  const normBase = normalizeBase(base);
  const hashIndex = path.indexOf("#");
  const rawPath = hashIndex >= 0 ? path.slice(0, hashIndex) : path;
  const hash = hashIndex >= 0 ? path.slice(hashIndex) : "";

  const cleanPath = rawPath.replace(/^\/+/, "");
  if (!cleanPath) {
    return `${normBase}${hash}`;
  }
  return `${normBase}${cleanPath}${hash}`;
}

/**
 * Strips the configured Vite base prefix from window.location.pathname and maps
 * it to a known AppRoute.
 */
export function normalizeRoute(
  pathname: string,
  base: string = import.meta.env.BASE_URL
): AppRoute {
  const normBase = normalizeBase(base);
  const baseNoTrailing = normBase === "/" ? "" : normBase.slice(0, -1);

  let rel = pathname;
  if (baseNoTrailing && pathname.startsWith(baseNoTrailing)) {
    const rest = pathname.slice(baseNoTrailing.length);
    if (rest === "" || rest.startsWith("/")) {
      rel = rest || "/";
    }
  }

  const clean = rel.replace(/\/+$/, "") || "/";
  return clean === "/install" ? "/install" : "/";
}

export function routeToHref(
  route: AppRoute,
  hash?: string,
  base: string = import.meta.env.BASE_URL
): string {
  const suffix = hash ? (hash.startsWith("#") ? hash : `#${hash}`) : "";
  if (route === "/") {
    return withBase(`/${suffix}`, base);
  }
  return withBase(`install${suffix}`, base);
}

export function navigateTo(target: string): void {
  const base = normalizeBase(import.meta.env.BASE_URL);
  const resolved = target.startsWith("http://") || target.startsWith("https://")
    ? target
    : target.startsWith(base)
      ? target
      : withBase(target, base);

  const url = new URL(resolved, window.location.origin);
  const nextRoute = normalizeRoute(url.pathname, base);
  const nextFull = `${routeToHref(nextRoute, undefined, base)}${url.hash}`;
  const currentRoute = normalizeRoute(window.location.pathname, base);
  const currentFull = `${routeToHref(currentRoute, undefined, base)}${window.location.hash}`;

  if (nextFull !== currentFull) {
    window.history.pushState({}, "", nextFull);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }

  if (url.hash) {
    const id = url.hash.slice(1);
    requestAnimationFrame(() => {
      const el = document.getElementById(id);
      if (el) {
        el.scrollIntoView({ behavior: "smooth", block: "start" });
      }
    });
  } else {
    window.scrollTo({ top: 0, behavior: "smooth" });
  }
}
