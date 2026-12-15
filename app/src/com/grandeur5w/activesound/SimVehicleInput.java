package com.grandeur5w.activesound;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.SystemClock;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Emulator-only simulated Ioniq 5 vehicle input over an abstract UNIX socket ("ioniq5_sim").
 * Requires zero Android permissions; driven from PC via:
 *   adb forward tcp:19523 localabstract:ioniq5_sim
 *   python tools/sim_drive.py
 */
final class SimVehicleInput extends VehicleInputSource {
    static final String SOCKET_NAME = "ioniq5_sim";

    private final VehicleReader reader;
    private final AtomicBoolean active;
    private final SignalState signals;
    private final LiveModel motion;
    private final Ioniq5VirtualRpmModel virtualModel = new Ioniq5VirtualRpmModel();
    private final Object stateLock = new Object();

    private double speedKph = 0.0;
    private double pedalPct = 0.0;
    private double brakeBar = 0.0;
    private boolean braking = false;
    private int selector = 5; // 0=P, 5=D, 6=N, 7=R
    private int driveMode = Ioniq5VirtualRpmModel.MODE_SPORT;

    private double latestVirtualRpm = Ioniq5VirtualRpmModel.IDLE_RPM;
    private int latestGear = 1;
    private volatile boolean clientConnected = false;
    private volatile LocalServerSocket serverSocket;
    private volatile LocalSocket clientSocket;

    SimVehicleInput(VehicleReader reader) {
        this.reader = reader;
        this.active = reader.active;
        this.signals = reader.signals;
        this.motion = reader.motion;
    }

    @Override void close() {
        LocalSocket c = clientSocket;
        if (c != null) try { c.close(); } catch (IOException ignored) { }
        LocalServerSocket s = serverSocket;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
    }

    private void startSocketThread() {
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    serverSocket = new LocalServerSocket(SOCKET_NAME);
                } catch (IOException e) {
                    reader.status = "Sim socket busy: " + e.getMessage();
                    return;
                }
                while (active.get()) {
                    LocalSocket conn = null;
                    try {
                        conn = serverSocket.accept();
                        clientSocket = conn;
                        clientConnected = true;
                        handleClient(conn);
                    } catch (IOException ignored) {
                    } finally {
                        clientConnected = false;
                        clientSocket = null;
                        if (conn != null) try { conn.close(); } catch (IOException ignored) { }
                    }
                }
            }
        }, "sim-vehicle-socket");
        t.setDaemon(true);
        t.start();
    }

    private void handleClient(LocalSocket conn) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(conn.getOutputStream(), "UTF-8"));
        String line;
        while (active.get() && (line = in.readLine()) != null) {
            applyCommand(line.trim());
            double rpmSnap;
            int gearSnap;
            int modeSnap;
            synchronized (stateLock) {
                rpmSnap = latestVirtualRpm;
                gearSnap = latestGear;
                modeSnap = driveMode;
            }
            out.write(String.format(Locale.US, "rpm=%.1f gear=%d mode=%d eshift=%d\n",
                    rpmSnap, gearSnap, modeSnap, Ioniq5VirtualRpmModel.eShiftEnabled ? 1 : 0));
            out.flush();
        }
    }

    private void applyCommand(String line) {
        if (line.isEmpty()) return;
        String[] parts = line.split("\\s+");
        synchronized (stateLock) {
            for (String part : parts) {
                int eq = part.indexOf('=');
                if (eq <= 0 || eq >= part.length() - 1) continue;
                String k = part.substring(0, eq);
                String v = part.substring(eq + 1);
                try {
                    if ("speed".equals(k)) speedKph = Math.max(0.0, Math.min(260.0, Double.parseDouble(v)));
                    else if ("pedal".equals(k)) pedalPct = Math.max(0.0, Math.min(100.0, Double.parseDouble(v)));
                    else if ("brake".equals(k)) brakeBar = Math.max(0.0, Math.min(150.0, Double.parseDouble(v)));
                    else if ("braking".equals(k)) braking = "1".equals(v) || "true".equalsIgnoreCase(v);
                    else if ("sel".equals(k)) {
                        int s = Integer.parseInt(v);
                        if (s == 0 || s == 5 || s == 6 || s == 7) selector = s;
                    } else if ("mode".equals(k)) {
                        int m = Integer.parseInt(v);
                        if (m >= 0 && m <= 2) driveMode = m;
                    } else if ("power".equals(k) && "0".equals(v)) {
                        PortController pc = PortController.peek();
                        if (pc != null) {
                            try { pc.dispatch("power", new org.json.JSONObject().put("on", false)); }
                            catch (Exception ignored) { }
                        }
                    }
                } catch (NumberFormatException ignored) { }
            }
        }
    }

    @Override void read() throws Exception {
        startSocketThread();
        while (active.get()) {
            long at = SystemClock.elapsedRealtimeNanos();
            synchronized (stateLock) {
                motion.stream(at);
                motion.selector(selector, at);
                motion.speedKph(speedKph, at);
                motion.brakeBar(brakeBar, at);

                Ioniq5VirtualRpmModel.Result res = virtualModel.update(
                        speedKph, pedalPct, selector, driveMode, braking, at);
                latestVirtualRpm = res.virtualRpm;
                latestGear = res.gear;

                signals.observeDrive(res.virtualRpm, at, pedalPct, at, at);
                motion.rpm(Double.valueOf(res.virtualRpm), at);
                if (res.gear >= 1 && res.gear <= Ioniq5NeEvV015.MODELED_FORWARD_GEARS) {
                    motion.modeledGear(res.gear, at);
                }
                String modeName = driveMode == Ioniq5VirtualRpmModel.MODE_ECO ? "Eco"
                        : (driveMode == Ioniq5VirtualRpmModel.MODE_SPORT ? "Sport" : "Normal");
                reader.status = (clientConnected ? "SIM KB · " : "SIM Idle · ")
                        + (Ioniq5VirtualRpmModel.eShiftEnabled ? "8-spd " : "Direct EV ") + modeName;
            }
            Thread.sleep(20);
        }
    }
}
