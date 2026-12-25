package dev.anomalyy.fridamgrd;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java validators for IPC commands, hook IDs, package names, OTA paths,
 * config validation against meta.json, JS preamble building, and log filtering.
 */
public final class Validators {

    private static final Pattern HOOK_ID_PATTERN = Pattern.compile("^[a-z0-9_-]{1,64}$");
    private static final Pattern PACKAGE_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9._]{3,128}$");
    private static final Pattern SAFE_REL_URL_PATTERN = Pattern.compile("^[a-zA-Z0-9._/-]+$");
    private static final Pattern HEX_SHA256_PATTERN = Pattern.compile("^[a-fA-F0-9]{64}$");

    public static final Set<String> COMMAND_WHITELIST = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "PING",
                    "STATUS",
                    "ENABLE_HOOK",
                    "DISABLE_HOOK",
                    "RELOAD_HOOK",
                    "RESET_TRIP",
                    "SET_CONFIG",
                    "GET_LOG",
                    "CLEAR_LOG",
                    "SET_KILLSWITCH",
                    "REMOVE_HOOK",
                    "AM_START",
                    "AM_STOP",
                    "AM_STATUS",
                    "OTA_CHECK",
                    "OTA_INSTALL_HOOK",
                    "OTA_UPDATE_CORE",
                    "OTA_UPDATE_APK"
            ))
    );

    public static final Set<String> VALID_LOG_LEVELS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList("off", "error", "info", "debug"))
    );

    private Validators() {}

    public static boolean isValidCommand(String cmd) {
        return cmd != null && COMMAND_WHITELIST.contains(cmd);
    }

    public static boolean isValidHookId(String id) {
        return id != null && HOOK_ID_PATTERN.matcher(id).matches();
    }

    public static boolean isValidPackageName(String pkg) {
        if (pkg == null || !PACKAGE_NAME_PATTERN.matcher(pkg).matches()) {
            return false;
        }
        return !pkg.contains("..");
    }

    public static boolean isValidLogName(String name) {
        if (name == null) return false;
        if ("supervisor".equals(name) || "fridamgrd".equals(name)) {
            return true;
        }
        return isValidHookId(name);
    }

    public static boolean isValidSha256(String sha) {
        return sha != null && HEX_SHA256_PATTERN.matcher(sha).matches();
    }

    public static boolean isSafeRelativeUrl(String url) {
        if (url == null || url.isEmpty() || url.length() > 256) return false;
        if (url.startsWith("/") || url.contains("..") || url.contains("://") || url.contains("\\")) {
            return false;
        }
        return SAFE_REL_URL_PATTERN.matcher(url).matches();
    }

    public static boolean isAllowedCoreDest(String dest) {
        if (dest == null || dest.contains("..")) return false;
        if ("/data/local/tmp/boot-hooks.d/60-voyahmods.sh".equals(dest)) {
            return true;
        }
        if (dest.startsWith("/data/local/voyahmods/")) {
            String rel = dest.substring("/data/local/voyahmods/".length());
            return !rel.isEmpty() && !rel.contains("/") && HOOK_ID_PATTERN.matcher(rel.replace('.', '_').toLowerCase(Locale.US)).matches();
        }
        return false;
    }

    /**
     * Validates a user config object against a hook's meta.json schema.
     * Returns a sanitized config map (schemaVersion, logLevel, params).
     * Throws IllegalArgumentException with a descriptive message on invalid input.
     */
    public static Map<String, Object> validateConfig(Map<String, Object> config, Map<String, Object> meta) {
        if (config == null) {
            throw new IllegalArgumentException("config must be a JSON object");
        }

        String defaultLevel = "info";
        if (meta != null) {
            Map<String, Object> logging = JsonUtil.optObject(meta, "logging");
            String metaDefault = JsonUtil.optString(logging, "defaultLevel", null);
            if (metaDefault != null && VALID_LOG_LEVELS.contains(metaDefault)) {
                defaultLevel = metaDefault;
            }
        }

        String logLevel = JsonUtil.optString(config, "logLevel", defaultLevel);
        if (!VALID_LOG_LEVELS.contains(logLevel)) {
            throw new IllegalArgumentException("Invalid logLevel: " + logLevel);
        }

        Map<String, Object> rawParams = JsonUtil.optObject(config, "params");
        if (rawParams == null) {
            rawParams = Collections.emptyMap();
        }

        Map<String, Object> sanitizedParams = new LinkedHashMap<String, Object>();
        List<Object> paramDefs = meta != null ? JsonUtil.optArray(meta, "params") : null;
        Map<String, Map<String, Object>> defByKey = new LinkedHashMap<String, Map<String, Object>>();

        if (paramDefs != null) {
            for (Object item : paramDefs) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> def = (Map<String, Object>) item;
                String key = JsonUtil.optString(def, "key", null);
                if (key != null && !key.isEmpty()) {
                    defByKey.put(key, def);
                }
            }
        }

        for (String key : rawParams.keySet()) {
            if (!defByKey.containsKey(key)) {
                throw new IllegalArgumentException("Unknown config parameter: " + key);
            }
        }

        for (Map.Entry<String, Map<String, Object>> entry : defByKey.entrySet()) {
            String key = entry.getKey();
            Map<String, Object> def = entry.getValue();
            String type = JsonUtil.optString(def, "type", "");
            Object val = rawParams.containsKey(key) ? rawParams.get(key) : def.get("default");

            if ("boolean".equals(type)) {
                if (!(val instanceof Boolean)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' must be boolean");
                }
                sanitizedParams.put(key, val);
            } else if ("int".equals(type)) {
                long num;
                if (val instanceof Long) {
                    num = (Long) val;
                } else if (val instanceof Integer) {
                    num = ((Integer) val).longValue();
                } else {
                    throw new IllegalArgumentException("Parameter '" + key + "' must be integer");
                }
                if (def.containsKey("min") && num < JsonUtil.optLong(def, "min", Long.MIN_VALUE)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' below min");
                }
                if (def.containsKey("max") && num > JsonUtil.optLong(def, "max", Long.MAX_VALUE)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' above max");
                }
                long step = JsonUtil.optLong(def, "step", 0L);
                if (step > 0L) {
                    long base = def.containsKey("min") ? JsonUtil.optLong(def, "min", 0L) : 0L;
                    if (((num - base) % step) != 0L) {
                        throw new IllegalArgumentException("Parameter '" + key + "' does not match step " + step);
                    }
                }
                sanitizedParams.put(key, num);
            } else if ("enum".equals(type)) {
                if (!(val instanceof String)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' must be string enum");
                }
                List<Object> options = JsonUtil.optArray(def, "options");
                if (options == null || !containsStringOption(options, (String) val)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' has invalid enum value: " + val);
                }
                sanitizedParams.put(key, val);
            } else if ("string".equals(type)) {
                if (!(val instanceof String)) {
                    throw new IllegalArgumentException("Parameter '" + key + "' must be string");
                }
                String str = (String) val;
                long maxLen = JsonUtil.optLong(def, "maxLength", 512L);
                if (str.length() > maxLen) {
                    throw new IllegalArgumentException("Parameter '" + key + "' exceeds maxLength " + maxLen);
                }
                sanitizedParams.put(key, str);
            } else {
                throw new IllegalArgumentException("Unsupported parameter type '" + type + "' for " + key);
            }
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("schemaVersion", 1L);
        out.put("logLevel", logLevel);
        out.put("params", sanitizedParams);
        return out;
    }

    private static boolean containsStringOption(List<Object> options, String value) {
        for (Object opt : options) {
            if (value.equals(opt)) return true;
        }
        return false;
    }

    /**
     * Generates the runtime JS preamble injected before hook source in run.d/<id>.js.
     */
    public static String buildJsPreamble(Map<String, Object> meta, Map<String, Object> config) {
        String metaJson = meta != null ? JsonUtil.stringifyForJs(meta) : "{}";
        String configJson = config != null ? JsonUtil.stringifyForJs(config) : "{\"logLevel\":\"info\",\"params\":{}}";

        return "globalThis.__VOYAH_META__ = " + metaJson + ";\n"
                + "globalThis.__VOYAH_CONFIG__ = " + configJson + ";\n"
                + "globalThis.__VOYAH_LOG = function (level, tag, msg) {\n"
                + "  var levels = { off: 0, error: 1, info: 2, debug: 3 };\n"
                + "  var cfg = globalThis.__VOYAH_CONFIG__;\n"
                + "  var cur = levels[(cfg && cfg.logLevel) || \"info\"];\n"
                + "  if (cur === undefined) cur = 2;\n"
                + "  var l = String(level || \"info\").toLowerCase();\n"
                + "  if (l === \"warn\" || l === \"warning\") l = \"info\";\n"
                + "  var lvl = levels[l];\n"
                + "  if (lvl === undefined) lvl = 2;\n"
                + "  if (cur === 0 || lvl > cur) return;\n"
                + "  console.log(Math.floor(Date.now() / 1000) + \"|\" + l.toUpperCase() + \"|\" + (tag || \"hook\") + \"|\" + String(msg));\n"
                + "};\n";
    }

    /**
     * Filters log lines formatted as "<epoch>|<LEVEL>|<tag>|<msg>" (or plain legacy lines).
     * level: "all" | "error" | "info" | "debug"
     */
    public static List<String> filterLogLines(List<String> lines, int maxLines, String levelFilter) {
        if (lines == null || lines.isEmpty() || maxLines <= 0) {
            return Collections.emptyList();
        }
        String normFilter = levelFilter == null ? "all" : levelFilter.toLowerCase(Locale.US);
        List<String> matched = new ArrayList<String>();
        for (String line : lines) {
            if (matchesLogLevel(line, normFilter)) {
                matched.add(line);
            }
        }
        if (matched.size() <= maxLines) {
            return matched;
        }
        return new ArrayList<String>(matched.subList(matched.size() - maxLines, matched.size()));
    }

    private static boolean matchesLogLevel(String line, String filter) {
        if ("all".equals(filter) || "debug".equals(filter)) {
            return true;
        }
        String[] parts = line.split("\\|", 4);
        if (parts.length >= 4) {
            String lvl = parts[1].trim().toUpperCase(Locale.US);
            if ("error".equals(filter)) {
                return "ERROR".equals(lvl) || "FATAL".equals(lvl);
            }
            if ("info".equals(filter)) {
                return "ERROR".equals(lvl) || "FATAL".equals(lvl) || "WARN".equals(lvl)
                        || "WARNING".equals(lvl) || "INFO".equals(lvl);
            }
            return true;
        }
        // Plain legacy lines (no pipe-delimited level)
        if ("error".equals(filter)) {
            String lower = line.toLowerCase(Locale.US);
            return lower.contains("error") || lower.contains("exception")
                    || lower.contains("critical") || lower.contains("[-]");
        }
        return true;
    }

    public static int compareSemver(String a, String b) {
        int[] pa = parseSemverParts(a);
        int[] pb = parseSemverParts(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) {
                return pa[i] < pb[i] ? -1 : 1;
            }
        }
        return 0;
    }

    private static int[] parseSemverParts(String v) {
        int[] out = new int[]{0, 0, 0};
        if (v == null || v.isEmpty()) return out;
        String clean = v.trim();
        int dash = clean.indexOf('-');
        if (dash >= 0) clean = clean.substring(0, dash);
        String[] segs = clean.split("\\.");
        for (int i = 0; i < Math.min(3, segs.length); i++) {
            try {
                out[i] = Integer.parseInt(segs[i].trim());
            } catch (NumberFormatException ignored) {}
        }
        return out;
    }
}
