package dev.anomalyy.fridahookmanager.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plain Java models matching docs/CONTRACTS.md (no external JSON dependencies).
 */
public final class HookModels {

    private HookModels() {}

    public static final class DaemonStatus {
        public String coreVersion = "—";
        public boolean supervisorRunning = false;
        public int supervisorPid = 0;
        public boolean killswitch = false;
        public boolean safeMode = false;
        public String selinux = "—";
        public boolean bootHooksSupported = false;
        public String daemonVersion = "—";
        public int daemonPid = 0;
        public long uptimeSec = 0L;
        public boolean capDacOverride = false;
        public boolean capKnown = false;
        public final List<HookStatus> hooks = new ArrayList<>();
        public AmSession amSession = new AmSession();

        public static DaemonStatus fromJson(JSONObject obj) {
            DaemonStatus s = new DaemonStatus();
            if (obj == null) return s;
            s.coreVersion = obj.optString("coreVersion", "—");
            s.supervisorRunning = obj.optBoolean("supervisorRunning", false);
            s.supervisorPid = obj.optInt("supervisorPid", 0);
            s.killswitch = obj.optBoolean("killswitch", false);
            s.safeMode = obj.optBoolean("safeMode", false);
            s.selinux = obj.optString("selinux", "—");
            s.bootHooksSupported = obj.optBoolean("bootHooksSupported", false);
            if (obj.has("capDacOverride")) {
                s.capDacOverride = obj.optBoolean("capDacOverride", false);
                s.capKnown = true;
            }
            JSONArray hooksArr = obj.optJSONArray("hooks");
            if (hooksArr != null) {
                for (int i = 0; i < hooksArr.length(); i++) {
                    JSONObject h = hooksArr.optJSONObject(i);
                    if (h != null) {
                        s.hooks.add(HookStatus.fromJson(h));
                    }
                }
            }
            JSONObject am = obj.optJSONObject("amSession");
            if (am != null) {
                s.amSession = AmSession.fromJson(am);
            }
            return s;
        }
    }

    public static final class HookStatus {
        public String id = "";
        public String name = "";
        public String description = "";
        public String version = "";
        public String target = "";
        public boolean hasMeta = false;
        public boolean enabled = false;
        public String state = "disabled"; // active|disabled|waiting_target|tripped|legacy|error
        public int targetPid = 0;
        public int injectorPid = 0;
        public int crashes = 0;
        public boolean tripped = false;
        public String compatibleFirmware = "";
        public boolean rebootRequired = false;
        public boolean logSupported = true;
        public String defaultLogLevel = "info";
        public final List<HookParam> params = new ArrayList<>();
        public HookConfig config = new HookConfig();
        public JSONObject rawMeta;
        public JSONObject rawConfig;

        public String displayName() {
            return (name != null && !name.isEmpty()) ? name : id;
        }

        public static HookStatus fromJson(JSONObject obj) {
            HookStatus h = new HookStatus();
            if (obj == null) return h;
            h.id = obj.optString("id", "");
            h.name = obj.optString("name", h.id);
            h.description = obj.optString("description", "");
            h.version = obj.optString("version", "");
            h.target = obj.optString("target", "");
            h.hasMeta = obj.optBoolean("hasMeta", false);
            h.enabled = obj.optBoolean("enabled", false);
            h.state = obj.optString("state", "disabled");
            h.targetPid = obj.optInt("targetPid", 0);
            h.injectorPid = obj.optInt("injectorPid", 0);
            h.crashes = obj.optInt("crashes", 0);
            h.tripped = obj.optBoolean("tripped", false);
            h.rawMeta = obj.optJSONObject("meta");
            h.rawConfig = obj.optJSONObject("config");

            if (h.rawMeta != null) {
                h.compatibleFirmware = h.rawMeta.optString("compatibleFirmware", "");
                h.rebootRequired = h.rawMeta.optBoolean("rebootRequired", false);
                if (h.name.isEmpty()) h.name = h.rawMeta.optString("name", h.id);
                if (h.description.isEmpty()) h.description = h.rawMeta.optString("description", "");
                if (h.version.isEmpty()) h.version = h.rawMeta.optString("version", "");
                if (h.target.isEmpty()) h.target = h.rawMeta.optString("target", "");

                JSONObject logging = h.rawMeta.optJSONObject("logging");
                if (logging != null) {
                    h.logSupported = logging.optBoolean("supported", true);
                    h.defaultLogLevel = logging.optString("defaultLevel", "info");
                }

                JSONArray paramsArr = h.rawMeta.optJSONArray("params");
                if (paramsArr != null) {
                    for (int i = 0; i < paramsArr.length(); i++) {
                        JSONObject p = paramsArr.optJSONObject(i);
                        if (p != null) {
                            h.params.add(HookParam.fromJson(p));
                        }
                    }
                }
            }

            if (h.rawConfig != null) {
                h.config = HookConfig.fromJson(h.rawConfig, h.defaultLogLevel);
            } else {
                h.config.logLevel = h.defaultLogLevel;
            }
            return h;
        }
    }

