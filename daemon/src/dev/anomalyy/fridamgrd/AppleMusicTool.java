package dev.anomalyy.fridamgrd;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * One-shot Apple Music 7.0.3 login helper session tracked solely inside fridamgrd.
 * Never places anything into hooks.d/. Automatically stops after 15 minutes.
 */
public final class AppleMusicTool {

    public static final String TARGET_PKG = "com.apple.android.music";
    public static final String TARGET_ACTIVITY = TARGET_PKG + "/.common.MainActivity";
    public static final String REQUIRED_VERSION = "7.0.3";
    private static final long SESSION_TIMEOUT_SEC = 900L; // 15 minutes

    private static final String SCRIPT_SRC = HookStore.BASE_DIR + "/apple_music_login_fix.js";
    private static final String SCRIPT_RUN = HookStore.RUN_DIR + "/.am_oneshot.js";
    private static final String FRIDA_BIN = HookStore.BASE_DIR + "/frida-inject-15";
    private static final String NOSELINUX_SO = HookStore.BASE_DIR + "/libnoselinux.so";

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Object lock = new Object();

    private Process activeProcess;
    private int activePid = 0;
    private long expiresAtMs = 0L;
    private String lastMessage = "";
    private ScheduledFuture<?> timeoutFuture;

    public Map<String, Object> start() {
        synchronized (lock) {
            stopLocked(false);

            String amVersion = getInstalledVersion();
            if (amVersion == null || amVersion.isEmpty()) {
                return err("am_not_installed", "Apple Music (com.apple.android.music) не установлен.");
            }
            if (!REQUIRED_VERSION.equals(amVersion)) {
                return err("am_wrong_version",
                        "Требуется Apple Music " + REQUIRED_VERSION + ", установлен " + amVersion + ".");
            }

            File scriptFile = new File(SCRIPT_SRC);
            if (!scriptFile.isFile()) {
                return err("am_script_missing", "Не найден скрипт " + SCRIPT_SRC + ".");
            }
            File fridaFile = new File(FRIDA_BIN);
            if (!fridaFile.isFile()) {
                return err("frida_missing", "Не найден бинарник " + FRIDA_BIN + ".");
            }

            boolean capDac = ExecUtil.hasCapDacOverride();
            boolean cacheCleared = false;
            String warning = "";

            ExecUtil.run(new String[]{"am", "force-stop", TARGET_PKG}, 5000L);
            if (capDac) {
                ExecUtil.CmdResult clr = ExecUtil.run(new String[]{
                        "rm", "-rf",
                        "/data/user/0/" + TARGET_PKG + "/cache/WebView",
                        "/data/user/0/" + TARGET_PKG + "/cache/OkHttpCache"
                }, 5000L);
                cacheCleared = clr.exitCode == 0;
                if (!cacheCleared) {
                    warning = "Не удалось очистить кэш Apple Music: " + clr.output.trim();
                }
            } else {
                warning = "Нет CAP_DAC_OVERRIDE: кэш Apple Music не очищен автоматически.";
            }

            ExecUtil.run(new String[]{"am", "start", "-n", TARGET_ACTIVITY, "--display", "0"}, 5000L);
            try {
                Thread.sleep(4000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return err("interrupted", "Операция прервана.");
            }

            int amPid = resolveTargetPid();
            if (amPid <= 0) {
                return err("am_pid_not_found", "Не удалось определить PID процесса Apple Music.");
            }

            // FootHill decoy linker64 guard
            int linkerRoCount = countLinker64RoMaps(amPid);
            if (linkerRoCount >= 2) {
                return err("am_already_signed_in",
                        "Обнаружена защита FootHill (linker64 maps=" + linkerRoCount + "): "
                                + "похоже, вход уже выполнен. Для повторного входа очистите данные приложения.");
            }

            String selinux = ExecUtil.getSelinuxMode();
            if (!"Permissive".equalsIgnoreCase(selinux)) {
                ExecUtil.run(new String[]{"setenforce", "0"}, 2000L);
                selinux = ExecUtil.getSelinuxMode();
            }
            File shimFile = new File(NOSELINUX_SO);
            if (!"Permissive".equalsIgnoreCase(selinux) && !shimFile.isFile()) {
                return err("selinux_enforcing",
                        "SELinux в режиме " + selinux + " и отсутствует libnoselinux.so.");
            }

            try {
                File runDir = new File(HookStore.RUN_DIR);
                runDir.mkdirs();
                ExecUtil.chmod(runDir, "0700");
                String js = ExecUtil.readFileUtf8(scriptFile);
                ExecUtil.writeFileAtomic(new File(SCRIPT_RUN), js, "0600");
            } catch (IOException e) {
                return err("am_stage_failed", "Ошибка подготовки временного скрипта: " + e.getMessage());
            }

            try {
                ProcessBuilder pb = new ProcessBuilder(FRIDA_BIN, "-p", String.valueOf(amPid), "-s", SCRIPT_RUN);
                pb.environment().put("TMPDIR", "/data/local/tmp");
                if (shimFile.isFile() && "Permissive".equalsIgnoreCase(selinux)) {
                    pb.environment().put("LD_PRELOAD", NOSELINUX_SO);
                }
                pb.redirectErrorStream(true);
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(HookStore.STATE_DIR, "am_oneshot.log")));
                activeProcess = pb.start();
                activePid = amPid;
                expiresAtMs = System.currentTimeMillis() + SESSION_TIMEOUT_SEC * 1000L;
                lastMessage = warning.isEmpty() ? "Сессия запущена." : warning;

                timeoutFuture = scheduler.schedule(new Runnable() {
                    @Override
                    public void run() {
                        synchronized (lock) {
                            lastMessage = "Авто-остановка по таймауту 15 минут.";
                            stopLocked(true);
                        }
                    }
                }, SESSION_TIMEOUT_SEC, TimeUnit.SECONDS);

                Map<String, Object> resp = new LinkedHashMap<String, Object>();
                resp.put("ok", true);
                resp.put("pid", activePid);
                resp.put("remainingSec", SESSION_TIMEOUT_SEC);
                resp.put("cacheCleared", cacheCleared);
                resp.put("warning", warning);
                return resp;
            } catch (IOException e) {
                new File(SCRIPT_RUN).delete();
                return err("am_inject_failed", "Не удалось запустить frida-inject-15: " + e.getMessage());
            }
        }
    }

    public Map<String, Object> stop() {
        synchronized (lock) {
            boolean wasActive = isActiveLocked();
            stopLocked(true);
            lastMessage = wasActive ? "Сессия остановлена, Apple Music перезапущен на стоке." : "Нет активной сессии.";
            Map<String, Object> resp = getStatusLocked();
            resp.put("ok", true);
            return resp;
        }
    }

    public Map<String, Object> getStatus() {
        synchronized (lock) {
            Map<String, Object> resp = getStatusLocked();
            resp.put("ok", true);
            return resp;
        }
    }

    public Map<String, Object> getSessionSummary() {
        synchronized (lock) {
            boolean active = isActiveLocked();
            Map<String, Object> s = new LinkedHashMap<String, Object>();
            s.put("active", active);
            s.put("pid", active ? activePid : 0);
            s.put("remainingSec", active ? remainingSecLocked() : 0L);
            s.put("message", lastMessage);
            return s;
        }
    }

    public void shutdown() {
        synchronized (lock) {
            stopLocked(false);
        }
        scheduler.shutdownNow();
    }

    private Map<String, Object> getStatusLocked() {
        boolean active = isActiveLocked();
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("active", active);
        resp.put("pid", active ? activePid : 0);
        resp.put("remainingSec", active ? remainingSecLocked() : 0L);
        String ver = getInstalledVersion();
        resp.put("amVersion", ver != null ? ver : "");
        resp.put("capDacOverride", ExecUtil.hasCapDacOverride());
        resp.put("message", lastMessage);
        return resp;
    }

    private boolean isActiveLocked() {
        if (activeProcess == null) return false;
        if (!activeProcess.isAlive()) {
            cleanupTempLocked();
            return false;
        }
        return true;
    }

    private long remainingSecLocked() {
        long rem = (expiresAtMs - System.currentTimeMillis()) / 1000L;
        return Math.max(0L, rem);
    }

    private void stopLocked(boolean relaunchStock) {
        if (timeoutFuture != null) {
            timeoutFuture.cancel(false);
            timeoutFuture = null;
        }
        if (activeProcess != null) {
            activeProcess.destroy();
            try {
                if (!activeProcess.waitFor(1500L, TimeUnit.MILLISECONDS)) {
                    activeProcess.destroyForcibly();
                }
            } catch (InterruptedException e) {
                activeProcess.destroyForcibly();
                Thread.currentThread().interrupt();
            }
        }
        cleanupTempLocked();
        if (relaunchStock) {
            ExecUtil.run(new String[]{"am", "force-stop", TARGET_PKG}, 5000L);
            try {
                Thread.sleep(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ExecUtil.run(new String[]{"am", "start", "-n", TARGET_ACTIVITY, "--display", "0"}, 5000L);
        }
    }

    private void cleanupTempLocked() {
        activeProcess = null;
        activePid = 0;
        expiresAtMs = 0L;
        new File(SCRIPT_RUN).delete();
    }

    private int resolveTargetPid() {
        ExecUtil.CmdResult r = ExecUtil.run(new String[]{"pidof", TARGET_PKG}, 3000L);
        String out = r.output.trim();
        if (out.isEmpty()) return 0;
        String first = out.split("\\s+")[0];
        try {
            return Integer.parseInt(first);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private int countLinker64RoMaps(int pid) {
        File maps = new File("/proc/" + pid + "/maps");
        if (!maps.isFile()) return 0;
        try {
            String text = ExecUtil.readFileUtf8(maps);
            int count = 0;
            for (String line : text.split("\n")) {
                if (line.contains("r--p 00000000") && line.contains("/linker64")) {
                    count++;
                }
            }
            return count;
        } catch (IOException e) {
            return 0;
        }
    }

    private String getInstalledVersion() {
        ExecUtil.CmdResult r = ExecUtil.run(new String[]{"dumpsys", "package", TARGET_PKG}, 5000L);
        for (String line : r.output.split("\n")) {
            String t = line.trim();
            if (t.startsWith("versionName=")) {
                return t.substring("versionName=".length()).trim();
            }
        }
        return null;
    }

    private static Map<String, Object> err(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", false);
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
