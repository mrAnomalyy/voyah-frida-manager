package dev.anomalyy.fridahookmanager.ipc;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import dev.anomalyy.fridahookmanager.model.HookModels;

/**
 * Pure Android LocalSocket JSONL client for abstract UNIX socket "voyah_fridamgrd".
 * Protocol contract: docs/CONTRACTS.md.
 */
public final class FridaDaemonClient {

    public static final String SOCKET_NAME = "voyah_fridamgrd";
    public static final String TRUSTED_OTA_ORIGIN = "https://mr.anomalyy.hlab.kz/frida-manager/";
    public static final int DEFAULT_TIMEOUT_MS = 10_000;
    public static final int LONG_TIMEOUT_MS = 45_000;

    private static final Pattern HOOK_ID_PATTERN = Pattern.compile("^[a-z0-9_-]{1,64}$");

    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fridamgrd-ipc");
        t.setDaemon(true);
        return t;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(IpcException error);
    }

    public interface Task<T> {
        T run() throws IpcException;
    }

    public static final class IpcException extends Exception {
        public final String code;
        public final boolean daemonUnavailable;

        public IpcException(String code, String message, boolean daemonUnavailable) {
            super(message != null ? message : code);
            this.code = code != null ? code : "ERROR";
            this.daemonUnavailable = daemonUnavailable;
        }
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    public <T> void runAsync(Task<T> task, Callback<T> callback) {
        executor.execute(() -> {
            try {
                T result = task.run();
                if (callback != null) {
                    mainHandler.post(() -> callback.onSuccess(result));
                }
            } catch (IpcException e) {
                if (callback != null) {
                    mainHandler.post(() -> callback.onError(e));
                }
            } catch (Throwable t) {
                IpcException wrapped = new IpcException("INTERNAL", t.getMessage(), false);
                if (callback != null) {
                    mainHandler.post(() -> callback.onError(wrapped));
                }
            }
        });
    }

    public static boolean isValidHookId(String id) {
        return id != null && HOOK_ID_PATTERN.matcher(id).matches();
    }

    public static boolean isValidLogName(String name) {
        return "supervisor".equals(name) || "fridamgrd".equals(name) || isValidHookId(name);
    }

    private static void requireValidHookId(String id) throws IpcException {
        if (!isValidHookId(id)) {
            throw new IpcException("INVALID_ID", "Некорректный ID хука: " + id, false);
        }
    }

    private static void requireValidLogName(String name) throws IpcException {
        if (!isValidLogName(name)) {
            throw new IpcException("INVALID_LOG", "Некорректный источник лога: " + name, false);
        }
    }

    public JSONObject send(JSONObject request, int timeoutMs) throws IpcException {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT));
            socket.setSoTimeout(timeoutMs);

            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            writer.write(request.toString());
            writer.write('\n');
            writer.flush();

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String line = reader.readLine();
            if (line == null || line.trim().isEmpty()) {
                throw new IpcException("EMPTY_RESPONSE", "Пустой ответ от демона fridamgrd", true);
            }

            JSONObject resp = new JSONObject(line);
            if (!resp.optBoolean("ok", false)) {
                String code = resp.optString("error", "DAEMON_ERROR");
                String msg = resp.optString("message", code);
                throw new IpcException(code, msg, false);
            }
            return resp;
        } catch (IpcException e) {
            throw e;
        } catch (JSONException e) {
            throw new IpcException("BAD_JSON", "Некорректный JSON-ответ демона: " + e.getMessage(), false);
        } catch (SecurityException e) {
            throw new IpcException("PERMISSION_DENIED", "Нет доступа к сокету демона", true);
        } catch (IOException e) {
            throw new IpcException("UNAVAILABLE", "Демон fridamgrd недоступен (" + e.getMessage() + ")", true);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private JSONObject cmd(String name) {
        JSONObject o = new JSONObject();
        try {
            o.put("cmd", name);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public JSONObject ping() throws IpcException {
        return send(cmd("PING"), DEFAULT_TIMEOUT_MS);
    }

    public HookModels.DaemonStatus getStatus() throws IpcException {
        JSONObject resp = send(cmd("STATUS"), DEFAULT_TIMEOUT_MS);
        HookModels.DaemonStatus status = HookModels.DaemonStatus.fromJson(resp);
        try {
            JSONObject ping = ping();
            status.daemonVersion = ping.optString("version", status.daemonVersion);
            status.daemonPid = ping.optInt("pid", 0);
            status.uptimeSec = ping.optLong("uptimeSec", 0L);
            if (ping.has("capDacOverride")) {
                status.capDacOverride = ping.optBoolean("capDacOverride", false);
                status.capKnown = true;
            }
        } catch (IpcException ignored) {
            // STATUS already succeeded; PING metadata is optional enrichment.
        }
        return status;
    }

    public void enableHook(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("ENABLE_HOOK");
        put(req, "id", id);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void disableHook(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("DISABLE_HOOK");
        put(req, "id", id);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void reloadHook(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("RELOAD_HOOK");
        put(req, "id", id);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void resetTrip(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("RESET_TRIP");
        put(req, "id", id);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void setConfig(String id, HookModels.HookConfig config) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("SET_CONFIG");
        put(req, "id", id);
        put(req, "config", config != null ? config.toJson() : new JSONObject());
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public HookModels.LogResult getLog(String name, int lines, String level) throws IpcException {
        requireValidLogName(name);
        JSONObject req = cmd("GET_LOG");
        put(req, "name", name);
        put(req, "lines", Math.max(10, Math.min(500, lines)));
        put(req, "level", (level != null && !level.isEmpty()) ? level : "all");
        return HookModels.LogResult.fromJson(send(req, DEFAULT_TIMEOUT_MS));
    }

    public void clearLog(String name) throws IpcException {
        requireValidLogName(name);
        JSONObject req = cmd("CLEAR_LOG");
        put(req, "name", name);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void setKillswitch(boolean enabled) throws IpcException {
        JSONObject req = cmd("SET_KILLSWITCH");
        put(req, "enabled", enabled);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public void removeHook(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("REMOVE_HOOK");
        put(req, "id", id);
        send(req, DEFAULT_TIMEOUT_MS);
    }

    public HookModels.AmSession amStart() throws IpcException {
        JSONObject resp = send(cmd("AM_START"), LONG_TIMEOUT_MS);
        HookModels.AmSession s = HookModels.AmSession.fromJson(resp);
        s.active = true;
        return s;
    }

    public HookModels.AmSession amStop() throws IpcException {
        JSONObject resp = send(cmd("AM_STOP"), LONG_TIMEOUT_MS);
        HookModels.AmSession s = HookModels.AmSession.fromJson(resp);
        s.active = false;
        s.remainingSec = 0;
        return s;
    }

    public HookModels.AmSession amStatus() throws IpcException {
        return HookModels.AmSession.fromJson(send(cmd("AM_STATUS"), DEFAULT_TIMEOUT_MS));
    }

    public HookModels.OtaReport otaCheck() throws IpcException {
        return HookModels.OtaReport.fromJson(send(cmd("OTA_CHECK"), LONG_TIMEOUT_MS));
    }

    public JSONObject otaInstallHook(String id) throws IpcException {
        requireValidHookId(id);
        JSONObject req = cmd("OTA_INSTALL_HOOK");
        put(req, "id", id);
        return send(req, LONG_TIMEOUT_MS);
    }

    public JSONObject otaUpdateCore() throws IpcException {
        return send(cmd("OTA_UPDATE_CORE"), LONG_TIMEOUT_MS);
    }

    public JSONObject otaUpdateApk() throws IpcException {
        return send(cmd("OTA_UPDATE_APK"), LONG_TIMEOUT_MS);
    }

    private static void put(JSONObject obj, String key, Object val) {
        try {
            obj.put(key, val);
        } catch (JSONException ignored) {
        }
    }
}
