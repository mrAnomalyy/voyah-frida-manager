import { describe, expect, test } from "bun:test";
import {
  formatBytes,
  getManifestUrl,
  isRelativeSafeUrl,
  resolveAssetUrl,
  sha256Hex,
  validateManifest,
} from "./manifest.ts";

describe("manifest helpers", () => {
  const validRaw = {
    schemaVersion: 1,
    channel: "stable",
    generatedAt: "2026-12-26T00:00:00Z",
    apk: {
      package: "dev.anomalyy.fridahookmanager",
      versionCode: 1,
      versionName: "1.0.0",
      url: "apk/FridaHookManager.apk",
      sha256: "a".repeat(64),
      size: 204800,
    },
    core: {
      version: "1.0.0",
      files: {
        "frida-inject-15": {
          url: "core/frida-inject-15",
          sha256: "b".repeat(64),
          size: 47295696,
          dest: "/data/local/voyahmods/frida-inject-15",
          mode: "0755",
        },
        "60-voyahmods.sh": {
          url: "core/60-voyahmods.sh",
          sha256: "c".repeat(64),
          size: 223,
          dest: "/data/local/tmp/boot-hooks.d/60-voyahmods.sh",
          mode: "0755",
        },
      },
    },
    hooks: [
      {
        id: "unlock_booking",
        name: "Бронирование зарядки",
        version: "1.2.0",
        target: "com.voyah.car",
        url: "hooks/unlock_booking.js",
        sha256: "d".repeat(64),
        size: 27118,
        metaUrl: "hooks/unlock_booking.meta.json",
        metaSha256: "e".repeat(64),
      },
    ],
  };

  test("validateManifest accepts valid manifest", () => {
    const m = validateManifest(validRaw);
    expect(m.apk.package).toBe("dev.anomalyy.fridahookmanager");
    expect(m.core.version).toBe("1.0.0");
    expect(m.hooks.length).toBe(1);
    expect(m.hooks[0].id).toBe("unlock_booking");
  });

  test("validateManifest rejects wrong schemaVersion", () => {
    expect(() => validateManifest({ ...validRaw, schemaVersion: 2 })).toThrow();
  });

  test("validateManifest rejects absolute or traversal URLs", () => {
    expect(isRelativeSafeUrl("apk/FridaHookManager.apk")).toBe(true);
    expect(isRelativeSafeUrl("/apk/FridaHookManager.apk")).toBe(false);
    expect(isRelativeSafeUrl("https://evil.example/a.apk")).toBe(false);
    expect(isRelativeSafeUrl("../secret.bin")).toBe(false);
    expect(() =>
      validateManifest({
        ...validRaw,
        apk: { ...validRaw.apk, url: "https://evil.example/a.apk" },
      })
    ).toThrow();
  });

  test("validateManifest rejects invalid hook id", () => {
    expect(() =>
      validateManifest({
        ...validRaw,
        hooks: [{ ...validRaw.hooks[0], id: "../bad;id" }],
      })
    ).toThrow();
  });

  test("validateManifest rejects core dest outside /data/local/", () => {
    expect(() =>
      validateManifest({
        ...validRaw,
        core: {
          version: "1.0.0",
          files: {
            evil: {
              url: "core/evil",
              sha256: "0".repeat(64),
              size: 10,
              dest: "/system/bin/evil",
              mode: "0755",
            },
          },
        },
      })
    ).toThrow();
  });

  test("resolveAssetUrl and getManifestUrl respect subpath", () => {
    expect(getManifestUrl("/frida-manager/")).toBe("/frida-manager/ota/manifest.json");
    expect(resolveAssetUrl("core/frida-inject-15", "/frida-manager/")).toBe(
      "/frida-manager/core/frida-inject-15"
    );
  });

  test("formatBytes formats B, KB, MB cleanly", () => {
    expect(formatBytes(0)).toBe("0 Б");
    expect(formatBytes(512)).toBe("512 Б");
    expect(formatBytes(2048)).toBe("2.0 КБ");
    expect(formatBytes(47295696)).toBe("45.1 МБ");
  });

  test("sha256Hex computes accurate digest", async () => {
    const digest = await sha256Hex(new TextEncoder().encode("abc"));
    expect(digest).toBe("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  });
});
