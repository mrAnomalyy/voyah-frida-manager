package dev.anomalyy.fridamgrd;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OTA manager fetching exclusively from the hardcoded trusted origin.
 * Verifies SHA-256 of every downloaded file and prevents path traversal.
 */
public final class OtaManager {

    public static final String TRUSTED_ORIGIN = "https://mr.anomalyy.hlab.kz:3443/frida-manager/";
    private static final String MANIFEST_REL = "ota/manifest.json";
    private static final String MANIFEST_SIG_REL = "ota/manifest.json.sig";
    private static final String OTA_DIR = HookStore.BASE_DIR + "/ota";
    private static final String OTA_CORE_DIR = OTA_DIR + "/core";
    private static final String OTA_APPLY_SCRIPT = HookStore.BASE_DIR + "/ota_apply_core.sh";
    private static final String APP_PKG = "dev.anomalyy.fridahookmanager";
    private static final String APP_ACTIVITY = APP_PKG + "/.ui.MainActivity";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final long MAX_MANIFEST_BYTES = 2 * 1024 * 1024L;
    private static final long MAX_ASSET_BYTES = 100 * 1024 * 1024L;
    private static final long MIN_EXTRA_FREE_BYTES = 16 * 1024 * 1024L;

    private final HookStore hookStore;

    public OtaManager(HookStore hookStore) {
        this.hookStore = hookStore;
    }

