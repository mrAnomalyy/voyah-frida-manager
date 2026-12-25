import dev.anomalyy.fridamgrd.JsonUtil;
import dev.anomalyy.fridamgrd.Validators;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Standalone JVM unit tests for fridamgrd core logic (no JUnit dependency).
 */
public final class FridaMgrDaemonTests {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testHookIdValidation();
        testPackageValidation();
        testPathTraversalAndUrls();
        testCommandWhitelist();
        testConfigValidation();
        testJsPreambleEscaping();
        testLogFiltering();
        testSemverCompare();

        System.out.println("========================================");
        System.out.println("Results: " + passed + " passed, " + failed + " failed");
        System.out.println("========================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name);
        }
    }

    private static void expectThrows(String name, Runnable r) {
        try {
            r.run();
            failed++;
            System.err.println("[FAIL] " + name + " (expected exception)");
        } catch (IllegalArgumentException expected) {
            passed++;
            System.out.println("[PASS] " + name);
        }
    }

    private static void testHookIdValidation() {
        check("valid hook id unlock_booking", Validators.isValidHookId("unlock_booking"));
        check("valid hook id with dash/digits", Validators.isValidHookId("car-hook-01"));
        check("reject empty hook id", !Validators.isValidHookId(""));
        check("reject uppercase hook id", !Validators.isValidHookId("UnlockBooking"));
        check("reject traversal hook id", !Validators.isValidHookId("../evil"));
        check("reject slash hook id", !Validators.isValidHookId("a/b"));
        check("reject space hook id", !Validators.isValidHookId("a b"));
        String tooLong = new String(new char[65]).replace('\0', 'a');
        check("reject >64 char hook id", !Validators.isValidHookId(tooLong));
    }

    private static void testPackageValidation() {
        check("valid package com.voyah.car", Validators.isValidPackageName("com.voyah.car"));
        check("valid package with underscore", Validators.isValidPackageName("com.apple.android.music_1"));
        check("reject too short package", !Validators.isValidPackageName("ab"));
        check("reject double dot package", !Validators.isValidPackageName("com..voyah"));
        check("reject shell injection package", !Validators.isValidPackageName("com.voyah.car;id"));
    }

    private static void testPathTraversalAndUrls() {
        check("safe rel url hooks/unlock_booking.js", Validators.isSafeRelativeUrl("hooks/unlock_booking.js"));
        check("safe rel url core/fridamgrd.jar", Validators.isSafeRelativeUrl("core/fridamgrd.jar"));
        check("reject absolute url", !Validators.isSafeRelativeUrl("https://evil.example/x.js"));
        check("reject leading slash url", !Validators.isSafeRelativeUrl("/etc/passwd"));
        check("reject traversal url", !Validators.isSafeRelativeUrl("hooks/../core/x.sh"));
        check("reject backslash url", !Validators.isSafeRelativeUrl("hooks\\x.js"));

        check("allowed core dest fridamgrd.jar", Validators.isAllowedCoreDest("/data/local/voyahmods/fridamgrd.jar"));
        check("allowed core dest boot hook", Validators.isAllowedCoreDest("/data/local/tmp/boot-hooks.d/60-voyahmods.sh"));
        check("reject core dest traversal", !Validators.isAllowedCoreDest("/data/local/voyahmods/../tmp/evil.sh"));
        check("reject core dest /system", !Validators.isAllowedCoreDest("/system/bin/sh"));
    }

    private static void testCommandWhitelist() {
        String[] allowed = {
                "PING", "STATUS", "ENABLE_HOOK", "DISABLE_HOOK", "RELOAD_HOOK",
                "RESET_TRIP", "SET_CONFIG", "GET_LOG", "CLEAR_LOG", "SET_KILLSWITCH",
                "REMOVE_HOOK", "AM_START", "AM_STOP", "AM_STATUS",
                "OTA_CHECK", "OTA_INSTALL_HOOK", "OTA_UPDATE_CORE", "OTA_UPDATE_APK"
        };
        for (String cmd : allowed) {
            check("allow cmd " + cmd, Validators.isValidCommand(cmd));
        }
        check("reject SHELL cmd", !Validators.isValidCommand("SHELL"));
        check("reject EXEC cmd", !Validators.isValidCommand("EXEC"));
        check("reject null cmd", !Validators.isValidCommand(null));
    }

    private static void testConfigValidation() {
        String metaJson = "{"
                + "\"schemaVersion\":1,"
                + "\"logging\":{\"supported\":true,\"defaultLevel\":\"info\"},"
                + "\"params\":["
                + "{\"key\":\"autoRearm\",\"type\":\"boolean\",\"default\":true},"
                + "{\"key\":\"delaySec\",\"type\":\"int\",\"min\":10,\"max\":60,\"step\":5,\"default\":20},"
                + "{\"key\":\"mode\",\"type\":\"enum\",\"options\":[\"fast\",\"safe\"],\"default\":\"safe\"},"
                + "{\"key\":\"label\",\"type\":\"string\",\"maxLength\":8,\"default\":\"ok\"}"
                + "]}";
        Map<String, Object> meta = JsonUtil.parseObject(metaJson);

        Map<String, Object> validCfg = JsonUtil.parseObject(
                "{\"logLevel\":\"debug\",\"params\":{\"autoRearm\":false,\"delaySec\":25,\"mode\":\"fast\",\"label\":\"hi\"}}");
        Map<String, Object> out = Validators.validateConfig(validCfg, meta);
        check("valid config logLevel=debug", "debug".equals(out.get("logLevel")));
        Map<String, Object> outParams = JsonUtil.optObject(out, "params");
        check("valid config autoRearm=false", Boolean.FALSE.equals(outParams.get("autoRearm")));
        check("valid config delaySec=25", Long.valueOf(25L).equals(outParams.get("delaySec")));
        check("valid config mode=fast", "fast".equals(outParams.get("mode")));
        check("valid config label=hi", "hi".equals(outParams.get("label")));

        // Defaults filled automatically
        Map<String, Object> emptyCfg = JsonUtil.parseObject("{\"params\":{}}");
        Map<String, Object> outDef = Validators.validateConfig(emptyCfg, meta);
        check("default logLevel=info", "info".equals(outDef.get("logLevel")));
        check("default autoRearm=true", Boolean.TRUE.equals(JsonUtil.optObject(outDef, "params").get("autoRearm")));

        expectThrows("reject invalid logLevel", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"logLevel\":\"verbose\"}"), meta));
        expectThrows("reject unknown param", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"evil\":1}}"), meta));
        expectThrows("reject int below min", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"delaySec\":5}}"), meta));
        expectThrows("reject int wrong step", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"delaySec\":22}}"), meta));
        expectThrows("reject invalid enum", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"mode\":\"turbo\"}}"), meta));
        expectThrows("reject string too long", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"label\":\"123456789\"}}"), meta));
        expectThrows("reject boolean type mismatch", () ->
                Validators.validateConfig(JsonUtil.parseObject("{\"params\":{\"autoRearm\":\"true\"}}"), meta));
    }

    private static void testJsPreambleEscaping() {
        String evil = "a\"; process.exit(1); //\n</script>\u2028\u2029";
        Map<String, Object> cfg = JsonUtil.obj("logLevel", "info", "params", JsonUtil.obj("note", evil));
        String js = Validators.buildJsPreamble(JsonUtil.obj("id", "unlock_booking"), cfg);
        check("preamble defines __VOYAH_META__", js.contains("globalThis.__VOYAH_META__ = "));
        check("preamble defines __VOYAH_CONFIG__", js.contains("globalThis.__VOYAH_CONFIG__ = "));
        check("preamble defines __VOYAH_LOG", js.contains("globalThis.__VOYAH_LOG = function"));
        check("preamble escapes quote", js.contains("\\\"; process.exit(1);"));
        check("preamble escapes newline", js.contains("\\n"));
        check("preamble escapes angle brackets", !js.contains("</script>") && js.contains("\\u003c/script\\u003e"));
        check("preamble escapes U+2028/U+2029", js.contains("\\u2028") && js.contains("\\u2029"));
    }

    private static void testLogFiltering() {
        List<String> lines = Arrays.asList(
                "1700000001|DEBUG|hook|debug msg",
                "1700000002|INFO|hook|info msg",
                "1700000003|ERROR|hook|error msg",
                "1700000004|INFO|hook|second info"
        );
        List<String> all = Validators.filterLogLines(lines, 10, "all");
        check("log filter all returns 4", all.size() == 4);
        List<String> err = Validators.filterLogLines(lines, 10, "error");
        check("log filter error returns 1", err.size() == 1 && err.get(0).contains("error msg"));
        List<String> info = Validators.filterLogLines(lines, 10, "info");
        check("log filter info returns 3", info.size() == 3);
        List<String> tail = Validators.filterLogLines(lines, 2, "all");
        check("log filter tail=2", tail.size() == 2 && tail.get(0).contains("error msg"));
    }

    private static void testSemverCompare() {
        check("semver equal", Validators.compareSemver("1.2.0", "1.2.0") == 0);
        check("semver less", Validators.compareSemver("1.2.0", "1.10.0") < 0);
        check("semver greater", Validators.compareSemver("2.0.0", "1.9.9") > 0);
    }
}