    public static final class HookParam {
        public String key = "";
        public String type = "string"; // boolean|int|enum|string
        public String label = "";
        public String description = "";
        public Object defaultValue = null;
        public int min = 0;
        public int max = 100;
        public int step = 1;
        public int maxLength = 256;
        public boolean restartRequired = false;
        public final List<String> options = new ArrayList<>();
        public final List<String> optionLabels = new ArrayList<>();

        public String displayLabel() {
            return (label != null && !label.isEmpty()) ? label : key;
        }

        public static HookParam fromJson(JSONObject obj) {
            HookParam p = new HookParam();
            if (obj == null) return p;
            p.key = obj.optString("key", "");
            p.type = obj.optString("type", "string").toLowerCase();
            p.label = obj.optString("label", p.key);
            p.description = obj.optString("description", "");
            p.defaultValue = obj.opt("default");
            p.min = obj.optInt("min", 0);
            p.max = obj.optInt("max", 100);
            p.step = Math.max(1, obj.optInt("step", 1));
            p.maxLength = Math.max(1, obj.optInt("maxLength", 256));
            p.restartRequired = obj.optBoolean("restartRequired", false);

            JSONArray opts = obj.optJSONArray("options");
            if (opts != null) {
                for (int i = 0; i < opts.length(); i++) {
                    Object item = opts.opt(i);
                    if (item instanceof JSONObject) {
                        JSONObject optObj = (JSONObject) item;
                        String val = optObj.optString("value", "");
                        String lbl = optObj.optString("label", val);
                        p.options.add(val);
                        p.optionLabels.add(lbl);
                    } else if (item != null) {
                        String val = String.valueOf(item);
                        p.options.add(val);
                        p.optionLabels.add(val);
                    }
                }
            }
            return p;
        }
    }

    public static final class HookConfig {
        public String logLevel = "info";
        public final Map<String, Object> params = new LinkedHashMap<>();

