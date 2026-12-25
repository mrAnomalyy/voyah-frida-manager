package dev.anomalyy.fridamgrd;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages drop-in hooks (hooks.d), configs (config.d), runtime wrappers (run.d 0700/0600),
 * state files (voyahmods_state), and copytruncate log operations.
 */
public final class HookStore {

    public static final String BASE_DIR = "/data/local/voyahmods";
    public static final String HOOKS_DIR = BASE_DIR + "/hooks.d";
    public static final String CONFIG_DIR = BASE_DIR + "/config.d";
    public static final String RUN_DIR = BASE_DIR + "/run.d";
    public static final String STATE_DIR = "/data/local/tmp/voyahmods_state";

    public static final String KILLSWITCH_TMP = "/data/local/tmp/voyahmods.disable";
    public static final String KILLSWITCH_GLOBAL = BASE_DIR + "/disable";
    public static final String SAFE_MODE_FLAG = "/data/local/tmp/voyah_safe_mode";
    public static final String CORE_VERSION_FILE = BASE_DIR + "/core.version";

    private static final long MAX_LOG_READ_BYTES = 262144L;

    public HookStore() {
        ensureDirs();
    }

    public void ensureDirs() {
        new File(HOOKS_DIR).mkdirs();
        new File(CONFIG_DIR).mkdirs();
        File runDir = new File(RUN_DIR);
        runDir.mkdirs();
        ExecUtil.chmod(runDir, "0700");
        new File(STATE_DIR).mkdirs();
    }

    public String getCoreVersion() {
        File f = new File(CORE_VERSION_FILE);
        if (!f.isFile()) return "1.0.0";
        try {
            String v = ExecUtil.readFileUtf8(f).trim();
            return v.isEmpty() ? "1.0.0" : v;
        } catch (IOException e) {
            return "1.0.0";
        }
    }

    public boolean isKillswitchEnabled() {
        return new File(KILLSWITCH_TMP).exists() || new File(KILLSWITCH_GLOBAL).exists();
    }

    public boolean isSafeModeEnabled() {
        return new File(SAFE_MODE_FLAG).exists();
    }

    public void setKillswitch(boolean enabled) throws IOException {
        File f = new File(KILLSWITCH_TMP);
        if (enabled) {
            if (!f.exists()) {
                ExecUtil.writeFileAtomic(f, "1\n", "0644");
            }
        } else {
            if (f.exists() && !f.delete()) {
                throw new IOException("Failed to remove killswitch: " + KILLSWITCH_TMP);
            }
        }
    }

