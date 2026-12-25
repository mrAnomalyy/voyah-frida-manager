package dev.anomalyy.fridamgrd;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Whitelist JSONL command router matching docs/CONTRACTS.md.
 */
public final class CommandRouter {

    private final HookStore hookStore;
    private final AppleMusicTool appleMusicTool;
    private final OtaManager otaManager;
    private final int daemonPid;
    private final long startedUptimeSec;

    public CommandRouter(HookStore hookStore, AppleMusicTool appleMusicTool, OtaManager otaManager,
                         int daemonPid, long startedUptimeSec) {
        this.hookStore = hookStore;
        this.appleMusicTool = appleMusicTool;
        this.otaManager = otaManager;
        this.daemonPid = daemonPid;
        this.startedUptimeSec = startedUptimeSec;
    }

    public String handleLine(String line) {
        Map<String, Object> resp;
        try {
            Map<String, Object> req = JsonUtil.parseObject(line);
            resp = route(req);
        } catch (IllegalArgumentException e) {
            resp = err("bad_request", e.getMessage());
        } catch (Throwable t) {
            System.err.println("[fridamgrd] Error handling line: " + t);
            t.printStackTrace(System.err);
            resp = err("internal_error", t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
        }
        return JsonUtil.stringify(resp);
    }

    private Map<String, Object> route(Map<String, Object> req) throws Exception {
        String cmd = JsonUtil.optString(req, "cmd", null);
        if (!Validators.isValidCommand(cmd)) {
            return err("unknown_command", "Команда не поддерживается: " + cmd);
        }

        if ("PING".equals(cmd)) {
            long uptime = Math.max(0L, ExecUtil.getUptimeSec() - startedUptimeSec);
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("version", hookStore.getCoreVersion());
            r.put("pid", daemonPid);
            r.put("uptimeSec", uptime);
            r.put("capDacOverride", ExecUtil.hasCapDacOverride());
            return r;
        }

        if ("STATUS".equals(cmd)) {
            int supPid = hookStore.getSupervisorPid();
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("coreVersion", hookStore.getCoreVersion());
            r.put("supervisorRunning", supPid > 0);
            r.put("supervisorPid", supPid);
            r.put("killswitch", hookStore.isKillswitchEnabled());
            r.put("safeMode", hookStore.isSafeModeEnabled());
            r.put("selinux", ExecUtil.getSelinuxMode());
            r.put("bootHooksSupported", hookStore.isBootHooksSupported());
            r.put("hooks", hookStore.listHooks());
            r.put("amSession", appleMusicTool.getSessionSummary());
            return r;
        }

        if ("ENABLE_HOOK".equals(cmd)) {
            String id = requireHookId(req);
            hookStore.enableHook(id);
            return okWithHook(id);
        }

        if ("DISABLE_HOOK".equals(cmd)) {
            String id = requireHookId(req);
            hookStore.disableHook(id);
            return okWithHook(id);
        }

        if ("RELOAD_HOOK".equals(cmd)) {
            String id = requireHookId(req);
            hookStore.reloadHook(id);
            return okWithHook(id);
        }

        if ("RESET_TRIP".equals(cmd)) {
            String id = requireHookId(req);
            hookStore.resetTrip(id);
            return okWithHook(id);
        }

        if ("SET_CONFIG".equals(cmd)) {
            String id = requireHookId(req);
            Map<String, Object> cfg = JsonUtil.optObject(req, "config");
            if (cfg == null) {
                return err("bad_request", "Поле config должно быть объектом.");
            }
            Map<String, Object> saved = hookStore.setConfig(id, cfg);
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("id", id);
            r.put("config", saved);
            return r;
        }

        if ("GET_LOG".equals(cmd)) {
            String name = requireLogName(req);
            int lines = (int) JsonUtil.optLong(req, "lines", 120L);
            String level = JsonUtil.optString(req, "level", "all");
            return hookStore.getLog(name, lines, level);
        }

        if ("CLEAR_LOG".equals(cmd)) {
            String name = requireLogName(req);
            hookStore.clearLog(name);
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("name", name);
            return r;
        }

        if ("SET_KILLSWITCH".equals(cmd)) {
            if (!(req.get("enabled") instanceof Boolean)) {
                return err("bad_request", "Поле enabled должно быть boolean.");
            }
            boolean enabled = (Boolean) req.get("enabled");
            hookStore.setKillswitch(enabled);
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("killswitch", hookStore.isKillswitchEnabled());
            return r;
        }

        if ("REMOVE_HOOK".equals(cmd)) {
            String id = requireHookId(req);
            hookStore.removeHook(id);
            Map<String, Object> r = new LinkedHashMap<String, Object>();
            r.put("ok", true);
            r.put("id", id);
            return r;
        }

        if ("AM_START".equals(cmd)) {
            return appleMusicTool.start();
        }

        if ("AM_STOP".equals(cmd)) {
            return appleMusicTool.stop();
        }

        if ("AM_STATUS".equals(cmd)) {
            return appleMusicTool.getStatus();
        }

        if ("OTA_CHECK".equals(cmd)) {
            return otaManager.check();
        }

        if ("OTA_INSTALL_HOOK".equals(cmd)) {
            String id = requireHookId(req);
            return otaManager.installHook(id);
        }

        if ("OTA_UPDATE_CORE".equals(cmd)) {
            return otaManager.updateCore();
        }

        if ("OTA_UPDATE_APK".equals(cmd)) {
            return otaManager.updateApk();
        }

        return err("unknown_command", "Неизвестная команда: " + cmd);
    }

    private String requireHookId(Map<String, Object> req) {
        String id = JsonUtil.optString(req, "id", null);
        if (!Validators.isValidHookId(id)) {
            throw new IllegalArgumentException("Invalid hook id: " + id);
        }
        return id;
    }

    private String requireLogName(Map<String, Object> req) {
        String name = JsonUtil.optString(req, "name", null);
        if (!Validators.isValidLogName(name)) {
            throw new IllegalArgumentException("Invalid log name: " + name);
        }
        return name;
    }

    private Map<String, Object> okWithHook(String id) {
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        r.put("ok", true);
        r.put("id", id);
        r.put("hook", hookStore.buildHookStatus(id));
        return r;
    }

    private static Map<String, Object> err(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", false);
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
