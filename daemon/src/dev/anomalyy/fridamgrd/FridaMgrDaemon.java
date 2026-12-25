package dev.anomalyy.fridamgrd;

import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Process;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pure-Java root daemon entrypoint launched via app_process:
 * CLASSPATH=/data/local/voyahmods/fridamgrd.jar /system/bin/app_process /data/local/voyahmods --nice-name=fridamgrd dev.anomalyy.fridamgrd.FridaMgrDaemon
 */
public final class FridaMgrDaemon {

    private static final String TAG = "fridamgrd";
    public static final String SOCKET_NAME = "voyah_fridamgrd";
    public static final String MANAGER_PACKAGE = "dev.anomalyy.fridahookmanager";

    private static final String SAFE_MODE_FLAG = "/data/local/tmp/voyah_safe_mode";
    private static final String DAEMON_DISABLE_FLAG = "/data/local/tmp/fridamgrd.disable";
    private static final int CLIENT_TIMEOUT_MS = 10000;
    private static final long UID_CACHE_TTL_MS = 30000L;

    private static volatile boolean running = true;
    private static volatile LocalServerSocket serverSocket;

    private static final Object uidLock = new Object();
    private static int cachedManagerUid = -1;
    private static long cachedManagerUidAtMs = 0L;

    public static void main(String[] args) {
        if (new File(SAFE_MODE_FLAG).exists() || new File(DAEMON_DISABLE_FLAG).exists()) {
            Log.w(TAG, "Safe mode or fridamgrd.disable detected; exiting cleanly.");
            System.exit(0);
            return;
        }

        int myPid = Process.myPid();
        long startUptime = ExecUtil.getUptimeSec();
        Log.i(TAG, "Starting fridamgrd (pid=" + myPid + ", capDacOverride=" + ExecUtil.hasCapDacOverride() + ")");

        HookStore hookStore = new HookStore();
        AppleMusicTool appleMusicTool = new AppleMusicTool();
        OtaManager otaManager = new OtaManager(hookStore);
        final CommandRouter router = new CommandRouter(hookStore, appleMusicTool, otaManager, myPid, startUptime);
        final ExecutorService pool = Executors.newFixedThreadPool(4);

        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            @Override
            public void run() {
                Log.i(TAG, "Shutting down fridamgrd...");
                running = false;
                closeQuietly(serverSocket);
                appleMusicTool.shutdown();
                pool.shutdownNow();
            }
        }, "fridamgrd-shutdown"));

        try {
            serverSocket = new LocalServerSocket(SOCKET_NAME);
            Log.i(TAG, "Listening on abstract UNIX socket: @" + SOCKET_NAME);

            while (running) {
                if (new File(SAFE_MODE_FLAG).exists() || new File(DAEMON_DISABLE_FLAG).exists()) {
                    Log.w(TAG, "Killswitch appeared; exiting.");
                    break;
                }
                final LocalSocket client;
                try {
                    client = serverSocket.accept();
                } catch (IOException e) {
                    if (!running) break;
                    Log.e(TAG, "accept() error: " + e.getMessage());
                    continue;
                }
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(client, router);
                    }
                });
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to bind LocalServerSocket(" + SOCKET_NAME + "): " + e.getMessage());
            System.exit(1);
        } finally {
            running = false;
            closeQuietly(serverSocket);
            appleMusicTool.shutdown();
            pool.shutdownNow();
        }
    }

    private static void handleClient(LocalSocket client, CommandRouter router) {
        try {
            Credentials creds = client.getPeerCredentials();
            int peerUid = creds != null ? creds.getUid() : -1;
            if (!isAuthorizedUid(peerUid)) {
                Log.w(TAG, "Rejected unauthorized peer UID=" + peerUid);
                return;
            }

            client.setSoTimeout(CLIENT_TIMEOUT_MS);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8));

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() > 65536) {
                    writer.write("{\"ok\":false,\"error\":\"bad_request\",\"message\":\"Line too long\"}\n");
                    writer.flush();
                    break;
                }
                String response = router.handleLine(line);
                writer.write(response);
                writer.write('\n');
                writer.flush();
            }
        } catch (IOException ignored) {
            // Normal disconnect or timeout
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {}
        }
    }

    private static boolean isAuthorizedUid(int uid) {
        if (uid == 0) {
            return true;
        }
        int managerUid = getManagerPackageUid();
        return managerUid > 0 && uid == managerUid;
    }

    private static int getManagerPackageUid() {
        long now = System.currentTimeMillis();
        synchronized (uidLock) {
            if (cachedManagerUid > 0 && (now - cachedManagerUidAtMs) < UID_CACHE_TTL_MS) {
                return cachedManagerUid;
            }
        }

        int resolved = resolvePackageUid(MANAGER_PACKAGE);
        synchronized (uidLock) {
            cachedManagerUid = resolved;
            cachedManagerUidAtMs = now;
        }
        return resolved;
    }

    private static int resolvePackageUid(String pkg) {
        ExecUtil.CmdResult r = ExecUtil.run(new String[]{"pm", "list", "packages", "-U", pkg}, 4000L);
        String expectedPrefix = "package:" + pkg + " ";
        for (String line : r.output.split("\n")) {
            String t = line.trim();
            if (t.startsWith(expectedPrefix)) {
                int idx = t.indexOf("uid:");
                if (idx >= 0) {
                    String num = t.substring(idx + 4).trim().split("\\s+")[0];
                    try {
                        return Integer.parseInt(num);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        return -1;
    }

    private static void closeQuietly(LocalServerSocket sock) {
        if (sock != null) {
            try {
                sock.close();
            } catch (IOException ignored) {}
        }
    }
}