    public int getSupervisorPid() {
        int pid = ExecUtil.readPidFile(new File(STATE_DIR, "supervisor.pid"));
        if (pid > 0 && ExecUtil.isPidAlive(pid)) {
            return pid;
        }
        // Fallback for legacy supervisor.sh instances that do not write supervisor.pid
        ExecUtil.CmdResult r = ExecUtil.run(new String[]{"ps", "-A", "-o", "PID,ARGS"}, 4000L);
        if (r.exitCode == 0 && r.output != null) {
            for (String line : r.output.split("\n")) {
                String t = line.trim();
                if (!t.contains("/data/local/voyahmods/supervisor.sh")) continue;
                if (t.contains("grep") || t.contains("sh -c") || t.contains("sh -p -c")) continue;
                String[] parts = t.split("\\s+", 2);
                if (parts.length > 0) {
                    try {
                        int found = Integer.parseInt(parts[0]);
                        if (found > 0 && ExecUtil.isPidAlive(found)) {
                            return found;
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        return 0;
    }

    public boolean isBootHooksSupported() {
        return new File("/data/local/tmp/boot-hooks.d").isDirectory();
    }

    public List<Map<String, Object>> listHooks() {
        File dir = new File(HOOKS_DIR);
        File[] files = dir.listFiles();
        if (files == null) return Collections.emptyList();

        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });

        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (File f : files) {
            String name = f.getName();
            if (!f.isFile() || !name.endsWith(".js")) continue;
            String id = name.substring(0, name.length() - 3);
            if (!Validators.isValidHookId(id)) continue;
            out.add(buildHookStatus(id));
        }
        return out;
    }

    public Map<String, Object> buildHookStatus(String id) {
        File metaFile = new File(HOOKS_DIR, id + ".meta.json");
        File targetFile = new File(HOOKS_DIR, id + ".target");
        File disabledFile = new File(HOOKS_DIR, id + ".disabled");
        File configFile = new File(CONFIG_DIR, id + ".json");

        Map<String, Object> meta = readJsonFileQuietly(metaFile);
        boolean hasMeta = meta != null;
        Map<String, Object> config = readJsonFileQuietly(configFile);
        if (config == null) {
            config = defaultConfigFromMeta(meta);
        }

        String target = "com.voyah.car";
        if (targetFile.isFile()) {
            try {
                String t = ExecUtil.readFileUtf8(targetFile).trim();
                if (Validators.isValidPackageName(t)) target = t;
            } catch (IOException ignored) {}
        } else if (meta != null) {
            String mt = JsonUtil.optString(meta, "target", null);
            if (Validators.isValidPackageName(mt)) target = mt;
        }

        boolean enabled = !disabledFile.exists();
        boolean tripped = new File(STATE_DIR, id + ".tripped").exists();
        int crashes = readIntFile(new File(STATE_DIR, id + ".crashes"), 0);
        int injPid = readIntFile(new File(STATE_DIR, id + ".inj_pid"), 0);
        int targetPid = readIntFile(new File(STATE_DIR, id + ".injected_pid"), 0);
        boolean injAlive = injPid > 0 && ExecUtil.isPidAlive(injPid);
        boolean targetAlive = targetPid > 0 && ExecUtil.isPidAlive(targetPid);

        String state;
        if (!enabled) {
            state = "disabled";
        } else if (tripped) {
            state = "tripped";
        } else if (injAlive && targetAlive) {
            state = "active";
        } else if (!hasMeta) {
            state = "legacy";
        } else {
            state = "waiting_target";
        }

        Map<String, Object> status = new LinkedHashMap<String, Object>();
        status.put("id", id);
        status.put("name", meta != null ? JsonUtil.optString(meta, "name", id) : id);
        status.put("description", meta != null ? JsonUtil.optString(meta, "description", "") : "");
        status.put("version", meta != null ? JsonUtil.optString(meta, "version", "0.0.0") : "0.0.0");
        status.put("target", target);
        status.put("hasMeta", hasMeta);
        status.put("enabled", enabled);
        status.put("state", state);
        status.put("targetPid", targetAlive ? targetPid : 0);
        status.put("injectorPid", injAlive ? injPid : 0);
        status.put("crashes", crashes);
        status.put("tripped", tripped);
        status.put("meta", meta != null ? meta : new LinkedHashMap<String, Object>());
        status.put("config", config);
        return status;
    }

    public void enableHook(String id) throws IOException {
        requireExistingHook(id);
        new File(HOOKS_DIR, id + ".disabled").delete();
        new File(STATE_DIR, id + ".tripped").delete();
        new File(STATE_DIR, id + ".crashes").delete();
        generateRuntimeScript(id);
    }

    public void disableHook(String id) throws IOException {
        requireExistingHook(id);
        ExecUtil.writeFileAtomic(new File(HOOKS_DIR, id + ".disabled"), "1\n", "0644");
    }

    public void reloadHook(String id) throws IOException {
        requireExistingHook(id);
        generateRuntimeScript(id);
        ExecUtil.writeFileAtomic(new File(STATE_DIR, id + ".reload"), "1\n", "0644");
    }

    public void resetTrip(String id) throws IOException {
        requireExistingHook(id);
        new File(STATE_DIR, id + ".tripped").delete();
        new File(STATE_DIR, id + ".crashes").delete();
    }

    public Map<String, Object> setConfig(String id, Map<String, Object> rawConfig) throws IOException {
        requireExistingHook(id);
        Map<String, Object> meta = readJsonFileQuietly(new File(HOOKS_DIR, id + ".meta.json"));
        Map<String, Object> sanitized = Validators.validateConfig(rawConfig, meta);
        ExecUtil.writeFileAtomic(new File(CONFIG_DIR, id + ".json"), JsonUtil.stringify(sanitized) + "\n", "0644");
        generateRuntimeScript(id);
        ExecUtil.writeFileAtomic(new File(STATE_DIR, id + ".reload"), "1\n", "0644");
        return sanitized;
    }

    public void removeHook(String id) {
        new File(HOOKS_DIR, id + ".js").delete();
        new File(HOOKS_DIR, id + ".target").delete();
        new File(HOOKS_DIR, id + ".meta.json").delete();
        new File(HOOKS_DIR, id + ".disabled").delete();
        new File(RUN_DIR, id + ".js").delete();
        new File(STATE_DIR, id + ".tripped").delete();
        new File(STATE_DIR, id + ".crashes").delete();
        new File(STATE_DIR, id + ".reload").delete();
        new File(STATE_DIR, id + ".inj_time").delete();
    }

    /**
     * Generates /data/local/voyahmods/run.d/<id>.js (0600 inside 0700 dir)
     * containing the safe JS preamble + hook body.
     */
    public File generateRuntimeScript(String id) throws IOException {
        ensureDirs();
        File src = new File(HOOKS_DIR, id + ".js");
        if (!src.isFile()) {
            throw new IOException("Hook script not found: " + id);
        }
        Map<String, Object> meta = readJsonFileQuietly(new File(HOOKS_DIR, id + ".meta.json"));
        Map<String, Object> config = readJsonFileQuietly(new File(CONFIG_DIR, id + ".json"));
        if (config == null) {
            config = defaultConfigFromMeta(meta);
        }
        String preamble = Validators.buildJsPreamble(meta, config);
        String body = ExecUtil.readFileUtf8(src);
        File out = new File(RUN_DIR, id + ".js");
        ExecUtil.writeFileAtomic(out, preamble + "\n" + body, "0600");
        return out;
    }

    public Map<String, Object> getLog(String name, int maxLines, String levelFilter) throws IOException {
        File logFile = new File(STATE_DIR, name + ".log");
        if (!logFile.isFile()) {
            Map<String, Object> empty = new LinkedHashMap<String, Object>();
            empty.put("ok", true);
            empty.put("name", name);
            empty.put("lines", Collections.emptyList());
            empty.put("sizeBytes", 0L);
            return empty;
        }
        long size = logFile.length();
        long startOffset = Math.max(0L, size - MAX_LOG_READ_BYTES);
        byte[] buf = new byte[(int) (size - startOffset)];
        RandomAccessFile raf = new RandomAccessFile(logFile, "r");
        try {
            raf.seek(startOffset);
            raf.readFully(buf);
        } finally {
            raf.close();
        }
        String text = new String(buf, StandardCharsets.UTF_8);
        String[] arr = text.split("\r?\n");
        List<String> allLines = new ArrayList<String>(arr.length);
        for (int i = (startOffset > 0 && arr.length > 1 ? 1 : 0); i < arr.length; i++) {
            if (!arr[i].isEmpty()) {
                allLines.add(arr[i]);
            }
        }
        int bounded = Math.max(1, Math.min(maxLines, 1000));
        List<String> filtered = Validators.filterLogLines(allLines, bounded, levelFilter);

        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("ok", true);
        resp.put("name", name);
        resp.put("lines", filtered);
        resp.put("sizeBytes", size);
        return resp;
    }

    public void clearLog(String name) throws IOException {
        File logFile = new File(STATE_DIR, name + ".log");
        ExecUtil.copyTruncateFile(logFile);
    }

    public File getHooksDir() {
        return new File(HOOKS_DIR);
    }

    public Map<String, Object> readHookMeta(String id) {
        return readJsonFileQuietly(new File(HOOKS_DIR, id + ".meta.json"));
    }

    private void requireExistingHook(String id) throws IOException {
        if (!new File(HOOKS_DIR, id + ".js").isFile()) {
            throw new IOException("Hook not found: " + id);
        }
    }

    private static Map<String, Object> defaultConfigFromMeta(Map<String, Object> meta) {
        String level = "info";
        Map<String, Object> params = new LinkedHashMap<String, Object>();
        if (meta != null) {
            Map<String, Object> logging = JsonUtil.optObject(meta, "logging");
            String dl = JsonUtil.optString(logging, "defaultLevel", "info");
            if (Validators.VALID_LOG_LEVELS.contains(dl)) level = dl;
            List<Object> defs = JsonUtil.optArray(meta, "params");
            if (defs != null) {
                for (Object d : defs) {
                    if (!(d instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> dm = (Map<String, Object>) d;
                    String k = JsonUtil.optString(dm, "key", null);
                    if (k != null && dm.containsKey("default")) {
                        params.put(k, dm.get("default"));
                    }
                }
            }
        }
        Map<String, Object> cfg = new LinkedHashMap<String, Object>();
        cfg.put("schemaVersion", 1L);
        cfg.put("logLevel", level);
        cfg.put("params", params);
        return cfg;
    }

    private static Map<String, Object> readJsonFileQuietly(File f) {
        if (!f.isFile()) return null;
        try {
            return JsonUtil.parseObject(ExecUtil.readFileUtf8(f));
        } catch (Exception e) {
            return null;
        }
    }

    private static int readIntFile(File f, int def) {
        if (!f.isFile()) return def;
        try {
            String s = ExecUtil.readFileUtf8(f).trim();
            return s.isEmpty() ? def : Integer.parseInt(s);
        } catch (Exception e) {
            return def;
        }
    }
}
