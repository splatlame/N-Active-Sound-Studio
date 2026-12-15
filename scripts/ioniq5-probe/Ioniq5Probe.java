import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Read-only 2023 Ioniq 5 Gen5W diagnostic & passive @hscan_mux capture tool.
 * Runs via app_process from NEMESIS.sh; never writes to CAN, /system, or audio state.
 */
public final class Ioniq5Probe {
    private static final long CAPTURE_DURATION_NS = 30000000000L; // 30 seconds
    private static final long MAX_CAPTURE_BYTES = 16L * 1024L * 1024L; // 16 MiB cap

    private static final String[] IDENTITY_PROPS = {
        "ro.build.fingerprint",
        "ro.product.name",
        "ro.build.version.incremental",
        "ro.build.version.release",
        "ro.hardware",
        "ro.build.product",
        "sys.product.partnumber",
        "ro.mobis.onebindir",
        "ro.mobis.targetdir",
        "ro.daudio.telematics.features",
        "ro.b.f.EMOBIN"
    };

    private static final String[] FRAMEWORK_FILES = {
        "/system/framework/automotive.odex",
        "/system/framework/com.hkmc.ext.hcan.odex",
        "/system/framework/com.infobank.odex",
        "/system/framework/framework2.odex",
        "/system/bin/hscand",
        "/system/framework/automotive-service.jar",
        "/system/framework/automotive-service.odex",
        "/system/framework/framework.odex"
    };

    private static final String[] OEM_FEATURE_KEYS = {
        "com.hkmc.software.telematics.can_type.1A.1G_1C",
        "com.hkmc.software.telematics.can_type.1B.1G_2C",
        "com.hkmc.software.telematics.can_type.2A.2G_2C",
        "com.hkmc.software.telematics.can_type.2B.2G_1C",
        "com.hkmc.software.vcrm",
        "com.hkmc.hardware.hev",
        "com.hkmc.hardware.phev",
        "com.hkmc.hardware.ev",
        "com.hkmc.hardware.ev2",
        "com.hkmc.software.can_support.only_support_mm_can"
    };

    private static final String[] INSPECT_CLASSES = {
        "com.hkmc.bcm.BCMManager",
        "com.hkmc.VehicleInfoManager",
        "com.hkmc.micom.VehicleInfoManager",
        "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService",
        "com.hkmc.media.MicomAudioManager",
        "com.hkmc.internal.BuildInfo"
    };

    public static void main(String[] args) {
        if (args.length >= 1 && "--self-test".equals(args[0])) {
            selfTest();
            return;
        }
        String outPath = args.length >= 1 ? args[0] : "/data/local/tmp/ioniq5-probe";
        File outDir = new File(outPath);
        if (!outDir.isDirectory() && !outDir.mkdirs()) {
            System.err.println("ERROR: cannot create output dir: " + outPath);
            System.exit(1);
        }

        PrintWriter report = null;
        try {
            report = new PrintWriter(new FileOutputStream(new File(outDir, "probe_report.txt")), true);
            report.println("=== IONIQ 5 GEN5W READ-ONLY PROBE ===");
            report.println("sdk=" + Build.VERSION.SDK_INT + " abi=" + Build.CPU_ABI
                    + " kernel=" + System.getProperty("os.version", ""));
            report.println("uid=" + android.os.Process.myUid() + " pid=" + android.os.Process.myPid());

            dumpProperties(report);
            dumpFrameworkHashes(report);
            dumpOemFeatures(report);
            dumpAudioManager(report);
            dumpBinders(report);
            dumpClassMethods(report);
            report.flush();
        } catch (Throwable t) {
            if (report != null) {
                report.println("REPORT_FATAL: " + t);
                t.printStackTrace(report);
            }
        } finally {
            if (report != null) report.close();
        }

        captureHscan(outDir);
        System.out.println("PROBE_DONE");
    }