    public Map<String, Object> check() {
        try {
            byte[] manifestBytes = downloadBytes(MANIFEST_REL, MAX_MANIFEST_BYTES);
            String sigBase64 = tryDownloadTextOptional(MANIFEST_SIG_REL);
            Map<String, Object> manifest = JsonUtil.parseObject(new String(manifestBytes, StandardCharsets.UTF_8));

            Map<String, Object> resp = new LinkedHashMap<String, Object>();
            resp.put("ok", true);
            resp.put("origin", TRUSTED_ORIGIN);
            resp.put("signed", sigBase64 != null && !sigBase64.isEmpty());
            resp.put("channel", JsonUtil.optString(manifest, "channel", "stable"));
            resp.put("generatedAt", JsonUtil.optString(manifest, "generatedAt", ""));

            // APK diff
            Map<String, Object> apk = JsonUtil.optObject(manifest, "apk");
            if (apk != null) {
                long remoteCode = JsonUtil.optLong(apk, "versionCode", 0L);
                long localCode = getInstalledApkVersionCode();
                Map<String, Object> apkInfo = new LinkedHashMap<String, Object>(apk);
                apkInfo.put("installedVersionCode", localCode);
                apkInfo.put("updateAvailable", remoteCode > localCode);
                resp.put("apk", apkInfo);
            }

            // Core files diff (SHA-256)
            Map<String, Object> core = JsonUtil.optObject(manifest, "core");
            if (core != null) {
                String remoteCoreVer = JsonUtil.optString(core, "version", "0.0.0");
                String localCoreVer = hookStore.getCoreVersion();
                Map<String, Object> files = JsonUtil.optObject(core, "files");
                List<String> changedFiles = new ArrayList<String>();
                if (files != null) {
                    for (Map.Entry<String, Object> e : files.entrySet()) {
                        if (!(e.getValue() instanceof Map)) continue;
                        @SuppressWarnings("unchecked")
                        Map<String, Object> fe = (Map<String, Object>) e.getValue();
                        String dest = JsonUtil.optString(fe, "dest", "");
                        String sha = JsonUtil.optString(fe, "sha256", "");
                        if (!Validators.isAllowedCoreDest(dest) || !Validators.isValidSha256(sha)) {
                            continue;
                        }
                        String localSha = ExecUtil.sha256File(new File(dest));
                        if (!sha.equalsIgnoreCase(localSha)) {
                            changedFiles.add(e.getKey());
                        }
                    }
                }
                Map<String, Object> coreInfo = new LinkedHashMap<String, Object>();
                coreInfo.put("version", remoteCoreVer);
                coreInfo.put("installedVersion", localCoreVer);
                coreInfo.put("changedFiles", changedFiles);
                coreInfo.put("updateAvailable", !changedFiles.isEmpty() || Validators.compareSemver(remoteCoreVer, localCoreVer) > 0);
                resp.put("core", coreInfo);
            }

            // Hooks diff
            List<Object> hooks = JsonUtil.optArray(manifest, "hooks");
            List<Map<String, Object>> hookInfos = new ArrayList<Map<String, Object>>();
            if (hooks != null) {
                for (Object item : hooks) {
                    if (!(item instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> h = (Map<String, Object>) item;
                    String id = JsonUtil.optString(h, "id", "");
                    if (!Validators.isValidHookId(id)) continue;
                    File localJs = new File(hookStore.getHooksDir(), id + ".js");
                    String localSha = ExecUtil.sha256File(localJs);
                    String remoteSha = JsonUtil.optString(h, "sha256", "");
                    Map<String, Object> localMeta = hookStore.readHookMeta(id);
                    String localVer = localMeta != null ? JsonUtil.optString(localMeta, "version", "0.0.0") : "";
                    Map<String, Object> hi = new LinkedHashMap<String, Object>(h);
                    hi.put("installed", localJs.isFile());
                    hi.put("installedVersion", localVer);
                    hi.put("updateAvailable", !localJs.isFile() || !remoteSha.equalsIgnoreCase(localSha));
                    hookInfos.add(hi);
                }
            }
            resp.put("hooks", hookInfos);
            return resp;
        } catch (Exception e) {
            return err("ota_check_failed", "Ошибка проверки обновлений: " + e.getMessage());
        }
    }

    public Map<String, Object> installHook(String id) {
        if (!Validators.isValidHookId(id)) {
            return err("invalid_hook_id", "Некорректный ID хука.");
        }
        try {
            Map<String, Object> manifest = fetchManifest();
            List<Object> hooks = JsonUtil.optArray(manifest, "hooks");
            Map<String, Object> entry = null;
            if (hooks != null) {
                for (Object item : hooks) {
                    if (!(item instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> h = (Map<String, Object>) item;
                    if (id.equals(JsonUtil.optString(h, "id", ""))) {
                        entry = h;
                        break;
                    }
                }
            }
            if (entry == null) {
                return err("hook_not_in_manifest", "Хук '" + id + "' не найден в манифесте OTA.");
            }

            String jsUrl = JsonUtil.optString(entry, "url", "");
            String jsSha = JsonUtil.optString(entry, "sha256", "");
            String metaUrl = JsonUtil.optString(entry, "metaUrl", "");
            String metaSha = JsonUtil.optString(entry, "metaSha256", "");
            String targetPkg = JsonUtil.optString(entry, "target", "com.voyah.car");

            if (!Validators.isSafeRelativeUrl(jsUrl) || !Validators.isValidSha256(jsSha)) {
                return err("invalid_manifest_entry", "Некорректная запись JS в манифесте.");
            }
            if (!Validators.isValidPackageName(targetPkg)) {
                return err("invalid_package", "Некорректный целевой пакет в манифесте.");
            }

            byte[] jsBytes = downloadAndVerify(jsUrl, jsSha, MAX_ASSET_BYTES);
            byte[] metaBytes = null;
            if (!metaUrl.isEmpty()) {
                if (!Validators.isSafeRelativeUrl(metaUrl) || !Validators.isValidSha256(metaSha)) {
                    return err("invalid_manifest_entry", "Некорректная запись meta.json в манифесте.");
                }
                metaBytes = downloadAndVerify(metaUrl, metaSha, MAX_MANIFEST_BYTES);
            }

            ExecUtil.writeFileAtomic(new File(hookStore.getHooksDir(), id + ".js"), jsBytes, "0644");
            ExecUtil.writeFileAtomic(new File(hookStore.getHooksDir(), id + ".target"), targetPkg + "\n", "0644");
            if (metaBytes != null) {
                ExecUtil.writeFileAtomic(new File(hookStore.getHooksDir(), id + ".meta.json"), metaBytes, "0644");
            }
            hookStore.reloadHook(id);

            Map<String, Object> resp = new LinkedHashMap<String, Object>();
            resp.put("ok", true);
            resp.put("id", id);
            resp.put("version", JsonUtil.optString(entry, "version", ""));
            return resp;
        } catch (Exception e) {
            return err("ota_install_hook_failed", "Ошибка установки хука: " + e.getMessage());
        }
    }

    public Map<String, Object> updateCore() {
        try {
            Map<String, Object> manifest = fetchManifest();
            Map<String, Object> core = JsonUtil.optObject(manifest, "core");
            if (core == null) {
                return err("core_not_in_manifest", "Раздел core отсутствует в манифесте.");
            }
            String remoteVersion = JsonUtil.optString(core, "version", "");
            Map<String, Object> files = JsonUtil.optObject(core, "files");
            if (files == null || files.isEmpty()) {
                return err("core_empty", "Список core.files пуст.");
            }

            List<String[]> toDownload = new ArrayList<String[]>();
            long totalSize = 0L;
            for (Map.Entry<String, Object> e : files.entrySet()) {
                String name = e.getKey();
                if (!(e.getValue() instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> fe = (Map<String, Object>) e.getValue();
                String relUrl = JsonUtil.optString(fe, "url", "");
                String sha = JsonUtil.optString(fe, "sha256", "");
                String dest = JsonUtil.optString(fe, "dest", "");
                String mode = JsonUtil.optString(fe, "mode", "0644");
                long size = JsonUtil.optLong(fe, "size", 0L);

                if (name.contains("..") || name.contains("/") || !Validators.isSafeRelativeUrl(relUrl)
                        || !Validators.isValidSha256(sha) || !Validators.isAllowedCoreDest(dest)) {
                    return err("invalid_manifest_entry", "Некорректная запись core.files: " + name);
                }

                String localSha = ExecUtil.sha256File(new File(dest));
                if (!sha.equalsIgnoreCase(localSha)) {
                    toDownload.add(new String[]{name, relUrl, sha, dest, mode});
                    totalSize += Math.max(0L, size);
                }
            }

            if (toDownload.isEmpty()) {
                Map<String, Object> resp = new LinkedHashMap<String, Object>();
                resp.put("ok", true);
                resp.put("updated", false);
                resp.put("version", hookStore.getCoreVersion());
                resp.put("message", "Ядро уже актуально.");
                return resp;
            }

            long freeBytes = ExecUtil.getFreeSpaceBytes(new File("/data"));
            long requiredBytes = totalSize * 2L + MIN_EXTRA_FREE_BYTES;
            if (freeBytes < requiredBytes) {
                return err("insufficient_space",
                        "Недостаточно места на /data: свободно " + (freeBytes / 1048576L)
                                + " МБ, нужно минимум " + (requiredBytes / 1048576L) + " МБ.");
            }

            File otaRoot = new File(OTA_DIR);
            File stageDir = new File(OTA_CORE_DIR);
            otaRoot.mkdirs();
            ExecUtil.chmod(otaRoot, "0700");
            stageDir.mkdirs();
            ExecUtil.chmod(stageDir, "0700");

            StringBuilder applyList = new StringBuilder();
            List<String> updatedNames = new ArrayList<String>();
            for (String[] item : toDownload) {
                String name = item[0];
                String relUrl = item[1];
                String sha = item[2];
                String dest = item[3];
                String mode = item[4];
                byte[] data = downloadAndVerify(relUrl, sha, MAX_ASSET_BYTES);
                ExecUtil.writeFileAtomic(new File(stageDir, name), data, "0600");
                applyList.append(name).append('|').append(dest).append('|').append(mode).append('\n');
                updatedNames.add(name);
            }

            ExecUtil.writeFileAtomic(new File(stageDir, "apply.list"), applyList.toString(), "0600");

            File applyScript = new File(OTA_APPLY_SCRIPT);
            if (!applyScript.isFile()) {
                return err("apply_script_missing", "Не найден " + OTA_APPLY_SCRIPT + ".");
            }

            // Launch detached updater script
            ProcessBuilder pb = new ProcessBuilder("setsid", "sh", "-p", OTA_APPLY_SCRIPT, OTA_CORE_DIR, remoteVersion);
            pb.redirectOutput(ProcessBuilder.Redirect.to(new File("/dev/null")));
            pb.redirectError(ProcessBuilder.Redirect.to(new File("/dev/null")));
            pb.start();

            Map<String, Object> resp = new LinkedHashMap<String, Object>();
            resp.put("ok", true);
            resp.put("updated", true);
            resp.put("applying", true);
            resp.put("targetVersion", remoteVersion);
            resp.put("files", updatedNames);
            return resp;
        } catch (Exception e) {
            return err("ota_update_core_failed", "Ошибка обновления ядра: " + e.getMessage());
        }
    }

    public Map<String, Object> updateApk() {
        try {
            Map<String, Object> manifest = fetchManifest();
            Map<String, Object> apk = JsonUtil.optObject(manifest, "apk");
            if (apk == null) {
                return err("apk_not_in_manifest", "Раздел apk отсутствует в манифесте.");
            }
            String relUrl = JsonUtil.optString(apk, "url", "");
            String sha = JsonUtil.optString(apk, "sha256", "");
            long size = JsonUtil.optLong(apk, "size", 0L);

            if (!Validators.isSafeRelativeUrl(relUrl) || !Validators.isValidSha256(sha)) {
                return err("invalid_manifest_entry", "Некорректная запись APK в манифесте.");
            }

            long freeBytes = ExecUtil.getFreeSpaceBytes(new File("/data"));
            long requiredBytes = Math.max(0L, size) * 2L + MIN_EXTRA_FREE_BYTES;
            if (freeBytes < requiredBytes) {
                return err("insufficient_space", "Недостаточно места на /data для обновления APK.");
            }

            File otaRoot = new File(OTA_DIR);
            otaRoot.mkdirs();
            ExecUtil.chmod(otaRoot, "0700");
            File apkFile = new File(otaRoot, "FridaHookManager.apk");

            byte[] apkBytes = downloadAndVerify(relUrl, sha, MAX_ASSET_BYTES);
            ExecUtil.writeFileAtomic(apkFile, apkBytes, "0644");

            ExecUtil.CmdResult installRes = ExecUtil.run(new String[]{"pm", "install", "-r", apkFile.getAbsolutePath()}, 120000L);
            apkFile.delete();
            if (installRes.exitCode != 0 || !installRes.output.contains("Success")) {
                return err("pm_install_failed", "pm install завершился с ошибкой: " + installRes.output.trim());
            }

            // Schedule delayed relaunch of MainActivity
            Thread relaunch = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ignored) {}
                    ExecUtil.run(new String[]{"am", "start", "-n", APP_ACTIVITY, "--display", "0"}, 5000L);
                }
            }, "apk-relaunch");
            relaunch.setDaemon(true);
            relaunch.start();

            Map<String, Object> resp = new LinkedHashMap<String, Object>();
            resp.put("ok", true);
            resp.put("installed", true);
            resp.put("versionName", JsonUtil.optString(apk, "versionName", ""));
            resp.put("versionCode", JsonUtil.optLong(apk, "versionCode", 0L));
            return resp;
        } catch (Exception e) {
            return err("ota_update_apk_failed", "Ошибка обновления APK: " + e.getMessage());
        }
    }

    private Map<String, Object> fetchManifest() throws IOException {
        byte[] bytes = downloadBytes(MANIFEST_REL, MAX_MANIFEST_BYTES);
        return JsonUtil.parseObject(new String(bytes, StandardCharsets.UTF_8));
    }

    private byte[] downloadAndVerify(String relUrl, String expectedSha256, long maxBytes) throws Exception {
        byte[] data = downloadBytes(relUrl, maxBytes);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String actual = ExecUtil.toHex(md.digest(data));
        if (!expectedSha256.equalsIgnoreCase(actual)) {
            throw new SecurityException("SHA-256 mismatch for " + relUrl);
        }
        return data;
    }

    private String tryDownloadTextOptional(String relUrl) {
        try {
            byte[] b = downloadBytes(relUrl, 16384L);
            return new String(b, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] downloadBytes(String relUrl, long maxBytes) throws IOException {
        if (!Validators.isSafeRelativeUrl(relUrl)) {
            throw new IOException("Unsafe relative URL rejected: " + relUrl);
        }
        URL url = new URL(TRUSTED_ORIGIN + relUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Cache-Control", "no-cache");
        conn.setRequestProperty("User-Agent", "fridamgrd/" + hookStore.getCoreVersion());
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code + " for " + relUrl);
            }
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0L;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Response too large for " + relUrl);
                }
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private long getInstalledApkVersionCode() {
        ExecUtil.CmdResult r = ExecUtil.run(new String[]{"dumpsys", "package", APP_PKG}, 5000L);
        for (String line : r.output.split("\n")) {
            String t = line.trim();
            if (t.startsWith("versionCode=")) {
                String rest = t.substring("versionCode=".length());
                int sp = rest.indexOf(' ');
                if (sp >= 0) rest = rest.substring(0, sp);
                try {
                    return Long.parseLong(rest.trim());
                } catch (NumberFormatException ignored) {}
            }
        }
        return 0L;
    }

    private static Map<String, Object> err(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("ok", false);
        m.put("error", code);
        m.put("message", message);
        return m;
    }
}
