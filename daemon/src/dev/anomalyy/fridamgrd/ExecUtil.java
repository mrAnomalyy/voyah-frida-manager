package dev.anomalyy.fridamgrd;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;

/**
 * Safe process execution, filesystem, capability, and hashing utilities.
 * Never passes untrusted input through a shell string.
 */
public final class ExecUtil {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private ExecUtil() {}

    public static final class CmdResult {
        public final int exitCode;
        public final String output;
        public final boolean timedOut;

        public CmdResult(int exitCode, String output, boolean timedOut) {
            this.exitCode = exitCode;
            this.output = output;
            this.timedOut = timedOut;
        }
    }

    public static CmdResult run(String[] cmd, long timeoutMs) {
        Process proc = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            proc = pb.start();

            final InputStream is = proc.getInputStream();
            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[4096];
                    int n;
                    try {
                        while ((n = is.read(buf)) != -1) {
                            if (baos.size() < 262144) {
                                baos.write(buf, 0, n);
                            }
                        }
                    } catch (IOException ignored) {}
                }
            }, "cmd-reader");
            reader.setDaemon(true);
            reader.start();

            boolean finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                proc.destroyForcibly();
                reader.join(500);
                return new CmdResult(-1, baos.toString("UTF-8"), true);
            }
            reader.join(1000);
            return new CmdResult(proc.exitValue(), baos.toString("UTF-8"), false);
        } catch (Exception e) {
            if (proc != null) {
                proc.destroyForcibly();
            }
            return new CmdResult(-1, e.getMessage() != null ? e.getMessage() : "exec error", false);
        }
    }

    public static String readFileUtf8(File f) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toString("UTF-8");
        } finally {
            fis.close();
        }
    }

    public static void writeFileAtomic(File target, byte[] data, String mode) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
            fos.getFD().sync();
        } finally {
            fos.close();
        }
        if (mode != null && !mode.isEmpty()) {
            chmod(tmp, mode);
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IOException("Atomic rename failed: " + target.getAbsolutePath());
        }
    }

    public static void writeFileAtomic(File target, String content, String mode) throws IOException {
        writeFileAtomic(target, content.getBytes(StandardCharsets.UTF_8), mode);
    }

    public static void chmod(File f, String octalMode) {
        if (f == null || !f.exists() || octalMode == null) return;
        run(new String[]{"chmod", octalMode, f.getAbsolutePath()}, 2000L);
    }

    public static void copyTruncateFile(File f) throws IOException {
        if (!f.exists()) return;
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        try {
            raf.setLength(0L);
        } finally {
            raf.close();
        }
    }

    public static String sha256File(File f) {
        if (f == null || !f.isFile()) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream fis = new FileInputStream(f);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    md.update(buf, 0, n);
                }
            } finally {
                fis.close();
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    public static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    /**
     * Checks CAP_DAC_OVERRIDE (capability bit 1 -> mask 0x2) in /proc/self/status CapEff.
     */
    public static boolean hasCapDacOverride() {
        File status = new File("/proc/self/status");
        if (!status.isFile()) return false;
        try {
            String text = readFileUtf8(status);
            for (String line : text.split("\n")) {
                if (line.startsWith("CapEff:")) {
                    String hex = line.substring("CapEff:".length()).trim();
                    if (hex.isEmpty()) return false;
                    // Parse lowest 64 bits safely via unsigned hex char check
                    long val = Long.parseUnsignedLong(hex, 16);
                    return (val & (1L << 1)) != 0L;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static boolean isPidAlive(int pid) {
        if (pid <= 0) return false;
        return new File("/proc/" + pid).isDirectory();
    }

    public static String getSelinuxMode() {
        CmdResult r = run(new String[]{"getenforce"}, 2000L);
        String out = r.output.trim();
        return out.isEmpty() ? "Unknown" : out;
    }

    public static long getUptimeSec() {
        File f = new File("/proc/uptime");
        if (!f.isFile()) return 0L;
        try {
            String text = readFileUtf8(f).trim();
            int sp = text.indexOf(' ');
            String first = sp >= 0 ? text.substring(0, sp) : text;
            int dot = first.indexOf('.');
            if (dot >= 0) first = first.substring(0, dot);
            return Long.parseLong(first);
        } catch (Exception e) {
            return 0L;
        }
    }

    public static int readPidFile(File f) {
        if (f == null || !f.isFile()) return 0;
        try {
            String s = readFileUtf8(f).trim();
            if (s.isEmpty()) return 0;
            return Integer.parseInt(s);
        } catch (Exception e) {
            return 0;
        }
    }

    public static long getFreeSpaceBytes(File dir) {
        if (dir == null) return 0L;
        File cur = dir;
        while (cur != null && !cur.exists()) {
            cur = cur.getParentFile();
        }
        return cur != null ? cur.getUsableSpace() : 0L;
    }
}