    private static void dumpProperties(PrintWriter out) {
        out.println("\n--- PROPERTIES ---");
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            for (String key : IDENTITY_PROPS) {
                try {
                    out.println(key + "=" + String.valueOf(get.invoke(null, key)));
                } catch (Throwable t) {
                    out.println(key + "=<ERR:" + t.getClass().getSimpleName() + ">");
                }
            }
        } catch (Throwable t) {
            out.println("SystemProperties error: " + t);
        }
    }

    private static void dumpFrameworkHashes(PrintWriter out) {
        out.println("\n--- FRAMEWORK HASHES ---");
        for (String path : FRAMEWORK_FILES) {
            File f = new File(path);
            if (!f.isFile() || !f.canRead()) {
                out.println(path + " | MISSING_OR_UNREADABLE");
                continue;
            }
            try {
                String sha = sha256(f);
                out.println(path + " | bytes=" + f.length() + " | sha256=" + sha);
            } catch (Throwable t) {
                out.println(path + " | ERR=" + t);
            }
        }
    }

    private static void dumpOemFeatures(PrintWriter out) {
        out.println("\n--- OEM FEATURES ---");
        try {
            int step = Class.forName("com.hkmc.internal.BuildInfo").getField("STEP_OF_SPEC").getInt(null);
            out.println("BuildInfo.STEP_OF_SPEC=" + step);
        } catch (Throwable t) {
            out.println("BuildInfo.STEP_OF_SPEC=<ERR:" + t + ">");
        }
        try {
            Class<?> feat = Class.forName("com.hkmc.Feature");
            Method has = feat.getMethod("hasFeature", String.class);
            for (String key : OEM_FEATURE_KEYS) {
                try {
                    out.println("Feature." + key + "=" + has.invoke(null, key));
                } catch (Throwable t) {
                    out.println("Feature." + key + "=<ERR:" + t.getClass().getSimpleName() + ">");
                }
            }
        } catch (Throwable t) {
            out.println("com.hkmc.Feature error: " + t);
        }
        try {
            Class<?> mobis = Class.forName("com.mobis.config.MobisBuildFeature");
            Field f = mobis.getField("EMOBIN");
            out.println("MobisBuildFeature.EMOBIN=" + f.getBoolean(null));
        } catch (Throwable t) {
            out.println("MobisBuildFeature.EMOBIN=<ERR:" + t.getClass().getSimpleName() + ">");
        }
    }

    private static void dumpAudioManager(PrintWriter out) {
        out.println("\n--- MICOM AUDIO MANAGER (READ-ONLY) ---");
        try {
            Class<?> api = Class.forName("com.hkmc.media.MicomAudioManager");
            Object mgr = api.getConstructor().newInstance();
            Method getStp = api.getMethod("getStreamTypeParameter", int.class);
            for (int refId : new int[]{3, 4, 9, 13, 18}) {
                try {
                    Object stp = getStp.invoke(mgr, Integer.valueOf(refId));
                    if (stp == null) {
                        out.println("streamParam(" + refId + ")=null");
                    } else {
                        StringBuilder sb = new StringBuilder();
                        sb.append("streamParam(").append(refId).append(") [")
                          .append(stp.getClass().getName()).append("]:");
                        for (Field f : stp.getClass().getFields()) {
                            if (Modifier.isStatic(f.getModifiers())) continue;
                            try {
                                sb.append(" ").append(f.getName()).append("=").append(f.get(stp));
                            } catch (Throwable ignored) { }
                        }
                        out.println(sb.toString());
                    }
                } catch (Throwable t) {
                    out.println("streamParam(" + refId + ")=<ERR:" + t + ">");
                }
            }
            Method hasStack = api.getMethod("hasStreamTypeInAudioStack", int.class);
            StringBuilder active = new StringBuilder();
            for (int id = 0; id <= 76; id++) {
                try {
                    if (Boolean.TRUE.equals(hasStack.invoke(mgr, Integer.valueOf(id)))) {
                        if (active.length() > 0) active.append(",");
                        active.append(id);
                    }
                } catch (Throwable ignored) { }
            }
            out.println("activeAudioStackIds=[" + active.toString() + "]");
        } catch (Throwable t) {
            out.println("MicomAudioManager error: " + t);
        }
    }

    private static void dumpBinders(PrintWriter out) {
        out.println("\n--- BINDER SERVICES (READ-ONLY) ---");
        try {
            Method getSvc = Class.forName("android.os.ServiceManager").getMethod("getService", String.class);
            String[] names = {
                "tm_hscan_service",
                "com.hkmc.micom.bcm",
                "com.hkmc.micom.system",
                "com.hkmc.micom.carinfo",
                "com.hkmc.micom.ev",
                "com.hkmc.micom.audio"
            };
            for (String name : names) {
                try {
                    Object svc = getSvc.invoke(null, name);
                    if (svc instanceof IBinder) {
                        IBinder b = (IBinder) svc;
                        out.println("service[" + name + "]=PRESENT desc=" + b.getInterfaceDescriptor()
                                + " alive=" + b.isBinderAlive());
                    } else {
                        out.println("service[" + name + "]=NULL");
                    }
                } catch (Throwable t) {
                    out.println("service[" + name + "]=<ERR:" + t + ">");
                }
            }

            // Read-only BCM speed check (same codes 46/47 as Grandeur/K8)
            Object bcmObj = getSvc.invoke(null, "com.hkmc.micom.bcm");
            if (bcmObj instanceof IBinder) {
                IBinder bcm = (IBinder) bcmObj;
                String desc = bcm.getInterfaceDescriptor();
                out.println("bcm.code46(unit)=" + transactSimple(bcm, desc, 46, false));
                out.println("bcm.code47(speed)=" + transactSimple(bcm, desc, 47, true));
            }
        } catch (Throwable t) {
            out.println("Binder probe error: " + t);
        }
    }

    private static String transactSimple(IBinder binder, String desc, int code, boolean asFloat) {
        Parcel req = Parcel.obtain();
        Parcel rep = Parcel.obtain();
        try {
            req.writeInterfaceToken(desc);
            if (!binder.transact(code, req, rep, 0)) return "UNHANDLED";
            rep.readException();
            int avail = rep.dataAvail();
            if (avail == 4) {
                return asFloat ? ("float:" + rep.readFloat()) : ("int:" + rep.readInt());
            }
            return "avail=" + avail;
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        } finally {
            req.recycle();
            rep.recycle();
        }
    }

    private static void dumpClassMethods(PrintWriter out) {
        out.println("\n--- CLASS METHODS ---");
        for (String name : INSPECT_CLASSES) {
            try {
                Class<?> c = Class.forName(name);
                out.println("class " + name + " (methods=" + c.getMethods().length + "):");
                for (Method m : c.getMethods()) {
                    if (m.getDeclaringClass() == Object.class) continue;
                    String mn = m.getName();
                    if (name.endsWith("MicomAudioManager")
                            || mn.contains("Speed") || mn.contains("Rpm") || mn.contains("RPM")
                            || mn.contains("Pedal") || mn.contains("Gear") || mn.contains("Drive")
                            || mn.contains("Ev") || mn.contains("EV") || mn.contains("Motor")
                            || mn.contains("Torque") || mn.contains("Battery") || mn.contains("Brake")
                            || mn.contains("Can") || mn.contains("CAN") || mn.contains("Hscan")) {
                        out.println("  " + m.getReturnType().getSimpleName() + " " + mn
                                + "(" + paramList(m.getParameterTypes()) + ")");
                    }
                }
            } catch (Throwable t) {
                out.println("class " + name + " UNAVAILABLE (" + t.getClass().getSimpleName() + ")");
            }
        }
    }

    private static String paramList(Class<?>[] params) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(params[i].getSimpleName());
        }
        return sb.toString();
    }

    private static void captureHscan(File outDir) {
        PrintWriter summary = null;
        DataOutputStream binOut = null;
        LocalSocket sock = null;
        FrameSummary fdParser = new FrameSummary(true);
        FrameSummary stdParser = new FrameSummary(false);
        long totalBytes = 0;
        long chunks = 0;
        long startNs = SystemClock.elapsedRealtimeNanos();
        String status = "ok";
        String err = "";

        try {
            summary = new PrintWriter(new FileOutputStream(new File(outDir, "hscan_summary.txt")), true);
            binOut = new DataOutputStream(new BufferedOutputStream(
                    new FileOutputStream(new File(outDir, "hscan_capture.bin")), 65536));
            binOut.writeBytes("I5HSCAN1");
            binOut.writeLong(startNs);

            sock = new LocalSocket();
            sock.connect(new LocalSocketAddress("hscan_mux", LocalSocketAddress.Namespace.ABSTRACT));
            sock.setSoTimeout(250);
            InputStream in = sock.getInputStream();
            byte[] buf = new byte[4096];

            while (true) {
                long now = SystemClock.elapsedRealtimeNanos();
                if (now - startNs >= CAPTURE_DURATION_NS) break;
                if (totalBytes >= MAX_CAPTURE_BYTES) {
                    status = "size_cap_reached";
                    break;
                }
                int n;
                try {
                    n = in.read(buf);
                } catch (InterruptedIOException timeout) {
                    n = timeout.bytesTransferred;
                    if (n <= 0) continue;
                }
                if (n < 0) {
                    status = "peer_eof";
                    break;
                }
                if (n == 0) continue;
                long arrival = SystemClock.elapsedRealtimeNanos();
                binOut.writeLong(arrival);
                binOut.writeInt(n);
                binOut.write(buf, 0, n);
                totalBytes += n;
                chunks++;
                fdParser.feed(buf, 0, n);
                stdParser.feed(buf, 0, n);
            }
            binOut.flush();
        } catch (Throwable t) {
            status = "error";
            err = t.toString();
        } finally {
            if (sock != null) try { sock.close(); } catch (Throwable ignored) { }
            if (binOut != null) try { binOut.close(); } catch (Throwable ignored) { }
            if (summary != null) {
                long elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1000000L;
                summary.println("=== @hscan_mux CAPTURE SUMMARY ===");
                summary.println("status=" + status + " err=" + err);
                summary.println("elapsed_ms=" + elapsedMs + " chunks=" + chunks + " total_bytes=" + totalBytes);
                summary.println("\n--- CAN-FD (2-byte MICOM fn) ---");
                fdParser.writeTo(summary);
                summary.println("\n--- CLASSIC CAN (1-byte MICOM fn) ---");
                stdParser.writeTo(summary);
                summary.close();
            }
        }
    }

    static final class FnStats {
        int count;
        int lastLen;
        byte[] first;
        byte[] last;
        byte[] diffMask;
    }

    static final class FrameSummary {
        private static final int FRAME_SIZE = 264;
        private final boolean canFd;
        private final byte[] buf = new byte[8192];
        private int used;
        long validFrames, hscanFrames, completeBatches, malformedBatches, checksumErrors;
        final Map<Integer, FnStats> byFn = new TreeMap<Integer, FnStats>();

        FrameSummary(boolean canFd) {
            this.canFd = canFd;
        }

        void feed(byte[] data, int off, int len) {
            if (len > buf.length - used) {
                used = 0;
                if (len > buf.length) return;
            }
            System.arraycopy(data, off, buf, used, len);
            used += len;
            while (used > 0) {
                if ((buf[0] & 255) != 0xff) {
                    int at = 1;
                    while (at < used && (buf[at] & 255) != 0xff) at++;
                    discard(at);
                    continue;
                }
                if (used < FRAME_SIZE) break;
                int sender = buf[1] & 255;
                int type = buf[3] & 255;
                boolean bad = (sender != 0x0b && sender != 3)
                        || (type != 0 && type != 1 && type != 0x80)
                        || (buf[6] & 255) != 1 || buf[7] != 0;
                if (!bad) {
                    int x = 0;
                    for (int i = 0; i < FRAME_SIZE - 1; i++) x ^= (buf[i] & 255);
                    if (x != (buf[263] & 255)) {
                        checksumErrors++;
                        bad = true;
                    }
                }
                if (bad) {
                    discard(1);
                    continue;
                }
                validFrames++;
                if (sender == 0x0b && (buf[2] & 255) == 0x8e && type == 1
                        && (((buf[4] & 255) << 8) | (buf[5] & 255)) == 0x8bc7
                        && (buf[8] & 255) == 0xc7) {
                    hscanFrames++;
                    parseBatch();
                }
                discard(FRAME_SIZE);
            }
        }

        private void parseBatch() {
            int count = (buf[9] & 255) | ((buf[10] & 255) << 8);
            if (count >= 0x8000 || count > (canFd ? 63 : 84)) {
                malformedBatches++;
                return;
            }
            int width = canFd ? 2 : 1;
            int at = 11;
            // Two-pass check: verify batch integrity first
            for (int i = 0; i < count; i++) {
                if (at + width + 1 > 263) { malformedBatches++; return; }
                at += width;
                int len = buf[at++] & 255;
                if (len < 1 || len > 8 || at + len > 263) { malformedBatches++; return; }
                at += len;
            }
            completeBatches++;
            at = 11;
            for (int i = 0; i < count; i++) {
                int fn = buf[at++] & 255;
                if (canFd) fn = (fn << 8) | (buf[at++] & 255);
                int len = buf[at++] & 255;
                FnStats st = byFn.get(Integer.valueOf(fn));
                if (st == null) {
                    st = new FnStats();
                    st.first = Arrays.copyOfRange(buf, at, at + len);
                    st.last = Arrays.copyOfRange(buf, at, at + len);
                    st.diffMask = new byte[len];
                    st.lastLen = len;
                    byFn.put(Integer.valueOf(fn), st);
                } else {
                    st.lastLen = len;
                    if (st.last.length != len) {
                        st.last = Arrays.copyOfRange(buf, at, at + len);
                    } else {
                        for (int k = 0; k < len; k++) {
                            byte b = buf[at + k];
                            if (k < st.diffMask.length) st.diffMask[k] |= (byte) (st.first[k] ^ b);
                            st.last[k] = b;
                        }
                    }
                }
                st.count++;
                at += len;
            }
        }

        private void discard(int n) {
            int left = used - n;
            if (left > 0) System.arraycopy(buf, n, buf, 0, left);
            used = left;
        }

        void writeTo(PrintWriter out) {
            out.println("validFrames=" + validFrames + " hscanFrames=" + hscanFrames
                    + " completeBatches=" + completeBatches + " malformedBatches=" + malformedBatches
                    + " checksumErrors=" + checksumErrors + " uniqueFns=" + byFn.size());
            for (Map.Entry<Integer, FnStats> e : byFn.entrySet()) {
                FnStats s = e.getValue();
                boolean changed = false;
                for (byte b : s.diffMask) if (b != 0) { changed = true; break; }
                out.println(String.format("fn=0x%04x count=%d len=%d changed=%s first=%s last=%s diff=%s",
                        e.getKey(), Integer.valueOf(s.count), Integer.valueOf(s.lastLen),
                        Boolean.valueOf(changed), hex(s.first), hex(s.last), hex(s.diffMask)));
            }
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) != -1) md.update(b, 0, n);
        } finally {
            in.close();
        }
        return hex(md.digest());
    }

    private static String hex(byte[] data) {
        final char[] chars = "0123456789abcdef".toCharArray();
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            out[i * 2] = chars[(data[i] >>> 4) & 15];
            out[i * 2 + 1] = chars[data[i] & 15];
        }
        return new String(out);
    }

    private static void selfTest() {
        byte[] frame = new byte[264];
        frame[0] = (byte) 0xff;
        frame[1] = 0x0b;
        frame[2] = (byte) 0x8e;
        frame[3] = 0x01;
        frame[4] = (byte) 0x8b;
        frame[5] = (byte) 0xc7;
        frame[6] = 0x01;
        frame[7] = 0x00;
        frame[8] = (byte) 0xc7;
        frame[9] = 0x01; // 1 record
        frame[10] = 0x00;
        frame[11] = 0x00; // fn 0x0044
        frame[12] = 0x44;
        frame[13] = 0x08; // len 8
        frame[14] = 0x12;
        frame[21] = 0x34;
        int x = 0;
        for (int i = 0; i < 263; i++) x ^= (frame[i] & 255);
        frame[263] = (byte) x;

        FrameSummary fs = new FrameSummary(true);
        fs.feed(frame, 0, frame.length);
        if (fs.completeBatches != 1 || fs.byFn.size() != 1 || !fs.byFn.containsKey(Integer.valueOf(0x0044))) {
            throw new AssertionError("Self-test failed: completeBatches=" + fs.completeBatches);
        }
        System.out.println("SELF_TEST_OK");
    }
}