        public static HookConfig fromJson(JSONObject obj, String fallbackLogLevel) {
            HookConfig c = new HookConfig();
            c.logLevel = (fallbackLogLevel != null && !fallbackLogLevel.isEmpty()) ? fallbackLogLevel : "info";
            if (obj == null) return c;
            String lvl = obj.optString("logLevel", c.logLevel);
            if (!lvl.isEmpty()) {
                c.logLevel = lvl.toLowerCase();
            }
            JSONObject p = obj.optJSONObject("params");
            if (p != null) {
                Iterator<String> it = p.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    Object v = p.opt(k);
                    if (v != null && v != JSONObject.NULL) {
                        c.params.put(k, v);
                    }
                }
            }
            return c;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("logLevel", logLevel != null ? logLevel : "info");
                JSONObject p = new JSONObject();
                for (Map.Entry<String, Object> e : params.entrySet()) {
                    p.put(e.getKey(), e.getValue());
                }
                obj.put("params", p);
            } catch (Exception ignored) {
            }
            return obj;
        }
    }

    public static final class AmSession {
        public boolean active = false;
        public int pid = 0;
        public int remainingSec = 0;
        public String message = "";
        public String amVersion = "";
        public boolean capDacOverride = false;
        public boolean capKnown = false;
        public boolean cacheCleared = false;
        public String warning = "";

        public static AmSession fromJson(JSONObject obj) {
            AmSession s = new AmSession();
            if (obj == null) return s;
            s.active = obj.optBoolean("active", obj.optInt("pid", 0) > 0 && obj.optInt("remainingSec", 0) > 0);
            s.pid = obj.optInt("pid", 0);
            s.remainingSec = Math.max(0, obj.optInt("remainingSec", 0));
            s.message = obj.optString("message", "");
            s.amVersion = obj.optString("amVersion", "");
            if (obj.has("capDacOverride")) {
                s.capDacOverride = obj.optBoolean("capDacOverride", false);
                s.capKnown = true;
            }
            s.cacheCleared = obj.optBoolean("cacheCleared", false);
            s.warning = obj.optString("warning", "");
            return s;
        }
    }

    public static final class LogResult {
        public String name = "";
        public final List<String> lines = new ArrayList<>();
        public long sizeBytes = 0L;

        public static LogResult fromJson(JSONObject obj) {
            LogResult r = new LogResult();
            if (obj == null) return r;
            r.name = obj.optString("name", "");
            r.sizeBytes = obj.optLong("sizeBytes", 0L);
            JSONArray arr = obj.optJSONArray("lines");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    r.lines.add(arr.optString(i, ""));
                }
            }
            return r;
        }
    }

    public static final class OtaReport {
        public String channel = "stable";
        public String generatedAt = "";
        public boolean signatureVerified = false;
        public boolean signaturePresent = false;
        public OtaApk apk = null;
        public OtaCore core = null;
        public final List<OtaHook> hooks = new ArrayList<>();

        public static OtaReport fromJson(JSONObject obj) {
            OtaReport r = new OtaReport();
            if (obj == null) return r;
            r.channel = obj.optString("channel", "stable");
            r.generatedAt = obj.optString("generatedAt", "");
            if (obj.has("signatureVerified")) {
                r.signaturePresent = true;
                r.signatureVerified = obj.optBoolean("signatureVerified", false);
            }
            JSONObject apkObj = obj.optJSONObject("apk");
            if (apkObj != null) {
                r.apk = OtaApk.fromJson(apkObj);
            }
            JSONObject coreObj = obj.optJSONObject("core");
            if (coreObj != null) {
                r.core = OtaCore.fromJson(coreObj);
            }
            JSONArray hooksArr = obj.optJSONArray("hooks");
            if (hooksArr != null) {
                for (int i = 0; i < hooksArr.length(); i++) {
                    JSONObject h = hooksArr.optJSONObject(i);
                    if (h != null) {
                        r.hooks.add(OtaHook.fromJson(h));
                    }
                }
            }
            return r;
        }
    }

    public static final class OtaApk {
        public String packageName = "";
        public int versionCode = 0;
        public String versionName = "";
        public String localVersionName = "";
        public int localVersionCode = 0;
        public boolean updateAvailable = false;
        public long size = 0L;
        public String changelog = "";

        public static OtaApk fromJson(JSONObject obj) {
            OtaApk a = new OtaApk();
            a.packageName = obj.optString("package", "");
            a.versionCode = obj.optInt("versionCode", 0);
            a.versionName = obj.optString("versionName", "");
            a.localVersionName = obj.optString("localVersionName", "");
            a.localVersionCode = obj.optInt("localVersionCode", 0);
            a.updateAvailable = obj.optBoolean("updateAvailable", false);
            a.size = obj.optLong("size", 0L);
            a.changelog = obj.optString("changelog", "");
            return a;
        }
    }

    public static final class OtaCore {
        public String version = "";
        public String localVersion = "";
        public boolean updateAvailable = false;
        public int fileCount = 0;
        public String changelog = "";
        public final List<String> changedFiles = new ArrayList<>();

        public static OtaCore fromJson(JSONObject obj) {
            OtaCore c = new OtaCore();
            c.version = obj.optString("version", "");
            c.localVersion = obj.optString("localVersion", "");
            c.updateAvailable = obj.optBoolean("updateAvailable", false);
            c.changelog = obj.optString("changelog", "");
            JSONObject files = obj.optJSONObject("files");
            if (files != null) {
                c.fileCount = files.length();
            }
            JSONArray changed = obj.optJSONArray("changedFiles");
            if (changed != null) {
                for (int i = 0; i < changed.length(); i++) {
                    c.changedFiles.add(changed.optString(i, ""));
                }
            } else {
                c.fileCount = obj.optInt("fileCount", c.fileCount);
            }
            return c;
        }
    }

    public static final class OtaHook {
        public String id = "";
        public String name = "";
        public String description = "";
        public String version = "";
        public String localVersion = "";
        public String target = "";
        public String compatibleFirmware = "";
        public boolean installed = false;
        public boolean updateAvailable = false;
        public long size = 0L;

        public String displayName() {
            return (name != null && !name.isEmpty()) ? name : id;
        }

        public static OtaHook fromJson(JSONObject obj) {
            OtaHook h = new OtaHook();
            h.id = obj.optString("id", "");
            h.name = obj.optString("name", h.id);
            h.description = obj.optString("description", "");
            h.version = obj.optString("version", "");
            h.localVersion = obj.optString("localVersion", "");
            h.target = obj.optString("target", "");
            h.compatibleFirmware = obj.optString("compatibleFirmware", "");
            h.installed = obj.optBoolean("installed", !h.localVersion.isEmpty());
            h.updateAvailable = obj.optBoolean("updateAvailable", false);
            h.size = obj.optLong("size", 0L);
            return h;
        }
    }
}
