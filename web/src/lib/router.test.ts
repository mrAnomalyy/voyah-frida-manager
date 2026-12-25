import { describe, expect, test } from "bun:test";
import { normalizeBase, normalizeRoute, routeToHref, withBase } from "./router.ts";

describe("router (subpath /frida-manager/)", () => {
  const base = "/frida-manager/";

  test("normalizeBase ensures leading and trailing slashes", () => {
    expect(normalizeBase("/frida-manager/")).toBe("/frida-manager/");
    expect(normalizeBase("/frida-manager")).toBe("/frida-manager/");
    expect(normalizeBase("frida-manager")).toBe("/frida-manager/");
    expect(normalizeBase("/")).toBe("/");
    expect(normalizeBase("")).toBe("/");
  });

  test("withBase prefixes relative and rooted paths cleanly", () => {
    expect(withBase("install", base)).toBe("/frida-manager/install");
    expect(withBase("/install", base)).toBe("/frida-manager/install");
    expect(withBase("ota/manifest.json", base)).toBe("/frida-manager/ota/manifest.json");
    expect(withBase("/apk/FridaHookManager.apk", base)).toBe(
      "/frida-manager/apk/FridaHookManager.apk"
    );
    expect(withBase("/", base)).toBe("/frida-manager/");
    expect(withBase("/#about", base)).toBe("/frida-manager/#about");
  });

  test("normalizeRoute parses routes under subpath and root", () => {
    expect(normalizeRoute("/frida-manager/", base)).toBe("/");
    expect(normalizeRoute("/frida-manager", base)).toBe("/");
    expect(normalizeRoute("/frida-manager/install", base)).toBe("/install");
    expect(normalizeRoute("/frida-manager/install/", base)).toBe("/install");
    expect(normalizeRoute("/frida-manager/unknown", base)).toBe("/");
    expect(normalizeRoute("/install", "/")).toBe("/install");
    expect(normalizeRoute("/", "/")).toBe("/");
  });

  test("routeToHref generates canonical hrefs with optional hash", () => {
    expect(routeToHref("/", undefined, base)).toBe("/frida-manager/");
    expect(routeToHref("/", "hooks", base)).toBe("/frida-manager/#hooks");
    expect(routeToHref("/", "#about", base)).toBe("/frida-manager/#about");
    expect(routeToHref("/install", undefined, base)).toBe("/frida-manager/install");
  });
});
