import { withBase } from "./router.ts";

export interface OtaApkInfo {
  package: string;
  versionCode: number;
  versionName: string;
  url: string;
  sha256: string;
  size: number;
  changelog?: string;
}

export interface OtaCoreFile {
  url: string;
  sha256: string;
  size: number;
  dest: string;
  mode: string;
}

export interface OtaCoreInfo {
  version: string;
  files: Record<string, OtaCoreFile>;
}

export interface OtaHookInfo {
  id: string;
  name: string;
  description?: string;
  version: string;
  target: string;
  url: string;
  sha256: string;
  size: number;
  metaUrl?: string;
  metaSha256?: string;
  metaSize?: number;
  compatibleFirmware?: string;
}

export interface OtaManifest {
  schemaVersion: number;
  channel: string;
  generatedAt: string;
  apk: OtaApkInfo;
  core: OtaCoreInfo;
  hooks: OtaHookInfo[];
}

export const GITHUB_REPO_URL = "https://github.com/mrAnomalyy/voyah-frida-manager";
export const GITHUB_RELEASES_URL = `${GITHUB_REPO_URL}/releases`;

export function resolveAssetUrl(
  relativeUrl: string,
  base: string = import.meta.env.BASE_URL
): string {
  return withBase(relativeUrl, base);
}

export function getManifestUrl(base: string = import.meta.env.BASE_URL): string {
  return withBase("ota/manifest.json", base);
}

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) {
    return "0 Б";
  }
  if (bytes < 1024) {
    return `${Math.round(bytes)} Б`;
  }
  const kb = bytes / 1024;
  if (kb < 1024) {
    return `${kb < 10 ? kb.toFixed(1) : Math.round(kb)} КБ`;
  }
  const mb = kb / 1024;
  return `${mb.toFixed(mb < 10 ? 2 : 1)} МБ`;
}

export function isValidSha256(value: unknown): value is string {
  return typeof value === "string" && /^[a-fA-F0-9]{64}$/.test(value);
}

export function isRelativeSafeUrl(value: unknown): value is string {
  if (typeof value !== "string" || !value.trim()) {
    return false;
  }
  if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("//")) {
    return false;
  }
  if (value.startsWith("/") || value.includes("..")) {
    return false;
  }
  return true;
}

export function validateManifest(raw: unknown): OtaManifest {
  if (!raw || typeof raw !== "object") {
    throw new Error("Некорректный формат manifest.json (ожидается объект).");
  }

  const obj = raw as Record<string, unknown>;
  if (obj.schemaVersion !== 1) {
    throw new Error(`Неподдерживаемая версия схемы manifest.json: ${String(obj.schemaVersion)}`);
  }

  const apk = obj.apk as Record<string, unknown> | undefined;
  if (
    !apk ||
    typeof apk.package !== "string" ||
    typeof apk.versionName !== "string" ||
    typeof apk.versionCode !== "number" ||
    !isRelativeSafeUrl(apk.url)
  ) {
    throw new Error("Некорректная секция apk в manifest.json.");
  }

  const core = obj.core as Record<string, unknown> | undefined;
  if (!core || typeof core.version !== "string" || !core.files || typeof core.files !== "object") {
    throw new Error("Некорректная секция core в manifest.json.");
  }

  const coreFiles: Record<string, OtaCoreFile> = {};
  for (const [name, entry] of Object.entries(core.files as Record<string, unknown>)) {
    const f = entry as Record<string, unknown>;
    if (
      !f ||
      !isRelativeSafeUrl(f.url) ||
      typeof f.dest !== "string" ||
      !f.dest.startsWith("/data/local/") ||
      typeof f.mode !== "string"
    ) {
      throw new Error(`Некорректная запись core.files["${name}"] в manifest.json.`);
    }
    coreFiles[name] = {
      url: f.url,
      sha256: typeof f.sha256 === "string" ? f.sha256.toLowerCase() : "",
      size: typeof f.size === "number" ? f.size : 0,
      dest: f.dest,
      mode: f.mode,
    };
  }

  const hooksRaw = Array.isArray(obj.hooks) ? obj.hooks : [];
  const hooks: OtaHookInfo[] = hooksRaw.map((item, idx) => {
    const h = item as Record<string, unknown>;
    if (
      !h ||
      typeof h.id !== "string" ||
      !/^[a-z0-9_-]{1,64}$/.test(h.id) ||
      typeof h.name !== "string" ||
      typeof h.version !== "string" ||
      typeof h.target !== "string" ||
      !isRelativeSafeUrl(h.url)
    ) {
      throw new Error(`Некорректная запись hooks[${idx}] в manifest.json.`);
    }
    if (h.metaUrl !== undefined && !isRelativeSafeUrl(h.metaUrl)) {
      throw new Error(`Некорректный metaUrl для hooks[${idx}] (${h.id}).`);
    }
    return {
      id: h.id,
      name: h.name,
      description: typeof h.description === "string" ? h.description : undefined,
      version: h.version,
      target: h.target,
      url: h.url,
      sha256: typeof h.sha256 === "string" ? h.sha256.toLowerCase() : "",
      size: typeof h.size === "number" ? h.size : 0,
      metaUrl: typeof h.metaUrl === "string" ? h.metaUrl : undefined,
      metaSha256: typeof h.metaSha256 === "string" ? h.metaSha256.toLowerCase() : undefined,
      metaSize: typeof h.metaSize === "number" ? h.metaSize : undefined,
      compatibleFirmware:
        typeof h.compatibleFirmware === "string" ? h.compatibleFirmware : undefined,
    };
  });

  return {
    schemaVersion: 1,
    channel: typeof obj.channel === "string" ? obj.channel : "stable",
    generatedAt: typeof obj.generatedAt === "string" ? obj.generatedAt : "",
    apk: {
      package: apk.package,
      versionCode: apk.versionCode,
      versionName: apk.versionName,
      url: apk.url,
      sha256: typeof apk.sha256 === "string" ? apk.sha256.toLowerCase() : "",
      size: typeof apk.size === "number" ? apk.size : 0,
      changelog: typeof apk.changelog === "string" ? apk.changelog : undefined,
    },
    core: {
      version: core.version,
      files: coreFiles,
    },
    hooks,
  };
}

export async function fetchManifest(signal?: AbortSignal): Promise<OtaManifest> {
  const url = getManifestUrl();
  const res = await fetch(url, {
    cache: "no-store",
    signal,
  });
  if (!res.ok) {
    throw new Error(`Не удалось загрузить манифест (${res.status} ${res.statusText}).`);
  }
  const json: unknown = await res.json();
  return validateManifest(json);
}

export async function sha256Hex(data: Uint8Array): Promise<string> {
  const copy = new Uint8Array(data.byteLength);
  copy.set(data);
  const digest = await crypto.subtle.digest("SHA-256", copy);
  const bytes = new Uint8Array(digest);
  let out = "";
  for (let i = 0; i < bytes.length; i += 1) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

export function totalCoreSize(manifest: OtaManifest, excludeNames?: Set<string>): number {
  let sum = 0;
  for (const [name, f] of Object.entries(manifest.core.files)) {
    if (excludeNames?.has(name)) continue;
    sum += f.size;
  }
  return sum;
}
